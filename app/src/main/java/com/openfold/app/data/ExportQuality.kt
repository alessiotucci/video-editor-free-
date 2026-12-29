package com.openfold.app.data

import android.media.MediaCodecList

/** Export sizes offered by the quality selector, smallest first. */
enum class ExportQuality(val label: String, val width: Int, val height: Int) {
    HD_720("720p", 1280, 720),
    FHD_1080("1080p", 1920, 1080),
    UHD_4K("4K", 3840, 2160),
}

/** Keeps only supported qualities, preserving the 720p -> 1080p -> 4K order. */
fun supportedExportQualities(isSupported: (ExportQuality) -> Boolean): List<ExportQuality> =
    ExportQuality.entries.filter(isSupported)

/**
 * Lists the qualities this device has a video encoder for. The export pipeline
 * itself is not implemented yet; this only keeps unsupported sizes out of the
 * selector. Failures yield an empty list rather than guessing.
 */
fun deviceExportQualities(): List<ExportQuality> {
    val codecs = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
    } catch (e: Exception) {
        return emptyList()
    }
    return supportedExportQualities { quality ->
        codecs.any { info ->
            info.isEncoder && info.supportedTypes.any { type ->
                val isVideo = type.equals("video/avc", ignoreCase = true) ||
                    type.equals("video/hevc", ignoreCase = true)
                isVideo && info.supportsSize(type, quality.width, quality.height)
            }
        }
    }
}

private fun android.media.MediaCodecInfo.supportsSize(type: String, width: Int, height: Int): Boolean =
    try {
        getCapabilitiesForType(type).videoCapabilities?.isSizeSupported(width, height) == true
    } catch (e: Exception) {
        false
    }
