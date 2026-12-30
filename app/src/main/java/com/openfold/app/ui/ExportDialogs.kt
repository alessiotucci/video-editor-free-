package com.openfold.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openfold.app.data.ExportStage
import com.openfold.app.data.ExportedVideo

/** Hosts the single export dialog matching [state]; nothing renders while idle. */
@Composable
fun ExportDialogs(
    state: ExportState,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (state) {
        ExportState.Idle -> Unit
        is ExportState.Active -> ExportProgressDialog(state = state, onCancel = onCancel)
        is ExportState.Success -> ExportSuccessDialog(video = state.video, onDismiss = onDismiss)
        is ExportState.Failed -> ExportFailedDialog(
            state = state,
            onRetry = onRetry,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun ExportProgressDialog(state: ExportState.Active, onCancel: () -> Unit) {
    val percent = (state.stage as? ExportStage.Exporting)?.percent
    val heading = when (state.stage) {
        ExportStage.Preparing -> "Preparing clips…"
        ExportStage.Saving -> "Saving to your device…"
        is ExportStage.Exporting -> if (percent != null) "Rendering video… $percent%" else "Rendering video…"
    }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Exporting video") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${state.qualityLabel} · MP4 (H.264)",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                if (percent != null) {
                    LinearProgressIndicator(
                        progress = { (percent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = heading,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Keep OpenFold open while the clips are combined.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel, enabled = !state.cancelling) {
                Text(if (state.cancelling) "Cancelling…" else "Cancel")
            }
        },
    )
}

@Composable
private fun ExportSuccessDialog(video: ExportedVideo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Video exported") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = video.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "${video.width} × ${video.height} · ${formatClock(video.durationMs)} · ${formatFileSize(video.fileSizeBytes)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Saved to ${video.locationLabel}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
        confirmButton = {
            Button(onClick = { openExportedVideo(context, video) }) {
                Text("Open")
            }
        },
    )
}

@Composable
private fun ExportFailedDialog(
    state: ExportState.Failed,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(state.title) },
        text = {
            Column {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (state.errorCode != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Error code: ${state.errorCode}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
        confirmButton = {
            Button(onClick = onRetry) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Try again")
                }
            }
        },
    )
}

/** Opens the published export in any installed viewer; failures stay in the dialog. */
private fun openExportedVideo(context: Context, video: ExportedVideo) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(video.uri, "video/mp4")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app can open this video", Toast.LENGTH_SHORT).show()
    } catch (e: SecurityException) {
        Toast.makeText(context, "Couldn't open this video", Toast.LENGTH_SHORT).show()
    }
}
