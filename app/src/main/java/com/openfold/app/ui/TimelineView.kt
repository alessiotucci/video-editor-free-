package com.openfold.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.mutableIntStateOf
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
import com.openfold.app.data.TimelineClip
import com.openfold.app.data.TimelineTrack
import com.openfold.app.data.TrimPreview
import com.openfold.app.data.clampTrimEnd
import com.openfold.app.data.clampTrimStart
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
private val TIMELINE_HEIGHT = 168.dp
private val CLIP_ITEM_HEIGHT = 72.dp
private val CLIP_VERTICAL_PADDING = 8.dp
private val CLIP_SHAPE = RoundedCornerShape(10.dp)
private val HANDLE_TOUCH_WIDTH = 28.dp
private val PLAYHEAD_COLOR = Color(0xFFF4F6FA)
private const val SCROLL_SYNC_TOLERANCE_PX = 2.5f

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

    /** Insertion boundary drawn while dragging, in clip-content pixels. */
    fun insertionPx(fromIndex: Int, targetIndex: Int): Float = when {
        targetIndex <= fromIndex -> startsPx.getOrElse(targetIndex) { 0f }
        else -> startsPx.getOrElse(targetIndex + 1) { clipsTotalWidthPx }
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
)

@Composable
fun TimelineView(
    project: EditorProject,
    filesDir: File,
    displayClips: List<TimelineClip>,
    selectedClipId: String?,
    playheadMs: Long,
    isPlaying: Boolean,
    isTrimming: Boolean,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubEnd: () -> Unit,
    onSelectClip: (clipId: String) -> Unit,
    onTrimStart: (clipId: String) -> Unit,
    onTrimPreview: (TrimPreview) -> Unit,
    onTrimCommit: () -> Unit,
    onTrimCancel: () -> Unit,
    onReorder: (fromIndex: Int, toIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val pxPerMs = with(density) { TIMELINE_DP_PER_SECOND.dp.toPx() / 1000f }
    val minClipWidthPx = with(density) { MIN_CLIP_WIDTH.toPx() }
    val geometry = remember(displayClips, pxPerMs, minClipWidthPx) {
        TimelineGeometry(displayClips, pxPerMs, minClipWidthPx)
    }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    val scrollState = rememberScrollState(
        initial = geometry.timeToPx(playheadMs).roundToInt().coerceAtLeast(0),
    )
    var reorderDrag by remember { mutableStateOf<ReorderDrag?>(null) }
    var scrubbing by remember { mutableStateOf(false) }

    val latestOnScrubStart by rememberUpdatedState(onScrubStart)
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val latestOnSelectClip by rememberUpdatedState(onSelectClip)
    val latestOnReorder by rememberUpdatedState(onReorder)
    val latestOnTrimStart by rememberUpdatedState(onTrimStart)
    val latestOnTrimPreview by rememberUpdatedState(onTrimPreview)
    val latestOnTrimCommit by rememberUpdatedState(onTrimCommit)
    val latestOnTrimCancel by rememberUpdatedState(onTrimCancel)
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

    val accent = MaterialTheme.colorScheme.primary
    val halfViewportDp = with(density) { (viewportWidthPx / 2f).toDp() }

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
            .semantics { contentDescription = "Timeline" },
    ) {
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
                Row(
                    modifier = Modifier.height(VIDEO_TRACK_HEIGHT),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    displayClips.forEachIndexed { index, clip ->
                        key(clip.id) {
                            val committedClip = project.clips.getOrNull(index) ?: clip
                            val drag = reorderDrag?.takeIf { it.clipId == clip.id }
                            TimelineClipItem(
                                clip = clip,
                                committedClip = committedClip,
                                asset = project.assetFor(clip),
                                index = index,
                                selected = clip.id == selectedClipId,
                                dragging = drag != null,
                                dragOffsetPx = drag?.offsetXPx ?: 0f,
                                widthPx = geometry.widthsPx.getOrElse(index) { minClipWidthPx },
                                pxPerMs = pxPerMs,
                                filesDir = filesDir,
                                onSelect = { latestOnSelectClip(clip.id) },
                                onTrimStart = { latestOnTrimStart(clip.id) },
                                onTrimPreview = latestOnTrimPreview,
                                onTrimCommit = latestOnTrimCommit,
                                onTrimCancel = latestOnTrimCancel,
                                onReorderStart = {
                                    reorderDrag = ReorderDrag(clip.id, index, 0f, index)
                                },
                                onReorderDrag = { deltaX ->
                                    reorderDrag = reorderDrag?.let { current ->
                                        val offset = current.offsetXPx + deltaX
                                        current.copy(
                                            offsetXPx = offset,
                                            targetIndex = geometry.reorderTarget(current.fromIndex, offset),
                                        )
                                    }
                                },
                                onReorderEnd = {
                                    val finished = reorderDrag
                                    reorderDrag = null
                                    if (finished != null && finished.targetIndex != finished.fromIndex) {
                                        latestOnReorder(finished.fromIndex, finished.targetIndex)
                                    }
                                },
                                onReorderCancel = { reorderDrag = null },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(LANE_GAP))
                ReservedLane(TimelineTrack.AUDIO)
                Spacer(Modifier.height(LANE_GAP))
                ReservedLane(TimelineTrack.TEXT)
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
            TrackRailIcon(TimelineTrack.VIDEO, Modifier.height(VIDEO_TRACK_HEIGHT))
            Spacer(Modifier.height(LANE_GAP))
            TrackRailIcon(TimelineTrack.AUDIO, Modifier.height(LANE_HEIGHT))
            Spacer(Modifier.height(LANE_GAP))
            TrackRailIcon(TimelineTrack.TEXT, Modifier.height(LANE_HEIGHT))
        }

        val activeDrag = reorderDrag
        if (activeDrag != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (activeDrag.targetIndex != activeDrag.fromIndex) {
                    val contentPx = geometry.insertionPx(activeDrag.fromIndex, activeDrag.targetIndex)
                    val x = viewportWidthPx / 2f + contentPx - scrollState.value
                    if (x in 0f..viewportWidthPx.toFloat()) {
                        drawLine(
                            color = accent,
                            start = Offset(x, 8.dp.toPx()),
                            end = Offset(x, size.height - 8.dp.toPx()),
                            strokeWidth = 3.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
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
                color = PLAYHEAD_COLOR,
                start = Offset(centerX, topY),
                end = Offset(centerX, bottomY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = PLAYHEAD_COLOR, radius = 4.dp.toPx(), center = Offset(centerX, topY))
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
    dragging: Boolean,
    dragOffsetPx: Float,
    widthPx: Float,
    pxPerMs: Float,
    filesDir: File,
    onSelect: () -> Unit,
    onTrimStart: () -> Unit,
    onTrimPreview: (TrimPreview) -> Unit,
    onTrimCommit: () -> Unit,
    onTrimCancel: () -> Unit,
    onReorderStart: () -> Unit,
    onReorderDrag: (Float) -> Unit,
    onReorderEnd: () -> Unit,
    onReorderCancel: () -> Unit,
) {
    val density = LocalDensity.current
    val widthDp = with(density) { widthPx.toDp() }
    val accent = MaterialTheme.colorScheme.primary
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant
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

    Box(
        modifier = Modifier
            .width(widthDp)
            .height(CLIP_ITEM_HEIGHT)
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer {
                translationX = dragOffsetPx
                if (dragging) {
                    scaleX = 1.03f
                    scaleY = 1.03f
                }
            }
            .padding(vertical = CLIP_VERTICAL_PADDING, horizontal = 1.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = if (selected || dragging) 2.dp else 1.dp,
                    color = if (selected || dragging) accent else outlineVariant,
                    shape = shape,
                )
                .pointerInput(clip.id) {
                    detectTapGestures(onTap = { latestOnSelect() })
                }
                .pointerInput(clip.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { latestOnReorderStart() },
                        onDragEnd = { latestOnReorderEnd() },
                        onDragCancel = { latestOnReorderCancel() },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            latestOnReorderDrag(dragAmount.x)
                        },
                    )
                }
                .semantics {
                    contentDescription = "Clip ${index + 1}: ${asset?.displayName ?: "video"}"
                },
        ) {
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
            if (!selected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.22f)),
                )
            }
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

        if (selected) {
            TrimHandle(
                isLeft = true,
                clip = clip,
                sourceDurationMs = asset?.durationMs ?: clip.sourceOutMs,
                pxPerMs = pxPerMs,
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
                pxPerMs = pxPerMs,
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
    pxPerMs: Float,
    onTrimStart: () -> Unit,
    onTrimPreview: (TrimPreview) -> Unit,
    onTrimCommit: () -> Unit,
    onTrimCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val latestClip by rememberUpdatedState(clip)
    val latestDuration by rememberUpdatedState(sourceDurationMs)
    val latestOnTrimStart by rememberUpdatedState(onTrimStart)
    val latestOnTrimPreview by rememberUpdatedState(onTrimPreview)
    val latestOnTrimCommit by rememberUpdatedState(onTrimCommit)
    val latestOnTrimCancel by rememberUpdatedState(onTrimCancel)

    Box(
        modifier = modifier
            .width(HANDLE_TOUCH_WIDTH)
            .fillMaxHeight()
            .pointerInput(isLeft, clip.id) {
                var gestureClip: TimelineClip? = null
                var draggedPx = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        gestureClip = latestClip
                        draggedPx = 0f
                        latestOnTrimStart()
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        draggedPx += dragAmount
                        gestureClip?.let { base ->
                            val deltaMs = (draggedPx / pxPerMs).roundToLong()
                            val updated = if (isLeft) {
                                clampTrimStart(base, base.sourceInMs + deltaMs, latestDuration)
                            } else {
                                clampTrimEnd(base, base.sourceOutMs + deltaMs, latestDuration)
                            }
                            latestOnTrimPreview(
                                TrimPreview(updated.id, updated.sourceInMs, updated.sourceOutMs),
                            )
                        }
                    },
                    onDragEnd = { latestOnTrimCommit() },
                    onDragCancel = { latestOnTrimCancel() },
                )
            }
            .semantics { contentDescription = if (isLeft) "Trim start" else "Trim end" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.width(16.dp).height(40.dp)) {
            val barWidth = 5.dp.toPx()
            drawRoundRect(
                color = accent,
                topLeft = Offset((size.width - barWidth) / 2f, 0f),
                size = Size(barWidth, size.height),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
            val notchWidth = 1.5.dp.toPx()
            val notchHeight = 10.dp.toPx()
            drawRoundRect(
                color = Color(0xFF1B2400),
                topLeft = Offset((size.width - notchWidth) / 2f, (size.height - notchHeight) / 2f),
                size = Size(notchWidth, notchHeight),
                cornerRadius = CornerRadius(notchWidth / 2f, notchWidth / 2f),
            )
        }
    }
}

@Composable
private fun TrackRailIcon(track: TimelineTrack, modifier: Modifier = Modifier) {
    val icon: ImageVector = when (track) {
        TimelineTrack.VIDEO -> Icons.Rounded.Movie
        TimelineTrack.AUDIO -> Icons.Rounded.MusicNote
        TimelineTrack.TEXT -> Icons.Rounded.TextFields
    }
    val label = when (track) {
        TimelineTrack.VIDEO -> "Video track"
        TimelineTrack.AUDIO -> "Audio track"
        TimelineTrack.TEXT -> "Text track"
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
private fun ReservedLane(track: TimelineTrack, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    val outline = MaterialTheme.colorScheme.outlineVariant
    val label = when (track) {
        TimelineTrack.AUDIO -> "Audio lane, reserved for audio clips and waveforms"
        TimelineTrack.TEXT -> "Text lane, reserved for captions and text overlays"
        TimelineTrack.VIDEO -> "Video lane"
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
