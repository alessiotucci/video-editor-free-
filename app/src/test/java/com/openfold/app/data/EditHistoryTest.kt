package com.openfold.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EditHistoryTest {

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

    /** Mirrors the view model's rule: only real changes enter history. */
    private class Session(initial: EditorProject, maxEntries: Int = 100) {
        private val history = EditHistory<EditorProject>(maxEntries)
        var project: EditorProject = initial
            private set

        val canUndo: Boolean get() = history.canUndo
        val canRedo: Boolean get() = history.canRedo

        fun apply(transform: (EditorProject) -> EditorProject): Boolean {
            val updated = transform(project)
            if (updated == project) return false
            history.record(project)
            project = updated
            return true
        }

        fun undo(): Boolean {
            val previous = history.undo(project) ?: return false
            project = previous
            return true
        }

        fun redo(): Boolean {
            val next = history.redo(project) ?: return false
            project = next
            return true
        }

        fun clear() = history.clear()
    }

    @Test
    fun undoAndRedoRunRealTrimAndReorderEdits() {
        val initial = project(10_000L, 5_000L)
        val session = Session(initial)

        assertTrue(session.apply { it.trimStart("clip-asset-0", 2_000L) })
        val trimmed = session.project
        assertEquals(2_000L, trimmed.clips[0].sourceInMs)
        assertEquals(13_000L, trimmed.totalDurationMs)

        assertTrue(session.apply { it.moveClip(0, 1) })
        val reordered = session.project
        assertEquals(listOf("clip-asset-1", "clip-asset-0"), reordered.clips.map { it.id })
        assertTrue(session.canUndo)
        assertFalse(session.canRedo)

        assertTrue(session.undo())
        assertEquals(reordered.clips[1], trimmed.clips[0])
        assertEquals(trimmed, session.project)
        assertEquals(listOf("clip-asset-0", "clip-asset-1"), session.project.clips.map { it.id })
        assertTrue(session.canUndo)
        assertTrue(session.canRedo)

        assertTrue(session.undo())
        assertEquals(initial, session.project)
        assertFalse(session.canUndo)
        assertTrue(session.canRedo)

        assertTrue(session.redo())
        assertEquals(trimmed, session.project)
        assertTrue(session.canRedo)

        assertTrue(session.redo())
        assertEquals(reordered, session.project)
        assertFalse(session.canRedo)
        assertEquals(5_000L + 8_000L, session.project.totalDurationMs)
        assertTrue(session.project.locate(4_999L)!!.index == 0)
        assertTrue(session.project.locate(5_000L)!!.index == 1)
    }

    @Test
    fun splitIsOneUndoableEditAndRedoRestoresExactClips() {
        val initial = project(10_000L, 5_000L)
        val session = Session(initial)
        val result = initial.clips.splitClipAt("clip-asset-0", 4_000L)!!

        assertTrue(session.apply { it.copy(clips = result.clips) })
        val split = session.project
        assertEquals(3, split.clips.size)
        assertEquals(15_000L, split.totalDurationMs)

        assertTrue(session.undo())
        assertEquals(initial, session.project)
        assertFalse(session.canUndo)
        assertTrue(session.canRedo)

        assertTrue(session.redo())
        assertEquals(split, session.project)
        assertEquals(result.rightClipId, session.project.clips[1].id)
        assertFalse(session.canRedo)
    }

    @Test
    fun deleteIsOneUndoableEditAndRedoRemovesExactClip() {
        val initial = project(4_000L, 5_000L, 6_000L)
            .trimStart("clip-asset-0", 500L)
        val session = Session(initial)

        assertTrue(session.apply { it.deleteClip("clip-asset-1") })
        val deleted = session.project
        assertEquals(listOf("clip-asset-0", "clip-asset-2"), deleted.clips.map { it.id })
        assertEquals(initial.assets, deleted.assets)
        assertFalse(session.apply { it.deleteClip("missing") })

        assertTrue(session.undo())
        assertEquals(initial, session.project)
        assertFalse(session.canUndo)
        assertTrue(session.canRedo)

        assertTrue(session.redo())
        assertEquals(deleted, session.project)
        assertFalse(session.canRedo)
    }

    @Test
    fun newEditAfterUndoDropsTheRedoBranch() {
        val initial = project(10_000L, 5_000L)
        val session = Session(initial)
        session.apply { it.trimStart("clip-asset-0", 1_000L) }
        session.apply { it.trimStart("clip-asset-0", 2_000L) }
        session.undo()
        assertTrue(session.canRedo)

        // A different edit replaces the undone branch.
        session.apply { it.trimEnd("clip-asset-1", 3_000L) }
        assertFalse(session.canRedo)
        assertTrue(session.undo())
        assertEquals(1_000L, session.project.clips[0].sourceInMs)
        assertEquals(5_000L, session.project.clips[1].sourceOutMs)
        assertTrue(session.redo())
        // Redo replays the replacement edit, not the dropped 2000 ms trim.
        assertEquals(1_000L, session.project.clips[0].sourceInMs)
        assertEquals(3_000L, session.project.clips[1].sourceOutMs)
        assertFalse(session.canRedo)
    }

    @Test
    fun noOpEditsDoNotCreateHistoryEntries() {
        val initial = project(4_000L)
        val session = Session(initial)

        assertFalse(session.apply { it.trimStart("clip-asset-0", 0L) })
        assertFalse(session.apply { it.moveClip(0, 0) })
        assertFalse(session.apply { it.moveClip(0, 4) })
        assertFalse(session.apply { it.trimStart("missing-clip", 1_000L) })

        assertFalse(session.canUndo)
        assertFalse(session.canRedo)
        assertFalse(session.undo())
        assertFalse(session.redo())
    }

    @Test
    fun emptyHistoryReturnsNullAndClearDropsBothDirections() {
        val history = EditHistory<String>()
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertNull(history.undo("a"))
        assertNull(history.redo("a"))

        history.record("before")
        assertEquals("before", history.undo("after"))
        assertTrue(history.canRedo)
        history.clear()
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertNull(history.undo("after"))
        assertNull(history.redo("after"))
    }

    @Test
    fun historyIsBoundedToTheMostRecentEdits() {
        val session = Session(project(10_000L), maxEntries = 3)
        for (inMs in 1_000L..5_000L step 1_000L) {
            assertTrue(session.apply { it.trimStart("clip-asset-0", inMs) })
        }
        assertEquals(5_000L, session.project.clips[0].sourceInMs)

        assertTrue(session.undo())
        assertEquals(4_000L, session.project.clips[0].sourceInMs)
        assertTrue(session.undo())
        assertEquals(3_000L, session.project.clips[0].sourceInMs)
        assertTrue(session.undo())
        assertEquals(2_000L, session.project.clips[0].sourceInMs)
        assertFalse(session.undo())
        assertFalse(session.canUndo)
        assertEquals(2_000L, session.project.clips[0].sourceInMs)
    }

    @Test
    fun baselineAfterAddingMediaCannotUndoAwayTheNewAssets() {
        val initial = project(4_000L)
        val session = Session(initial)
        session.apply { it.trimStart("clip-asset-0", 1_000L) }

        val added = asset("new", 2_000L)
        session.apply { it.appendImported(listOf(added), listOf("clip-new")) }
        val withNewClip = session.project
        session.clear()

        assertFalse(session.canUndo)
        assertFalse(session.canRedo)
        assertFalse(session.undo())
        assertSame(withNewClip, session.project)
        assertEquals(listOf("clip-asset-0", "clip-new"), session.project.clips.map { it.id })
        assertEquals(1_000L, session.project.clips[0].sourceInMs)
    }
}
