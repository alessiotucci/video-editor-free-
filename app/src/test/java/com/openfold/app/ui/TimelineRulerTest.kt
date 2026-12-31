package com.openfold.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineRulerTest {

    @Test
    fun scaleAdaptsToZoomLevel() {
        val zoomedOut = rulerScale(pxPerMs = 0.04f, minMajorSpacingPx = 64f, minMinorSpacingPx = 8f)
        assertEquals(2_000L, zoomedOut.majorStepMs)
        assertEquals(200L, zoomedOut.minorStepMs)
        assertEquals(0, zoomedOut.labelDecimals)

        val zoomedIn = rulerScale(pxPerMs = 0.4f, minMajorSpacingPx = 64f, minMinorSpacingPx = 8f)
        assertEquals(200L, zoomedIn.majorStepMs)
        assertEquals(20L, zoomedIn.minorStepMs)
        assertEquals(1, zoomedIn.labelDecimals)

        val millisecondTicks = rulerScale(pxPerMs = 20f, minMajorSpacingPx = 64f, minMinorSpacingPx = 8f)
        assertEquals(5L, millisecondTicks.majorStepMs)
        assertEquals(1L, millisecondTicks.minorStepMs)
        assertEquals(3, millisecondTicks.labelDecimals)

        val veryFar = rulerScale(pxPerMs = 0.005f, minMajorSpacingPx = 64f, minMinorSpacingPx = 8f)
        assertEquals(20_000L, veryFar.majorStepMs)
        assertEquals(2_000L, veryFar.minorStepMs)
    }

    @Test
    fun ticksCoverWholeProjectAndIncludeExactEnd() {
        val scale = RulerScale(majorStepMs = 2_000L, minorStepMs = 500L, labelDecimals = 0)

        val oddEnd = rulerTicks(5_300L, scale)
        assertEquals(0L, oddEnd.first().timeMs)
        assertTrue(oddEnd.first().major)
        assertEquals(5_300L, oddEnd.last().timeMs)
        assertFalse(oddEnd.last().major)
        assertEquals(listOf(0L, 2_000L, 4_000L), oddEnd.filter { it.major }.map { it.timeMs })

        val alignedEnd = rulerTicks(4_000L, scale)
        assertEquals(4_000L, alignedEnd.last().timeMs)
        assertTrue(alignedEnd.last().major)
    }

    @Test
    fun labelsGainPrecisionWithZoom() {
        assertEquals("0:00", formatRulerTime(0L, 0))
        assertEquals("1:02", formatRulerTime(62_000L, 0))
        assertEquals("0:01.5", formatRulerTime(1_500L, 1))
        assertEquals("0:00.02", formatRulerTime(20L, 2))
        assertEquals("0:00.005", formatRulerTime(5L, 3))
        assertEquals("1:01:01.005", formatRulerTime(3_661_005L, 3))
    }
}
