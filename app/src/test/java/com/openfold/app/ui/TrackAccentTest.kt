package com.openfold.app.ui

import com.openfold.app.data.TrackType
import com.openfold.app.ui.theme.VideoTrackAccent
import com.openfold.app.ui.theme.trackAccentColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackAccentTest {

    @Test
    fun everyTrackMapsToADistinctNonTransparentAccent() {
        val colors = TrackType.entries.map { trackAccentColor(it) }
        assertEquals(TrackType.entries.size, colors.toSet().size)
        colors.forEach { color ->
            assertTrue("Track accent must not be transparent", color.alpha > 0f)
        }
        assertEquals(VideoTrackAccent, trackAccentColor(TrackType.VIDEO))
    }
}
