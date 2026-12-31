package com.openfold.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView

/**
 * Video surface with loading and error overlays; playback is driven by
 * [TimelinePlayer]. While scrubbing, [proxyFrame] is a small cached frame for
 * the exact playhead position drawn over the surface until ExoPlayer confirms
 * the full-resolution target frame is on screen.
 */
@Composable
fun PreviewSurface(
    player: TimelinePlayer,
    modifier: Modifier = Modifier,
    proxyFrame: ImageBitmap? = null,
) {
    val playbackError = player.playbackError
    Box(modifier = modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    useController = false
                    // RESIZE_MODE_FIT is the default: keep the source aspect ratio.
                    resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
            update = { view ->
                view.player = player.exoPlayer
            },
            onRelease = { view ->
                view.player = null
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (proxyFrame != null) {
            Image(
                bitmap = proxyFrame,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }

        if (playbackError != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xCC000000))
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Couldn't play this video",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = playbackError,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB8BEC9),
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(16.dp))
                FilledTonalButton(onClick = player::retry) {
                    Text("Retry")
                }
            }
        } else if (!player.isReady) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.size(36.dp),
                strokeWidth = 3.dp,
            )
        }
    }
}

/**
 * Fullscreen preview over the same [TimelinePlayer]. The video keeps its aspect
 * ratio (letterboxed on black); an exit control and system Back return to the
 * editor, and playback stays available while expanded.
 */
@Composable
fun FullscreenPreview(
    player: TimelinePlayer,
    playheadMs: Long,
    totalDurationMs: Long,
    onTogglePlay: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val atEnd = totalDurationMs > 0L && playheadMs >= totalDurationMs
    val canPlay = player.isReady && player.playbackError == null
    Box(modifier = modifier.background(Color.Black)) {
        PreviewSurface(player = player, modifier = Modifier.fillMaxSize())

        FilledTonalIconButton(
            onClick = onExit,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .size(48.dp)
                .semantics { contentDescription = "Exit fullscreen" },
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = Color(0x99000000),
                contentColor = Color.White,
            ),
        ) {
            Icon(
                imageVector = Icons.Rounded.FullscreenExit,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp)
                .background(Color(0x99000000), RoundedCornerShape(28.dp))
                .padding(start = 4.dp, end = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onTogglePlay,
                enabled = canPlay,
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = transportLabel(player, atEnd) },
                colors = IconButtonDefaults.iconButtonColors(
                    contentColor = Color.White,
                    disabledContentColor = Color.White.copy(alpha = 0.38f),
                ),
            ) {
                Icon(
                    imageVector = transportIcon(player, atEnd),
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                    tint = LocalContentColor.current,
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${formatClock(playheadMs)} / ${formatClock(totalDurationMs)}",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}

/**
 * Row directly below the preview: fullscreen on the left, play/pause centred,
 * labelled undo/redo on the right, with time and clip context underneath.
 */
@Composable
fun TransportRow(
    player: TimelinePlayer,
    playheadMs: Long,
    totalDurationMs: Long,
    canUndo: Boolean,
    canRedo: Boolean,
    infoLine: String,
    onTogglePlay: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onEnterFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val atEnd = totalDurationMs > 0L && playheadMs >= totalDurationMs
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                FilledTonalIconButton(
                    onClick = onEnterFullscreen,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "Enter fullscreen" },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fullscreen,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            FilledTonalIconButton(
                onClick = onTogglePlay,
                enabled = player.isReady && player.playbackError == null,
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = transportLabel(player, atEnd) },
            ) {
                Icon(
                    imageVector = transportIcon(player, atEnd),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onUndo,
                        enabled = canUndo,
                        modifier = Modifier
                            .height(48.dp)
                            .semantics { contentDescription = "Undo" },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "Undo",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                    TextButton(
                        onClick = onRedo,
                        enabled = canRedo,
                        modifier = Modifier
                            .height(48.dp)
                            .semantics { contentDescription = "Redo" },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Redo,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "Redo",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${formatClock(playheadMs)} / ${formatClock(totalDurationMs)}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = infoLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun transportLabel(player: TimelinePlayer, atEnd: Boolean): String = when {
    atEnd -> "Replay"
    player.isPlaying -> "Pause"
    else -> "Play"
}

private fun transportIcon(player: TimelinePlayer, atEnd: Boolean): ImageVector = when {
    atEnd -> Icons.Rounded.Replay
    player.isPlaying -> Icons.Rounded.Pause
    else -> Icons.Rounded.PlayArrow
}
