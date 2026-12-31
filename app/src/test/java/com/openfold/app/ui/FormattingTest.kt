package com.openfold.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormattingTest {

    @Test
    fun signedSecondsShowsSignAndTenths() {
        assertEquals("-1.8s", formatSignedSeconds(-1_800L))
        assertEquals("+0.4s", formatSignedSeconds(400L))
        assertEquals("-0.1s", formatSignedSeconds(-60L))
        assertEquals("0.0s", formatSignedSeconds(0L))
    }
}
