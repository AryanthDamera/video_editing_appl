package com.arya.videoeditor.ui

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arya.videoeditor.data.EditorAction
import com.arya.videoeditor.data.EditorProject
import com.arya.videoeditor.data.VideoClip
import com.arya.videoeditor.data.reduceProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class EditorViewModel(application: Application) : AndroidViewModel(application) {
    private val _project = MutableStateFlow(EditorProject.empty())
    val project: StateFlow<EditorProject> = _project.asStateFlow()

    private val undoStack = ArrayDeque<EditorProject>()
    private val redoStack = ArrayDeque<EditorProject>()
    private val historyLimit = 50

    fun dispatch(action: EditorAction, recordHistory: Boolean = true) {
        val current = _project.value
        val updated = reduceProject(current, action)
        if (updated == current) return
        if (recordHistory) {
            undoStack.addLast(current)
            while (undoStack.size > historyLimit) undoStack.removeFirst()
            redoStack.clear()
        }
        _project.value = updated
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(_project.value)
        _project.value = undoStack.removeLast()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(_project.value)
        _project.value = redoStack.removeLast()
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun importVideos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val imported = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        runCatching {
                            getApplication<Application>().contentResolver.takePersistableUriPermission(
                                uri,
                                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(getApplication(), uri)
                            val duration = retriever.extractMetadata(
                                MediaMetadataRetriever.METADATA_KEY_DURATION
                            )?.toLongOrNull() ?: 0L
                            if (duration <= 0L) return@runCatching null
                            val name = getApplication<Application>().contentResolver
                                .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                                ?: "Video ${UUID.randomUUID().toString().take(4)}"
                            VideoClip(
                                sourceUri = uri.toString(),
                                displayName = name,
                                sourceDurationMs = duration
                            )
                        } finally {
                            retriever.release()
                        }
                    }.getOrNull()
                }
            }
            if (imported.isNotEmpty()) dispatch(EditorAction.ImportClips(imported))
        }
    }

    fun updatePlayheadFromPlayer(timeMs: Long) {
        dispatch(EditorAction.SetPlayhead(timeMs), recordHistory = false)
    }
}
