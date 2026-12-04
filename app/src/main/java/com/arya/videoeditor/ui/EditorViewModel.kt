package com.arya.videoeditor.ui

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arya.videoeditor.data.EditorAction
import com.arya.videoeditor.data.EditorProject
import com.arya.videoeditor.data.ObjectTrackingEngine
import com.arya.videoeditor.data.timelineToSourceTimeMs
import com.arya.videoeditor.data.VideoClip
import com.arya.videoeditor.data.reduceProject
import kotlinx.coroutines.CancellationException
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
    private val _isTracking = MutableStateFlow(false)
    val isTracking: StateFlow<Boolean> = _isTracking.asStateFlow()
    private val _trackingError = MutableStateFlow<String?>(null)
    val trackingError: StateFlow<String?> = _trackingError.asStateFlow()

    fun clearTrackingError() { _trackingError.value = null }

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
                    try {
                        runCatching {
                            getApplication<Application>().contentResolver.takePersistableUriPermission(
                                uri,
                                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                        val retriever = MediaMetadataRetriever()
                        val duration: Long
                        try {
                            retriever.setDataSource(getApplication<Application>(), uri)
                            duration = retriever.extractMetadata(
                                MediaMetadataRetriever.METADATA_KEY_DURATION
                            )?.toLongOrNull() ?: 0L
                        } finally {
                            retriever.release()
                        }
                        if (duration <= 0L) {
                            null
                        } else {
                            val name = getApplication<Application>().contentResolver
                                .query(
                                    uri,
                                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                                    null,
                                    null,
                                    null
                                )
                                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                                ?: "Video ${UUID.randomUUID().toString().take(4)}"
                            VideoClip(
                                sourceUri = uri.toString(),
                                displayName = name,
                                sourceDurationMs = duration
                            )
                        }
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            if (imported.isNotEmpty()) dispatch(EditorAction.ImportClips(imported))
        }
    }

    fun trackSelectedLayer() {
        if (_isTracking.value) return
        val snapshot = _project.value
        val layer = snapshot.layers.firstOrNull { it.id == snapshot.selectedLayerId } ?: return
        val position = timelineToSourceTimeMs(snapshot.clips, snapshot.playheadMs) ?: return
        val clip = position.clip
        val startTime = position.sourceTimeMs.coerceAtLeast(clip.trimStartMs)
        if (clip.trimEndMs <= startTime) return

        viewModelScope.launch {
            _isTracking.value = true
            _trackingError.value = null
            try {
                val samples = ObjectTrackingEngine.track(
                    context = getApplication<Application>(),
                    sourceUri = clip.sourceUri,
                    startSourceTimeMs = startTime,
                    endSourceTimeMs = clip.trimEndMs,
                    centerX = layer.normalizedX,
                    centerY = layer.normalizedY
                )
                if (samples.isNotEmpty()) {
                    dispatch(EditorAction.SetLayerTrackingSamples(layer.id, clip.id, samples))
                } else {
                    _trackingError.value = "No tracking frames could be read from this clip."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _trackingError.value = error.message?.takeIf { it.isNotBlank() }
                    ?: "Tracking failed. Check that the video is still accessible."
            } finally {
                _isTracking.value = false
            }
        }
    }

    fun updatePlayheadFromPlayer(timeMs: Long) {
        dispatch(EditorAction.SetPlayhead(timeMs), recordHistory = false)
    }
}
