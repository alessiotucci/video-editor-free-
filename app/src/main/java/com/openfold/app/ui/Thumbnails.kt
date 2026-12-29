package com.openfold.app.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

const val THUMBNAIL_COUNT = 6
private const val THUMB_WIDTH = 160
private const val THUMB_HEIGHT = 96
private const val CACHE_ENTRIES = 24

private val thumbnailCache = object : LinkedHashMap<String, List<ImageBitmap>>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ImageBitmap>>?): Boolean =
        size > CACHE_ENTRIES
}
private val cacheLock = Any()

/**
 * Loads evenly spaced frames from a clip's trimmed source range. Decoding runs
 * on Dispatchers.IO; failures return an empty list (the clip draws a plain
 * surface instead of pretending to have a thumbnail). A small in-memory LRU
 * keeps recently decoded ranges so fullscreen toggles and undo/redo do not
 * decode every strip again.
 */
suspend fun loadClipThumbnails(
    file: File,
    sourceInMs: Long,
    sourceOutMs: Long,
    count: Int = THUMBNAIL_COUNT,
): List<ImageBitmap> {
    if (sourceOutMs - sourceInMs <= 0L || count <= 0) return emptyList()
    val key = "${file.absolutePath}|$sourceInMs|$sourceOutMs|$count"
    synchronized(cacheLock) { thumbnailCache[key] }?.let { return it }

    val frames = withContext(Dispatchers.IO) {
        val durationMs = sourceOutMs - sourceInMs
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val result = ArrayList<ImageBitmap>(count)
            for (i in 0 until count) {
                val fraction = (i + 0.5) / count
                val timeMs = sourceInMs + (durationMs * fraction).toLong()
                val frame = frameAt(retriever, timeMs)
                if (frame != null) result += frame.asImageBitmap()
            }
            result
        } catch (e: Exception) {
            emptyList()
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Nothing useful to do if release fails.
            }
        }
    }
    if (frames.isNotEmpty()) {
        synchronized(cacheLock) { thumbnailCache[key] = frames }
    }
    return frames
}

private fun frameAt(retriever: MediaMetadataRetriever, timeMs: Long): Bitmap? {
    val timeUs = timeMs * 1000L
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        retriever.getScaledFrameAtTime(
            timeUs,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            THUMB_WIDTH,
            THUMB_HEIGHT,
        )
    } else {
        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    }
}
