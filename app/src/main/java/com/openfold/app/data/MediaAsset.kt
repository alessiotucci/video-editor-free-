package com.openfold.app.data

import java.io.File

data class MediaAsset(
    val id: String,
    val relativePath: String,
    val displayName: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val hasAudio: Boolean,
) {
    val displayWidth: Int
        get() = if (rotationDegrees % 180 == 0) width else height

    val displayHeight: Int
        get() = if (rotationDegrees % 180 == 0) height else width

    fun file(filesDir: File): File = File(filesDir, relativePath)
}
