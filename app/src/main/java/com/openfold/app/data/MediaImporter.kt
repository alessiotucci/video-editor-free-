package com.openfold.app.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

class ImportFailure(message: String) : Exception(message)

/**
 * Streams a system-picker URI into app-managed storage and probes the local
 * copy. The result is staged but not yet committed; the caller appends it to
 * the project via [MediaLibrary.saveProject] only once the whole batch is ready.
 */
class MediaImporter(private val context: Context, private val library: MediaLibrary) {

    suspend fun stage(uri: Uri, onProgress: (ImportProgress) -> Unit): MediaAsset =
        withContext(Dispatchers.IO) {
            val selection = querySelection(uri)
            val displayName = selection.displayName
            val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            val extension = chooseExtension(mimeType, displayName)

            val (id, directory) = library.newAssetDirectory()
            val tempFile = File(directory, "source.tmp")
            val finalFile = File(directory, "source.$extension")
            var staged = false

            try {
                val totalBytes = selection.sizeBytes
                onProgress(ImportProgress(ImportPhase.COPYING, displayName, 0L, totalBytes))

                var copied = 0L
                var lastReportedAt = 0L
                var lastPercent = -1

                val input = context.contentResolver.openInputStream(uri)
                    ?: throw ImportFailure("Couldn't open the selected video.")
                input.use { source ->
                    FileOutputStream(tempFile).use { sink ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = source.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            sink.write(buffer, 0, read)
                            copied += read

                            val percent = totalBytes?.let { ((copied * 100) / it).toInt() } ?: -1
                            val now = SystemClock.elapsedRealtime()
                            val shouldReport = if (totalBytes != null) {
                                percent != lastPercent && (now - lastReportedAt >= 50L || percent == 100)
                            } else {
                                now - lastReportedAt >= 150L
                            }
                            if (shouldReport) {
                                lastPercent = percent
                                lastReportedAt = now
                                onProgress(ImportProgress(ImportPhase.COPYING, displayName, copied, totalBytes))
                            }
                        }
                        sink.flush()
                        sink.fd.sync()
                    }
                }

                if (copied <= 0L) {
                    throw ImportFailure("The selected video is empty.")
                }
                currentCoroutineContext().ensureActive()
                if (!tempFile.renameTo(finalFile)) {
                    throw IOException("Could not finalize the imported video.")
                }
                currentCoroutineContext().ensureActive()

                onProgress(ImportProgress(ImportPhase.PROBING, displayName, copied, copied))
                val probed = probe(finalFile)
                val asset = MediaAsset(
                    id = id,
                    relativePath = "media/$id/${finalFile.name}",
                    displayName = displayName,
                    mimeType = mimeType,
                    sizeBytes = copied,
                    durationMs = probed.durationMs,
                    width = probed.width,
                    height = probed.height,
                    rotationDegrees = probed.rotationDegrees,
                    hasAudio = probed.hasAudio,
                )
                staged = true
                asset
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportFailure) {
                throw e
            } catch (e: SecurityException) {
                throw ImportFailure("Access to the selected video was lost. Try importing it again.")
            } catch (e: IOException) {
                if (isOutOfSpace(e)) {
                    throw ImportFailure("Not enough storage space to import this video.")
                }
                throw ImportFailure("Couldn't import this video. The file may be unavailable or unreadable.")
            } finally {
                if (!staged) {
                    directory.deleteRecursively()
                }
            }
        }

    private fun querySelection(uri: Uri): Selection {
        var displayName: String? = null
        var sizeBytes: Long? = null
        try {
            val projection = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                        displayName = cursor.getString(nameIndex)
                    }
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        sizeBytes = cursor.getLong(sizeIndex).takeIf { it > 0L }
                    }
                }
            }
        } catch (e: Exception) {
            // Providers are not required to support metadata queries. The copy
            // still works; progress falls back to an indeterminate indicator.
        }
        return Selection(
            displayName = displayName?.takeIf { it.isNotBlank() } ?: "Imported video",
            sizeBytes = sizeBytes,
        )
    }

    private fun chooseExtension(mimeType: String?, displayName: String): String {
        val fromMime = mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.US)
            ?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val fromName = displayName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.US)
        return (fromMime ?: fromName)
            .takeIf { EXTENSION_PATTERN.matches(it) }
            ?: "mp4"
    }

    private fun probe(file: File): ProbedVideo {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            if (!hasVideo) {
                throw ImportFailure("The selected file doesn't contain a video track.")
            }
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (durationMs <= 0L || width <= 0 || height <= 0) {
                throw ImportFailure("Couldn't read this video's details. It may be damaged or unsupported.")
            }
            val rawRotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val rotation = ((rawRotation % 360) + 360) % 360
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            return ProbedVideo(
                durationMs = durationMs,
                width = width,
                height = height,
                rotationDegrees = rotation,
                hasAudio = hasAudio,
            )
        } catch (e: ImportFailure) {
            throw e
        } catch (e: Exception) {
            throw ImportFailure("Couldn't read this video's details. It may be damaged or unsupported.")
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Nothing useful to do if release fails.
            }
        }
    }

    private fun isOutOfSpace(error: IOException): Boolean {
        val message = error.message?.lowercase(Locale.US) ?: return false
        return "enospc" in message || "no space left" in message || "disk full" in message
    }

    private data class Selection(val displayName: String, val sizeBytes: Long?)

    private data class ProbedVideo(
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val rotationDegrees: Int,
        val hasAudio: Boolean,
    )

    private companion object {
        const val BUFFER_SIZE = 256 * 1024
        val EXTENSION_PATTERN = Regex("^[a-z0-9]{1,5}$")
    }
}
