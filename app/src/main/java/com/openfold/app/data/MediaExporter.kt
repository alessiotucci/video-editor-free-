package com.openfold.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime

/** Progress reported on the main thread while an export runs. */
sealed interface ExportStage {
    data object Preparing : ExportStage
    data class Exporting(val percent: Int?) : ExportStage
    data object Saving : ExportStage
}

/** A finished, published export that the UI can open or report. */
data class ExportedVideo(
    val uri: Uri,
    val fileName: String,
    val locationLabel: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val fileSizeBytes: Long,
)

/** An export failure already translated into user-facing copy. */
class ExportFailure(
    val errorCode: Int?,
    override val message: String,
    val title: String,
    cause: Throwable? = null,
) : Exception(message, cause)

private fun exportFailureForCode(errorCode: Int?): ExportFailure =
    ExportFailure(errorCode, exportFailureMessage(errorCode), exportFailureTitle(errorCode))

/**
 * Renders a project snapshot into one H.264/AAC MP4 with Media3 Transformer.
 *
 * Every clip becomes an item in one sequence, clipped to its trim range and
 * scaled/letterboxed to the requested quality. Video and audio are normalised
 * by the Transformer so mixed source codecs, sizes and frame rates still merge
 * into a single playable file. Must be called from the main thread; progress
 * and completion are delivered on the main thread.
 */
@OptIn(UnstableApi::class)
class MediaExporter(context: Context) {
    private val appContext = context.applicationContext

    suspend fun export(
        project: EditorProject,
        quality: ExportQuality,
        onStage: (ExportStage) -> Unit,
    ): ExportedVideo = withContext(Dispatchers.Main.immediate) {
        val stagingDir = File(appContext.cacheDir, STAGING_DIR)
        val stagingFile = File(stagingDir, STAGING_FILE)
        onStage(ExportStage.Preparing)
        withContext(Dispatchers.IO) {
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            if (!stagingDir.mkdirs() && !stagingDir.isDirectory) {
                throw ExportFailure(2000, exportFailureMessage(2000), exportFailureTitle(2000))
            }
        }

        try {
            val hasAudio = shouldExportAudio(project)
            val composition = buildComposition(project, quality, hasAudio)
            val outcome = CompletableDeferred<TransformOutcome>()
            val transformer = Transformer.Builder(appContext)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setLooper(Looper.getMainLooper())
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(
                        composition: Composition,
                        exportResult: ExportResult,
                    ) {
                        outcome.complete(TransformOutcome.Completed(exportResult))
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        outcome.complete(
                            TransformOutcome.Failed(exportException.errorCode, exportException),
                        )
                    }
                })
                .build()

            var started = false
            val poller = launch {
                val holder = ProgressHolder()
                var lastPercent = -1
                while (isActive) {
                    val state = try {
                        transformer.getProgress(holder)
                    } catch (e: Exception) {
                        Transformer.PROGRESS_STATE_UNAVAILABLE
                    }
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE && holder.progress != lastPercent) {
                        lastPercent = holder.progress
                        onStage(ExportStage.Exporting(holder.progress))
                    }
                    delay(PROGRESS_POLL_MS)
                }
            }
            try {
                try {
                    transformer.start(composition, stagingFile.absolutePath)
                    started = true
                } catch (e: Exception) {
                    Log.e(TAG, "Could not start export", e)
                    throw ExportFailure(null, exportFailureMessage(null), exportFailureTitle(null), e)
                }
                onStage(ExportStage.Exporting(null))

                val completed = when (val result = outcome.await()) {
                    is TransformOutcome.Failed -> {
                        Log.e(TAG, "Export failed with code ${result.errorCode}", result.cause)
                        throw exportFailureForCode(result.errorCode)
                    }

                    is TransformOutcome.Completed -> result.result
                }
                poller.cancel()
                currentCoroutineContext().ensureActive()

                val stagedBytes = withContext(Dispatchers.IO) { stagingFile.length() }
                if (!stagingFile.isFile || stagedBytes <= 0L) {
                    throw exportFailureForCode(2000)
                }
                onStage(ExportStage.Saving)

                val fileName = exportFileName(LocalDateTime.now())
                val published = try {
                    withContext(Dispatchers.IO) { publish(stagingFile, fileName) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Could not publish export", e)
                    throw ExportFailure(2000, exportFailureMessage(2000), exportFailureTitle(2000), e)
                }
                ExportedVideo(
                    uri = published.uri,
                    fileName = published.fileName,
                    locationLabel = published.locationLabel,
                    width = completed.width.takeIf { it > 0 } ?: quality.width,
                    height = completed.height.takeIf { it > 0 } ?: quality.height,
                    durationMs = completed.approximateDurationMs.takeIf { it > 0L } ?: project.totalDurationMs,
                    fileSizeBytes = stagedBytes,
                )
            } catch (e: CancellationException) {
                poller.cancel()
                if (started) {
                    withContext(NonCancellable) {
                        try {
                            transformer.cancel()
                        } catch (cancelError: Exception) {
                            Log.w(TAG, "Could not cancel Transformer cleanly", cancelError)
                        }
                    }
                }
                throw e
            } finally {
                poller.cancel()
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                if (stagingDir.exists()) stagingDir.deleteRecursively()
            }
        }
    }

    private fun buildComposition(
        project: EditorProject,
        quality: ExportQuality,
        hasAudio: Boolean,
    ): Composition {
        val trackTypes = buildSet {
            add(C.TRACK_TYPE_VIDEO)
            if (hasAudio) add(C.TRACK_TYPE_AUDIO)
        }
        val sequence = EditedMediaItemSequence.Builder(trackTypes)
        project.clips.forEachIndexed { index, clip ->
            val asset = project.assetFor(clip)
                ?: throw ExportFailure(
                    errorCode = null,
                    message = "Clip ${index + 1} is missing its source video. Re-import your videos and try again.",
                    title = "Couldn't read a clip",
                )
            val source = asset.file(appContext.filesDir)
            if (!source.isFile) {
                throw ExportFailure(
                    errorCode = 2005,
                    message = "Clip ${index + 1} is missing its source video. Re-import your videos and try again.",
                    title = "Couldn't read a clip",
                )
            }
            val mediaItem = MediaItem.Builder()
                .setMediaId(clip.id)
                .setUri(Uri.fromFile(source))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.sourceInMs)
                        .setEndPositionMs(clip.sourceOutMs)
                        .build(),
                )
                .build()
            val audioProcessors = if (hasAudio) {
                listOf(ToInt16PcmAudioProcessor(), stereoChannelMixer())
            } else {
                emptyList()
            }
            val videoEffects = listOf(
                Presentation.createForWidthAndHeight(
                    quality.width,
                    quality.height,
                    Presentation.LAYOUT_SCALE_TO_FIT,
                ),
            )
            val item = EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(audioProcessors, videoEffects))
                .build()
            sequence.addItem(item)
        }
        return Composition.Builder(sequence.build()).build()
    }

    private fun stereoChannelMixer(): ChannelMixingAudioProcessor =
        ChannelMixingAudioProcessor().apply {
            for (channels in 1..6) {
                putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(channels, 2))
            }
        }

    private suspend fun publish(stagingFile: File, fileName: String): PublishedFile {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return publishToMediaStore(stagingFile, fileName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "MediaStore publish failed; falling back to app storage", e)
            }
        }
        val externalRoot = appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
        if (externalRoot != null) {
            try {
                val directory = File(externalRoot, EXPORT_FOLDER)
                return publishToFile(
                    stagingFile = stagingFile,
                    directory = directory,
                    fileName = fileName,
                    locationLabel = "OpenFold app folder (Movies/$EXPORT_FOLDER)",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "External app storage publish failed; falling back to internal storage", e)
            }
        }
        return publishToFile(
            stagingFile = stagingFile,
            directory = File(appContext.filesDir, INTERNAL_EXPORT_FOLDER),
            fileName = fileName,
            locationLabel = "App storage ($INTERNAL_EXPORT_FOLDER)",
        )
    }

    private suspend fun publishToMediaStore(stagingFile: File, fileName: String): PublishedFile {
        val resolver = appContext.contentResolver
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, MIME_MP4)
            put(
                MediaStore.Video.Media.RELATIVE_PATH,
                Environment.DIRECTORY_MOVIES + "/" + EXPORT_FOLDER + "/",
            )
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw IOException("MediaStore refused to create an export entry.")
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IOException("MediaStore did not provide an output stream.")
            output.use { copyStaging(stagingFile, it) }
            val finished = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            val updated = resolver.update(uri, finished, null, null)
            if (updated <= 0) throw IOException("MediaStore entry could not be finalized.")
            return PublishedFile(
                uri = uri,
                fileName = fileName,
                locationLabel = "Movies/$EXPORT_FOLDER",
            )
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
                // The pending row may already be gone.
            }
            throw e
        }
    }

    private suspend fun publishToFile(
        stagingFile: File,
        directory: File,
        fileName: String,
        locationLabel: String,
    ): PublishedFile {
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Could not create the export folder.")
        }
        val target = uniqueFile(directory, fileName)
        try {
            target.outputStream().use { copyStaging(stagingFile, it) }
            val uri = FileProvider.getUriForFile(
                appContext,
                appContext.packageName + ".fileprovider",
                target,
            )
            return PublishedFile(uri, target.name, locationLabel)
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    private suspend fun copyStaging(source: File, output: OutputStream) {
        source.inputStream().use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                output.write(buffer, 0, read)
            }
            output.flush()
        }
    }

    private fun uniqueFile(directory: File, fileName: String): File {
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val extension = if (dot > 0) fileName.substring(dot) else ""
        var candidate = File(directory, fileName)
        var suffix = 2
        while (candidate.exists()) {
            candidate = File(directory, "${base}_$suffix$extension")
            suffix++
        }
        return candidate
    }

    private sealed interface TransformOutcome {
        data class Completed(val result: ExportResult) : TransformOutcome
        data class Failed(val errorCode: Int?, val cause: Throwable?) : TransformOutcome
    }

    private data class PublishedFile(
        val uri: Uri,
        val fileName: String,
        val locationLabel: String,
    )

    private companion object {
        const val TAG = "MediaExporter"
        const val STAGING_DIR = "export-staging"
        const val STAGING_FILE = "export.mp4"
        const val EXPORT_FOLDER = "OpenFold"
        const val INTERNAL_EXPORT_FOLDER = "exports"
        const val MIME_MP4 = "video/mp4"
        const val PROGRESS_POLL_MS = 150L
        const val COPY_BUFFER_BYTES = 256 * 1024
    }
}
