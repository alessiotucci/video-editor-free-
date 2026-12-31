package com.openfold.app.data

const val MIN_CLIP_DURATION_MS = 100L
const val MIN_SPLIT_DURATION_MS = 300L

/**
 * Lanes of the editor timeline. Only [VIDEO] holds editable items in this
 * milestone; [AUDIO] and [TEXT] are layout placeholders. Future tracks extend
 * the project with their own ordered item lists beside [EditorProject.clips],
 * referencing [EditorProject.assets] non-destructively, so they can share the
 * same time-based lane geometry and undo history.
 */
enum class TrackType { VIDEO, AUDIO, TEXT }

/** Selection target; audio/text items are token-only until those tracks can be edited. */
data class SelectedItem(
    val id: String,
    val trackType: TrackType = TrackType.VIDEO,
)

/** Transient one-shot split highlight; [triggerId] changes on every split. */
data class SplitFlashState(
    val leftClipId: String,
    val rightClipId: String,
    val triggerId: Long,
)

/**
 * One entry on the timeline. It references a source asset and a non-destructive
 * source range; trimming never modifies the imported file.
 */
data class TimelineClip(
    val id: String,
    val assetId: String,
    val sourceInMs: Long,
    val sourceOutMs: Long,
) {
    val durationMs: Long get() = sourceOutMs - sourceInMs
}

/**
 * The project manifest model. [clips] is the explicit sequence order and clip
 * IDs stay stable across trimming, reordering and app restarts.
 */
data class EditorProject(
    val assets: List<MediaAsset> = emptyList(),
    val clips: List<TimelineClip> = emptyList(),
) {
    val totalDurationMs: Long get() = clips.sumOf { it.durationMs }

    fun assetFor(clip: TimelineClip): MediaAsset? = assets.firstOrNull { it.id == clip.assetId }

    fun clipStartMs(index: Int): Long {
        var start = 0L
        val endExclusive = index.coerceIn(0, clips.size)
        for (i in 0 until endExclusive) start += clips[i].durationMs
        return start
    }

    /**
     * Maps a project position to a clip and clip-local position. A boundary
     * belongs to the following clip; the project end maps to the last clip end.
     */
    fun locate(positionMs: Long): PlayheadLocation? = clips.locateAt(positionMs)

    /** Appends imported assets in the given order; never sorts or merges them. */
    fun appendImported(newAssets: List<MediaAsset>, clipIds: List<String>): EditorProject =
        insertImported(newAssets, clipIds, clips.size)

    /** Inserts imported assets at [atIndex] in the given order; never sorts or merges them. */
    fun insertImported(
        newAssets: List<MediaAsset>,
        clipIds: List<String>,
        atIndex: Int,
    ): EditorProject {
        require(newAssets.size == clipIds.size) { "Each imported asset needs exactly one clip id" }
        val newClips = newAssets.mapIndexed { index, asset ->
            TimelineClip(
                id = clipIds[index],
                assetId = asset.id,
                sourceInMs = 0L,
                sourceOutMs = asset.durationMs,
            )
        }
        val updatedClips = clips.toMutableList().apply {
            addAll(atIndex.coerceIn(0, size), newClips)
        }
        return copy(assets = assets + newAssets, clips = updatedClips)
    }

    /** Removes [clipId] from the timeline; assets stay so undo can restore the clip. */
    fun deleteClip(clipId: String): EditorProject {
        val remaining = clips.filterNot { it.id == clipId }
        return if (remaining.size == clips.size) this else copy(clips = remaining)
    }

    /** Drops asset entries no clip references; only safe when undo history is empty. */
    fun pruneUnusedAssets(): EditorProject {
        val usedIds = clips.mapTo(HashSet()) { it.assetId }
        val kept = assets.filter { it.id in usedIds }
        return if (kept.size == assets.size) this else copy(assets = kept)
    }

    fun trimStart(clipId: String, requestedInMs: Long): EditorProject =
        updateClip(clipId) { clip, asset -> clampTrimStart(clip, requestedInMs, asset.durationMs) }

    fun trimEnd(clipId: String, requestedOutMs: Long): EditorProject =
        updateClip(clipId) { clip, asset -> clampTrimEnd(clip, requestedOutMs, asset.durationMs) }

    /** Applies an already chosen range, clamping it to a valid, non-empty range. */
    fun trimClip(clipId: String, sourceInMs: Long, sourceOutMs: Long): EditorProject =
        updateClip(clipId) { clip, asset ->
            if (asset.durationMs <= 0L) {
                clip
            } else {
                val minDuration = minOf(MIN_CLIP_DURATION_MS, asset.durationMs)
                val clampedIn = sourceInMs.coerceIn(0L, asset.durationMs - minDuration)
                val clampedOut = sourceOutMs.coerceIn(clampedIn + minDuration, asset.durationMs)
                clip.copy(sourceInMs = clampedIn, sourceOutMs = clampedOut)
            }
        }

    /** Moves one clip to [toIndex] in the final order, keeping its ID and trim. */
    fun moveClip(fromIndex: Int, toIndex: Int): EditorProject {
        if (fromIndex !in clips.indices || toIndex !in clips.indices || fromIndex == toIndex) return this
        val reordered = clips.toMutableList()
        val moved = reordered.removeAt(fromIndex)
        reordered.add(toIndex, moved)
        return copy(clips = reordered)
    }

    private inline fun updateClip(
        clipId: String,
        transform: (TimelineClip, MediaAsset) -> TimelineClip,
    ): EditorProject {
        val index = clips.indexOfFirst { it.id == clipId }
        if (index < 0) return this
        val clip = clips[index]
        val asset = assetFor(clip) ?: return this
        val updated = transform(clip, asset)
        if (updated == clip) return this
        return copy(clips = clips.toMutableList().apply { set(index, updated) })
    }
}

data class PlayheadLocation(
    val index: Int,
    val clip: TimelineClip,
    val clipStartMs: Long,
    val localMs: Long,
) {
    val globalMs: Long get() = clipStartMs + localMs
}

/**
 * Maps a timeline position onto [this] clip list. The single rule shared by
 * playback, scrubbing, labels and selection: a boundary belongs to the next
 * clip, and positions outside the timeline clamp to its ends.
 */
fun List<TimelineClip>.locateAt(positionMs: Long): PlayheadLocation? {
    if (isEmpty()) return null
    var total = 0L
    for (clip in this) total += clip.durationMs
    val target = positionMs.coerceIn(0L, total)
    var start = 0L
    forEachIndexed { index, clip ->
        val end = start + clip.durationMs
        if (target < end || index == lastIndex) {
            return PlayheadLocation(
                index = index,
                clip = clip,
                clipStartMs = start,
                localMs = (target - start).coerceIn(0L, clip.durationMs),
            )
        }
        start = end
    }
    return null
}

/** Moves the in point; the out point is fixed and a minimum length is kept. */
fun clampTrimStart(clip: TimelineClip, requestedInMs: Long, sourceDurationMs: Long): TimelineClip {
    if (sourceDurationMs <= 0L) return clip
    val minDuration = minOf(MIN_CLIP_DURATION_MS, sourceDurationMs)
    val maxIn = (clip.sourceOutMs - minDuration)
        .coerceAtMost(sourceDurationMs - minDuration)
        .coerceAtLeast(0L)
    return clip.copy(sourceInMs = requestedInMs.coerceIn(0L, maxIn))
}

/** Moves the out point; the in point is fixed and a minimum length is kept. */
fun clampTrimEnd(clip: TimelineClip, requestedOutMs: Long, sourceDurationMs: Long): TimelineClip {
    if (sourceDurationMs <= 0L) return clip
    val minDuration = minOf(MIN_CLIP_DURATION_MS, sourceDurationMs)
    val minOut = (clip.sourceInMs + minDuration).coerceIn(0L, sourceDurationMs)
    return clip.copy(sourceOutMs = requestedOutMs.coerceIn(minOut, sourceDurationMs))
}

fun List<TimelineClip>.clipStartMsAt(index: Int): Long {
    var start = 0L
    for (i in 0 until index.coerceIn(0, size)) start += this[i].durationMs
    return start
}

/**
 * Index where a newly imported clip belongs for [playheadMs]: before the clip
 * when the playhead sits exactly on its start, otherwise after the clip under
 * (or ending at) the playhead.
 */
fun List<TimelineClip>.insertionIndexAtCursor(playheadMs: Long): Int {
    if (isEmpty()) return 0
    val location = locateAt(playheadMs) ?: return size
    return if (location.localMs == 0L) location.index else location.index + 1
}

/** Start of the clip before [activeIndex], or null at the first clip/empty timeline. */
fun prevClipStart(clips: List<TimelineClip>, activeIndex: Int): Long? {
    if (clips.isEmpty()) return null
    val index = activeIndex.coerceIn(0, clips.lastIndex)
    if (index == 0) return null
    return clips.clipStartMsAt(index - 1)
}

/** Start of the clip after [activeIndex], or null at the last clip/empty timeline. */
fun nextClipStart(clips: List<TimelineClip>, activeIndex: Int): Long? {
    if (clips.isEmpty()) return null
    val index = activeIndex.coerceIn(0, clips.lastIndex)
    if (index == clips.lastIndex) return null
    return clips.clipStartMsAt(index + 1)
}

data class SplitClipResult(
    val clips: List<TimelineClip>,
    val leftClipId: String,
    val rightClipId: String,
)

/**
 * Splits [clipId] at the project-global [playheadMs], keeping the trimmed
 * source range contiguous. Returns null when the cut is outside the clip or
 * closer than [minDurationMs] to either clip edge.
 */
fun List<TimelineClip>.splitClipAt(
    clipId: String,
    playheadMs: Long,
    minDurationMs: Long = MIN_SPLIT_DURATION_MS,
): SplitClipResult? {
    require(minDurationMs >= 0L) { "Minimum split duration cannot be negative" }
    val index = indexOfFirst { it.id == clipId }
    if (index < 0) return null
    val clip = this[index]
    val localMs = playheadMs - clipStartMsAt(index)
    if (localMs < minDurationMs || clip.durationMs - localMs < minDurationMs) return null
    val splitSourceMs = clip.sourceInMs + localMs
    var rightId = "${clip.id}-split"
    var suffix = 2
    while (any { it.id == rightId }) {
        rightId = "${clip.id}-split-${suffix++}"
    }
    val left = clip.copy(sourceOutMs = splitSourceMs)
    val right = clip.copy(id = rightId, sourceInMs = splitSourceMs)
    val updated = toMutableList().apply {
        set(index, left)
        add(index + 1, right)
    }
    return SplitClipResult(updated, leftClipId = left.id, rightClipId = right.id)
}

/** Live trim while a handle is being dragged; only the matching clip changes. */
data class TrimPreview(val clipId: String, val sourceInMs: Long, val sourceOutMs: Long)

fun List<TimelineClip>.applyTrimPreview(preview: TrimPreview?): List<TimelineClip> {
    if (preview == null) return this
    return map { clip ->
        if (clip.id == preview.clipId) {
            clip.copy(sourceInMs = preview.sourceInMs, sourceOutMs = preview.sourceOutMs)
        } else {
            clip
        }
    }
}
