package com.arya.videoeditor.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.arya.videoeditor.data.EditorAction
import com.arya.videoeditor.data.EditorProject
import com.arya.videoeditor.data.OverlayLayer
import com.arya.videoeditor.data.OverlayType
import com.arya.videoeditor.data.ThumbnailCache
import com.arya.videoeditor.data.VideoClip
import com.arya.videoeditor.data.timelineStartForClip
import com.arya.videoeditor.data.timelineToSourceTimeMs
import com.arya.videoeditor.data.positionAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.abs
import kotlin.math.roundToInt

private val EditorBackground = Color(0xFF10110F)
private val Panel = Color(0xFF1B1D19)
private val PanelSoft = Color(0xFF252821)
private val Accent = Color(0xFFB8F36B)
private val MutedText = Color(0xFFAEB3A7)

@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(viewModel: EditorViewModel = viewModel()) {
    val project by viewModel.project.collectAsState()
    val currentProject by rememberUpdatedState(project)
    val trackingInProgress by viewModel.isTracking.collectAsState()
    val trackingError by viewModel.trackingError.collectAsState()
    val exporting by viewModel.isExporting.collectAsState()
    val exportStatus by viewModel.exportStatus.collectAsState()
    val exportError by viewModel.exportError.collectAsState()
    val saveStatus by viewModel.saveStatus.collectAsState()
    val context = LocalContext.current
    val primaryPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            setPauseAtEndOfMediaItems(false)
            preloadConfiguration = ExoPlayer.PreloadConfiguration(5_000_000L)
        }
    }
    val standbyPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            setPauseAtEndOfMediaItems(false)
            preloadConfiguration = ExoPlayer.PreloadConfiguration(5_000_000L)
        }
    }
    var activePlayer by remember(primaryPlayer) { mutableStateOf(primaryPlayer) }
    val player = activePlayer
    val currentActivePlayer by rememberUpdatedState(activePlayer)
    var playing by remember { mutableStateOf(false) }
    // Keep user intent separate from isPlaying, which is false during inter-item buffering.
    var playbackRequested by remember { mutableStateOf(false) }
    val currentPlaybackRequested by rememberUpdatedState(playbackRequested)
    // Record which editor interaction explicitly pauses playback. This is diagnostic only.
    val pausePlayback: (String) -> Unit = { source ->
        Log.d(
            "AryaEditorPlayback",
            "APP_PAUSE_REQUEST source=$source requested=$playbackRequested " +
                "state=${player.playbackState} index=${player.currentMediaItemIndex} " +
                "positionMs=${player.currentPosition} isPlaying=${player.isPlaying}"
        )
        playbackRequested = false
        player.pause()
        playing = false
    }
    var zoom by remember { mutableFloatStateOf(project.zoom) }
    var showTextDialog by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("Text") }
    var editingLayerId by remember { mutableStateOf<String?>(null) }
    var replacingImageLayerId by remember { mutableStateOf<String?>(null) }
    var showProjectManager by remember { mutableStateOf(false) }
    val savedProjects by viewModel.savedProjects.collectAsState()
    val timelineScroll = rememberScrollState()
    val timelineLanes = remember(project.layers) { buildOverlayLanes(project.layers) }
    // Adjacent split pieces from the same source are played as one continuous Media3 item.
    // This avoids decoder/item transitions at an edit point created by Split.
    val playbackSegments = remember(project.clips) { buildPlaybackSegments(project.clips) }
    // Keep the media playlist key independent of clip IDs so splitting a clip does not
    // unnecessarily reset/re-prepare an otherwise identical continuous source segment.
    val playbackMediaKey = remember(playbackSegments) {
        playbackSegments.map { segment ->
            PlaybackMediaKey(
                sourceUri = segment.sourceUri,
                sourceStartMs = segment.sourceStartMs,
                sourceEndMs = segment.sourceEndMs,
                isMuted = segment.clips.last().isMuted,
                volume = segment.clips.last().volume
            )
        }
    }
    // The polling coroutine lives for the lifetime of the player; always read the newest
    // segment mapping instead of the empty list captured when the editor first opened.
    val currentPlaybackSegments by rememberUpdatedState(playbackSegments)
    val thumbnailCache = remember(context) { ThumbnailCache(context) }
    val selectedClip = project.clips.firstOrNull { it.id == project.selectedClipId }
    val selectedLayer = project.layers.firstOrNull { it.id == project.selectedLayerId }
    val playheadVideoPosition = timelineToSourceTimeMs(project.clips, project.playheadMs)
    // With no explicit overlay/clip selection, editing follows the video clip under the playhead.
    val activeVideoClip = if (selectedLayer == null) selectedClip ?: playheadVideoPosition?.clip else null
    val canSplitActiveItem = when {
        selectedLayer != null -> project.playheadMs > selectedLayer.startTimelineMs &&
            project.playheadMs < selectedLayer.endTimelineMs
        activeVideoClip != null && playheadVideoPosition != null ->
            playheadVideoPosition.clip.id == activeVideoClip.id &&
                playheadVideoPosition.localTimeMs in 1 until playheadVideoPosition.clip.durationMs
        else -> false
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris -> viewModel.importVideos(uris) }
    val replacePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) viewModel.replaceSelectedVideo(uri) }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri -> if (uri != null) viewModel.exportProject(uri) }
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val selectedLayer = project.layers.firstOrNull { it.id == replacingImageLayerId && it.type == OverlayType.IMAGE }
            if (selectedLayer != null) {
                val displayName = context.contentResolver.query(
                    uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: "Image"
                viewModel.dispatch(EditorAction.ReplaceLayerImage(selectedLayer.id, uri.toString(), displayName))
            } else {
                viewModel.dispatch(EditorAction.AddImageLayer(UUID.randomUUID().toString(), uri.toString(), project.playheadMs))
            }
        }
    }

    DisposableEffect(primaryPlayer, standbyPlayer) {
        fun attemptPrewarmedHandoff() {
            if (!currentPlaybackRequested) return
            val outgoing = currentActivePlayer
            val incoming = if (outgoing === primaryPlayer) standbyPlayer else primaryPlayer
            val nextIndex = outgoing.currentMediaItemIndex
            if (nextIndex >= 0 &&
                incoming.currentMediaItemIndex == nextIndex &&
                incoming.playbackState == Player.STATE_READY
            ) {
                val segment = currentPlaybackSegments.getOrNull(nextIndex)
                val activeClip = segment?.clips?.firstOrNull()
                incoming.volume = if (activeClip?.isMuted == true) 0f else activeClip?.volume ?: 1f
                activePlayer = incoming
                incoming.play()
                outgoing.pause()
                val followingIndex = nextIndex + 1
                if (followingIndex < outgoing.mediaItemCount) {
                    outgoing.seekTo(followingIndex, 0L)
                    outgoing.prepare()
                }
                Log.d("AryaEditorPlayback", "PREWARMED_HANDOFF index=$nextIndex")
            }
        }

        fun listenerFor(source: ExoPlayer) = object : Player.Listener {
            private fun logPlaybackEvent(event: String) {
                Log.d(
                    "AryaEditorPlayback",
                    "$event state=${source.playbackState} index=${source.currentMediaItemIndex} " +
                        "positionMs=${source.currentPosition} bufferedMs=${source.bufferedPosition} " +
                        "playWhenReady=${source.playWhenReady} isPlaying=${source.isPlaying} " +
                        "isLoading=${source.isLoading} suppression=${source.playbackSuppressionReason}"
                )
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                logPlaybackEvent("MEDIA_TRANSITION reason=$reason uri=${mediaItem?.localConfiguration?.uri}")
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) attemptPrewarmedHandoff()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                logPlaybackEvent("PLAYBACK_STATE_CHANGED")
                attemptPrewarmedHandoff()
                if (currentActivePlayer === source && playbackState == Player.STATE_READY &&
                    currentPlaybackRequested && !source.playWhenReady
                ) source.play()
            }

            override fun onIsLoadingChanged(isLoading: Boolean) {
                logPlaybackEvent("IS_LOADING_CHANGED loading=$isLoading")
                attemptPrewarmedHandoff()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                logPlaybackEvent("PLAY_WHEN_READY_CHANGED value=$playWhenReady reason=$reason")
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                logPlaybackEvent("SUPPRESSION_CHANGED reason=$playbackSuppressionReason")
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.e("AryaEditorPlayback", "PLAYER_ERROR code=${error.errorCodeName} message=${error.message}", error)
            }
        }

        val primaryListener = listenerFor(primaryPlayer)
        val standbyListener = listenerFor(standbyPlayer)
        primaryPlayer.addListener(primaryListener)
        standbyPlayer.addListener(standbyListener)
        onDispose {
            primaryPlayer.removeListener(primaryListener)
            standbyPlayer.removeListener(standbyListener)
            primaryPlayer.release()
            standbyPlayer.release()
        }
    }

    LaunchedEffect(playbackMediaKey) {
        if (playbackSegments.isNotEmpty()) {
            val wasPlaying = playbackRequested || activePlayer.playWhenReady
            primaryPlayer.pause()
            standbyPlayer.pause()
            val items = buildPlaybackMediaItems(playbackSegments)
            activePlayer = primaryPlayer
            primaryPlayer.setMediaItems(items)
            seekPlayerToTimeline(primaryPlayer, playbackSegments, project.playheadMs)
            primaryPlayer.prepare()

            val nextIndex = playbackSegmentIndex(playbackSegments, project.playheadMs) + 1
            if (nextIndex in items.indices) {
                standbyPlayer.setMediaItems(items, nextIndex, 0L)
                standbyPlayer.prepare()
            } else {
                standbyPlayer.clearMediaItems()
            }
            if (wasPlaying) primaryPlayer.play()
        } else {
            primaryPlayer.pause()
            standbyPlayer.pause()
            primaryPlayer.clearMediaItems()
            standbyPlayer.clearMediaItems()
            activePlayer = primaryPlayer
            playbackRequested = false
            playing = false
        }
    }

    LaunchedEffect(player) {
        while (true) {
            // Show pause while buffering so the transport doesn't imply playback was cancelled.
            playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
            val activePlaybackSegments = currentPlaybackSegments
            if (player.mediaItemCount > 0 && player.currentMediaItemIndex in activePlaybackSegments.indices) {
                val segment = activePlaybackSegments[player.currentMediaItemIndex]
                val timelineMs = segment.startTimelineMs + player.currentPosition
                val activeClip = timelineToSourceTimeMs(currentProject.clips, timelineMs)?.clip
                    ?: segment.clips.last()
                player.volume = if (activeClip.isMuted) 0f else activeClip.volume
                // Publish the playhead only while playing and only after a meaningful movement.
                if (player.isPlaying &&
                    kotlin.math.abs(timelineMs - currentProject.playheadMs) >= 40L
                ) {
                    viewModel.updatePlayheadFromPlayer(timelineMs)
                }
            }
            delay(50L)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = EditorBackground) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp)) {
            TopBar(project.name, saveStatus, viewModel.canUndo(), viewModel.canRedo(), viewModel::undo, viewModel::redo, onProjects = { showProjectManager = true })
            PreviewPanel(
                modifier = Modifier.fillMaxWidth().weight(1f),
                player = player,
                hasVideo = project.clips.isNotEmpty(),
                isPlaying = playing,
                layers = project.layers.filter { it.isVisibleAt(project.playheadMs) }.map { layer ->
                    val sourcePosition = timelineToSourceTimeMs(project.clips, project.playheadMs)
                    val tracked = sourcePosition?.let { positionAt(layer, it.clip.id, it.sourceTimeMs) }
                    if (tracked != null) layer.copy(normalizedX = tracked.normalizedX, normalizedY = tracked.normalizedY) else layer
                },
                selectedLayerId = project.selectedLayerId,
                onSelectLayer = { viewModel.dispatch(EditorAction.SelectLayer(it), recordHistory = false) },
                onTransformLayer = { layer, x, y, scale, rotation ->
                    viewModel.dispatch(EditorAction.UpdateLayerTransform(layer.id, x, y, scale, rotation), recordHistory = true)
                },
                onTogglePlay = {
                    if (playbackRequested) {
                        pausePlayback("preview_play_pause_button")
                    } else {
                        playbackRequested = true
                        player.play()
                    }
                },
                onSeekRelative = { deltaMs ->
                    pausePlayback("preview_relative_seek")
                    val target = (project.playheadMs + deltaMs).coerceIn(0L, project.durationMs)
                    viewModel.updatePlayheadFromPlayer(target)
                    seekAndPreloadNext(player, if (player === primaryPlayer) standbyPlayer else primaryPlayer, playbackSegments, target)
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(formatTime(project.playheadMs), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (exportStatus != null) Text(exportStatus!!, color = Accent, fontSize = 10.sp, maxLines = 1)
                    if (exportError != null) Text(exportError!!, color = Color(0xFFFF8A80), fontSize = 10.sp, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { exportLauncher.launch("AryaEditor.mp4") },
                        enabled = project.clips.isNotEmpty() && !exporting,
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black)
                    ) { Text(if (exporting) "Exporting…" else "Export") }
                }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp), horizontalArrangement = Arrangement.End) {
                Text(
                    text = when {
                        selectedLayer != null -> "SELECTED ${selectedLayer.type.name} LAYER"
                        activeVideoClip != null -> "ACTIVE VIDEO  •  DRAG YELLOW EDGE HANDLES TO TRIM"
                        else -> "PLAYHEAD HAS NO VIDEO CLIP"
                    },
                    color = if (selectedLayer != null || activeVideoClip != null) Accent else MutedText,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.35.sp
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                TimelineTrackLabels(
                    lanes = timelineLanes,
                    onAddText = { textDraft = "Text"; showTextDialog = true },
                    onAddImage = { replacingImageLayerId = null; imagePicker.launch(arrayOf("image/*")) },
                    onAddVideo = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                    canAddOverlay = project.durationMs > 0L
                )
                Column(modifier = Modifier.weight(1f)) {
                    TimelinePanel(
                        project = project,
                        lanes = timelineLanes,
                        thumbnailCache = thumbnailCache,
                        zoom = zoom,
                        scroll = timelineScroll,
                        selectedLayerId = project.selectedLayerId,
                        onZoomChange = {
                            zoom = it.coerceIn(20f, 160f)
                            viewModel.dispatch(EditorAction.SetZoom(zoom), recordHistory = false)
                        },
                        onSelect = {
                            pausePlayback("timeline_select_video_clip")
                            viewModel.dispatch(EditorAction.SelectClip(it), recordHistory = false)
                        },
                        onMove = { from, to ->
                            pausePlayback("timeline_reorder_video_clip")
                            val safeTarget = to.coerceIn(0, (project.clips.size - 1).coerceAtLeast(0))
                            viewModel.dispatch(EditorAction.MoveClip(from, safeTarget))
                        },
                        onTrim = { clip, start, end ->
                            pausePlayback("timeline_trim_video_clip")
                            viewModel.dispatch(EditorAction.TrimClip(clip.id, start, end))
                        },
                        onSelectLayer = {
                            pausePlayback("timeline_select_overlay")
                            viewModel.dispatch(EditorAction.SelectLayer(it), recordHistory = false)
                        },
                        onMoveLayer = { id, start ->
                            pausePlayback("timeline_move_overlay")
                            viewModel.dispatch(EditorAction.MoveLayer(id, start))
                        },
                        onTrimLayer = { id, start, end ->
                            pausePlayback("timeline_trim_overlay")
                            viewModel.dispatch(EditorAction.TrimLayer(id, start, end))
                        },
                        onSeek = { time ->
                            // Manual timeline scrubbing always takes control from playback.
                            // Pause first so the player cannot advance over the user's seek.
                            pausePlayback("timeline_scrub")
                            viewModel.updatePlayheadFromPlayer(time)
                            seekAndPreloadNext(player, if (player === primaryPlayer) standbyPlayer else primaryPlayer, playbackSegments, time)
                        }
                    )
                }
            }
            ClipActions(
                hasSelection = activeVideoClip != null || selectedLayer != null,
                canSplit = canSplitActiveItem,
                onAdd = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                onSplit = {
                    // Stop the 50 ms playback/playhead update loop before changing the
                    // timeline. Splitting does not need a player re-prepare because adjacent
                    // pieces are kept in one playback segment.
                    pausePlayback("split_action")
                    if (selectedLayer != null) {
                        viewModel.dispatch(EditorAction.SplitSelectedLayer(UUID.randomUUID().toString()))
                    } else if (activeVideoClip != null) {
                        // SplitAtPlayhead resolves the clip from the playhead itself and
                        // selects the right-hand result, so a separate SelectClip dispatch
                        // would only cause an unnecessary extra recomposition.
                        viewModel.dispatch(EditorAction.SplitAtPlayhead(UUID.randomUUID().toString()))
                    }
                },
                onDelete = {
                    if (selectedLayer != null) {
                        viewModel.dispatch(EditorAction.DeleteSelectedLayer)
                    } else if (activeVideoClip != null) {
                        if (project.selectedClipId != activeVideoClip.id) {
                            viewModel.dispatch(EditorAction.SelectClip(activeVideoClip.id), recordHistory = false)
                        }
                        viewModel.dispatch(EditorAction.DeleteSelectedClip)
                    }
                },
                onDuplicate = {
                    if (selectedLayer != null) {
                        viewModel.dispatch(EditorAction.DuplicateSelectedLayer(UUID.randomUUID().toString()))
                    } else if (activeVideoClip != null) {
                        if (project.selectedClipId != activeVideoClip.id) {
                            viewModel.dispatch(EditorAction.SelectClip(activeVideoClip.id), recordHistory = false)
                        }
                        viewModel.dispatch(EditorAction.DuplicateSelectedClip(UUID.randomUUID().toString()))
                    }
                },
                onReplace = {
                    if (selectedLayer != null) {
                        when (selectedLayer.type) {
                            OverlayType.IMAGE -> {
                                replacingImageLayerId = selectedLayer.id
                                imagePicker.launch(arrayOf("image/*"))
                            }
                            OverlayType.TEXT -> {
                                editingLayerId = selectedLayer.id
                                textDraft = selectedLayer.text
                                showTextDialog = true
                            }
                        }
                    } else if (activeVideoClip != null) {
                        if (project.selectedClipId != activeVideoClip.id) {
                            viewModel.dispatch(EditorAction.SelectClip(activeVideoClip.id), recordHistory = false)
                        }
                        replacePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }
                },
                replaceLabel = if (selectedLayer?.type == OverlayType.TEXT) "Edit" else "Replace"
            )
        }
    }
    if (showProjectManager) {
        ProjectManagerDialog(
            projects = savedProjects,
            activeProjectId = project.id,
            onDismiss = { showProjectManager = false },
            onCreate = { name -> viewModel.createProject(name); showProjectManager = false },
            onOpen = { id -> viewModel.openProject(id); showProjectManager = false },
            onRename = viewModel::renameProject,
            onDelete = viewModel::deleteProject
        )
    }
    if (showTextDialog) {
        AlertDialog(
            onDismissRequest = { showTextDialog = false; editingLayerId = null },
            title = { Text(if (editingLayerId == null) "Add text overlay" else "Replace text overlay") },
            text = {
                OutlinedTextField(
                    value = textDraft,
                    onValueChange = { textDraft = it },
                    label = { Text("Text") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val editingId = editingLayerId
                    if (editingId != null) {
                        viewModel.dispatch(EditorAction.UpdateLayerText(editingId, textDraft))
                    } else if (project.durationMs > 0L) {
                        viewModel.dispatch(EditorAction.AddTextLayer(UUID.randomUUID().toString(), textDraft, project.playheadMs))
                    }
                    editingLayerId = null
                    showTextDialog = false
                }) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false; editingLayerId = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ProjectManagerDialog(
    projects: List<EditorProject>,
    activeProjectId: String,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
    onOpen: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit
) {
    var newName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<EditorProject?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<EditorProject?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your projects") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(48) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("New project name") }
                    )
                    TextButton(onClick = {
                        onCreate(newName.ifBlank { "Untitled project" })
                        newName = ""
                    }) { Text("Create") }
                }
                Spacer(Modifier.height(10.dp))
                if (projects.isEmpty()) {
                    Text("No saved projects yet.", color = MutedText)
                } else {
                    Column(modifier = Modifier.height(280.dp).verticalScroll(rememberScrollState())) {
                        projects.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${item.clips.size} clips • ${formatTime(item.durationMs)}",
                                        color = MutedText,
                                        fontSize = 11.sp
                                    )
                                    if (item.id == activeProjectId) {
                                        Text("CURRENT PROJECT", color = Accent, fontSize = 9.sp)
                                    }
                                }
                                TextButton(onClick = { onOpen(item.id) }, enabled = item.id != activeProjectId) {
                                    Text("Open")
                                }
                                TextButton(onClick = {
                                    renameTarget = item
                                    renameDraft = item.name
                                }) { Text("Rename") }
                                TextButton(onClick = { deleteTarget = item }) { Text("Delete", color = Color(0xFFFF8A80)) }
                            }
                            androidx.compose.material3.HorizontalDivider(color = PanelSoft)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename project") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it.take(48) },
                    singleLine = true,
                    label = { Text("Project name") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRename(target.id, renameDraft)
                    renameTarget = null
                }, enabled = renameDraft.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete project?") },
            text = { Text("'${target.name}' and its edit timeline will be deleted from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(target.id)
                    deleteTarget = null
                }) { Text("Delete", color = Color(0xFFFF8A80)) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TopBar(
    projectName: String,
    saveStatus: String,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onProjects: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 3.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("ARYA", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
            Text(projectName, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(saveStatus, color = MutedText, fontSize = 9.sp, maxLines = 1)
        }
        TextButton(onClick = onProjects) { Text("Projects", color = Accent, fontSize = 12.sp) }
        IconButton(onClick = onUndo, enabled = canUndo) {
            Text("↶", color = if (canUndo) Color.White else MutedText, fontSize = 25.sp)
        }
        IconButton(onClick = onRedo, enabled = canRedo) {
            Text("↷", color = if (canRedo) Color.White else MutedText, fontSize = 25.sp)
        }
    }
}

@Composable
private fun PreviewPanel(
    modifier: Modifier = Modifier,
    player: ExoPlayer,
    hasVideo: Boolean,
    isPlaying: Boolean,
    layers: List<OverlayLayer>,
    selectedLayerId: String?,
    onSelectLayer: (String) -> Unit,
    onTransformLayer: (OverlayLayer, Float, Float, Float, Float) -> Unit,
    onTogglePlay: () -> Unit,
    onSeekRelative: (Long) -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        // Keep gesture preview state local to the preview; don't dispatch project/history
        // updates on every pointer event.
        var gesturePreviewActive by remember(selectedLayerId) { mutableStateOf(false) }
        var gesturePreviewX by remember(selectedLayerId) { mutableFloatStateOf(0.5f) }
        var gesturePreviewY by remember(selectedLayerId) { mutableFloatStateOf(0.5f) }
        var gesturePreviewScale by remember(selectedLayerId) { mutableFloatStateOf(1f) }
        var gesturePreviewRotation by remember(selectedLayerId) { mutableFloatStateOf(0f) }
        val latestLayers by rememberUpdatedState(layers)
        // Keep the final gesture transform visible until the committed project state catches up.
        // This avoids briefly rendering the old position between pointer-up and StateFlow recomposition.
        LaunchedEffect(layers, selectedLayerId) {
            if (gesturePreviewActive) {
                val committed = layers.firstOrNull { it.id == selectedLayerId }
                if (committed == null ||
                    (abs(committed.normalizedX - gesturePreviewX) < 0.0001f &&
                     abs(committed.normalizedY - gesturePreviewY) < 0.0001f &&
                     abs(committed.scale - gesturePreviewScale) < 0.0001f &&
                     abs(committed.rotationDegrees - gesturePreviewRotation) < 0.0001f)
                ) {
                    gesturePreviewActive = false
                }
            }
        }
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.Black)
                .pointerInput(selectedLayerId) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val target = latestLayers.firstOrNull { it.id == selectedLayerId }
                        if (target == null) {
                            do {
                                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                        } else {
                            var x = target.normalizedX
                            var y = target.normalizedY
                            var scale = target.scale
                            var rotation = target.rotationDegrees
                            gesturePreviewX = x
                            gesturePreviewY = y
                            gesturePreviewScale = scale
                            gesturePreviewRotation = rotation
                            gesturePreviewActive = true
                            var changed = false
                            var pressed: Boolean
                            do {
                                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                val pointers = event.changes.filter { it.pressed }
                                pressed = pointers.isNotEmpty()
                                if (pointers.isNotEmpty()) {
                                    val oldCx = pointers.map { it.previousPosition.x }.average().toFloat()
                                    val oldCy = pointers.map { it.previousPosition.y }.average().toFloat()
                                    val cx = pointers.map { it.position.x }.average().toFloat()
                                    val cy = pointers.map { it.position.y }.average().toFloat()
                                    val dx = cx - oldCx
                                    val dy = cy - oldCy
                                    var zoomFactor = 1f
                                    var angleDelta = 0f
                                    if (pointers.size >= 2) {
                                        val p0 = pointers[0]
                                        val p1 = pointers[1]
                                        val oldDx = p1.previousPosition.x - p0.previousPosition.x
                                        val oldDy = p1.previousPosition.y - p0.previousPosition.y
                                        val newDx = p1.position.x - p0.position.x
                                        val newDy = p1.position.y - p0.position.y
                                        val oldDistance = hypot(oldDx, oldDy)
                                        val newDistance = hypot(newDx, newDy)
                                        if (oldDistance > 1f && newDistance > 1f) {
                                            zoomFactor = newDistance / oldDistance
                                            var angle = atan2(newDy, newDx) - atan2(oldDy, oldDx)
                                            while (angle > Math.PI.toFloat()) angle -= 2f * Math.PI.toFloat()
                                            while (angle < -Math.PI.toFloat()) angle += 2f * Math.PI.toFloat()
                                            angleDelta = Math.toDegrees(angle.toDouble()).toFloat()
                                        }
                                    }
                                    val hasPositionChange = dx != 0f || dy != 0f
                                    val hasTwoFingerChange = pointers.size >= 2 &&
                                        (zoomFactor != 1f || angleDelta != 0f)
                                    if (hasPositionChange || hasTwoFingerChange) {
                                        // One finger moves the selected layer. With two fingers,
                                        // centroid movement also repositions while distance/angle
                                        // changes resize and rotate it.
                                        x = (x + dx / size.width).coerceIn(0f, 1f)
                                        y = (y + dy / size.height).coerceIn(0f, 1f)
                                        if (pointers.size >= 2) {
                                            scale = (scale * zoomFactor).coerceIn(0.05f, 10f)
                                            rotation = (rotation + angleDelta).coerceIn(-180f, 180f)
                                        }
                                        // Keep gesture updates in the graphics layer so pointer
                                        // movement doesn't repeatedly re-layout overlay content.
                                        gesturePreviewX = x
                                        gesturePreviewY = y
                                        gesturePreviewScale = scale
                                        gesturePreviewRotation = rotation
                                        changed = true
                                        pointers.forEach { it.consume() }
                                    }
                                }
                            } while (pressed)
                            if (changed) {
                                onTransformLayer(target, x, y, scale, rotation)
                                // If the reducer has nothing new to commit, don't leave the
                                // temporary graphics-layer transform active.
                                if (abs(target.normalizedX - x) < 0.0001f &&
                                    abs(target.normalizedY - y) < 0.0001f &&
                                    abs(target.scale - scale) < 0.0001f &&
                                    abs(target.rotationDegrees - rotation) < 0.0001f
                                ) gesturePreviewActive = false
                            } else {
                                gesturePreviewActive = false
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (hasVideo) {
                AndroidView(
                    factory = { viewContext ->
                        PlayerView(viewContext).apply {
                            this.player = player
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            // Retain the last frame if an editor operation resets the player.
                            setKeepContentOnPlayerReset(true)
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                        }
                    },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("▶", color = Accent, fontSize = 36.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("Your next meme starts here", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Import one or more videos to begin", color = MutedText, fontSize = 12.sp)
                }
            }
            val previewWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
            val previewHeightPx = with(LocalDensity.current) { maxHeight.toPx() }
            layers.forEach { layer ->
                key(layer.id) {
                    var previewX by remember(layer.id) { mutableFloatStateOf(layer.normalizedX) }
                    var previewY by remember(layer.id) { mutableFloatStateOf(layer.normalizedY) }
                    var previewScale by remember(layer.id) { mutableFloatStateOf(layer.scale) }
                    var previewRotation by remember(layer.id) { mutableFloatStateOf(layer.rotationDegrees) }
                    val latestLayer by rememberUpdatedState(layer)
                    val latestSelectedLayerId by rememberUpdatedState(selectedLayerId)
                    val latestOnSelect by rememberUpdatedState(onSelectLayer)
                    val latestOnTransform by rememberUpdatedState(onTransformLayer)
                    LaunchedEffect(layer.normalizedX, layer.normalizedY, layer.scale, layer.rotationDegrees) {
                        previewX = layer.normalizedX
                        previewY = layer.normalizedY
                        previewScale = layer.scale
                        previewRotation = layer.rotationDegrees
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .graphicsLayer {
                                val useGesturePreview = selectedLayerId == layer.id && gesturePreviewActive
                                val x = if (useGesturePreview) gesturePreviewX else previewX
                                val y = if (useGesturePreview) gesturePreviewY else previewY
                                val scale = if (useGesturePreview) gesturePreviewScale else previewScale
                                val rotation = if (useGesturePreview) gesturePreviewRotation else previewRotation
                                translationX = (x - 0.5f) * previewWidthPx
                                translationY = (y - 0.5f) * previewHeightPx
                                scaleX = scale
                                scaleY = scale
                                rotationZ = rotation
                            }
                            .then(if (selectedLayerId == layer.id) Modifier.border(1.dp, Accent, RoundedCornerShape(4.dp)) else Modifier)
                            .sizeIn(minWidth = 112.dp, minHeight = 112.dp)
                            .pointerInput(layer.id) {
                                detectTapGestures(onTap = { onSelectLayer(layer.id) })
                            }
                    ) {
                        if (selectedLayerId == layer.id) {
                            Box(
                                Modifier.align(Alignment.TopStart)
                                    .offset(x = (-7).dp, y = (-7).dp)
                                    .size(14.dp)
                                    .background(Accent, androidx.compose.foundation.shape.CircleShape)
                                    .pointerInput(layer.id) {
                                        detectDragGestures(
                                            onDragEnd = { latestOnTransform(layer, previewX, previewY, previewScale, previewRotation) }
                                        ) { change, drag ->
                                            change.consume()
                                            previewScale = (previewScale * (1f + drag.x / 120f)).coerceIn(0.05f, 10f)
                                        }
                                    }
                            )
                            Box(
                                Modifier.align(Alignment.TopEnd)
                                    .offset(x = 7.dp, y = (-7).dp)
                                    .size(14.dp)
                                    .background(Accent, androidx.compose.foundation.shape.CircleShape)
                                    .pointerInput(layer.id) {
                                        detectDragGestures(
                                            onDragEnd = { latestOnTransform(layer, previewX, previewY, previewScale, previewRotation) }
                                        ) { change, drag ->
                                            change.consume()
                                            previewScale = (previewScale * (1f + drag.x / 120f)).coerceIn(0.05f, 10f)
                                        }
                                    }
                            )
                            Box(
                                Modifier.align(Alignment.TopCenter)
                                    .offset(y = (-25).dp)
                                    .size(14.dp)
                                    .background(Color.White, androidx.compose.foundation.shape.CircleShape)
                                    .pointerInput(layer.id) {
                                        detectDragGestures(
                                            onDragEnd = { latestOnTransform(layer, previewX, previewY, previewScale, previewRotation) }
                                        ) { change, drag ->
                                            change.consume()
                                            previewRotation = (previewRotation + drag.x * 0.8f).coerceIn(-180f, 180f)
                                        }
                                    }
                            )
                            Box(
                                Modifier.align(Alignment.BottomStart)
                                    .offset(x = (-7).dp, y = 7.dp)
                                    .size(14.dp)
                                    .background(Accent, androidx.compose.foundation.shape.CircleShape)
                                    .pointerInput(layer.id) {
                                        detectDragGestures(
                                            onDragEnd = { latestOnTransform(layer, previewX, previewY, previewScale, previewRotation) }
                                        ) { change, drag ->
                                            change.consume()
                                            previewScale = (previewScale * (1f - drag.x / 120f)).coerceIn(0.05f, 10f)
                                        }
                                    }
                            )
                            Box(
                                Modifier.align(Alignment.BottomEnd)
                                    .offset(x = 7.dp, y = 7.dp)
                                    .size(14.dp)
                                    .background(Accent, androidx.compose.foundation.shape.CircleShape)
                                    .pointerInput(layer.id) {
                                        detectDragGestures(
                                            onDragEnd = { latestOnTransform(layer, previewX, previewY, previewScale, previewRotation) }
                                        ) { change, drag ->
                                            change.consume()
                                            previewScale = (previewScale * (1f - drag.x / 120f)).coerceIn(0.05f, 10f)
                                        }
                                    }
                            )
                        }
                        if (layer.type == OverlayType.TEXT) {
                            Text(
                                text = layer.text,
                                color = Color(layer.colorArgb),
                                fontSize = layer.fontSizeSp.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp)
                            )
                        } else {
                            OverlayImage(layer)
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.TextButton(onClick = { onSeekRelative(-5_000L) }) {
                Text("− 5s", color = MutedText, fontSize = 12.sp)
            }
            IconButton(onClick = onTogglePlay, modifier = Modifier.size(48.dp)) {
                Text(if (isPlaying) "Ⅱ" else "▶", color = Accent, fontSize = 23.sp)
            }
            androidx.compose.material3.TextButton(onClick = { onSeekRelative(5_000L) }) {
                Text("+ 5s", color = MutedText, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun OverlayImage(layer: OverlayLayer) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, layer.imageUri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                layer.imageUri?.let { uri ->
                    context.contentResolver.openInputStream(Uri.parse(uri))?.use { stream -> BitmapFactory.decodeStream(stream) }
                }
            }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = "Overlay image",
            modifier = Modifier.size(width = 112.dp, height = 112.dp),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit
        )
    } else {
        Text("Image", color = Color.White, fontSize = 12.sp)
    }
}

private data class OverlayTimelineLane(val type: OverlayType, val layers: List<OverlayLayer>)

private fun buildOverlayLanes(layers: List<OverlayLayer>): List<OverlayTimelineLane> {
    val result = mutableListOf<OverlayTimelineLane>()
    listOf(OverlayType.TEXT, OverlayType.IMAGE).forEach { type ->
        val typedLayers = layers.filter { it.type == type }
            .sortedWith(compareBy<OverlayLayer> { it.startTimelineMs }.thenBy { it.endTimelineMs })
        val rows = mutableListOf<MutableList<OverlayLayer>>()
        val rowEndTimes = mutableListOf<Long>()
        typedLayers.forEach { layer ->
            val rowIndex = rowEndTimes.indexOfFirst { it <= layer.startTimelineMs }
            if (rowIndex < 0) {
                rows += mutableListOf(layer)
                rowEndTimes += layer.endTimelineMs
            } else {
                rows[rowIndex] += layer
                rowEndTimes[rowIndex] = layer.endTimelineMs
            }
        }
        if (rows.isEmpty()) rows += mutableListOf<OverlayLayer>()
        rows.forEach { result += OverlayTimelineLane(type, it.toList()) }
    }
    return result
}

@Composable
private fun TimelineTrackLabels(
    lanes: List<OverlayTimelineLane>,
    onAddText: () -> Unit,
    onAddImage: () -> Unit,
    onAddVideo: () -> Unit,
    canAddOverlay: Boolean
) {
    Column(
        modifier = Modifier.width(62.dp)
            .height(32.dp + 38.dp * lanes.size + 82.dp)
            .clip(RoundedCornerShape(topStart = 9.dp, bottomStart = 9.dp))
            .background(Panel)
    ) {
        Box(Modifier.fillMaxWidth().height(32.dp).background(PanelSoft), contentAlignment = Alignment.Center) {
            Text("TRACKS", color = MutedText, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
        }
        lanes.forEach { lane ->
            val isText = lane.type == OverlayType.TEXT
            Row(
                modifier = Modifier.fillMaxWidth().height(38.dp).padding(start = 5.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(if (isText) "TEXT" else "IMAGE", color = MutedText, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = if (isText) onAddText else onAddImage, enabled = canAddOverlay, modifier = Modifier.size(28.dp)) {
                    Text("+", color = Accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().height(82.dp).padding(start = 5.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("VIDEO", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onAddVideo, modifier = Modifier.size(28.dp)) {
                Text("+", color = Accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TimelinePanel(
    project: EditorProject,
    lanes: List<OverlayTimelineLane>,
    thumbnailCache: ThumbnailCache,
    zoom: Float,
    scroll: ScrollState,
    selectedLayerId: String?,
    onZoomChange: (Float) -> Unit,
    onSelect: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onTrim: (VideoClip, Long, Long) -> Unit,
    onSelectLayer: (String) -> Unit,
    onMoveLayer: (String, Long) -> Unit,
    onTrimLayer: (String, Long, Long) -> Unit,
    onSeek: (Long) -> Unit
) {
    val density = LocalDensity.current
    val latestOnSeek by rememberUpdatedState(onSeek)
    var autoScrolling by remember { mutableStateOf(false) }
    val transformState = rememberTransformableState { zoomChange, _, _ ->
        onZoomChange(zoom * zoomChange)
    }
    val contentSeconds = (project.durationMs / 1000f).coerceAtLeast(5f)
    val timelineWidth = (contentSeconds * zoom).coerceAtLeast(320f).dp
    val visibleLanes = lanes
    val laneHeight = 38.dp
    val timelineHeight = 32.dp + laneHeight * visibleLanes.size + 82.dp

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().height(timelineHeight)
            .clip(RoundedCornerShape(9.dp)).background(Panel)
            .transformable(state = transformState, canPan = { false })
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }
        LaunchedEffect(project.playheadMs, viewportWidthPx, zoom) {
            if (project.durationMs > 0L && !scroll.isScrollInProgress) {
                val target = (project.playheadMs / 1000f * zoom * density.density)
                    .roundToInt().coerceIn(0, scroll.maxValue)
                if (kotlin.math.abs(target - scroll.value) > 3) {
                    autoScrolling = true
                    try {
                        scroll.animateScrollTo(target, animationSpec = tween(durationMillis = 50, easing = LinearEasing))
                    } finally {
                        autoScrolling = false
                    }
                }
            }
        }
        LaunchedEffect(scroll, viewportWidthPx, zoom, project.durationMs) {
            snapshotFlow { scroll.isScrollInProgress to scroll.value }.collect { (scrolling, offsetPx) ->
                if (scrolling && !autoScrolling && project.durationMs > 0L) {
                    val centerTime = ((offsetPx / (zoom * density.density)) * 1000f).toLong()
                    latestOnSeek(centerTime.coerceIn(0L, project.durationMs))
                }
            }
        }

        val viewportWidth = maxWidth
        Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.horizontalScroll(scroll)
                    .width(timelineWidth + viewportWidth)
                    .padding(horizontal = viewportWidth / 2f)
                    .fillMaxHeight()
            ) {
                TimelineRuler(durationMs = project.durationMs, width = timelineWidth, zoom = zoom)

                visibleLanes.forEachIndexed { laneIndex, lane ->
                    Box(
                        modifier = Modifier.width(timelineWidth).height(laneHeight)
                            .background(if (laneIndex % 2 == 0) Color(0xFF20231D) else Color(0xFF1B1E19))
                    ) {
                        lane.layers.forEach { layer ->
                            key(layer.id) {
                            var previewStart by remember(layer.id) { mutableStateOf(layer.startTimelineMs) }
                            var previewEnd by remember(layer.id) { mutableStateOf(layer.endTimelineMs) }
                            LaunchedEffect(layer.startTimelineMs, layer.endTimelineMs) {
                                previewStart = layer.startTimelineMs
                                previewEnd = layer.endTimelineMs
                            }
                            val left = (previewStart / 1000f * zoom).dp
                            val width = ((previewEnd - previewStart) / 1000f * zoom).coerceAtLeast(42f).dp
                            Box(
                                modifier = Modifier.offset(x = left, y = 3.dp)
                                    .width(width).height(32.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (selectedLayerId == layer.id) Accent else Color(0xFF58634A))
                                    .border(
                                        if (selectedLayerId == layer.id) 2.dp else 0.dp,
                                        if (selectedLayerId == layer.id) Color.White else Color.Transparent,
                                        RoundedCornerShape(5.dp)
                                    )
                                    .pointerInput(layer.id) {
                                        detectTapGestures(onTap = { onSelectLayer(layer.id) })
                                    }
                                    .pointerInput(layer.id, zoom, layer.startTimelineMs, layer.endTimelineMs) {
                                        var pendingStart = layer.startTimelineMs
                                        var totalDragPx = 0f
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { pendingStart = layer.startTimelineMs; totalDragPx = 0f; onSelectLayer(layer.id) },
                                            onDragEnd = {
                                                if (pendingStart != layer.startTimelineMs) onMoveLayer(layer.id, pendingStart)
                                            },
                                            onDragCancel = {
                                                pendingStart = layer.startTimelineMs
                                                previewStart = layer.startTimelineMs
                                                previewEnd = layer.endTimelineMs
                                            },
                                            onDrag = { change, drag ->
                                                change.consume()
                                                totalDragPx += drag.x
                                                pendingStart = (layer.startTimelineMs + (totalDragPx / (zoom * density.density) * 1000f).toLong())
                                                    .coerceIn(0L, (project.durationMs - layer.durationMs).coerceAtLeast(0L))
                                                val moveDelta = pendingStart - layer.startTimelineMs
                                                previewStart = pendingStart
                                                previewEnd = layer.endTimelineMs + moveDelta
                                            }
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    Modifier.align(Alignment.CenterStart).width(minOf(18.dp, width / 2f)).height(32.dp)
                                        .pointerInput(layer.id, zoom, layer.startTimelineMs, layer.endTimelineMs) {
                                            var pendingStart = layer.startTimelineMs
                                            var totalDragPx = 0f
                                            detectDragGestures(
                                                onDragStart = { pendingStart = layer.startTimelineMs; totalDragPx = 0f; onSelectLayer(layer.id) },
                                                onDragEnd = {
                                                    if (pendingStart != layer.startTimelineMs) onTrimLayer(layer.id, pendingStart, layer.endTimelineMs)
                                                },
                                                onDragCancel = { pendingStart = layer.startTimelineMs; previewStart = layer.startTimelineMs },
                                                onDrag = { change, drag ->
                                                    change.consume()
                                                    totalDragPx += drag.x
                                                    val minimumDuration = minOf(100L, layer.durationMs.coerceAtLeast(1L))
                                                    pendingStart = (layer.startTimelineMs + (totalDragPx / (zoom * density.density) * 1000f).toLong())
                                                        .coerceIn(0L, (layer.endTimelineMs - minimumDuration).coerceAtLeast(0L))
                                                    previewStart = pendingStart
                                                }
                                            )
                                        },
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Box(Modifier.width(7.dp).height(32.dp).background(Accent.copy(alpha = 0.95f)))
                                }
                                Box(
                                    Modifier.align(Alignment.CenterEnd).width(minOf(18.dp, width / 2f)).height(32.dp)
                                        .pointerInput(layer.id, zoom, layer.startTimelineMs, layer.endTimelineMs, project.durationMs) {
                                            var pendingEnd = layer.endTimelineMs
                                            var totalDragPx = 0f
                                            detectDragGestures(
                                                onDragStart = { pendingEnd = layer.endTimelineMs; totalDragPx = 0f; onSelectLayer(layer.id) },
                                                onDragEnd = {
                                                    if (pendingEnd != layer.endTimelineMs) onTrimLayer(layer.id, layer.startTimelineMs, pendingEnd)
                                                },
                                                onDragCancel = { pendingEnd = layer.endTimelineMs; previewEnd = layer.endTimelineMs },
                                                onDrag = { change, drag ->
                                                    change.consume()
                                                    totalDragPx += drag.x
                                                    val minimumDuration = minOf(100L, layer.durationMs.coerceAtLeast(1L))
                                                    pendingEnd = (layer.endTimelineMs + (totalDragPx / (zoom * density.density) * 1000f).toLong())
                                                        .coerceIn((layer.startTimelineMs + minimumDuration).coerceAtMost(project.durationMs), project.durationMs)
                                                    previewEnd = pendingEnd
                                                }
                                            )
                                        },
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Box(Modifier.width(7.dp).height(32.dp).background(Accent.copy(alpha = 0.95f)))
                                }
                                Text(
                                    (if (layer.type == OverlayType.TEXT) "T " else "▧ ") + layer.name,
                                    color = if (selectedLayerId == layer.id) Color.Black else Color.White,
                                    fontSize = 9.sp,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 9.dp)
                                )
                            }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.width(timelineWidth).height(82.dp)
                        .background(Color(0xFF1B1E19))
                        .pointerInput(project.durationMs, zoom, scroll.value) {
                            detectTapGestures { point ->
                                val pxPerSecond = zoom * density.density
                                val time = ((scroll.value + point.x - viewportWidthPx / 2f) / pxPerSecond * 1000f).toLong()
                                onSeek(time.coerceIn(0L, project.durationMs))
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    project.clips.forEachIndexed { index, clip ->
                        val clipWidth = (clip.durationMs / 1000f * zoom).coerceAtLeast(42f).dp
                        TimelineClipCard(
                            clip = clip,
                            index = index,
                            width = clipWidth,
                            selected = clip.id == project.selectedClipId,
                            thumbnailCache = thumbnailCache,
                            onSelect = { onSelect(clip.id) },
                            onMove = onMove,
                            onTrim = onTrim
                        )
                    }
                    if (project.clips.isEmpty()) {
                        Text("Import videos to build your timeline", color = MutedText, fontSize = 12.sp, modifier = Modifier.padding(16.dp))
                    }
                }
            }

            Box(
                modifier = Modifier.align(Alignment.TopCenter).width(2.dp).fillMaxHeight()
                    .background(Accent.copy(alpha = 0.95f))
            )
            Box(
                modifier = Modifier.align(Alignment.TopCenter).size(width = 12.dp, height = 9.dp)
                    .background(Accent, RoundedCornerShape(bottomStart = 3.dp, bottomEnd = 3.dp))
            )
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("PINCH TO ZOOM", color = MutedText, fontSize = 9.sp, letterSpacing = 1.sp)
        Spacer(Modifier.width(8.dp))
        Text("−", color = Color.White, fontSize = 16.sp)
        Slider(value = zoom, onValueChange = onZoomChange, valueRange = 20f..160f, modifier = Modifier.width(104.dp))
        Text("+", color = Color.White, fontSize = 16.sp)
    }
}

@Composable
private fun TimelineRuler(durationMs: Long, width: androidx.compose.ui.unit.Dp, zoom: Float) {
    Box(modifier = Modifier.width(width).height(32.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pxPerSecond = zoom * density
            val seconds = (durationMs / 1000L).toInt().coerceAtLeast(5)
            for (second in 0..seconds) {
                val x = second * pxPerSecond
                drawLine(
                    color = if (second % 5 == 0) Color(0xFF7D8574) else Color(0xFF42473E),
                    start = androidx.compose.ui.geometry.Offset(x, if (second % 5 == 0) 8.dp.toPx() else 17.dp.toPx()),
                    end = androidx.compose.ui.geometry.Offset(x, 27.dp.toPx()),
                    strokeWidth = if (second % 5 == 0) 1.5.dp.toPx() else 1.dp.toPx()
                )
            }
        }
        val labels = (0..(durationMs / 5000L).toInt().coerceAtLeast(1)).map { it * 5 }
        labels.forEach { second ->
            Text(
                text = "%02d:%02d".format(second / 60, second % 60),
                color = MutedText,
                fontSize = 9.sp,
                modifier = Modifier.offset(x = (second * zoom).dp + 4.dp, y = 0.dp)
            )
        }
    }
}

@Composable
private fun TimelineClipCard(
    clip: VideoClip,
    index: Int,
    width: androidx.compose.ui.unit.Dp,
    selected: Boolean,
    thumbnailCache: ThumbnailCache,
    onSelect: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onTrim: (VideoClip, Long, Long) -> Unit
) {
    val thumbnail by produceState<Bitmap?>(initialValue = null, clip.sourceUri) {
        value = thumbnailCache.get(clip.sourceUri)
    }
    val density = LocalDensity.current
    val widthPx = with(density) { width.toPx() }
    val latestOnTrim by rememberUpdatedState(onTrim)
    var dragDistance by remember(clip.id) { mutableFloatStateOf(0f) }
    var previewTrimStart by remember(clip.id) { mutableStateOf(clip.trimStartMs) }
    var previewTrimEnd by remember(clip.id) { mutableStateOf(clip.trimEndMs) }
    LaunchedEffect(clip.trimStartMs, clip.trimEndMs) {
        previewTrimStart = clip.trimStartMs
        previewTrimEnd = clip.trimEndMs
    }
    val leftHandleOffset = with(density) {
        (((previewTrimStart - clip.trimStartMs).toFloat() / clip.durationMs.coerceAtLeast(1L)) * widthPx).toDp()
    }
    val rightHandleOffset = with(density) {
        (((previewTrimEnd - clip.trimEndMs).toFloat() / clip.durationMs.coerceAtLeast(1L)) * widthPx).toDp()
    }

    Box(
        modifier = Modifier.width(width).height(78.dp).padding(horizontal = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) Accent else Color(0xFF41463B), RoundedCornerShape(8.dp))
            .background(PanelSoft)
            .pointerInput(clip.id) { detectTapGestures(onTap = { onSelect() }) },
        contentAlignment = Alignment.Center
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail!!.asImageBitmap(),
                contentDescription = "Video thumbnail",
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop
            )
        } else {
            Box(Modifier.fillMaxSize().background(Color(0xFF34392F)))
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.24f)))
        // Keep clip reordering in the center zone so it cannot steal trim-handle drags.
        Box(
            modifier = Modifier.align(Alignment.Center)
                .width((width - minOf(48.dp, width / 2f) * 2f).coerceAtLeast(0.dp))
                .height(78.dp)
                .pointerInput(clip.id, index, widthPx) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { dragDistance = 0f; onSelect() },
                        onDragEnd = { dragDistance = 0f },
                        onDragCancel = { dragDistance = 0f },
                        onDrag = { change, amount ->
                            change.consume()
                            dragDistance += amount.x
                            if (abs(dragDistance) > widthPx * 0.55f) {
                                val target = index + if (dragDistance > 0) 1 else -1
                                onMove(index, target)
                                dragDistance = 0f
                            }
                        }
                    )
                }
        )
        Text(
            text = clip.displayName,
            color = Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 8.dp, bottom = 6.dp)
        )
        if (selected) {
            Box(
                modifier = Modifier.align(Alignment.CenterStart).width(minOf(48.dp, width / 2f)).height(78.dp)
                    .pointerInput(clip.id, clip.trimStartMs, clip.trimEndMs, widthPx) {
                        var pendingStart = clip.trimStartMs
                        var totalDragPx = 0f
                        detectDragGestures(
                            onDragStart = { onSelect() },
                            onDragEnd = {
                                if (pendingStart != clip.trimStartMs) {
                                    latestOnTrim(clip, pendingStart, clip.trimEndMs)
                                }
                            },
                            onDragCancel = { pendingStart = clip.trimStartMs; previewTrimStart = clip.trimStartMs },
                            onDrag = { change, drag ->
                                change.consume()
                                totalDragPx += drag.x
                                val deltaMs = (totalDragPx / widthPx * clip.durationMs).toLong()
                                val minimumDurationMs = minOf(100L, clip.durationMs.coerceAtLeast(1L))
                                pendingStart = (clip.trimStartMs + deltaMs)
                                    .coerceIn(0L, (clip.trimEndMs - minimumDurationMs).coerceAtLeast(0L))
                                previewTrimStart = pendingStart
                            }
                        )
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    Modifier.padding(start = 1.dp).offset(x = leftHandleOffset).width(8.dp).height(38.dp)
                        .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
                        .background(Accent)
                )
            }
            Box(
                modifier = Modifier.align(Alignment.CenterEnd).width(minOf(48.dp, width / 2f)).height(78.dp)
                    .pointerInput(clip.id, clip.trimStartMs, clip.trimEndMs, widthPx) {
                        var pendingEnd = clip.trimEndMs
                        var totalDragPx = 0f
                        detectDragGestures(
                            onDragStart = { onSelect() },
                            onDragEnd = {
                                if (pendingEnd != clip.trimEndMs) {
                                    latestOnTrim(clip, clip.trimStartMs, pendingEnd)
                                }
                            },
                            onDragCancel = { pendingEnd = clip.trimEndMs; previewTrimEnd = clip.trimEndMs },
                            onDrag = { change, drag ->
                                change.consume()
                                totalDragPx += drag.x
                                val deltaMs = (totalDragPx / widthPx * clip.durationMs).toLong()
                                val minimumDurationMs = minOf(100L, clip.durationMs.coerceAtLeast(1L))
                                val maximumEnd = clip.sourceDurationMs.coerceAtLeast(clip.trimStartMs)
                                val minimumEnd = (clip.trimStartMs + minimumDurationMs).coerceAtMost(maximumEnd)
                                pendingEnd = (clip.trimEndMs + deltaMs)
                                    .coerceIn(minimumEnd, maximumEnd)
                                previewTrimEnd = pendingEnd
                            }
                        )
                    },
                contentAlignment = Alignment.CenterEnd
            ) {
                Box(
                    Modifier.padding(end = 1.dp).offset(x = rightHandleOffset).width(8.dp).height(38.dp)
                        .clip(RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp))
                        .background(Accent)
                )
            }
        }
    }
}

@Composable
private fun SelectedOverlayControls(
    layer: OverlayLayer?,
    onTextChange: (OverlayLayer, String) -> Unit,
    onSplit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onTrack: () -> Unit,
    isTracking: Boolean,
    trackingError: String?,
    canSplit: Boolean
) {
    if (layer == null) return
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp)).background(Panel).padding(10.dp)
    ) {
        if (layer.type == OverlayType.TEXT) {
            var draft by remember(layer.id, layer.text) { mutableStateOf(layer.text) }
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    draft = it
                    onTextChange(layer, it)
                },
                label = { Text("Overlay text") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Text("Image overlay", color = Color.White, fontSize = 12.sp)
        }
        Text(
            text = if (layer.trackingSamples.isNotEmpty()) "Tracking data: ${layer.trackingSamples.count { !it.lost }} points" else "Place this overlay over an object, then track it",
            color = MutedText,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 5.dp)
        )
        if (trackingError != null) {
            Text(
                text = "Tracking failed: $trackingError",
                color = Color(0xFFFF8A80),
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onTrack, enabled = !isTracking) {
                Text(if (isTracking) "Tracking…" else "Track object")
            }
            TextButton(onClick = onSplit, enabled = canSplit) { Text("Split") }
            TextButton(onClick = onDuplicate) { Text("Duplicate") }
            TextButton(onClick = onDelete) { Text("Delete", color = Color(0xFFFF8A80)) }
        }
    }
}

@Composable
private fun ClipActions(
    hasSelection: Boolean,
    canSplit: Boolean,
    onAdd: () -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
    onReplace: () -> Unit,
    replaceLabel: String = "Replace"
) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        ActionButton("＋", "Add", true, onAdd)
        ActionButton("✂", "Split", canSplit, onSplit)
        ActionButton("⇄", replaceLabel, hasSelection, onReplace)
        ActionButton("▣", "Copy", hasSelection, onDuplicate)
        ActionButton("⌫", "Delete", hasSelection, onDelete)
    }
}

@Composable
private fun ActionButton(symbol: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(42.dp)) {
            Text(symbol, color = if (enabled) Accent else MutedText.copy(alpha = 0.35f), fontSize = 21.sp)
        }
        Text(label, color = if (enabled) Color.White else MutedText.copy(alpha = 0.4f), fontSize = 10.sp)
    }
}

@Composable
private fun SelectedClipAudio(clip: VideoClip?, onChange: (VideoClip, Boolean, Float) -> Unit) {
    if (clip == null) return
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("CLIP AUDIO", color = MutedText, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
            Button(
                onClick = { onChange(clip, !clip.isMuted, clip.volume) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (clip.isMuted) Accent else PanelSoft,
                    contentColor = if (clip.isMuted) Color.Black else Color.White
                )
            ) {
                Text(if (clip.isMuted) "Muted" else "Sound on", fontSize = 11.sp)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Volume", color = Color.White, fontSize = 12.sp)
            Slider(
                value = clip.volume,
                onValueChange = { onChange(clip, clip.isMuted, it) },
                modifier = Modifier.weight(1f).padding(start = 10.dp)
            )
            Text("${(clip.volume * 100).roundToInt()}%", color = MutedText, fontSize = 11.sp)
        }
    }
}

private data class PlaybackMediaKey(
    val sourceUri: String,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val isMuted: Boolean,
    val volume: Float
)

private data class PlaybackSegment(
    val sourceUri: String,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val startTimelineMs: Long,
    val clips: List<VideoClip>
) {
    val durationMs: Long get() = sourceEndMs - sourceStartMs
}

private fun buildPlaybackSegments(clips: List<VideoClip>): List<PlaybackSegment> {
    val segments = mutableListOf<PlaybackSegment>()
    var timelineStartMs = 0L

    clips.forEach { clip ->
        val previous = segments.lastOrNull()
        val canJoinPrevious = previous?.let {
            it.sourceUri == clip.sourceUri &&
                it.sourceEndMs == clip.trimStartMs &&
                it.clips.last().isMuted == clip.isMuted &&
                it.clips.last().volume == clip.volume
        } == true

        if (canJoinPrevious && previous != null) {
            segments[segments.lastIndex] = previous.copy(
                sourceEndMs = clip.trimEndMs,
                clips = previous.clips + clip
            )
        } else {
            segments += PlaybackSegment(
                sourceUri = clip.sourceUri,
                sourceStartMs = clip.trimStartMs,
                sourceEndMs = clip.trimEndMs,
                startTimelineMs = timelineStartMs,
                clips = listOf(clip)
            )
        }
        timelineStartMs += clip.durationMs
    }
    return segments
}

private fun buildPlaybackMediaItems(segments: List<PlaybackSegment>): List<MediaItem> =
    segments.map { segment ->
        MediaItem.Builder()
            .setUri(Uri.parse(segment.sourceUri))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(segment.sourceStartMs)
                    .setEndPositionMs(segment.sourceEndMs)
                    .build()
            )
            .build()
    }

private fun playbackSegmentIndex(segments: List<PlaybackSegment>, timeMs: Long): Int =
    segments.indexOfFirst { timeMs >= it.startTimelineMs && timeMs < it.startTimelineMs + it.durationMs }
        .takeIf { it >= 0 } ?: if (timeMs >= segments.sumOf { it.durationMs }) segments.lastIndex else -1

private fun seekPlayerToTimeline(
    player: ExoPlayer,
    segments: List<PlaybackSegment>,
    timeMs: Long
) {
    val segmentIndex = playbackSegmentIndex(segments, timeMs)
    if (segmentIndex < 0) return
    val segment = segments[segmentIndex]
    val segmentPositionMs = (timeMs - segment.startTimelineMs).coerceIn(0L, segment.durationMs)
    player.seekTo(segmentIndex, segmentPositionMs)
}

private fun seekAndPreloadNext(
    active: ExoPlayer,
    standby: ExoPlayer,
    segments: List<PlaybackSegment>,
    timeMs: Long
) {
    val segmentIndex = playbackSegmentIndex(segments, timeMs)
    if (segmentIndex < 0) return
    seekPlayerToTimeline(active, segments, timeMs)
    val items = buildPlaybackMediaItems(segments)
    val nextIndex = segmentIndex + 1
    standby.pause()
    if (nextIndex in items.indices) {
        standby.setMediaItems(items, nextIndex, 0L)
        standby.prepare()
    } else {
        standby.clearMediaItems()
    }
}

private fun formatTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0L) / 1000L).toInt()
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}
