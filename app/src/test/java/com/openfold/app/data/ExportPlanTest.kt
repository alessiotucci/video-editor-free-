package com.openfold.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ExportPlanTest {

    private fun asset(
        id: String,
        durationMs: Long = 5_000L,
        hasAudio: Boolean = true,
    ): MediaAsset = MediaAsset(
        id = id,
        relativePath = "media/$id/source.mp4",
        displayName = "$id.mp4",
        mimeType = "video/mp4",
        sizeBytes = 1_000L,
        durationMs = durationMs,
        width = 1920,
        height = 1080,
        rotationDegrees = 0,
        hasAudio = hasAudio,
    )

    private fun project(): EditorProject = EditorProject(
        assets = listOf(asset("a"), asset("b", hasAudio = false)),
        clips = listOf(
            TimelineClip("clip-a", "a", 0L, 5_000L),
            TimelineClip("clip-b", "b", 1_000L, 4_000L),
        ),
    )

    @Test
    fun validationAcceptsAWellFormedProject() {
        assertNull(validateExportProject(project()))
    }

    @Test
    fun validationReportsEmptyProjects() {
        assertEquals(
            ExportValidationError.NoClips,
            validateExportProject(EditorProject()),
        )
    }

    @Test
    fun validationReportsMissingAssetsWithClipIndex() {
        val missing = project().copy(
            clips = listOf(
                TimelineClip("clip-a", "a", 0L, 5_000L),
                TimelineClip("clip-x", "missing", 0L, 1_000L),
            ),
        )
        assertEquals(
            ExportValidationError.MissingAsset(clipIndex = 1),
            validateExportProject(missing),
        )
    }

    @Test
    fun validationReportsInvalidClipRanges() {
        val base = project()

        val negativeIn = base.copy(
            clips = listOf(TimelineClip("clip-a", "a", -1L, 5_000L)),
        )
        assertEquals(
            ExportValidationError.InvalidClipRange(clipIndex = 0),
            validateExportProject(negativeIn),
        )

        val empty = base.copy(
            clips = listOf(
                TimelineClip("clip-a", "a", 0L, 5_000L),
                TimelineClip("clip-b", "b", 2_000L, 2_000L),
            ),
        )
        assertEquals(
            ExportValidationError.InvalidClipRange(clipIndex = 1),
            validateExportProject(empty),
        )

        val beyond = base.copy(
            clips = listOf(TimelineClip("clip-a", "a", 0L, 5_001L)),
        )
        assertEquals(
            ExportValidationError.InvalidClipRange(clipIndex = 0),
            validateExportProject(beyond),
        )
    }

    @Test
    fun validationMessagesAreHumanReadable() {
        assertTrue(exportValidationMessage(ExportValidationError.NoClips).contains("at least one clip"))
        assertTrue(exportValidationMessage(ExportValidationError.MissingAsset(2)).contains("Clip 3"))
        assertTrue(exportValidationMessage(ExportValidationError.InvalidClipRange(0)).contains("Clip 1"))
        assertTrue(exportValidationMessage(ExportValidationError.NoDuration).contains("duration"))
    }

    @Test
    fun audioTrackIsNeededOnlyWhenSomeClipHasAudio() {
        assertTrue(shouldExportAudio(project()))
        assertTrue(shouldExportAudio(EditorProject(assets = listOf(asset("a")), clips = listOf(TimelineClip("c", "a", 0L, 1_000L)))))
        val silent = EditorProject(
            assets = listOf(asset("a", hasAudio = false)),
            clips = listOf(TimelineClip("c", "a", 0L, 1_000L)),
        )
        assertFalse(shouldExportAudio(silent))
        assertFalse(shouldExportAudio(EditorProject()))
    }

    @Test
    fun failureMessagesCoverMedia3ErrorCodeRanges() {
        assertTrue(exportFailureMessage(2005).contains("storage"))
        assertTrue(exportFailureMessage(3003).contains("decode"))
        assertTrue(exportFailureMessage(4001).contains("quality"))
        assertTrue(exportFailureMessage(5001).contains("video"))
        assertTrue(exportFailureMessage(6001).contains("audio"))
        assertTrue(exportFailureMessage(7001).contains("writing"))
        assertTrue(exportFailureMessage(null).contains("Try again"))
        assertTrue(exportFailureMessage(1234).contains("Try again"))

        assertEquals("Couldn't save the video", exportFailureTitle(2000))
        assertEquals("Couldn't save the video", exportFailureTitle(7003))
        assertEquals("Couldn't read a clip", exportFailureTitle(3001))
        assertEquals("Couldn't encode this quality", exportFailureTitle(4002))
        assertEquals("Couldn't export video", exportFailureTitle(6001))
        assertEquals("Couldn't export video", exportFailureTitle(null))
    }

    @Test
    fun exportFileNameUsesTimestamp() {
        val timestamp = LocalDateTime.of(2026, 12, 30, 9, 5, 7)
        assertEquals("OpenFold_20261230_090507.mp4", exportFileName(timestamp))
    }
}
