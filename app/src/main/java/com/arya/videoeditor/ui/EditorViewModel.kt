package com.arya.videoeditor.ui

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Effects
import androidx.media3.transformer.Transformer
import androidx.media3.effect.OverlayEffect
import com.arya.videoeditor.data.EditorAction
import com.arya.videoeditor.data.EditorProject
import com.arya.videoeditor.data.EditorProjectStorage
import com.arya.videoeditor.data.ObjectTrackingEngine
import com.arya.videoeditor.data.timelineToSourceTimeMs
import com.arya.videoeditor.data.timelineStartForClip
import com.arya.videoeditor.export.TimelineLayerCanvasOverlay
import com.arya.videoeditor.data.VideoClip
import com.arya.videoeditor.data.reduceProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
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
    private var trackingJob: Job? = null

    fun clearTrackingError() { _trackingError.value = null }

    fun cancelTracking() {
        trackingJob?.cancel()
        _trackingError.value = "Cancelling tracking…"
    }

    fun clearSelectedLayerTracking() {
        val layer = _project.value.layers.firstOrNull { it.id == _project.value.selectedLayerId } ?: return
        if (layer.trackingSamples.isEmpty()) return
        trackingJob?.cancel()
        dispatch(EditorAction.ClearLayerTracking(layer.id))
        _trackingError.value = null
    }
    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()
    private val _exportStatus = MutableStateFlow<String?>(null)
    val exportStatus: StateFlow<String?> = _exportStatus.asStateFlow()
    private val _exportError = MutableStateFlow<String?>(null)
    val exportError: StateFlow<String?> = _exportError.asStateFlow()
    private var activeTransformer: Transformer? = null
    private val projectStorage = EditorProjectStorage(application.filesDir)
    private val _saveStatus = MutableStateFlow("Restoring project…")
    val saveStatus: StateFlow<String> = _saveStatus.asStateFlow()

    private val _savedProjects = MutableStateFlow<List<EditorProject>>(emptyList())
    val savedProjects: StateFlow<List<EditorProject>> = _savedProjects.asStateFlow()

    init {
        viewModelScope.launch {
            val restoredData = withContext(Dispatchers.IO) {
                projectStorage.loadProjects() to projectStorage.load()
            }
            _savedProjects.value = restoredData.first
            val restored = restoredData.second
            if (_project.value.clips.isEmpty() && _project.value.revision == 0L && restored != null) {
                _project.value = restored
                if (restoredData.first.none { it.id == restored.id }) {
                    withContext(Dispatchers.IO) { projectStorage.saveProject(restored) }
                    refreshSavedProjects()
                }
                _saveStatus.value = "Project restored"
            } else {
                _saveStatus.value = "Autosave ready"
            }
            _project.collectLatest { snapshot ->
                delay(700L)
                val error = withContext(Dispatchers.IO) {
                    projectStorage.save(snapshot) ?: projectStorage.saveProject(snapshot)
                }
                _saveStatus.value = if (error == null) "Saved on this device" else "Save failed: $error"
                if (error == null) refreshSavedProjects()
            }
        }
    }

    private suspend fun refreshSavedProjects() {
        _savedProjects.value = withContext(Dispatchers.IO) { projectStorage.loadProjects() }
    }

    fun createProject(name: String = "Untitled project") {
        val cleanName = name.trim().take(48).ifBlank { "Untitled project" }
        val previous = _project.value
        val fresh = EditorProject.empty().copy(name = cleanName)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                projectStorage.saveProject(previous)
                projectStorage.save(fresh)
                projectStorage.saveProject(fresh)
            }
            undoStack.clear()
            redoStack.clear()
            _project.value = fresh
            refreshSavedProjects()
        }
    }

    fun openProject(id: String) {
        if (id == _project.value.id) return
        val previous = _project.value
        viewModelScope.launch {
            val selected = withContext(Dispatchers.IO) {
                projectStorage.saveProject(previous)
                projectStorage.loadProject(id)
            } ?: return@launch
            withContext(Dispatchers.IO) { projectStorage.save(selected) }
            undoStack.clear()
            redoStack.clear()
            _project.value = selected
            _saveStatus.value = "Opened project"
            refreshSavedProjects()
        }
    }

    fun renameProject(id: String, name: String) {
        val cleanName = name.trim().take(48)
        if (cleanName.isBlank()) return
        viewModelScope.launch {
            val existing = if (_project.value.id == id) _project.value
                else withContext(Dispatchers.IO) { projectStorage.loadProject(id) } ?: return@launch
            val renamed = existing.copy(name = cleanName)
            if (_project.value.id == id) _project.value = renamed
            withContext(Dispatchers.IO) {
                projectStorage.saveProject(renamed)
                if (_project.value.id == id) projectStorage.save(renamed)
            }
            refreshSavedProjects()
        }
    }

    fun deleteProject(id: String) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { projectStorage.deleteProject(id) }
            if (!deleted) return@launch
            if (_project.value.id == id) {
                val next = withContext(Dispatchers.IO) { projectStorage.loadProjects().firstOrNull() }
                    ?: EditorProject.empty()
                undoStack.clear()
                redoStack.clear()
                _project.value = next
                withContext(Dispatchers.IO) { projectStorage.save(next) }
            }
            refreshSavedProjects()
        }
    }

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

    fun replaceSelectedVideo(uri: Uri) {
        val selectedId = _project.value.selectedClipId ?: return
        viewModelScope.launch {
            val replacement = withContext(Dispatchers.IO) {
                runCatching {
                    runCatching {
                        getApplication<Application>().contentResolver.takePersistableUriPermission(
                            uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    val retriever = MediaMetadataRetriever()
                    val duration = try {
                        retriever.setDataSource(getApplication<Application>(), uri)
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    } finally {
                        retriever.release()
                    }
                    if (duration <= 0L) return@runCatching null
                    val name = getApplication<Application>().contentResolver
                        .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                        ?: "Replacement video"
                    VideoClip(sourceUri = uri.toString(), displayName = name, sourceDurationMs = duration)
                }.getOrNull()
            }
            if (replacement != null) dispatch(EditorAction.ReplaceClip(selectedId, replacement))
        }
    }

    fun trackSelectedLayer() {
        if (_isTracking.value) return
        val snapshot = _project.value
        val layer = snapshot.layers.firstOrNull { it.id == snapshot.selectedLayerId }
        if (layer == null) {
            _trackingError.value = "Select a text or image overlay first."
            return
        }
        if (!layer.isVisibleAt(snapshot.playheadMs)) {
            _trackingError.value = "Move the playhead inside the selected overlay's timeline range."
            return
        }
        val position = timelineToSourceTimeMs(snapshot.clips, snapshot.playheadMs)
        if (position == null) {
            _trackingError.value = "Move the playhead onto a video clip to start tracking."
            return
        }
        val clip = position.clip
        val startTime = position.sourceTimeMs.coerceAtLeast(clip.trimStartMs)
        if (clip.trimEndMs <= startTime) {
            _trackingError.value = "There is no remaining video after the playhead to track."
            return
        }

        trackingJob = viewModelScope.launch {
            _isTracking.value = true
            _trackingError.value = null
            try {
                val samples = ObjectTrackingEngine.track(
                    context = getApplication<Application>(),
                    sourceUri = clip.sourceUri,
                    startSourceTimeMs = startTime,
                    endSourceTimeMs = clip.trimEndMs,
                    centerX = layer.normalizedX,
                    centerY = layer.normalizedY,
                    boxWidth = (0.18f * layer.scale).coerceIn(0.08f, 0.5f),
                    boxHeight = (0.18f * layer.scale).coerceIn(0.08f, 0.5f)
                )
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (samples.isNotEmpty()) {
                    dispatch(EditorAction.SetLayerTrackingSamples(layer.id, clip.id, samples))
                } else {
                    _trackingError.value =
                        "No face or object was detected near the overlay center. Place the overlay center directly on a clearly visible target and try again."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val detail = error.message.orEmpty()
                _trackingError.value = if (
                    detail.contains("model", ignoreCase = true) ||
                    detail.contains("download", ignoreCase = true)
                ) {
                    "Google Play Services may still be downloading the object model. Connect to the internet, wait, then retry. Face tracking uses a bundled model."
                } else {
                    detail.takeIf { it.isNotBlank() }
                        ?: "Tracking failed. Check that the video is still accessible."
                }
            } finally {
                _isTracking.value = false
                trackingJob = null
            }
        }
    }


    @OptIn(UnstableApi::class)
    fun exportProject(destinationUri: Uri, previewWidthPx: Float, previewHeightPx: Float) {
        if (_isExporting.value) return
        if (previewWidthPx <= 0f || previewHeightPx <= 0f) {
            _exportError.value = "Preview is not ready. Reopen the editor and try exporting again."
            return
        }
        val snapshot = _project.value
        val clips = snapshot.clips
        if (clips.isEmpty()) {
            _exportError.value = "Add at least one video before exporting."
            return
        }

        _isExporting.value = true
        _exportError.value = null
        _exportStatus.value = "Preparing overlays…"
        val outputFile = File(
            getApplication<Application>().cacheDir,
            "arya-export-" + UUID.randomUUID() + ".mp4"
        )
        val context = getApplication<Application>()

        viewModelScope.launch {
            try {
                // Decode image overlays away from the UI thread before starting the GPU export.
                val editedItems = withContext(Dispatchers.IO) {
                    clips.mapIndexed { clipIndex, clip ->
                        val mediaItem = MediaItem.Builder()
                            .setUri(Uri.parse(clip.sourceUri))
                            .setClippingConfiguration(
                                MediaItem.ClippingConfiguration.Builder()
                                    .setStartPositionMs(clip.trimStartMs)
                                    .setEndPositionMs(clip.trimEndMs)
                                    .build()
                            )
                            .build()

                        val audioProcessors = mutableListOf<androidx.media3.common.audio.AudioProcessor>()
                        val removeAudio = clip.isMuted || clip.volume <= 0f
                        if (!removeAudio) {
                            val channelMixer = ChannelMixingAudioProcessor()
                            for (inputChannels in 1..6) {
                                channelMixer.putChannelMixingMatrix(
                                    ChannelMixingMatrix.createForConstantPower(inputChannels, 2)
                                        .scaleBy(clip.volume)
                                )
                            }
                            audioProcessors += ToInt16PcmAudioProcessor()
                            audioProcessors += channelMixer
                        }

                        val clipTimelineStartMs = timelineStartForClip(clips, clipIndex)
                        val clipTimelineEndMs = clipTimelineStartMs + clip.durationMs
                        val overlayLayers = snapshot.layers.filter { layer ->
                            layer.startTimelineMs < clipTimelineEndMs &&
                                layer.endTimelineMs > clipTimelineStartMs
                        }
                        val textureOverlays = overlayLayers.map { layer ->
                            TimelineLayerCanvasOverlay.create(
                                context = context,
                                layer = layer,
                                clip = clip,
                                clipTimelineStartMs = clipTimelineStartMs,
                                previewWidthPx = previewWidthPx,
                                previewHeightPx = previewHeightPx
                            )
                        }
                        val videoEffects = if (textureOverlays.isEmpty()) {
                            emptyList()
                        } else {
                            listOf(OverlayEffect(textureOverlays))
                        }

                        EditedMediaItem.Builder(mediaItem)
                            .setRemoveAudio(removeAudio)
                            .setEffects(Effects(audioProcessors, videoEffects))
                            .build()
                    }
                }

                val sequence = EditedMediaItemSequence.withAudioAndVideoFrom(editedItems)
                val composition = Composition.Builder(sequence).build()

                withContext(Dispatchers.Main) {
                    _exportStatus.value = "Rendering video and overlays…"
                    val listener = object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, result: ExportResult) {
                            _exportStatus.value = "Saving finished video…"
                            viewModelScope.launch(Dispatchers.IO) {
                                try {
                                    val output = context.contentResolver.openOutputStream(destinationUri, "w")
                                        ?: throw IllegalStateException("Could not open the selected save location.")
                                    output.use { stream ->
                                        FileInputStream(outputFile).use { input -> input.copyTo(stream) }
                                    }
                                    withContext(Dispatchers.Main) {
                                        _exportStatus.value = "Export complete. Video saved."
                                    }
                                } catch (error: Exception) {
                                    withContext(Dispatchers.Main) {
                                        _exportError.value = error.message
                                            ?: "Could not save the exported video."
                                        _exportStatus.value = null
                                    }
                                } finally {
                                    outputFile.delete()
                                    withContext(Dispatchers.Main) {
                                        activeTransformer = null
                                        _isExporting.value = false
                                    }
                                }
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            result: ExportResult,
                            exception: ExportException
                        ) {
                            outputFile.delete()
                            activeTransformer = null
                            _exportError.value = exception.message ?: "Video export failed."
                            _exportStatus.value = null
                            _isExporting.value = false
                        }
                    }

                    activeTransformer = Transformer.Builder(context).addListener(listener).build()
                    activeTransformer?.start(composition, outputFile.absolutePath)
                }
            } catch (error: Exception) {
                outputFile.delete()
                withContext(Dispatchers.Main) {
                    activeTransformer = null
                    _exportError.value = error.message ?: "Could not start video export."
                    _exportStatus.value = null
                    _isExporting.value = false
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun cancelExport() {
        activeTransformer?.cancel()
        activeTransformer = null
        _isExporting.value = false
        _exportStatus.value = null
    }

    fun updatePlayheadFromPlayer(timeMs: Long) {
        dispatch(EditorAction.SetPlayhead(timeMs), recordHistory = false)
    }
}
