package com.openfold.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportQualityTest {

    @Test
    fun supportedQualitiesKeepAscendingOrderAndDropUnsupportedSizes() {
        assertEquals(
            listOf(ExportQuality.HD_720, ExportQuality.UHD_4K),
            supportedExportQualities { it != ExportQuality.FHD_1080 },
        )
        assertEquals(
            listOf(ExportQuality.FHD_1080),
            supportedExportQualities { it == ExportQuality.FHD_1080 },
        )
        assertEquals(emptyList<ExportQuality>(), supportedExportQualities { false })
        assertEquals(ExportQuality.entries, supportedExportQualities { true })
    }

    @Test
    fun qualityLabelsAndSizesAreTheStandardOffer() {
        assertEquals(listOf("720p", "1080p", "4K"), ExportQuality.entries.map { it.label })
        assertEquals(1280 to 720, ExportQuality.HD_720.width to ExportQuality.HD_720.height)
        assertEquals(1920 to 1080, ExportQuality.FHD_1080.width to ExportQuality.FHD_1080.height)
        assertEquals(3840 to 2160, ExportQuality.UHD_4K.width to ExportQuality.UHD_4K.height)
        assertTrue(ExportQuality.entries.all { it.width > it.height })
    }
}
