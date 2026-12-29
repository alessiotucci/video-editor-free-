package com.openfold.app.data

/**
 * Linear undo/redo timeline for immutable editing states. Every new edit
 * records the state before it changed and discards the old redo branch;
 * undoing and redoing are real model changes that the view model persists.
 */
class EditHistory<T : Any>(private val maxEntries: Int = 100) {
    init {
        require(maxEntries > 0) { "History needs room for at least one entry" }
    }

    private val undoStack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Records [before] for a new edit and invalidates any redo branch. */
    fun record(before: T) {
        undoStack.addLast(before)
        while (undoStack.size > maxEntries) undoStack.removeFirst()
        redoStack.clear()
    }

    /** Returns the state before the last edit, or null when there is nothing to undo. */
    fun undo(current: T): T? {
        val previous = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        return previous
    }

    /** Returns the state discarded by the last undo, or null when there is nothing to redo. */
    fun redo(current: T): T? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        return next
    }

    /** Starts a new baseline, for example after media has been added to the project. */
    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
