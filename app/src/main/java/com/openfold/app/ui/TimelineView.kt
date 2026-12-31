package com.openfold.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.openfold.app.data.EditorProject
import com.openfold.app.data.MediaAsset
import com.openfold.app.data.SplitFlashState
import com.openfold.app.data.TimelineClip
import com.openfold.app.data.TrackType
import com.openfold.app.data.TrimPreview
import com.openfold.app.data.clampTrimEnd
import com.openfold.app.data.clampTrimStart
import com.openfold.app.data.locateAt
import com.openfold.app.ui.theme.trackAccentColor
import kotlinx.coroutines.CancellationException
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val TIMELINE_DP_PER_SECOND = 40f
private val MIN_CLIP_WIDTH = 64.dp
private val VIDEO_TRACK_HEIGHT = 92.dp
private val LANE_HEIGHT = 34.dp
private val LANE_GAP = 4.dp
private val RAIL_WIDTH = 44.dp
private val TIMELINE_HEIGHT = RULER_HEIGHT + VIDEO_TRACK_HEIGHT + LANE_GAP * 2 + LANE_HEIGHT * 2
private val CLIP_ITEM_HEIGHT = 72.dp
private val CLIP_VERTICAL_PADDING = 8.dp
private val CLIP_SHAPE = RoundedCornerShape(10.dp)
private val HANDLE_TOUCH_WIDTH = 28.dp
private val PLAYHEAD_COLOR = Color(0xFFF4F6FA)
private val PLAYHEAD_START_COLOR = Color(0xFFFF2D2D)
private const val SCROLL_SYNC_TOLERANCE_PX = 2.5f
private val SPLIT_LEFT_TINT = Color(0xFF3B82F6)
private val SPLIT_RIGHT_TINT = Color(0xFFEF4444)
private const val SPLIT_FLASH_MAX_ALPHA = 0.38f

private class TimelineGeometry(
    val clips: List<TimelineClip>,
    val pxPerMs: Float,
    minClipWidthPx: Float,
) {
    val widthsPx = FloatArray(clips.size) { i -> max(minClipWidthPx, clips[i].durationMs * pxPerMs) }
    val startsPx = FloatArray(clips.size)
    val clipsTotalWidthPx: Float
    private val clipStartsMs = LongArray(clips.size)
    private val clipDurationsMs = LongArray(clips.size) { clips[it].durationMs }
    val totalDurationMs: Long

    init {
        var x = 0f
        var t = 0L
        for (i in clips.indices) {
            startsPx[i] = x
            clipStartsMs[i] = t
            x += widthsPx[i]
            t += clipDurationsMs[i]
        }
        clipsTotalWidthPx = x
        totalDurationMs = t
    }

    fun timeToPx(positionMs: Long): Float {
        if (clips.isEmpty()) return 0f
        val target = positionMs.coerceIn(0L, totalDurationMs)
        val index = indexAtTime(target)
        val localMs = target - clipStartsMs[index]
        return startsPx[index] + localMs * (widthsPx[index] / clipDurationsMs[index])
    }

    fun pxToTime(px: Float): Long {
        if (clips.isEmpty() || px <= 0f) return 0L
        if (px >= clipsTotalWidthPx) return totalDurationMs
        val index = indexAtPx(px)
        val localMs = (px - startsPx[index]) * (clipDurationsMs[index] / widthsPx[index])
        return (clipStartsMs[index] + localMs).roundToLong().coerceIn(0L, totalDurationMs)
    }

    /** Final index the dragged clip would occupy if dropped at the current offset. */
    fun reorderTarget(fromIndex: Int, offsetXPx: Float): Int {
        if (fromIndex !in widthsPx.indices) return fromIndex
        val center = startsPx[fromIndex] + widthsPx[fromIndex] / 2f + offsetXPx
        if (center <= 0f) return 0
        if (center >= clipsTotalWidthPx) return widthsPx.lastIndex
        return indexAtPx(center)
    }

    /** Start of the gap opened at [targetIndex] while [fromIndex] is dragged. */
    fun reorderGapStartPx(fromIndex: Int, targetIndex: Int): Float {
        if (fromIndex !in widthsPx.indices) return 0f
        val draggedWidth = widthsPx[fromIndex]
        return if (targetIndex <= fromIndex) {
            startsPx.getOrElse(targetIndex) { 0f }
        } else {
            startsPx.getOrElse(targetIndex + 1) { clipsTotalWidthPx } - draggedWidth
        }
    }

    private fun indexAtTime(targetMs: Long): Int {
        var low = 0
        var high = clipStartsMs.size - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (clipStartsMs[mid] <= targetMs) low = mid else high = mid - 1
        }
        return low
    }

    private fun indexAtPx(px: Float): Int {
        var low = 0
        var high = startsPx.size - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (startsPx[mid] <= px) low = mid else high = mid - 1
        }
        return low
    }
}

private data class ReorderDrag(
    val clipId: String,
    val fromIndex: Int,
    val offsetXPx: Float,
    val targetIndex: Int,
    val dragging: Boolean,
)

/** Reorder state exposed to the bottom toolbar status label. */
data class ReorderFeedback(val clipIndex: Int, val dragging: Boolean)

@Composable
fun TimelineView(
    project: EditorProject,
    filesDir: File,
    displayClips: List<TimelineClip>,
    selectedClipId: String?,
    activePlayheadClipIndex: Int?,
    playheadMs: Long,
    splitFlash: SplitFlashState?,
    isPlaying: Boolean,
    isTrimming: Boolean,
    onSplitFlashFinished: () -> Unit,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubEnd: () -> Unit,
    onSelectClip: (clipId: String) -> Unit,
    onClearSelection: () -> Unit,
    onTrimStart: (clipId: String) -> Unit,
    onTrimPreview: (TrimPreview) -> Unit,
    onTrimCommit: () -> Unit,
    onTrimCancel: () -> Unit,
    onReorder: (fromIndex: Int, toIndex: Int) -> Unit,
    onReorderFeedback: (ReorderFeedback?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val pxPerMs = with(density) { TIMELINE_DP_PER_SECOND.dp.toPx() / 1000f }
    val minClipWidthPx = with(density) { MIN_CLIP_WIDTH.toPx() }
    val clipPaddingPx = with(density) { 1.dp.toPx() }
    // While a trim handle is held, keep the clip slots at their pre-drag
    // geometry so the handle can stay under the finger instead of the row
    // reflowing underneath the gesture. The committed trim reflows on release.
    val layoutClips = if (isTrimming && project.clips.size == displayClips.size) {
        project.clips
    } else {
        displayClips
    }
    val geometry = remember(layoutClips, pxPerMs, minClipWidthPx) {
        TimelineGeometry(layoutClips, pxPerMs, minClipWidthPx)
    }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    val scrollState = rememberScrollState(
        initial = geometry.timeToPx(playheadMs).roundToInt().coerceAtLeast(0),
    )
    var reorderDrag by remember { mutableStateOf<ReorderDrag?>(null) }
    var scrubbing by remember { mutableStateOf(false) }
    val clipIds = layoutClips.map { it.id }
    var previousClipIds by remember { mutableStateOf(clipIds) }
    var reorderStartOffsets by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var reorderAnimationSerial by remember { mutableIntStateOf(0) }

    // Any completed reorder (arrow or drag drop) animates clips from their old
    // slot positions to the new ones; drag and arrow moves share this path.
    LaunchedEffect(clipIds) {
        if (clipIds != previousClipIds) {
            val oldIds = previousClipIds
            if (oldIds.size == clipIds.size && oldIds.toSet() == clipIds.toSet()) {
                val widthById = clipIds.indices.associate { i -> clipIds[i] to geometry.widthsPx[i] }
                var oldX = 0f
                val oldStarts = HashMap<String, Float>()
                for (id in oldIds) {
                    oldStarts[id] = oldX
                    oldX += widthById[id] ?: 0f
                }
                reorderStartOffsets = clipIds.mapIndexed { i, id ->
                    id to ((oldStarts[id] ?: 0f) - geometry.startsPx[i])
                }.toMap()
                reorderAnimationSerial++
            } else {
                reorderStartOffsets = emptyMap()
            }
            previousClipIds = clipIds
        }
    }

    val latestOnScrubStart by rememberUpdatedState(onScrubStart)
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val latestOnSelectClip by rememberUpdatedState(onSelectClip)
    val latestOnClearSelection by rememberUpdatedState(onClearSelection)
    val latestOnReorder by rememberUpdatedState(onReorder)
    val latestOnReorderFeedback by rememberUpdatedState(onReorderFeedback)
    val latestOnTrimStart by rememberUpdatedState(onTrimStart)
    val latestOnTrimPreview by rememberUpdatedState(onTrimPreview)
    val latestOnTrimCommit by rememberUpdatedState(onTrimCommit)
    val latestOnTrimCancel by rememberUpdatedState(onTrimCancel)
    val latestOnSplitFlashFinished by rememberUpdatedState(onSplitFlashFinished)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestCanScrub by rememberUpdatedState(!isTrimming && reorderDrag == null)
    val latestPlayheadMs by rememberUpdatedState(playheadMs)
    val latestGeometry by rememberUpdatedState(geometry)

    // Follow playhead changes (playback, clip tap, trim/reorder commit) by scrolling.
    // While the user is dragging or flinging the timeline the scroll position is
    // the source of truth, so follow scrolling must not fight the gesture.
    LaunchedEffect(playheadMs, geometry, isPlaying, isTrimming, scrubbing) {
        if (isTrimming || scrubbing) return@LaunchedEffect
        var target = geometry.timeToPx(playheadMs).roundToInt().coerceAtLeast(0)
        if (target > scrollState.maxValue) {
            // Content may not be measured at its new width yet after a timeline edit.
            withFrameNanos { }
        }
        target = target.coerceAtMost(scrollState.maxValue)
        if (abs(scrollState.value - target) > SCROLL_SYNC_TOLERANCE_PX) {
            scrollState.scrollTo(target)
        }
    }

    // User scrolling scrubs the fixed playhead. One collector observes both the
    // offset and whether a drag/fling is still running, so the final offset is
    // always delivered before the scrub-end signal.
    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.value to scrollState.isScrollInProgress }.collect { (px, inProgress) ->
            if (!latestCanScrub) {
                if (scrubbing) {
                    scrubbing = false
                    latestOnScrubEnd()
                }
                return@collect
            }
            if (!latestIsPlaying) {
                val targetPx = latestGeometry.timeToPx(latestPlayheadMs)
                if (abs(px - targetPx) > SCROLL_SYNC_TOLERANCE_PX) {
                    scrubbing = true
                    latestOnScrub(latestGeometry.pxToTime(px.toFloat()))
                }
            }
            if (!inProgress && scrubbing) {
                scrubbing = false
                latestOnScrubEnd()
            }
        }
    }

    val accent = trackAccentColor(TrackType.VIDEO)
    val playheadColor = if (
        displayClips.isNotEmpty() && displayClips.locateAt(playheadMs)?.localMs == 0L
    ) {
        PLAYHEAD_START_COLOR
    } else {
        PLAYHEAD_COLOR
    }
    val halfViewportDp = with(density) { (viewportWidthPx / 2f).toDp() }
    val flash = splitFlash
    val flashAlpha = remember { Animatable(0f) }
    LaunchedEffect(flash?.triggerId) {
        if (flash == null) {
            flashAlpha.snapTo(0f)
            return@LaunchedEffect
        }
        flashAlpha.snapTo(1f)
        flashAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
        )
        latestOnSplitFlashFinished()
    }
    val flashStrength = if (flash != null) SPLIT_FLASH_MAX_ALPHA * flashAlpha.value else 0f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(TIMELINE_HEIGHT)
            .clipToBounds()
            .onSizeChanged { viewportWidthPx = it.width }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    latestOnScrubStart()
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { latestOnClearSelection() })
            }
            .semantics { contentDescription = "Timeline" },
    ) {
        // Draw the drop ghost behind the scrolling row so shifted clips and
        // the dragged circle float above it while the dashed slot stays visible.
        val activeDrag = reorderDrag
        if (activeDrag != null && activeDrag.dragging) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val draggedWidthPx = geometry.widthsPx.getOrElse(activeDrag.fromIndex) { 0f }
                if (draggedWidthPx > 0f) {
                    val gapStartPx = geometry.reorderGapStartPx(activeDrag.fromIndex, activeDrag.targetIndex)
                    val left = viewportWidthPx / 2f + gapStartPx - scrollState.value + 3.dp.toPx()
                    val width = (draggedWidthPx - 6.dp.toPx()).coerceAtLeast(1f)
                    val height = CLIP_ITEM_HEIGHT.toPx() - 12.dp.toPx()
                    val top = (
                        RULER_HEIGHT + (VIDEO_TRACK_HEIGHT - CLIP_ITEM_HEIGHT) / 2 + 6.dp
                    ).toPx()
                    val corner = CornerRadius(height / 2f, height / 2f)
                    if (left + width > 0f && left < size.width) {
                        drawRoundRect(
                            color = accent.copy(alpha = 0.10f),
                            topLeft = Offset(left, top),
                            size = Size(width, height),
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(left, top),
                            size = Size(width, height),
                            cornerRadius = corner,
                            style = Stroke(
                                width = 2.5.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(
                                    floatArrayOf(7.dp.toPx(), 6.dp.toPx()),
                                    0f,
                                ),
                            ),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(scrollState),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Half a viewport on both ends lets the first/last clip edge sit at the
            // centred playhead. Scroll offset in pixels therefore equals clip-time x.
            Spacer(Modifier.width(halfViewportDp))
            // Video, audio and text lanes share this column so they scroll together
            // and keep the same time-to-x mapping. Audio and text are placeholders.
            Column(
                modifier = Modifier.width(
                    with(density) { geometry.clipsTotalWidthPx.toDp() },
                ),
            ) {
                TimelineRuler(
                    totalDurationMs = geometry.totalDurationMs,
                    pxPerMs = pxPerMs,
                    timeToPx = geometry::timeToPx,
                )
                Row(
                    modifier = Modifier.height(VIDEO_TRACK_HEIGHT),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    displayClips.forEachIndexed { index, clip ->
                        key(clip.id) {
                            val committedClip = project.clips.getOrNull(index) ?: clip
                            val drag = reorderDrag?.takeIf { it.clipId == clip.id }
                            val activeReorder = reorderDrag
                            val draggedWidthPx = activeReorder?.let {
                                geometry.widthsPx.getOrElse(it.fromIndex) { 0f }
                            } ?: 0f
                            val shiftPx = if (activeReorder != null && drag == null) {
                                when {
                                    activeReorder.targetIndex > activeReorder.fromIndex &&
                                        index in (activeReorder.fromIndex + 1)..activeReorder.targetIndex ->
                                        -draggedWidthPx
                                    activeReorder.targetIndex < activeReorder.fromIndex &&
                                        index in activeReorder.targetIndex until activeReorder.fromIndex ->
                                        draggedWidthPx
                                    else -> 0f
                                }
                            } else {
                                0f
                            }
                            TimelineClipItem(
                                clip = clip,
                                committedClip = committedClip,
                                asset = project.assetFor(clip),
                                index = index,
                                selected = clip.id == selectedClipId,
                                playheadActive = index == activePlayheadClipIndex,
                                held = drag != null,
                                dragging = drag?.dragging == true,
                                offsetXPx = drag?.offsetXPx ?: shiftPx,
                                reorderAnimationKey = reorderAnimationSerial,
                                reorderStartOffsetPx = reorderStartOffsets[clip.id] ?: 0f,
                                splitTint = when (clip.id) {
                                    flash?.leftClipId -> SPLIT_LEFT_TINT
                                    flash?.rightClipId -> SPLIT_RIGHT_TINT
                                    else -> null
                                },
                                splitTintAlpha = flashStrength,
                                widthPx = geometry.widthsPx.getOrElse(index) { minClipWidthPx },
                                filesDir = filesDir,
                                onSelect = { latestOnSelectClip(clip.id) },
                                onTrimStart = { latestOnTrimStart(clip.id) },
                                onTrimPreview = latestOnTrimPreview,
                                onTrimCommit = latestOnTrimCommit,
                                onTrimCancel = latestOnTrimCancel,
                                onReorderStart = { startX ->
                                    // Center the circular thumbnail under the finger so it
                                    // stays visible and the drop target follows the touch.
                                    val slotWidthPx = geometry.widthsPx.getOrElse(index) { minClipWidthPx }
                                    val initialOffset = startX - (slotWidthPx / 2f - clipPaddingPx)
                                    reorderDrag = ReorderDrag(
                                        clipId = clip.id,
                                        fromIndex = index,
                                        offsetXPx = initialOffset,
                                        targetIndex = geometry.reorderTarget(index, initialOffset),
                                        dragging = false,
                                    )
                                    latestOnReorderFeedback(ReorderFeedback(index, dragging = false))
                                },
                                onReorderDrag = { deltaX ->
                                    val current = reorderDrag
                                    if (current != null) {
                                        val offset = current.offsetXPx + deltaX
                                        reorderDrag = current.copy(
                                            offsetXPx = offset,
                                            targetIndex = geometry.reorderTarget(current.fromIndex, offset),
                                            dragging = true,
                                        )
                                        if (!current.dragging) {
                                            latestOnReorderFeedback(
                                                ReorderFeedback(current.fromIndex, dragging = true),
                                            )
                                        }
                                    }
                                },
                                onReorderEnd = {
                                    val finished = reorderDrag
                                    reorderDrag = null
                                    latestOnReorderFeedback(null)
                                    if (finished != null && finished.targetIndex != finished.fromIndex) {
                                        latestOnReorder(finished.fromIndex, finished.targetIndex)
                                    }
                                },
                                onReorderCancel = {
                                    reorderDrag = null
                                    latestOnReorderFeedback(null)
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(LANE_GAP))
                ReservedLane(TrackType.AUDIO)
                Spacer(Modifier.height(LANE_GAP))
                ReservedLane(TrackType.TEXT)
            }
            Spacer(Modifier.width(halfViewportDp))
        }

        // Fixed rail: icons label each lane while clips and lane content scroll.
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .width(RAIL_WIDTH)
                .fillMaxHeight(),
        ) {
            Spacer(Modifier.height(RULER_HEIGHT))
            TrackRailIcon(TrackType.VIDEO, Modifier.height(VIDEO_TRACK_HEIGHT))
            Spacer(Modifier.height(LANE_GAP))
            TrackRailIcon(TrackType.AUDIO, Modifier.height(LANE_HEIGHT))
            Spacer(Modifier.height(LANE_GAP))
            TrackRailIcon(TrackType.TEXT, Modifier.height(LANE_HEIGHT))
        }

        // Fixed playhead at the horizontal centre of the timeline viewport.
        Canvas(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxHeight()
                .width(18.dp),
        ) {
            val centerX = size.width / 2f
            val topY = 10.dp.toPx()
            val bottomY = size.height - 10.dp.toPx()
            drawLine(
                color = playheadColor,
                start = Offset(centerX, topY),
                end = Offset(centerX, bottomY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = playheadColor, radius = 4.dp.toPx(), center = Offset(centerX, topY))
        }
    }
}

@Composable
private fun TimelineClipItem(
    clip: TimelineClip,
    committedClip: TimelineClip,
    asset: MediaAsset?,
    index: Int,
    selected: Boolean,
    playheadActive: Boolean,
    held: Boolean,
    dragging: Boolean,
    offsetXPx: Float,
    reorderAnimationKey: Int,
    reorderStartOffsetPx: Float,
    splitTint: Color?,
    splitTintAlpha: Float,
    widthPx: Float,
    filesDir: File,
    onSelect: () -> Unit,
    onTrimStart: () -> Unit,
    onTrimPreview: (TrimPreview) -> Unit,
    onTrimCommit: () -> Unit,
    onTrimCancel: () -> Unit,
    onReorderStart: (Float) -> Unit,
    onReorderDrag: (Float) -> Unit,
    onReorderEnd: () -> Unit,
    onReorderCancel: () -> Unit,
) {
    val density = LocalDensity.current
    val widthDp = with(density) { widthPx.toDp() }
    val accent = trackAccentColor(TrackType.VIDEO)
    val shape = CLIP_SHAPE

    val thumbnails by produceState(
        initialValue = emptyList<ImageBitmap>(),
        asset?.id,
        committedClip.sourceInMs,
        committedClip.sourceOutMs,
        filesDir.path,
    ) {
        value = if (asset != null) {
            loadClipThumbnails(asset.file(filesDir), committedClip.sourceInMs, committedClip.sourceOutMs)
        } else {
            emptyList()
        }
    }

    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnReorderStart by rememberUpdatedState(onReorderStart)
    val latestOnReorderDrag by rememberUpdatedState(onReorderDrag)
    val latestOnReorderEnd by rememberUpdatedState(onReorderEnd)
    val latestOnReorderCancel by rememberUpdatedState(onReorderCancel)
    val reorderProgress = remember(clip.id, reorderAnimationKey) {
        Animatable(if (reorderStartOffsetPx == 0f) 1f else 0f)
    }
    LaunchedEffect(clip.id, reorderAnimationKey) {
        if (reorderStartOffsetPx != 0f && reorderProgress.value < 1f) {
            reorderProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            )
        }
    }

    Box(
        modifier = Modifier
            .width(widthDp)
            .height(CLIP_ITEM_HEIGHT)
            .zIndex(if (held) 3f else if (selected) 1f else 0f)
            .graphicsLayer {
                val remaining = 1f - reorderProgress.value
                translationX = offsetXPx + reorderStartOffsetPx * remaining
                if (dragging) {
                    translationY = (-6).dp.toPx()
                    scaleX = 1.15f
                    scaleY = 1.15f
                } else if (selected && reorderStartOffsetPx != 0f && remaining > 0f) {
                    translationY = (-4).dp.toPx() * remaining
                    scaleX = 1f + 0.06f * remaining
                    scaleY = 1f + 0.06f * remaining
                }
            }
            .padding(vertical = CLIP_VERTICAL_PADDING, horizontal = 1.dp),
    ) {
        // The gesture node keeps the full slot size so changing to a circle
        // mid-gesture never shifts pointer coordinates under the finger.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(clip.id) {
                    detectTapGestures(onTap = { latestOnSelect() })
                }
                .pointerInput(clip.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { startOffset -> latestOnReorderStart(startOffset.x) },
                        onDragEnd = { latestOnReorderEnd() },
                        onDragCancel = { latestOnReorderCancel() },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            latestOnReorderDrag(dragAmount.x)
                        },
                    )
                }
                .semantics {
                    contentDescription = "Clip ${index + 1}, ${formatDurationCompact(clip.durationMs)}"
                },
        ) {
            if (held) {
                val haloSize = if (dragging) 82.dp else 70.dp
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(haloSize)
                        .background(accent.copy(alpha = 0.13f), CircleShape),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(haloSize - 10.dp)
                        .background(accent.copy(alpha = 0.24f), CircleShape),
                )
            }
            val visualModifier = if (held) {
                Modifier
                    .align(Alignment.Center)
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(3.dp, accent, CircleShape)
            } else {
                val active = selected || playheadActive
                val borderModifier = when {
                    selected -> Modifier.border(2.5.dp, accent, shape)
                    playheadActive -> Modifier.border(1.5.dp, accent.copy(alpha = 0.45f), shape)
                    else -> Modifier
                }
                Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .graphicsLayer { alpha = if (active) 1f else 0.75f }
                    .then(borderModifier)
            }
            Box(modifier = visualModifier) {
                if (thumbnails.isNotEmpty()) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val tileWidth = 62.dp.toPx()
                        val tileCount = ceil(size.width / tileWidth).toInt().coerceAtLeast(1)
                        for (tileIndex in 0 until tileCount) {
                            val left = tileIndex * tileWidth
                            val right = (left + tileWidth + 1f).coerceAtMost(size.width)
                            if (right <= left) continue
                            val frameIndex = (((tileIndex + 0.5f) * thumbnails.size) / tileCount)
                                .toInt()
                                .coerceIn(0, thumbnails.lastIndex)
                            drawCenterCropped(
                                image = thumbnails[frameIndex],
                                topLeft = Offset(left, 0f),
                                tileSize = Size(right - left, size.height),
                            )
                        }
                    }
                }
                if (splitTint != null && splitTintAlpha > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(splitTint.copy(alpha = splitTintAlpha)),
                    )
                }
                if (held) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(27.dp)
                            .background(Color(0xCC000000), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                } else {
                    // Keep labels clear of the trim handles drawn over a selected clip.
                    val labelRoom = widthDp >= 56.dp && (!selected || widthDp >= 112.dp)
                    val labelStart = if (selected) 30.dp else 5.dp
                    if (labelRoom) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = labelStart, top = 5.dp, end = 5.dp)
                                .background(Color(0xB3000000), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                        Text(
                            text = formatDurationCompact(clip.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            maxLines = 1,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = labelStart, bottom = 5.dp, end = 5.dp)
                                .background(Color(0xB3000000), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
            }
        }

        if (selected && !held) {
            TrimHandle(
                isLeft = true,
                clip = clip,
                sourceDurationMs = asset?.durationMs ?: clip.sourceOutMs,
                layoutWidthPx = widthPx,
                onTrimStart = onTrimStart,
                onTrimPreview = onTrimPreview,
                onTrimCommit = onTrimCommit,
                onTrimCancel = onTrimCancel,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            TrimHandle(
                isLeft = false,
                clip = clip,
                sourceDurationMs = asset?.durationMs ?: clip.sourceOutMs,
                layoutWidthPx = widthPx,
                onTrimStart = onTrimStart,
                onTrimPreview = onTrimPreview,
                onTrimCommit = onTrimCommit,
                onTrimCancel = onTrimCancel,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun TrimHandle(
    isLeft: Boolean,
    clip: TimelineClip,
    sourceDurationMs: Long,
    layoutWidthPx: Float,
    onTrimStart: () -> Unit,
    onTrimPreview: (TrimPreview) -> Unit,
    onTrimCommit: () -> Unit,
    onTrimCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = trackAccentColor(TrackType.VIDEO)
    val latestClip by rememberUpdatedState(clip)
    val latestDuration by rememberUpdatedState(sourceDurationMs)
    val latestLayoutWidthPx by rememberUpdatedState(layoutWidthPx)
    val latestOnTrimStart by rememberUpdatedState(onTrimStart)
    val latestOnTrimPreview by rememberUpdatedState(onTrimPreview)
    val latestOnTrimCommit by rememberUpdatedState(onTrimCommit)
    val latestOnTrimCancel by rememberUpdatedState(onTrimCancel)
    var held by remember { mutableStateOf(false) }
    var trimming by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var deltaMs by remember { mutableLongStateOf(0L) }
    val pillAnchorPx = with(LocalDensity.current) {
        if (isLeft) (-11).dp.toPx() else 11.dp.toPx()
    }

    Box(
        modifier = modifier
            .width(HANDLE_TOUCH_WIDTH)
            .fillMaxHeight()
            .pointerInput(isLeft, clip.id) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    held = true
                    val downX = down.position.x
                    var baseClip: TimelineClip? = null
                    var dragStarted = false
                    var released = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                released = true
                                break
                            }
                            val totalDx = change.position.x - downX
                            if (!dragStarted) {
                                if (change.isConsumed || abs(totalDx) <= touchSlop) continue
                                baseClip = latestClip
                                dragStarted = true
                                trimming = true
                                latestOnTrimStart()
                            }
                            val base = baseClip ?: break
                            change.consume()
                            // Pixels are measured against the frozen clip slot so
                            // the handle stays glued to the finger for the whole drag.
                            val scale = (latestLayoutWidthPx / base.durationMs.coerceAtLeast(1L))
                                .coerceAtLeast(0.0001f)
                            val dragDeltaMs = (totalDx / scale).roundToLong()
                            val updated = if (isLeft) {
                                clampTrimStart(base, base.sourceInMs + dragDeltaMs, latestDuration)
                            } else {
                                clampTrimEnd(base, base.sourceOutMs + dragDeltaMs, latestDuration)
                            }
                            dragOffsetPx = if (isLeft) {
                                (updated.sourceInMs - base.sourceInMs) * scale
                            } else {
                                (updated.sourceOutMs - base.sourceOutMs) * scale
                            }
                            deltaMs = updated.durationMs - base.durationMs
                            latestOnTrimPreview(
                                TrimPreview(updated.id, updated.sourceInMs, updated.sourceOutMs),
                            )
                        }
                    } catch (e: CancellationException) {
                        if (dragStarted) latestOnTrimCancel()
                        throw e
                    } finally {
                        held = false
                        trimming = false
                        dragOffsetPx = 0f
                        deltaMs = 0L
                    }
                    if (dragStarted) {
                        if (released) latestOnTrimCommit() else latestOnTrimCancel()
                    }
                }
            }
            .semantics { contentDescription = if (isLeft) "Trim start" else "Trim end" },
        contentAlignment = Alignment.Center,
    ) {
        // The touch box stays fixed so pointer coordinates are not shifted by
        // its own movement; only the drawn bracket follows the finger.
        Canvas(
            modifier = Modifier
                .align(if (isLeft) Alignment.CenterStart else Alignment.CenterEnd)
                .width(22.dp)
                .height(56.dp)
                .graphicsLayer { translationX = dragOffsetPx },
        ) {
            val active = held
            val strokeWidth = (if (active) 4.5.dp else 3.dp).toPx()
            val halfHeight = (if (active) 26.dp else 23.dp).toPx()
            val armLength = (if (active) 10.dp else 8.dp).toPx()
            val cx = if (isLeft) 3.dp.toPx() else size.width - 3.dp.toPx()
            val cy = size.height / 2f
            val inward = if (isLeft) 1f else -1f
            val color = if (active) Color.White else accent
            drawLine(
                color = color,
                start = Offset(cx, cy - halfHeight),
                end = Offset(cx, cy + halfHeight),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset(cx, cy - halfHeight),
                end = Offset(cx + inward * armLength, cy - halfHeight),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset(cx, cy + halfHeight),
                end = Offset(cx + inward * armLength, cy + halfHeight),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
        if (trimming) {
            val arrow = when {
                dragOffsetPx > 0f -> Icons.AutoMirrored.Rounded.ArrowForward
                dragOffsetPx < 0f -> Icons.AutoMirrored.Rounded.ArrowBack
                else -> null
            }
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .wrapContentWidth(Alignment.CenterHorizontally, unbounded = true)
                    .graphicsLayer {
                        translationX = dragOffsetPx + pillAnchorPx
                        translationY = (-13).dp.toPx()
                    }
                    .background(Color(0xFF232832), RoundedCornerShape(50))
                    .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(50))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
                    .semantics {
                        contentDescription = "Trim delta ${formatSignedSeconds(deltaMs)}"
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (arrow != null) {
                    Icon(
                        imageVector = arrow,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(2.dp))
                }
                Text(
                    text = formatSignedSeconds(deltaMs),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun TrackRailIcon(track: TrackType, modifier: Modifier = Modifier) {
    val icon: ImageVector = when (track) {
        TrackType.VIDEO -> Icons.Rounded.Movie
        TrackType.AUDIO -> Icons.Rounded.MusicNote
        TrackType.TEXT -> Icons.Rounded.TextFields
    }
    val label = when (track) {
        TrackType.VIDEO -> "Video track"
        TrackType.AUDIO -> "Audio track"
        TrackType.TEXT -> "Text track"
    }
    val shape = RoundedCornerShape(8.dp)
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Empty audio/text lane spanning the timeline width; no editing is wired yet. */
@Composable
private fun ReservedLane(track: TrackType, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    val outline = MaterialTheme.colorScheme.outlineVariant
    val label = when (track) {
        TrackType.AUDIO -> "Audio lane, reserved for audio clips and waveforms"
        TrackType.TEXT -> "Text lane, reserved for captions and text overlays"
        TrackType.VIDEO -> "Video lane"
    }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(LANE_HEIGHT)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .border(1.dp, outline.copy(alpha = 0.55f), shape)
            .semantics { contentDescription = label },
    ) {
        val centerY = size.height / 2f
        drawLine(
            color = outline.copy(alpha = 0.55f),
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()), 0f),
        )
    }
}

private fun DrawScope.drawCenterCropped(image: ImageBitmap, topLeft: Offset, tileSize: Size) {
    if (tileSize.width <= 0f || tileSize.height <= 0f || image.width <= 0 || image.height <= 0) return
    val srcAspect = image.width.toFloat() / image.height
    val dstAspect = tileSize.width / tileSize.height
    val srcWidth: Int
    val srcHeight: Int
    val srcX: Int
    val srcY: Int
    if (srcAspect > dstAspect) {
        srcHeight = image.height
        srcWidth = (image.height * dstAspect).roundToInt().coerceIn(1, image.width)
        srcX = (image.width - srcWidth) / 2
        srcY = 0
    } else {
        srcWidth = image.width
        srcHeight = (image.width / dstAspect).roundToInt().coerceIn(1, image.height)
        srcX = 0
        srcY = (image.height - srcHeight) / 2
    }
    drawImage(
        image = image,
        srcOffset = IntOffset(srcX, srcY),
        srcSize = IntSize(srcWidth, srcHeight),
        dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
        dstSize = IntSize(
            tileSize.width.roundToInt().coerceAtLeast(1),
            tileSize.height.roundToInt().coerceAtLeast(1),
        ),
        filterQuality = FilterQuality.Low,
    )
}
