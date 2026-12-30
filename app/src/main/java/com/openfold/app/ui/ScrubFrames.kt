package com.openfold.app.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

private const val PROXY_MAX_SIDE = 384
private const val LIVE_CACHE_ENTRIES = 24
private const val PINNED_CACHE_ENTRIES = 32

/**
 * Decodes small preview frames while the user scrubs the timeline.
 *
 * A single background worker owns one reusable [MediaMetadataRetriever], so
 * requests are serialised and never fight over the native decoder. Interactive
 * requests replace each other (only the newest target matters); prewarm
 * requests fill in clip boundary frames in the background and are skipped when
 * an interactive request is waiting. Results are cached in memory and
 * delivered on the main thread. Boundary frames live in a separate LRU so a
 * long drag inside one clip cannot evict the frames needed at the next cut.
 */
class ScrubFrameLoader {
    private data class Request(
        val key: String,
        val path: String,
        val timeMs: Long,
        val interactive: Boolean,
        val onReady: ((ImageBitmap) -> Unit)?,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "OpenFoldScrubFrames").apply { isDaemon = true }
    }
    private val lock = Any()
    private val liveCache = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, ImageBitmap>?,
        ): Boolean = size > LIVE_CACHE_ENTRIES
    }
    private val pinnedCache = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, ImageBitmap>?,
        ): Boolean = size > PINNED_CACHE_ENTRIES
    }
    private var interactive: Request? = null
    private val prewarm = ArrayDeque<Request>()
    private val prewarmKeys = HashSet<String>()
    private var workerScheduled = false
    private var closed = false

    // Only touched on the worker thread.
    private var retriever: MediaMetadataRetriever? = null
    private var retrieverPath: String? = null

    /** Returns a cached frame for [file] at [timeMs] without blocking. */
    fun peek(file: File, timeMs: Long): ImageBitmap? {
        val key = frameKey(file.absolutePath, timeMs)
        return synchronized(lock) { liveCache[key] ?: pinnedCache[key] }
    }

    /**
     * Requests a frame for the current scrub target. If it is already cached
     * [onReady] runs immediately on the calling thread; otherwise the newest
     * interactive request replaces any older waiting one.
     */
    fun requestInteractive(
        file: File,
        timeMs: Long,
        onReady: (ImageBitmap) -> Unit,
    ) {
        val path = file.absolutePath
        val key = frameKey(path, timeMs)
        val cached = synchronized(lock) { liveCache[key] ?: pinnedCache[key] }
        if (cached != null) {
            onReady(cached)
            return
        }
        synchronized(lock) {
            if (closed) return
            interactive = Request(
                key = key,
                path = path,
                timeMs = timeMs,
                interactive = true,
                onReady = onReady,
            )
            scheduleLocked()
        }
    }

    /** Queues background decoding of clip start/end frames. */
    fun prewarm(frames: List<Pair<File, Long>>) {
        synchronized(lock) {
            if (closed) return
            var added = false
            for ((file, timeMs) in frames) {
                val path = file.absolutePath
                val key = frameKey(path, timeMs)
                if (liveCache.containsKey(key) || pinnedCache.containsKey(key)) continue
                if (!prewarmKeys.add(key)) continue
                prewarm.addLast(
                    Request(
                        key = key,
                        path = path,
                        timeMs = timeMs,
                        interactive = false,
                        onReady = null,
                    ),
                )
                added = true
            }
            if (added) scheduleLocked()
        }
    }

    /** Stops the worker and drops queued work. Cached bitmaps become unreachable. */
    fun close() {
        val idle: Boolean
        synchronized(lock) {
            if (closed) return
            closed = true
            interactive = null
            prewarm.clear()
            prewarmKeys.clear()
            idle = !workerScheduled
        }
        if (idle) {
            // The worker is parked; release the native retriever on its thread.
            worker.execute { releaseRetriever() }
        }
        worker.shutdown()
    }

    private fun scheduleLocked() {
        if (workerScheduled || closed) return
        if (interactive == null && prewarm.isEmpty()) return
        workerScheduled = true
        worker.execute(::drain)
    }

    private fun drain() {
        try {
            while (true) {
                val next: Request
                synchronized(lock) {
                    if (closed) {
                        workerScheduled = false
                        return
                    }
                    val waiting = interactive
                    if (waiting != null) {
                        interactive = null
                        next = waiting
                    } else {
                        val head = prewarm.removeFirstOrNull()
                        if (head == null) {
                            workerScheduled = false
                            return
                        }
                        prewarmKeys.remove(head.key)
                        if (liveCache.containsKey(head.key) || pinnedCache.containsKey(head.key)) {
                            continue
                        }
                        next = head
                    }
                }

                val startedAt = android.os.SystemClock.elapsedRealtime()
                val bitmap = decode(next)
                android.util.Log.d("OpenFoldScrub", "decode interactive=${next.interactive} time=${next.timeMs} ok=${bitmap != null} ms=${android.os.SystemClock.elapsedRealtime() - startedAt}")
                if (bitmap != null) {
                    synchronized(lock) {
                        if (!closed) {
                            if (next.interactive) {
                                liveCache[next.key] = bitmap
                            } else {
                                pinnedCache[next.key] = bitmap
                            }
                        }
                    }
                    val callback = next.onReady
                    if (next.interactive && callback != null) {
                        mainHandler.post {
                            if (!isClosed()) callback(bitmap)
                        }
                    }
                }
            }
        } finally {
            val shouldRelease = synchronized(lock) { closed }
            if (shouldRelease) releaseRetriever()
        }
    }

    private fun isClosed(): Boolean = synchronized(lock) { closed }

    private fun decode(request: Request): ImageBitmap? = try {
        val active = ensureRetriever(request.path)
        val timeUs = request.timeMs.coerceAtLeast(0L) * 1000L
        // Previous sync (the keyframe at or before the target) decodes in
        // ~150 ms instead of ~1 s, which keeps both live scrubbing and
        // boundary prewarming responsive. The exact frame is rendered by
        // ExoPlayer as soon as the drag settles.
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            active.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_PREVIOUS_SYNC,
                PROXY_MAX_SIDE,
                PROXY_MAX_SIDE,
            )
        } else {
            active.getFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_PREVIOUS_SYNC,
            )?.let(::scaleDown)
        }
        raw?.let(::scaleDown)?.asImageBitmap()
    } catch (e: Exception) {
        // Reset the retriever so the next request starts from a clean decoder.
        releaseRetriever()
        null
    }

    private fun ensureRetriever(path: String): MediaMetadataRetriever {
        val existing = retriever
        if (existing != null && retrieverPath == path) return existing
        releaseRetriever()
        val created = MediaMetadataRetriever()
        created.setDataSource(path)
        retriever = created
        retrieverPath = path
        return created
    }

    private fun releaseRetriever() {
        try {
            retriever?.release()
        } catch (_: Exception) {
            // Nothing useful to do if release fails.
        }
        retriever = null
        retrieverPath = null
    }

    private fun scaleDown(source: Bitmap): Bitmap {
        val maxSide = max(source.width, source.height)
        if (maxSide <= PROXY_MAX_SIDE) return source
        val scale = PROXY_MAX_SIDE.toFloat() / maxSide
        val width = max(1, (source.width * scale).roundToInt())
        val height = max(1, (source.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(source, width, height, true)
        if (scaled !== source) source.recycle()
        return scaled
    }

    private fun frameKey(path: String, timeMs: Long): String = "$path|$timeMs"
}
