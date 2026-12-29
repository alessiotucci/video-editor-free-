package com.openfold.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {

    private fun asset(id: String, durationMs: Long): MediaAsset = MediaAsset(
        id = id,
        relativePath = "media/$id/source.mp4",
        displayName = "$id.mp4",
        mimeType = "video/mp4",
        sizeBytes = 1_000L,
        durationMs = durationMs,
        width = 1920,
        height = 1080,
        rotationDegrees = 0,
        hasAudio = true,
    )

    private fun project(vararg durations: Long): EditorProject {
        val assets = durations.mapIndexed { i, d -> asset("asset-$i", d) }
        return EditorProject().appendImported(assets, assets.map { "clip-${it.id}" })
    }

    @Test
    fun appendImportedKeepsPickerOrderWithoutSorting() {
        val assets = listOf(
            asset("z", 3_000L).copy(displayName = "zeta.mp4"),
            asset("a", 1_000L).copy(displayName = "alpha.mp4"),
            asset("m", 2_000L).copy(displayName = "middle.mp4"),
        )
        val project = EditorProject().appendImported(assets, listOf("clip-z", "clip-a", "clip-m"))

        assertEquals(listOf("z", "a", "m"), project.assets.map { it.id })
        assertEquals(listOf("clip-z", "clip-a", "clip-m"), project.clips.map { it.id })
        assertEquals(listOf(3_000L, 1_000L, 2_000L), project.clips.map { it.durationMs })
        assertEquals(listOf(0L, 3_000L, 4_000L), project.clips.indices.map { project.clipStartMs(it) })
        assertEquals(6_000L, project.totalDurationMs)
        project.clips.forEach { clip ->
            assertEquals(0L, clip.sourceInMs)
            assertEquals(project.assetFor(clip)!!.durationMs, clip.sourceOutMs)
        }
    }

    @Test
    fun appendImportedAddsToExistingClipWithoutChangingIt() {
        val first = project(4_000L).trimStart("clip-asset-0", 1_000L)
        val added = asset("new", 2_500L)
        val result = first.appendImported(listOf(added), listOf("clip-new"))

        assertEquals(listOf("clip-asset-0", "clip-new"), result.clips.map { it.id })
        assertEquals(1_000L, result.clips[0].sourceInMs)
        assertEquals(4_000L, result.clips[0].sourceOutMs)
        assertEquals(0L, result.clips[1].sourceInMs)
        assertEquals(2_500L, result.clips[1].sourceOutMs)
        assertEquals(5_500L, result.totalDurationMs)
        assertEquals(first.clips[0], result.clips[0])
    }

    @Test
    fun locateMapsBoundariesAndClampsToProject() {
        val project = project(1_000L, 2_000L, 500L)

        val atStart = project.locate(0L)!!
        assertEquals(0, atStart.index)
        assertEquals(0L, atStart.localMs)

        val insideFirst = project.locate(999L)!!
        assertEquals(0, insideFirst.index)
        assertEquals(999L, insideFirst.localMs)

        val secondStart = project.locate(1_000L)!!
        assertEquals(1, secondStart.index)
        assertEquals(0L, secondStart.localMs)
        assertEquals(1_000L, secondStart.clipStartMs)

        val secondEnd = project.locate(3_000L)!!
        assertEquals(2, secondEnd.index)
        assertEquals(0L, secondEnd.localMs)
        assertEquals(3_000L, secondEnd.clipStartMs)

        val atEnd = project.locate(9_999L)!!
        assertEquals(2, atEnd.index)
        assertEquals(500L, atEnd.localMs)
        assertEquals(3_000L, atEnd.clipStartMs)
        assertEquals(3_500L, atEnd.globalMs)

        val beforeStart = project.locate(-200L)!!
        assertEquals(0, beforeStart.index)
        assertEquals(0L, beforeStart.localMs)

        assertNull(EditorProject().locate(0L))
    }

    @Test
    fun trimStartClampsToSourceBoundsAndMinimumDuration() {
        val original = project(10_000L)
        val clipId = "clip-asset-0"

        val trimmed = original.trimStart(clipId, 5_000L)
        assertEquals(5_000L, trimmed.clips[0].sourceInMs)
        assertEquals(10_000L, trimmed.clips[0].sourceOutMs)
        assertEquals(5_000L, trimmed.totalDurationMs)

        assertEquals(9_900L, trimmed.trimStart(clipId, 9_999L).clips[0].sourceInMs)
        assertEquals(9_900L, trimmed.trimStart(clipId, 20_000L).clips[0].sourceInMs)
        assertEquals(0L, trimmed.trimStart(clipId, -500L).clips[0].sourceInMs)
        assertEquals(clipId, trimmed.clips[0].id)
        assertEquals("asset-0", trimmed.clips[0].assetId)
        assertEquals(original.assets, trimmed.assets)
    }

    @Test
    fun trimEndClampsToSourceBoundsAndMinimumDuration() {
        val original = project(10_000L)
        val clipId = "clip-asset-0"

        val trimmed = original.trimEnd(clipId, 3_000L)
        assertEquals(0L, trimmed.clips[0].sourceInMs)
        assertEquals(3_000L, trimmed.clips[0].sourceOutMs)
        assertEquals(3_000L, trimmed.totalDurationMs)

        assertEquals(100L, trimmed.trimEnd(clipId, 0L).clips[0].sourceOutMs)
        assertEquals(100L, trimmed.trimEnd(clipId, -50L).clips[0].sourceOutMs)
        assertEquals(10_000L, trimmed.trimEnd(clipId, 20_000L).clips[0].sourceOutMs)
        assertTrue(trimmed.trimEnd(clipId, 0L).clips[0].durationMs > 0L)
    }

    @Test
    fun trimKeepBothHandlesInsideSourceAndRecalculatesDuration() {
        val original = project(1_500L, 4_000L, 2_500L)
        val clipId = "clip-asset-1"
        val trimmed = original.trimStart(clipId, 1_000L).trimEnd(clipId, 3_200L)

        val clip = trimmed.clips[1]
        assertEquals(1_000L, clip.sourceInMs)
        assertEquals(3_200L, clip.sourceOutMs)
        assertEquals(2_200L, clip.durationMs)
        assertEquals(0L, trimmed.clips[0].sourceInMs)
        assertEquals(1_500L, trimmed.clips[0].durationMs)
        assertEquals(2_500L, trimmed.clips[2].durationMs)
        assertEquals(1_500L + 2_200L + 2_500L, trimmed.totalDurationMs)
        assertEquals(3_700L, trimmed.clipStartMs(2))
        assertEquals(original.assets, trimmed.assets)
    }

    @Test
    fun trimClipRejectsInvalidRangesWithoutCreatingEmptyClips() {
        val original = project(5_000L)
        val clipId = "clip-asset-0"

        val inverted = original.trimClip(clipId, 4_000L, 1_000L)
        assertEquals(4_000L, inverted.clips[0].sourceInMs)
        assertEquals(4_100L, inverted.clips[0].sourceOutMs)

        val negative = original.trimClip(clipId, -500L, 2_000L)
        assertEquals(0L, negative.clips[0].sourceInMs)
        assertEquals(2_000L, negative.clips[0].sourceOutMs)

        val beyond = original.trimClip(clipId, 4_500L, 9_000L)
        assertEquals(4_500L, beyond.clips[0].sourceInMs)
        assertEquals(5_000L, beyond.clips[0].sourceOutMs)

        val tooFar = original.trimClip(clipId, 6_000L, 9_000L)
        assertEquals(4_900L, tooFar.clips[0].sourceInMs)
        assertEquals(5_000L, tooFar.clips[0].sourceOutMs)

        assertTrue(beyond.clips[0].durationMs >= MIN_CLIP_DURATION_MS)
        assertSame(original, original.trimClip("unknown", 0L, 1_000L))
    }

    @Test
    fun sourceShorterThanMinimumStillKeepsTheWholeClip() {
        val original = project(50L)
        val clipId = "clip-asset-0"

        val trimmed = original.trimEnd(clipId, 0L).trimStart(clipId, 40L)
        assertEquals(0L, trimmed.clips[0].sourceInMs)
        assertEquals(50L, trimmed.clips[0].sourceOutMs)
        assertEquals(50L, trimmed.clips[0].durationMs)
    }

    @Test
    fun moveClipReordersWhilePreservingIdentityTrimAndTotalDuration() {
        val original = project(1_000L, 2_000L, 3_000L)
            .trimStart("clip-asset-0", 200L)
            .trimEnd("clip-asset-2", 2_600L)
        val movedToEnd = original.moveClip(0, 2)

        assertEquals(
            listOf("clip-asset-1", "clip-asset-2", "clip-asset-0"),
            movedToEnd.clips.map { it.id },
        )
        assertEquals(original.clips[0], movedToEnd.clips[2])
        assertEquals(200L, movedToEnd.clips[2].sourceInMs)
        assertEquals(2_600L, movedToEnd.clips[1].sourceOutMs)
        assertEquals(original.totalDurationMs, movedToEnd.totalDurationMs)

        val movedBack = movedToEnd.moveClip(2, 0)
        assertEquals(original.clips, movedBack.clips)
        assertEquals(original.assets, movedBack.assets)

        assertSame(original, original.moveClip(1, 1))
        assertSame(original, original.moveClip(-1, 1))
        assertSame(original, original.moveClip(0, 3))
        assertNotNull(original.locate(0L))
    }

    @Test
    fun trimPreviewOnlyChangesTheTargetClip() {
        val original = project(2_000L, 3_000L)
        val preview = TrimPreview("clip-asset-1", 500L, 2_500L)

        val displayed = original.clips.applyTrimPreview(preview)
        assertEquals(original.clips[0], displayed[0])
        assertEquals(500L, displayed[1].sourceInMs)
        assertEquals(2_500L, displayed[1].sourceOutMs)
        assertEquals(2_000L, displayed[1].durationMs)
        assertEquals(original.clips, original.clips.applyTrimPreview(null))
    }
}
