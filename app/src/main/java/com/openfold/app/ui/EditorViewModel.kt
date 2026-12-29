package com.openfold.app.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.openfold.app.OpenFoldApplication
import com.openfold.app.data.EditHistory
import com.openfold.app.data.EditorProject
import com.openfold.app.data.ImportFailure
import com.openfold.app.data.ImportPhase
import com.openfold.app.data.ImportProgress
import com.openfold.app.data.MediaAsset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface ImportState {
    data object Idle : ImportState
    data class Active(
        val progress: ImportProgress,
        val itemNumber: Int,
        val itemCount: Int,
    ) : ImportState

    data class Failed(val message: String, val batch: Boolean = false) : ImportState
}

data class EditorUiState(
    val isRestoring: Boolean = true,
    val project: EditorProject? = null,
    val selectedClipId: String? = null,
    val import: ImportState = ImportState.Idle,
    val saveFailed: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
)

class EditorViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as OpenFoldApplication
    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val restoreCompleted = CompletableDeferred<Unit>()
    private val saveMutex = Mutex()
    private val history = EditHistory<EditorProject>()
    private var importJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val restored = withContext(Dispatchers.IO) { app.library.recoverProject() }
                    .takeIf { it.clips.isNotEmpty() }
                _uiState.update { state ->
                    val project = state.project ?: restored
                    state.copy(
                        isRestoring = false,
                        project = project,
                        selectedClipId = resolveSelection(state.selectedClipId, project),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Could not restore the project", e)
                _uiState.update { it.copy(isRestoring = false) }
            } finally {
                restoreCompleted.complete(Unit)
            }
        }
    }

    private fun resolveSelection(selected: String?, project: EditorProject?): String? {
        if (project == null) return null
        return selected?.takeIf { id -> project.clips.any { it.id == id } }
            ?: project.clips.firstOrNull()?.id
    }

    /**
     * Imports [uris] strictly in the order returned by the photo picker and
     * appends one clip per video. The batch is all-or-nothing: if any item
     * fails, staged files are removed and the current project stays unchanged.
     */
    fun importVideos(uris: List<Uri>) {
        if (uris.isEmpty() || _uiState.value.import is ImportState.Active) return
        importJob?.cancel()
        _uiState.update { state ->
            state.copy(
                saveFailed = false,
                import = ImportState.Active(
                    progress = ImportProgress(phase = ImportPhase.COPYING, displayName = "Selected video"),
                    itemNumber = 1,
                    itemCount = uris.size,
                ),
            )
        }

        importJob = viewModelScope.launch {
            val staged = mutableListOf<MediaAsset>()
            var currentIndex = 0
            var committed = false
            try {
                // Serialize against startup recovery so orphan cleanup can never
                // delete a new import's staging directory.
                restoreCompleted.await()
                uris.forEachIndexed { index, uri ->
                    currentIndex = index
                    val asset = app.importer.stage(uri) { progress ->
                        updateProgress(progress, index + 1, uris.size)
                    }
                    staged += asset
                }
                withContext(NonCancellable) {
                    committed = commitImport(staged)
                }
            } catch (e: CancellationException) {
                if (!committed) {
                    withContext(NonCancellable) {
                        withContext(Dispatchers.IO) {
                            staged.forEach { app.library.deleteAsset(it.id) }
                        }
                    }
                }
                throw e
            } catch (e: Exception) {
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        staged.forEach { app.library.deleteAsset(it.id) }
                    }
                    val reason = (e as? ImportFailure)?.message
                        ?: "Something went wrong while importing this video."
                    if (e !is ImportFailure) Log.e(TAG, "Import failed", e)
                    val message = if (uris.size > 1) {
                        "Video ${currentIndex + 1} of ${uris.size}: $reason"
                    } else {
                        reason
                    }
                    _uiState.update { state ->
                        state.copy(import = ImportState.Failed(message, batch = uris.size > 1))
                    }
                }
            }
        }
    }

    private fun updateProgress(progress: ImportProgress, itemNumber: Int, itemCount: Int) {
        _uiState.update { state ->
            if (state.import is ImportState.Active) {
                state.copy(import = ImportState.Active(progress, itemNumber, itemCount))
            } else {
                state
            }
        }
    }

    private suspend fun commitImport(staged: List<MediaAsset>): Boolean {
        val clipIds = staged.map { UUID.randomUUID().toString() }
        val updated = (_uiState.value.project ?: EditorProject()).appendImported(staged, clipIds)
        try {
            saveMutex.withLock {
                withContext(Dispatchers.IO) { app.library.saveProject(updated) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not save the imported media", e)
            withContext(Dispatchers.IO) {
                staged.forEach { app.library.deleteAsset(it.id) }
            }
            _uiState.update { state ->
                state.copy(
                    import = ImportState.Failed("Couldn't save the imported videos. Please try again."),
                )
            }
            return false
        }
        // Adding media is a new baseline: earlier snapshots do not reference the
        // new assets, so they must not be restorable through undo.
        history.clear()
        _uiState.update { state ->
            state.copy(
                project = updated,
                selectedClipId = resolveSelection(state.selectedClipId, updated),
                import = ImportState.Idle,
                saveFailed = false,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
            )
        }
        return true
    }

    fun cancelImport() {
        importJob?.cancel()
        importJob = null
        _uiState.update { state ->
            if (state.import is ImportState.Active) state.copy(import = ImportState.Idle) else state
        }
    }

    fun dismissImportError() {
        _uiState.update { state ->
            if (state.import is ImportState.Failed) state.copy(import = ImportState.Idle) else state
        }
    }

    fun selectClip(clipId: String) {
        _uiState.update { state ->
            val project = state.project
            if (project != null && project.clips.any { it.id == clipId }) {
                state.copy(selectedClipId = clipId)
            } else {
                state
            }
        }
    }

    fun trimClip(clipId: String, sourceInMs: Long, sourceOutMs: Long) {
        applyEdit { project -> project.trimClip(clipId, sourceInMs, sourceOutMs) }
    }

    fun reorderClip(fromIndex: Int, toIndex: Int) {
        applyEdit { project -> project.moveClip(fromIndex, toIndex) }
    }

    /** Reverts the last trim or reorder and returns the restored project. */
    fun undo(): EditorProject? {
        val current = _uiState.value.project ?: return null
        val restored = history.undo(current) ?: return null
        applyRestored(restored)
        return restored
    }

    /** Reapplies the last undone trim or reorder and returns the restored project. */
    fun redo(): EditorProject? {
        val current = _uiState.value.project ?: return null
        val restored = history.redo(current) ?: return null
        applyRestored(restored)
        return restored
    }

    private fun applyEdit(transform: (EditorProject) -> EditorProject) {
        val current = _uiState.value.project ?: return
        val updated = transform(current)
        if (updated == current) return
        history.record(current)
        _uiState.update { state ->
            state.copy(
                project = updated,
                selectedClipId = resolveSelection(state.selectedClipId, updated),
                canUndo = history.canUndo,
                canRedo = history.canRedo,
            )
        }
        persist(updated)
    }

    private fun applyRestored(project: EditorProject) {
        _uiState.update { state ->
            state.copy(
                project = project,
                selectedClipId = resolveSelection(state.selectedClipId, project),
                canUndo = history.canUndo,
                canRedo = history.canRedo,
            )
        }
        persist(project)
    }

    private fun persist(project: EditorProject) {
        viewModelScope.launch {
            try {
                saveMutex.withLock {
                    withContext(Dispatchers.IO) { app.library.saveProject(project) }
                }
                _uiState.update { state ->
                    if (state.saveFailed) state.copy(saveFailed = false) else state
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Could not save project changes", e)
                _uiState.update { state ->
                    if (state.saveFailed) state else state.copy(saveFailed = true)
                }
            }
        }
    }

    private companion object {
        const val TAG = "EditorViewModel"
    }
}
