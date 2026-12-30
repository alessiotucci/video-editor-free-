package com.openfold.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.openfold.app.data.EditorProject
import com.openfold.app.data.ExportQuality
import com.openfold.app.data.ImportPhase
import com.openfold.app.data.ImportProgress
import com.openfold.app.data.MediaAsset
import com.openfold.app.data.TimelineClip
import com.openfold.app.data.TrimPreview
import com.openfold.app.data.applyTrimPreview
import com.openfold.app.data.deviceExportQualities
import com.openfold.app.data.locateAt
import com.openfold.app.ui.theme.OpenFoldTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.roundToInt

private const val MAX_PICK_ITEMS = 20

@Composable
fun OpenFoldApp(viewModel: EditorViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK_ITEMS),
    ) { uris ->
        // Keep the picker's returned order exactly; never sort the selection.
        if (uris.isNotEmpty()) viewModel.importVideos(uris)
    }
    val pickVideos: () -> Unit = {
        picker.launch(
            PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.VideoOnly)
                .setOrderedSelection(true)
                .build(),
        )
    }

    OpenFoldTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                val importState = state.import
                val project = state.project
                when {
                    importState is ImportState.Active -> ImportingScreen(
                        progress = importState.progress,
                        itemNumber = importState.itemNumber,
                        itemCount = importState.itemCount,
                        onCancel = viewModel::cancelImport,
                    )

                    importState is ImportState.Failed -> ImportFailedScreen(
                        message = importState.message,
                        batch = importState.batch,
                        hasProject = project != null,
                        onChooseAgain = pickVideos,
                        onDismiss = viewModel::dismissImportError,
                    )

                    state.isRestoring -> RestoringScreen()

                    project == null -> EmptyScreen(onPick = pickVideos)

                    else -> EditorScreen(
                        project = project,
                        exportState = state.export,
                        saveFailed = state.saveFailed,
                        canUndo = state.canUndo,
                        canRedo = state.canRedo,
                        onExport = viewModel::startExport,
                        onCancelExport = viewModel::cancelExport,
                        onRetryExport = viewModel::retryExport,
                        onDismissExport = viewModel::dismissExportResult,
                        onTrimClip = viewModel::trimClip,
                        onReorderClip = viewModel::reorderClip,
                        onAddClips = pickVideos,
                        onUndo = viewModel::undo,
                        onRedo = viewModel::redo,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppHeader(action: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "OpenFold",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.weight(1f))
        action()
    }
}

@Composable
private fun RestoringScreen() {
    Column(modifier = Modifier.fillMaxSize()) {
        AppHeader()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(18.dp))
            Text(
                text = "Opening project…",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EmptyScreen(onPick: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        AppHeader()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 32.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Start with videos",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Pick one or more clips from your device to build a timeline. Trim and reorder them here; nothing leaves this device.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = onPick,
                modifier = Modifier
                    .widthIn(min = 200.dp)
                    .heightIn(min = 52.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.VideoLibrary,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Import videos",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
private fun ImportingScreen(
    progress: ImportProgress,
    itemNumber: Int,
    itemCount: Int,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        AppHeader()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (itemCount > 1) {
                Text(
                    text = "Video $itemNumber of $itemCount",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(20.dp))
            }
            when (progress.phase) {
                ImportPhase.COPYING -> {
                    val fraction = progress.fraction
                    if (fraction != null) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    Text(
                        text = "Copying video…",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = progress.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(10.dp))
                    val totalBytes = progress.totalBytes
                    val detail = if (fraction != null) {
                        val percent = (fraction * 100f).roundToInt()
                        if (totalBytes != null) {
                            "$percent% · ${formatFileSize(progress.bytesCopied)} of ${formatFileSize(totalBytes)}"
                        } else {
                            "$percent%"
                        }
                    } else {
                        "${formatFileSize(progress.bytesCopied)} copied"
                    }
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                ImportPhase.PROBING -> {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(24.dp))
                    Text(
                        text = "Reading video details…",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = progress.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(36.dp))
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .widthIn(min = 140.dp)
                    .heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("Cancel")
            }
        }
    }
}

@Composable
private fun ImportFailedScreen(
    message: String,
    batch: Boolean,
    hasProject: Boolean,
    onChooseAgain: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        AppHeader()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = if (batch) "Couldn't import videos" else "Couldn't import that video",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))
            Button(
                onClick = onChooseAgain,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(if (batch) "Choose videos again" else "Choose another video")
            }
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onDismiss) {
                Text(if (hasProject) "Keep current project" else "Back")
            }
        }
    }
}

private data class ActiveClipState(
    val index: Int,
    val clip: TimelineClip,
    val asset: MediaAsset,
    val clipStartMs: Long,
    val localMs: Long,
)

private const val SEEK_DEBOUNCE_MS = 80L
private const val RENDER_SETTLE_TIMEOUT_MS = 1200L
private const val BOUNDARY_FALLBACK_WINDOW_MS = 80L

private class ScrubSession {
    var generation = 0L
    var targetMs = 0L
    var job: Job? = null
}

@Composable
private fun EditorScreen(
    project: EditorProject,
    exportState: ExportState,
    saveFailed: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onExport: (ExportQuality) -> Unit,
    onCancelExport: () -> Unit,
    onRetryExport: () -> Unit,
    onDismissExport: () -> Unit,
    onTrimClip: (String, Long, Long) -> Unit,
    onReorderClip: (Int, Int) -> Unit,
    onAddClips: () -> Unit,
    onUndo: () -> EditorProject?,
    onRedo: () -> EditorProject?,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val player = remember { TimelinePlayer(context) }

    val clips = project.clips

    var playheadMs by remember { mutableLongStateOf(0L) }
    var trimPreview by remember { mutableStateOf<TrimPreview?>(null) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var proxyFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    var proxyClipId by remember { mutableStateOf<String?>(null) }
    var scrubActive by remember { mutableStateOf(false) }
    val scrubSession = remember { ScrubSession() }
    val scrubLoader = remember { ScrubFrameLoader() }
    val scope = rememberCoroutineScope()

    val qualities = remember { deviceExportQualities() }
    var selectedQualityLabel by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedQuality = qualities.firstOrNull { it.label == selectedQualityLabel }
        ?: qualities.firstOrNull { it == ExportQuality.FHD_1080 }
        ?: qualities.lastOrNull()

    BackHandler(enabled = fullscreen) { fullscreen = false }

    val pendingPreview = trimPreview
    val effectiveTrimPreview = if (pendingPreview != null) {
        val committed = clips.firstOrNull { it.id == pendingPreview.clipId }
        if (committed != null &&
            committed.sourceInMs == pendingPreview.sourceInMs &&
            committed.sourceOutMs == pendingPreview.sourceOutMs
        ) {
            null
        } else {
            pendingPreview
        }
    } else {
        null
    }
    LaunchedEffect(clips) {
        val preview = trimPreview
        if (preview != null) {
            val committed = clips.firstOrNull { it.id == preview.clipId }
            if (committed == null ||
                (committed.sourceInMs == preview.sourceInMs && committed.sourceOutMs == preview.sourceOutMs)
            ) {
                trimPreview = null
            }
        }
    }

    val displayClips = remember(clips, effectiveTrimPreview) {
        clips.applyTrimPreview(effectiveTrimPreview)
    }
    val displayTotalMs = remember(displayClips) { displayClips.sumOf { it.durationMs } }
    val shownPlayheadMs = playheadMs.coerceIn(0L, displayTotalMs)
    val isTrimming = effectiveTrimPreview != null
    // One shared derivation for the active clip: both labels, the selected
    // outline/trim handles and the toolbar all read this object.
    val active = remember(displayClips, shownPlayheadMs, project.assets) {
        val location = displayClips.locateAt(shownPlayheadMs)
        val index = location?.index ?: 0
        val clip = location?.clip ?: displayClips.first()
        ActiveClipState(
            index = index,
            clip = clip,
            asset = project.assetFor(clip) ?: project.assets.first(),
            clipStartMs = location?.clipStartMs ?: 0L,
            localMs = location?.localMs ?: 0L,
        )
    }
    val displaySelectedClip = active.clip

    fun cancelScrubSession() {
        scrubSession.generation++
        scrubSession.job?.cancel()
        scrubSession.job = null
        if (scrubActive) scrubActive = false
        if (proxyFrame != null) proxyFrame = null
        if (proxyClipId != null) proxyClipId = null
    }

    /**
     * Picks the best proxy image for [targetMs] immediately from the cache and
     * requests the exact frame if it is missing. A proxy is only ever shown for
     * the clip the playhead is actually in: near a cut a prewarmed boundary
     * frame of the same clip is used until the exact frame arrives, and a
     * previous frame of the same clip covers decode latency.
     */
    fun updateProxy(snapshot: EditorProject, targetMs: Long): Long {
        val generation = ++scrubSession.generation
        val location = snapshot.clips.locateAt(targetMs)
        val clip = location?.clip
        val asset = clip?.let(snapshot::assetFor)
        if (location == null || clip == null || asset == null) {
            if (proxyFrame != null) proxyFrame = null
            if (proxyClipId != null) proxyClipId = null
            return generation
        }
        val file = asset.file(context.filesDir)
        val lastSourceMs = (clip.sourceOutMs - 1L).coerceAtLeast(clip.sourceInMs)
        val sourceMs = (clip.sourceInMs + location.localMs).coerceIn(clip.sourceInMs, lastSourceMs)
        val exact = scrubLoader.peek(file, sourceMs)
        val boundary = when {
            exact != null -> null
            location.localMs <= BOUNDARY_FALLBACK_WINDOW_MS -> scrubLoader.peek(file, clip.sourceInMs)
            clip.durationMs - location.localMs <= BOUNDARY_FALLBACK_WINDOW_MS ->
                scrubLoader.peek(file, lastSourceMs)
            else -> null
        }
        val picked = exact ?: boundary
        if (picked != null) {
            proxyFrame = picked
            proxyClipId = clip.id
        } else if (proxyClipId != clip.id) {
            // Never present another clip's frame as this clip's proxy.
            if (proxyFrame != null) proxyFrame = null
            if (proxyClipId != null) proxyClipId = null
        }
        if (exact == null) {
            scrubLoader.requestInteractive(file, sourceMs) { bitmap ->
                if (generation == scrubSession.generation) {
                    proxyFrame = bitmap
                    proxyClipId = clip.id
                }
            }
        }
        return generation
    }

    /**
     * Coalesces the real ExoPlayer seek and keeps the proxy visible until
     * ExoPlayer confirms the target frame has been rendered.
     */
    fun launchSettle(
        snapshot: EditorProject,
        targetMs: Long,
        generation: Long,
        delayMs: Long,
    ) {
        scrubSession.job?.cancel()
        scrubSession.job = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            if (generation != scrubSession.generation) return@launch
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val serial = player.seekTo(snapshot, targetMs)
            var confirmed = false
            if (serial > 0L) {
                confirmed = withTimeoutOrNull(RENDER_SETTLE_TIMEOUT_MS) {
                    snapshotFlow { player.renderedSeekSerial }.first { it >= serial }
                    true
                } ?: false
            }
            android.util.Log.d("OpenFoldScrub", "settle target=$targetMs delay=$delayMs serial=$serial confirmed=$confirmed elapsed=${android.os.SystemClock.elapsedRealtime() - startedAt}")
            if (generation == scrubSession.generation) {
                scrubSession.job = null
                scrubActive = false
                // Invalidate any proxy frame callback still in flight.
                scrubSession.generation++
                if (proxyFrame != null) proxyFrame = null
                if (proxyClipId != null) proxyClipId = null
            }
        }
    }

    DisposableEffect(scrubLoader) {
        onDispose { scrubLoader.close() }
    }

    DisposableEffect(player, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.release()
        }
    }

    LaunchedEffect(project) {
        cancelScrubSession()
        player.load(project, context.filesDir, playheadMs.coerceIn(0L, project.totalDurationMs))
    }

    // Decode the first/last frame of every clip ahead of time so crossing a clip
    // boundary while scrubbing can show a real frame immediately.
    LaunchedEffect(project, context.filesDir) {
        val frames: List<Pair<File, Long>> = buildList {
            for (clip in project.clips) {
                val asset = project.assetFor(clip) ?: continue
                val file = asset.file(context.filesDir)
                val start = clip.sourceInMs.coerceAtLeast(0L)
                val end = (clip.sourceOutMs - 1L).coerceAtLeast(start)
                add(file to start)
                if (end != start) add(file to end)
            }
        }
        scrubLoader.prewarm(frames)
    }

    // Only sync the playhead when playback itself pauses or ends. A pause
    // triggered by touching or scrubbing the timeline keeps the scrub target.
    var wasPlaying by remember { mutableStateOf(false) }
    LaunchedEffect(player.isPlaying) {
        val playing = player.isPlaying
        if (wasPlaying && !playing && !scrubActive) {
            playheadMs = player.currentGlobalPositionMs()
        }
        wasPlaying = playing
    }

    // Poll while playing; while paused the playhead is driven by explicit seeks.
    LaunchedEffect(player.isReady, player.isPlaying, scrubActive) {
        if (!player.isReady || !player.isPlaying || scrubActive) return@LaunchedEffect
        while (isActive) {
            playheadMs = player.currentGlobalPositionMs()
            delay(40L)
        }
    }

    val selectClip: (String) -> Unit = { clipId ->
        val snapshot = project
        val index = snapshot.clips.indexOfFirst { it.id == clipId }
        if (index >= 0) {
            if (player.exoPlayer.playWhenReady) player.pause()
            val start = snapshot.clipStartMs(index)
            scrubActive = true
            playheadMs = start
            scrubSession.targetMs = start
            val generation = updateProxy(snapshot, start)
            launchSettle(snapshot, start, generation, 0L)
        }
    }

    // Called on every user scroll tick while dragging or flinging the timeline.
    // The playhead/labels/outline update immediately; the ExoPlayer seek is
    // debounced until scrolling settles.
    val scrubTo: (Long) -> Unit = { rawMs ->
        val snapshot = project
        if (snapshot.clips.isNotEmpty()) {
            val target = rawMs.coerceIn(0L, snapshot.totalDurationMs)
            if (player.exoPlayer.playWhenReady) player.pause()
            scrubActive = true
            playheadMs = target
            scrubSession.targetMs = target
            val generation = updateProxy(snapshot, target)
            launchSettle(snapshot, target, generation, SEEK_DEBOUNCE_MS)
        }
    }

    val scrubEnd: () -> Unit = {
        val snapshot = project
        if (scrubActive && snapshot.clips.isNotEmpty()) {
            launchSettle(snapshot, scrubSession.targetMs, scrubSession.generation, 0L)
        }
    }

    val reorder: (Int, Int) -> Unit = { fromIndex, toIndex ->
        val updated = project.moveClip(fromIndex, toIndex)
        if (updated != project) {
            cancelScrubSession()
            player.pause()
            trimPreview = null
            val movedId = project.clips.getOrNull(fromIndex)?.id
            if (movedId != null) {
                val newIndex = updated.clips.indexOfFirst { it.id == movedId }
                if (newIndex >= 0) playheadMs = updated.clipStartMs(newIndex)
            }
            onReorderClip(fromIndex, toIndex)
        }
    }

    val commitTrim: () -> Unit = {
        val preview = trimPreview
        if (preview != null) {
            val updated = project.trimClip(preview.clipId, preview.sourceInMs, preview.sourceOutMs)
            if (updated != project) {
                cancelScrubSession()
                val index = updated.clips.indexOfFirst { it.id == preview.clipId }
                if (index >= 0) playheadMs = updated.clipStartMs(index)
                player.pause()
                onTrimClip(preview.clipId, preview.sourceInMs, preview.sourceOutMs)
            } else {
                trimPreview = null
            }
        }
    }

    val resetTrim: () -> Unit = {
        val clip = active.clip
        val asset = active.asset
        val updated = project.trimClip(clip.id, 0L, asset.durationMs)
        if (updated != project) {
            cancelScrubSession()
            player.pause()
            trimPreview = null
            val index = updated.clips.indexOfFirst { it.id == clip.id }
            if (index >= 0) playheadMs = updated.clipStartMs(index)
            onTrimClip(clip.id, 0L, asset.durationMs)
        }
    }

    // Undo/redo restore a real project snapshot; keep the active clip under the
    // playhead so trim handles, labels and the preview stay in agreement.
    val activeClipId = active.clip.id
    val undoEdit: () -> Unit = {
        cancelScrubSession()
        player.pause()
        trimPreview = null
        val restored = onUndo()
        if (restored != null) {
            val index = restored.clips.indexOfFirst { it.id == activeClipId }
            playheadMs = if (index >= 0) {
                restored.clipStartMs(index)
            } else {
                playheadMs.coerceIn(0L, restored.totalDurationMs)
            }
        }
    }
    val redoEdit: () -> Unit = {
        cancelScrubSession()
        player.pause()
        trimPreview = null
        val restored = onRedo()
        if (restored != null) {
            val index = restored.clips.indexOfFirst { it.id == activeClipId }
            playheadMs = if (index >= 0) {
                restored.clipStartMs(index)
            } else {
                playheadMs.coerceIn(0L, restored.totalDurationMs)
            }
        }
    }

    if (fullscreen) {
        FullscreenPreview(
            player = player,
            playheadMs = shownPlayheadMs,
            totalDurationMs = displayTotalMs,
            onTogglePlay = { player.togglePlay(project, shownPlayheadMs) },
            onExit = { fullscreen = false },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            AppHeader {
                ExportHeaderActions(
                    qualities = qualities,
                    selectedQuality = selectedQuality,
                    exporting = exportState is ExportState.Active,
                    onSelectQuality = { selectedQualityLabel = it.label },
                    onExport = { selectedQuality?.let(onExport) },
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                PreviewSurface(
                    player = player,
                    modifier = Modifier.fillMaxSize(),
                    proxyFrame = proxyFrame,
                )
                FilledTonalIconButton(
                    onClick = { fullscreen = true },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(48.dp)
                        .semantics { contentDescription = "Enter fullscreen" },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = Color(0x99000000),
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fullscreen,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            TransportRow(
                player = player,
                playheadMs = shownPlayheadMs,
                totalDurationMs = displayTotalMs,
                canUndo = canUndo,
                canRedo = canRedo,
                infoLine = "Clip ${active.index + 1} of ${clips.size} · ${active.asset.displayName}",
                onTogglePlay = { player.togglePlay(project, shownPlayheadMs) },
                onUndo = undoEdit,
                onRedo = redoEdit,
            )

            TimelineView(
                project = project,
                filesDir = context.filesDir,
                displayClips = displayClips,
                selectedClipId = active.clip.id,
                playheadMs = shownPlayheadMs,
                isPlaying = player.isPlaying,
                isTrimming = isTrimming,
                onScrubStart = { player.pause() },
                onScrub = scrubTo,
                onScrubEnd = scrubEnd,
                onSelectClip = selectClip,
                onTrimStart = { player.pause() },
                onTrimPreview = { preview -> trimPreview = preview },
                onTrimCommit = commitTrim,
                onTrimCancel = { trimPreview = null },
                onReorder = reorder,
            )

            if (saveFailed) {
                Text(
                    text = "Couldn't save changes. Check available storage.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 2.dp),
                )
            }

            BottomToolbar(
                selectedClip = displaySelectedClip,
                asset = active.asset,
                selectedIndex = active.index,
                clipCount = clips.size,
                onResetTrim = resetTrim,
                onMoveLeft = { reorder(active.index, active.index - 1) },
                onMoveRight = { reorder(active.index, active.index + 1) },
                onAddClips = onAddClips,
            )
        }
    }

    ExportDialogs(
        state = exportState,
        onCancel = onCancelExport,
        onRetry = onRetryExport,
        onDismiss = onDismissExport,
    )
}

@Composable
private fun BottomToolbar(
    selectedClip: TimelineClip,
    asset: MediaAsset,
    selectedIndex: Int,
    clipCount: Int,
    onResetTrim: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onAddClips: () -> Unit,
) {
    val trimmed = selectedClip.sourceInMs > 0L || selectedClip.sourceOutMs < asset.durationMs
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Clip ${selectedIndex + 1} of $clipCount · ${formatDurationCompact(selectedClip.durationMs)}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${formatPreciseClock(selectedClip.sourceInMs)} – ${formatPreciseClock(selectedClip.sourceOutMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolbarIconButton(
                    icon = Icons.Rounded.Restore,
                    description = "Reset trim",
                    enabled = trimmed,
                    onClick = onResetTrim,
                )
                ToolbarIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    description = "Move clip left",
                    enabled = selectedIndex > 0,
                    onClick = onMoveLeft,
                )
                ToolbarIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowForward,
                    description = "Move clip right",
                    enabled = selectedIndex < clipCount - 1,
                    onClick = onMoveRight,
                )
                ToolbarIconButton(
                    icon = Icons.Rounded.Add,
                    description = "Add clips",
                    enabled = true,
                    onClick = onAddClips,
                )
            }
        }
    }
}

@Composable
private fun ToolbarIconButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(48.dp)
            .semantics { contentDescription = description },
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
        )
    }
}
