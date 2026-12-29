package com.openfold.app.data

enum class ImportPhase {
    COPYING,
    PROBING,
}

data class ImportProgress(
    val phase: ImportPhase,
    val displayName: String,
    val bytesCopied: Long = 0L,
    val totalBytes: Long? = null,
) {
    val fraction: Float?
        get() = totalBytes
            ?.takeIf { it > 0L }
            ?.let { (bytesCopied.toFloat() / it).coerceIn(0f, 1f) }
}
