package com.openfold.app.ui

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.openfold.app.data.EditorProject
import com.openfold.app.data.MediaAsset
import com.openfold.app.data.TimelineClip
import java.io.File
import kotlin.math.abs

/**
 * One ExoPlayer playing the project as a playlist of clipped source items.
 * Trim ranges are applied with MediaItem clipping, so playback crosses clip
 * boundaries in timeline order without modifying the source files.
 *
 * Seeks are numbered. After [seekTo] the player waits for ExoPlayer to report
 * the first frame rendered for that seek and exposes it through
 * [renderedSeekSerial]; the editor uses that handshake to swap its scrub proxy
 * for the real decoded frame only once it is actually on screen.
 */
@OptIn(UnstableApi::class)
class TimelinePlayer(context: Context) {
    val exoPlayer: ExoPlayer = ExoPlayer.Builder(context).build().apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        setHandleAudioBecomingNoisy(true)
        repeatMode = Player.REPEAT_MODE_OFF
    }

    var isReady by mutableStateOf(false)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var playbackError by mutableStateOf<String?>(null)
        private set

    /** Serial of the most recent seek whose frame ExoPlayer has rendered. */
    var renderedSeekSerial by mutableLongStateOf(0L)
        private set

    private data class PendingRender(
        val serial: Long,
        val clipIndex: Int,
        val localMs: Long,
    )

    private var clips: List<TimelineClip> = emptyList()
    private var clipStartsMs: LongArray = LongArray(0)
    private var nextSeekSerial = 0L
    private var pendingRender: PendingRender? = null
    @Volatile private var lastRenderedPtsUs = Long.MIN_VALUE
    private val mainHandler = Handler(Looper.getMainLooper())

    private val fallbackConfirm = Runnable {
        val pending = pendingRender ?: return@Runnable
        completeRender(pending)
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) isReady = true
        }

        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
        }

        override fun onRenderedFirstFrame() {
            val pending = pendingRender ?: return
            val clip = clips.getOrNull(pending.clipIndex)
            val ok = clip != null && isFrameForTarget(lastRenderedPtsUs, pending, clip)
            android.util.Log.d("OpenFoldScrub", "firstFrame ptsUs=$lastRenderedPtsUs pendingLocal=${pending.localMs} sourceIn=${clip?.sourceInMs} plausible=$ok")
            if (ok) {
                completeRender(pending)
            } else {
                // The frame metadata may be expressed in a time base this
                // clip does not use, or this may be a late frame from a
                // superseded seek. Give the real target frame a short grace
                // period before accepting what ExoPlayer rendered.
                mainHandler.removeCallbacks(fallbackConfirm)
                mainHandler.postDelayed(fallbackConfirm, FALLBACK_CONFIRM_MS)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            playbackError = error.localizedMessage
                ?: "The video format may not be supported on this device."
        }
    }

    init {
        exoPlayer.addListener(listener)
        exoPlayer.setVideoFrameMetadataListener(object : VideoFrameMetadataListener {
            override fun onVideoFrameAboutToBeRendered(
                presentationTimeUs: Long,
                releaseTimeNs: Long,
                format: Format,
                mediaFormat: MediaFormat?,
            ) {
                lastRenderedPtsUs = presentationTimeUs
            }
        })
    }

    /** Rebuilds the playlist and prepares it paused at [atMs] on the timeline. */
    fun load(project: EditorProject, filesDir: File, atMs: Long) {
        val nextClips = project.clips
        val items = ArrayList<MediaItem>(nextClips.size)
        for (clip in nextClips) {
            val asset = project.assetFor(clip) ?: continue
            items += clip.toMediaItem(asset, filesDir)
        }
        exoPlayer.pause()
        clearPendingRender()
        if (items.isEmpty() || items.size != nextClips.size) {
            clips = emptyList()
            clipStartsMs = LongArray(0)
            isReady = false
            exoPlayer.clearMediaItems()
            return
        }
        val location = project.locate(atMs) ?: return
        clips = nextClips
        clipStartsMs = LongArray(nextClips.size) { project.clipStartMs(it) }
        playbackError = null
        isReady = false
        exoPlayer.setMediaItems(items, location.index, location.localMs)
        exoPlayer.prepare()
    }

    /**
     * Seeks to a project position while paused. Returns a positive serial that
     * is published through [renderedSeekSerial] once the target frame has been
     * rendered, or 0 when the seek could not be issued.
     */
    fun seekTo(project: EditorProject, globalMs: Long): Long {
        if (clips.isEmpty() || clips != project.clips) return 0L
        val location = project.locate(globalMs) ?: return 0L
        val recoverFromError = playbackError != null
        exoPlayer.seekTo(location.index, location.localMs)
        if (recoverFromError) {
            playbackError = null
            isReady = false
            exoPlayer.prepare()
        }
        val serial = ++nextSeekSerial
        mainHandler.removeCallbacks(fallbackConfirm)
        pendingRender = PendingRender(serial, location.index, location.localMs)
        return serial
    }

    fun pause() {
        exoPlayer.pause()
    }

    fun togglePlay(project: EditorProject, playheadMs: Long) {
        val total = project.totalDurationMs
        if (exoPlayer.playbackState == Player.STATE_ENDED || playheadMs >= total) {
            exoPlayer.seekTo(0, 0)
            exoPlayer.play()
        } else if (exoPlayer.playWhenReady) {
            exoPlayer.pause()
        } else {
            exoPlayer.play()
        }
    }

    fun retry() {
        playbackError = null
        isReady = false
        exoPlayer.prepare()
    }

    fun currentGlobalPositionMs(): Long {
        if (clips.isEmpty()) return 0L
        val index = exoPlayer.currentMediaItemIndex.coerceIn(0, clips.lastIndex)
        val local = exoPlayer.currentPosition.coerceIn(0L, clips[index].durationMs)
        return clipStartsMs.getOrElse(index) { 0L } + local
    }

    fun release() {
        clearPendingRender()
        exoPlayer.removeListener(listener)
        exoPlayer.release()
    }

    private fun clearPendingRender() {
        mainHandler.removeCallbacks(fallbackConfirm)
        pendingRender = null
    }

    private fun completeRender(pending: PendingRender) {
        mainHandler.removeCallbacks(fallbackConfirm)
        if (pendingRender?.serial != pending.serial) return
        pendingRender = null
        renderedSeekSerial = pending.serial
    }

    private fun isFrameForTarget(
        ptsUs: Long,
        pending: PendingRender,
        clip: TimelineClip,
    ): Boolean {
        if (ptsUs == Long.MIN_VALUE) return false
        val ptsMs = ptsUs / 1000.0
        val localTarget = pending.localMs.toDouble()
        val sourceTarget = clip.sourceInMs.toDouble() + localTarget
        return abs(ptsMs - localTarget) <= FRAME_MATCH_TOLERANCE_MS ||
            abs(ptsMs - sourceTarget) <= FRAME_MATCH_TOLERANCE_MS
    }

    private fun TimelineClip.toMediaItem(asset: MediaAsset, filesDir: File): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setUri(Uri.fromFile(asset.file(filesDir)))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(sourceInMs)
                    .setEndPositionMs(sourceOutMs)
                    .build(),
            )
            .build()

    private companion object {
        const val FRAME_MATCH_TOLERANCE_MS = 250.0
        const val FALLBACK_CONFIRM_MS = 300L
    }
}
