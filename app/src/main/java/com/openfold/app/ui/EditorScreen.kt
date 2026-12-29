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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.openfold.app.ui.theme.OpenFoldTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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
                        selectedClipId = state.selectedClipId ?: project.clips.first().id,
                        saveFailed = state.saveFailed,
                        canUndo = state.canUndo,
                        canRedo = state.canRedo,
                        onSelectClip = viewModel::selectClip,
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

@Composable
private fun EditorScreen(
    project: EditorProject,
    selectedClipId: String,
    saveFailed: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onSelectClip: (String) -> Unit,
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
    val selectedIndex = clips.indexOfFirst { it.id == selectedClipId }.let { if (it < 0) 0 else it }
    val selectedClip = clips[selectedIndex]
    val selectedAsset = project.assetFor(selectedClip) ?: project.assets.first()

    var playheadMs by remember { mutableLongStateOf(project.clipStartMs(selectedIndex)) }
    var trimPreview by remember { mutableStateOf<TrimPreview?>(null) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var showExportInfo by rememberSaveable { mutableStateOf(false) }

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
    val displaySelectedClip = displayClips.getOrNull(selectedIndex) ?: selectedClip
    val playheadIndex = remember(displayClips, shownPlayheadMs) {
        var elapsed = 0L
        var found = 0
        for (i in displayClips.indices) {
            elapsed += displayClips[i].durationMs
            found = i
            if (shownPlayheadMs < elapsed || i == displayClips.lastIndex) break
        }
        found
    }
    val playheadAsset = displayClips.getOrNull(playheadIndex)
        ?.let { project.assetFor(it) }
        ?: selectedAsset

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
        player.load(project, context.filesDir, playheadMs.coerceIn(0L, project.totalDurationMs))
    }

    // When playback pauses or finishes, keep the playhead on the real position.
    LaunchedEffect(player.isReady, player.isPlaying) {
        if (player.isReady && !player.isPlaying) {
            playheadMs = player.currentGlobalPositionMs()
        }
    }

    // Poll while playing; while paused the playhead is driven by explicit seeks.
    LaunchedEffect(player.isReady, player.isPlaying) {
        if (!player.isReady || !player.isPlaying) return@LaunchedEffect
        while (isActive) {
            playheadMs = player.currentGlobalPositionMs()
            delay(50L)
        }
    }

    val selectClip: (String) -> Unit = { clipId ->
        player.pause()
        val index = project.clips.indexOfFirst { it.id == clipId }
        if (index >= 0) {
            val start = project.clipStartMs(index)
            playheadMs = start
            player.seekTo(project, start)
            onSelectClip(clipId)
        }
    }

    val seekTo: (Long) -> Unit = { timeMs ->
        val clamped = timeMs.coerceIn(0L, project.totalDurationMs)
        playheadMs = clamped
        player.seekTo(project, clamped)
    }

    val reorder: (Int, Int) -> Unit = { fromIndex, toIndex ->
        val updated = project.moveClip(fromIndex, toIndex)
        if (updated != project) {
            player.pause()
            trimPreview = null
            val movedId = project.clips.getOrNull(fromIndex)?.id
            if (movedId != null) {
                val newIndex = updated.clips.indexOfFirst { it.id == movedId }
                if (newIndex >= 0) playheadMs = updated.clipStartMs(newIndex)
                onSelectClip(movedId)
            }
            onReorderClip(fromIndex, toIndex)
        }
    }

    val commitTrim: () -> Unit = {
        val preview = trimPreview
        if (preview != null) {
            val updated = project.trimClip(preview.clipId, preview.sourceInMs, preview.sourceOutMs)
            if (updated != project) {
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
        val updated = project.trimClip(selectedClip.id, 0L, selectedAsset.durationMs)
        if (updated != project) {
            player.pause()
            trimPreview = null
            val index = updated.clips.indexOfFirst { it.id == selectedClip.id }
            if (index >= 0) playheadMs = updated.clipStartMs(index)
            onTrimClip(selectedClip.id, 0L, selectedAsset.durationMs)
        }
    }

    // Undo/redo restore a real project snapshot; move the preview to the
    // selected clip so trim handles and transport stay in agreement.
    val undoEdit: () -> Unit = {
        player.pause()
        trimPreview = null
        val restored = onUndo()
        if (restored != null) {
            val index = restored.clips.indexOfFirst { it.id == selectedClipId }
            if (index >= 0) playheadMs = restored.clipStartMs(index)
        }
    }
    val redoEdit: () -> Unit = {
        player.pause()
        trimPreview = null
        val restored = onRedo()
        if (restored != null) {
            val index = restored.clips.indexOfFirst { it.id == selectedClipId }
            if (index >= 0) playheadMs = restored.clipStartMs(index)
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
                    onSelectQuality = { selectedQualityLabel = it.label },
                    onExport = { showExportInfo = true },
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
                infoLine = "Clip ${playheadIndex + 1} of ${clips.size} · ${playheadAsset.displayName}",
                onTogglePlay = { player.togglePlay(project, shownPlayheadMs) },
                onUndo = undoEdit,
                onRedo = redoEdit,
            )

            TimelineView(
                project = project,
                filesDir = context.filesDir,
                displayClips = displayClips,
                selectedClipId = selectedClipId,
                playheadMs = shownPlayheadMs,
                isPlaying = player.isPlaying,
                isTrimming = isTrimming,
                onScrubStart = { player.pause() },
                onSeek = seekTo,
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
                asset = selectedAsset,
                selectedIndex = selectedIndex,
                clipCount = clips.size,
                onResetTrim = resetTrim,
                onMoveLeft = { reorder(selectedIndex, selectedIndex - 1) },
                onMoveRight = { reorder(selectedIndex, selectedIndex + 1) },
                onAddClips = onAddClips,
            )
        }
    }

    if (showExportInfo) {
        AlertDialog(
            onDismissRequest = { showExportInfo = false },
            title = { Text("Export isn't available yet") },
            text = {
                Text(
                    "This version can edit and preview the timeline, but video export hasn't been built yet. Nothing was exported; your edits stay saved on this device.",
                )
            },
            confirmButton = {
                TextButton(onClick = { showExportInfo = false }) {
                    Text("OK")
                }
            },
        )
    }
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
