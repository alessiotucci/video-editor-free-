package com.openfold.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.openfold.app.data.EditorProject
import com.openfold.app.data.MediaAsset
import com.openfold.app.data.TimelineClip
import java.io.File

/**
 * One ExoPlayer playing the project as a playlist of clipped source items.
 * Trim ranges are applied with MediaItem clipping, so playback crosses clip
 * boundaries in timeline order without modifying the source files.
 */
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

    private var clips: List<TimelineClip> = emptyList()
    private var clipStartsMs: LongArray = LongArray(0)

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) isReady = true
        }

        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
        }

        override fun onPlayerError(error: PlaybackException) {
            playbackError = error.localizedMessage
                ?: "The video format may not be supported on this device."
        }
    }

    init {
        exoPlayer.addListener(listener)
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

    /** Seeks to a project position. Playback stays paused. */
    fun seekTo(project: EditorProject, globalMs: Long) {
        if (clips.isEmpty() || clips != project.clips) return
        val location = project.locate(globalMs) ?: return
        val recoverFromError = playbackError != null
        exoPlayer.seekTo(location.index, location.localMs)
        if (recoverFromError) {
            playbackError = null
            isReady = false
            exoPlayer.prepare()
        }
    }

    fun pause() {
        exoPlayer.pause()
    }

    fun togglePlay(project: EditorProject, playheadMs: Long) {
        val total = project.totalDurationMs
        if (exoPlayer.playbackState == Player.STATE_ENDED || playheadMs >= total) {
            seekTo(project, 0L)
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
        exoPlayer.removeListener(listener)
        exoPlayer.release()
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
}
