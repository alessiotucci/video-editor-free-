package com.openfold.app.ui

import java.util.Locale

fun formatClock(durationMs: Long): String {
    val totalSeconds = durationMs.coerceAtLeast(0L) / 1000L
    val seconds = totalSeconds % 60L
    val minutes = (totalSeconds / 60L) % 60L
    val hours = totalSeconds / 3600L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun formatPreciseClock(durationMs: Long): String {
    val safe = durationMs.coerceAtLeast(0L)
    val totalSeconds = safe / 1000L
    val tenths = (safe % 1000L) / 100L
    val seconds = totalSeconds % 60L
    val minutes = (totalSeconds / 60L) % 60L
    val hours = totalSeconds / 3600L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d.%d", hours, minutes, seconds, tenths)
    } else {
        String.format(Locale.US, "%d:%02d.%d", minutes, seconds, tenths)
    }
}

fun formatDurationCompact(durationMs: Long): String {
    val seconds = durationMs.coerceAtLeast(0L) / 1000.0
    return if (seconds < 60.0) String.format(Locale.US, "%.1fs", seconds) else formatClock(durationMs)
}

fun formatSignedSeconds(deltaMs: Long): String {
    if (deltaMs == 0L) return "0.0s"
    val seconds = kotlin.math.abs(deltaMs) / 1000.0
    val sign = if (deltaMs > 0L) "+" else "-"
    return String.format(Locale.US, "%s%.1fs", sign, seconds)
}

fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kilobytes = bytes / 1024.0
    if (kilobytes < 1024.0) return String.format(Locale.US, "%.1f KB", kilobytes)
    val megabytes = kilobytes / 1024.0
    if (megabytes < 1024.0) return String.format(Locale.US, "%.1f MB", megabytes)
    return String.format(Locale.US, "%.2f GB", megabytes / 1024.0)
}
