package com.arya.videoeditor.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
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
import kotlin.math.abs
import kotlin.math.roundToInt

private val EditorBackground = Color(0xFF10110F)
private val Panel = Color(0xFF1B1D19)
private val PanelSoft = Color(0xFF252821)
private val Accent = Color(0xFFB8F36B)
private val MutedText = Color(0xFFAEB3A7)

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
    val player = remember(context) { ExoPlayer.Builder(context).build() }
    var playing by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(project.zoom) }
    var showTextDialog by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("Text") }
    var editingLayerId by remember { mutableStateOf<String?>(null) }
    var replacingImageLayerId by remember { mutableStateOf<String?>(null) }
    var showProjectManager by remember { mutableStateOf(false) }
    val savedProjects by viewModel.savedProjects.collectAsState()
    val timelineScroll = rememberScrollState()
    val thumbnailCache = remember(context) { ThumbnailCache(context) }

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

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    LaunchedEffect(project.clips.map { Triple(it.id, it.sourceUri, it.trimStartMs to it.trimEndMs) }) {
        if (project.clips.isNotEmpty()) {
            val wasPlaying = player.isPlaying
            val items = project.clips.map { clip ->
                MediaItem.Builder()
                    .setUri(Uri.parse(clip.sourceUri))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartMs)
                            .setEndPositionMs(clip.trimEndMs)
                            .build()
                    )
                    .build()
            }
            player.setMediaItems(items)
            player.prepare()
            val position = timelineToSourceTimeMs(project.clips, project.playheadMs)
            if (position != null) player.seekTo(position.clipIndex, position.localTimeMs)
            if (wasPlaying) player.play()
        } else {
            player.clearMediaItems()
            playing = false
        }
    }

    LaunchedEffect(player) {
        while (true) {
            playing = player.isPlaying
            if (player.mediaItemCount > 0 && player.currentMediaItemIndex in currentProject.clips.indices) {
                val index = player.currentMediaItemIndex
                val activeClip = currentProject.clips[index]
                player.volume = if (activeClip.isMuted) 0f else activeClip.volume
                val timelineMs = timelineStartForClip(currentProject.clips, index) + player.currentPosition
                viewModel.updatePlayheadFromPlayer(timelineMs)
            }
            delay(50L)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = EditorBackground) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            TopBar(project.name, viewModel.canUndo(), viewModel.canRedo(), viewModel::undo, viewModel::redo, onProjects = { showProjectManager = true })
            Text(
                text = saveStatus,
                color = MutedText,
                fontSize = 10.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
            )
            PreviewPanel(
                modifier = Modifier.fillMaxWidth(),
                player = player,
                hasVideo = project.clips.isNotEmpty(),
                isPlaying = playing,
                layers = project.layers.filter { it.isVisibleAt(project.playheadMs) }.map { layer ->
                    val sourcePosition = timelineToSourceTimeMs(project.clips, project.playheadMs)
                    val tracked = sourcePosition?.let {
                        positionAt(layer, it.clip.id, it.sourceTimeMs)
                    }
                    if (tracked != null) layer.copy(
                        normalizedX = tracked.normalizedX,
                        normalizedY = tracked.normalizedY
                    ) else layer
                },
                selectedLayerId = project.selectedLayerId,
                onSelectLayer = { viewModel.dispatch(EditorAction.SelectLayer(it), recordHistory = false) },
                onTransformLayer = { layer, x, y, scale, rotation ->
                    viewModel.dispatch(
                        EditorAction.UpdateLayerTransform(layer.id, x, y, scale, rotation),
                        recordHistory = false
                    )
                },
                onTogglePlay = { if (player.isPlaying) player.pause() else player.play() }
            )
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
            ) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("TIMELINE", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                Text(formatTime(project.playheadMs) + " / " + formatTime(project.durationMs), color = MutedText, fontSize = 12.sp)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = { exportLauncher.launch("AryaEditor.mp4") },
                    enabled = project.clips.isNotEmpty() && !exporting,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black)
                ) { Text(if (exporting) "Exporting…" else "Export MP4") }
            }
            if (exportStatus != null) {
                Text(exportStatus!!, color = Accent, fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp))
            }
            if (exportError != null) {
                Text(exportError!!, color = Color(0xFFFF8A80), fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp))
            }
            Spacer(Modifier.height(8.dp))
            Spacer(Modifier.height(16.dp))
            Text("OVERLAY TRACKS", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { textDraft = "Text"; showTextDialog = true },
                    enabled = project.durationMs > 0L,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black)
                ) { Text("＋ Text") }
                Button(
                    onClick = { replacingImageLayerId = null; imagePicker.launch(arrayOf("image/*")) },
                    enabled = project.durationMs > 0L,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = PanelSoft, contentColor = Color.White)
                ) { Text("＋ Image") }
            }
            OverlayTimelinePanel(
                lanes = project.overlayLanes,
                durationMs = project.durationMs,
                zoom = zoom,
                scroll = timelineScroll,
                selectedLayerId = project.selectedLayerId,
                onSelect = { viewModel.dispatch(EditorAction.SelectLayer(it), recordHistory = false) },
                onMove = { id, start -> viewModel.dispatch(EditorAction.MoveLayer(id, start)) },
                onTrim = { id, start, end -> viewModel.dispatch(EditorAction.TrimLayer(id, start, end)) }
            )
            TimelinePanel(
                project = project,
                thumbnailCache = thumbnailCache,
                zoom = zoom,
                scroll = timelineScroll,
                onZoomChange = {
                    zoom = it.coerceIn(20f, 160f)
                    viewModel.dispatch(EditorAction.SetZoom(zoom), recordHistory = false)
                },
                onSelect = { viewModel.dispatch(EditorAction.SelectClip(it), recordHistory = false) },
                onMove = { from, to ->
                    val safeTarget = to.coerceIn(0, (project.clips.size - 1).coerceAtLeast(0))
                    viewModel.dispatch(EditorAction.MoveClip(from, safeTarget))
                },
                onTrim = { clip, start, end -> viewModel.dispatch(EditorAction.TrimClip(clip.id, start, end)) },
                onSeek = { time ->
                    viewModel.updatePlayheadFromPlayer(time)
                    seekPlayerToTimeline(player, project, time)
                }
            )
            Spacer(Modifier.height(12.dp))
            val selectedOverlay = project.layers.firstOrNull { it.id == project.selectedLayerId }
            val selectedVideo = project.clips.firstOrNull { it.id == project.selectedClipId }
            }
            ClipActions(
                hasSelection = if (selectedOverlay != null) true else selectedVideo != null,
                canSplit = if (selectedOverlay != null) {
                    project.playheadMs > selectedOverlay.startTimelineMs && project.playheadMs < selectedOverlay.endTimelineMs
                } else {
                    timelineToSourceTimeMs(project.clips, project.playheadMs)?.let {
                        it.localTimeMs in 1 until it.clip.durationMs && it.clip.id == project.selectedClipId
                    } == true
                },
                onAdd = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                onSplit = {
                    if (selectedOverlay != null) viewModel.dispatch(EditorAction.SplitSelectedLayer(UUID.randomUUID().toString()))
                    else viewModel.dispatch(EditorAction.SplitAtPlayhead(UUID.randomUUID().toString()))
                },
                onDelete = {
                    if (selectedOverlay != null) viewModel.dispatch(EditorAction.DeleteSelectedLayer)
                    else viewModel.dispatch(EditorAction.DeleteSelectedClip)
                },
                onDuplicate = {
                    if (selectedOverlay != null) viewModel.dispatch(EditorAction.DuplicateSelectedLayer(UUID.randomUUID().toString()))
                    else viewModel.dispatch(EditorAction.DuplicateSelectedClip(UUID.randomUUID().toString()))
                },
                replaceLabel = when (selectedOverlay?.type) {
                    OverlayType.TEXT -> "Edit text"
                    OverlayType.IMAGE -> "Replace img"
                    else -> "Replace video"
                },
                onReplace = {
                    when (selectedOverlay?.type) {
                        OverlayType.IMAGE -> { replacingImageLayerId = selectedOverlay.id; imagePicker.launch(arrayOf("image/*")) }
                        OverlayType.TEXT -> {
                            editingLayerId = selectedOverlay.id
                            textDraft = selectedOverlay.text
                            showTextDialog = true
                        }
                        else -> replacePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }
                }
            )
            SelectedClipAudio(
                clip = project.clips.firstOrNull { it.id == project.selectedClipId },
                onChange = { clip, muted, volume ->
                    viewModel.dispatch(EditorAction.SetClipAudio(clip.id, muted, volume))
                }
            )
            SelectedOverlayControls(
                layer = project.layers.firstOrNull { it.id == project.selectedLayerId },
                onTextChange = { layer, text ->
                    viewModel.dispatch(EditorAction.UpdateLayerText(layer.id, text))
                },
                onSplit = { viewModel.dispatch(EditorAction.SplitSelectedLayer(UUID.randomUUID().toString())) },
                onDuplicate = { viewModel.dispatch(EditorAction.DuplicateSelectedLayer(UUID.randomUUID().toString())) },
                onDelete = { viewModel.dispatch(EditorAction.DeleteSelectedLayer) },
                onTrack = viewModel::trackSelectedLayer,
                isTracking = trackingInProgress,
                trackingError = trackingError,
                canSplit = project.layers.firstOrNull { it.id == project.selectedLayerId }?.let {
                    project.playheadMs > it.startTimelineMs && project.playheadMs < it.endTimelineMs
                } == true
            )
            Spacer(Modifier.height(28.dp))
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
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onProjects: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("ARYA", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
            Text(projectName, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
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
    onTogglePlay: () -> Unit
) {
    Column {
        BoxWithConstraints(
            modifier = modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            if (hasVideo) {
                AndroidView(
                    factory = { viewContext ->
                        PlayerView(viewContext).apply {
                            this.player = player
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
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
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset(
                            x = ((layer.normalizedX - 0.5f) * maxWidth.value).dp,
                            y = ((layer.normalizedY - 0.5f) * maxHeight.value).dp
                        )
                        .then(if (selectedLayerId == layer.id) Modifier.border(1.dp, Accent, RoundedCornerShape(4.dp)) else Modifier)
                        .pointerInput(layer.id, layer.normalizedX, layer.normalizedY, layer.scale, layer.rotationDegrees) {
                            var currentX = layer.normalizedX
                            var currentY = layer.normalizedY
                            var currentScale = layer.scale
                            var currentRotation = layer.rotationDegrees
                            detectTransformGestures { _, pan, zoomChange, rotationChange ->
                                if (selectedLayerId != layer.id) onSelectLayer(layer.id)
                                currentX = (currentX + pan.x / previewWidthPx).coerceIn(0f, 1f)
                                currentY = (currentY + pan.y / previewHeightPx).coerceIn(0f, 1f)
                                currentScale = (currentScale * zoomChange).coerceIn(0.25f, 4f)
                                currentRotation = (currentRotation + rotationChange).coerceIn(-180f, 180f)
                                onTransformLayer(layer, currentX, currentY, currentScale, currentRotation)
                            }
                        }
                        .pointerInput(layer.id) {
                            detectTapGestures(onTap = { onSelectLayer(layer.id) })
                        }
                ) {
                    if (layer.type == OverlayType.TEXT) {
                        Text(
                            text = layer.text,
                            color = Color(layer.colorArgb),
                            fontSize = (layer.fontSizeSp * layer.scale).sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.graphicsLayer(rotationZ = layer.rotationDegrees).padding(horizontal = 5.dp, vertical = 3.dp)
                        )
                    } else {
                        OverlayImage(layer)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.TextButton(onClick = { player.seekTo((player.currentPosition - 5_000L).coerceAtLeast(0L)) }) {
                Text("− 5s", color = MutedText, fontSize = 12.sp)
            }
            IconButton(onClick = onTogglePlay, modifier = Modifier.size(48.dp)) {
                Text(if (isPlaying) "Ⅱ" else "▶", color = Accent, fontSize = 23.sp)
            }
            androidx.compose.material3.TextButton(onClick = { player.seekTo(player.currentPosition + 5_000L) }) {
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
            modifier = Modifier.size(width = 112.dp * layer.scale, height = 112.dp * layer.scale)
                .graphicsLayer(rotationZ = layer.rotationDegrees),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit
        )
    } else {
        Text("Image", color = Color.White, fontSize = 12.sp)
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun TimelinePanel(
    project: EditorProject,
    thumbnailCache: ThumbnailCache,
    zoom: Float,
    scroll: ScrollState,
    onZoomChange: (Float) -> Unit,
    onSelect: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onTrim: (VideoClip, Long, Long) -> Unit,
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

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().height(118.dp).clip(RoundedCornerShape(14.dp)).background(Panel)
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
                // Programmatic playhead-follow animation must never seek the player.
                if (scrolling && !autoScrolling && project.durationMs > 0L) {
                    val centerTime = ((offsetPx / (zoom * density.density)) * 1000f).toLong()
                    latestOnSeek(centerTime.coerceIn(0L, project.durationMs))
                }
            }
        }
        val timelineViewportWidth = maxWidth
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.horizontalScroll(scroll).width(timelineWidth + timelineViewportWidth).fillMaxSize()
                    .padding(horizontal = timelineViewportWidth / 2f)
            ) {
                TimelineRuler(durationMs = project.durationMs, width = timelineWidth, zoom = zoom)
                Row(
                    modifier = Modifier.width(timelineWidth).height(88.dp).pointerInput(project.durationMs, zoom, scroll.value) {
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
                modifier = Modifier.align(Alignment.TopCenter).width(2.dp).fillMaxSize().background(Accent.copy(alpha = 0.92f))
            )
            Box(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 1.dp).size(width = 10.dp, height = 8.dp)
                    .background(Accent, RoundedCornerShape(bottomStart = 3.dp, bottomEnd = 3.dp))
            )
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("PINCH TO ZOOM", color = MutedText, fontSize = 9.sp, letterSpacing = 1.sp)
        Spacer(Modifier.width(10.dp))
        Text("−", color = Color.White, fontSize = 17.sp)
        Slider(value = zoom, onValueChange = onZoomChange, valueRange = 20f..160f, modifier = Modifier.width(112.dp))
        Text("+", color = Color.White, fontSize = 17.sp)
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
    var dragDistance by remember(clip.id) { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier.width(width).height(78.dp).padding(horizontal = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) Accent else Color(0xFF41463B), RoundedCornerShape(8.dp))
            .background(PanelSoft)
            .pointerInput(clip.id) { detectTapGestures(onTap = { onSelect() }) }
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
            },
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
        Text(
            text = clip.displayName,
            color = Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 6.dp, end = 6.dp, bottom = 5.dp)
        )
        if (selected) {
            Box(
                modifier = Modifier.align(Alignment.CenterStart).width(8.dp).height(34.dp)
                    .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)).background(Accent)
                    .pointerInput(clip.id, clip.trimStartMs) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            val delta = (drag.x / widthPx * clip.durationMs).toLong()
                            val newStart = (clip.trimStartMs + delta).coerceIn(0L, clip.trimEndMs - 1L)
                            onTrim(clip, newStart, clip.trimEndMs)
                        }
                    }
            )
            Box(
                modifier = Modifier.align(Alignment.CenterEnd).width(8.dp).height(34.dp)
                    .clip(RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp)).background(Accent)
                    .pointerInput(clip.id, clip.trimEndMs) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            val delta = (drag.x / widthPx * clip.durationMs).toLong()
                            val newEnd = (clip.trimEndMs + delta).coerceIn(clip.trimStartMs + 1L, clip.sourceDurationMs)
                            onTrim(clip, clip.trimStartMs, newEnd)
                        }
                    }
            )
        }
    }
}

@Composable
private fun OverlayTimelinePanel(
    lanes: List<List<OverlayLayer>>,
    durationMs: Long,
    zoom: Float,
    scroll: ScrollState,
    selectedLayerId: String?,
    onSelect: (String) -> Unit,
    onMove: (String, Long) -> Unit,
    onTrim: (String, Long, Long) -> Unit
) {
    val density = LocalDensity.current
    val contentWidth = (durationMs / 1000f * zoom).coerceAtLeast(320f).dp
    val laneHeight = 40.dp
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp)).background(Panel).padding(vertical = 8.dp)
    ) {
        Text("OVERLAY LAYERS  ·  ${lanes.size} TRACK${if (lanes.size == 1) "" else "S"}",
            color = MutedText, fontSize = 9.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp, modifier = Modifier.padding(horizontal = 8.dp))
        if (lanes.isEmpty()) {
            Text("Add text or image overlays", color = MutedText, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
        }
        lanes.forEachIndexed { laneIndex, lane ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(laneHeight)) {
                Text("V${laneIndex + 1}", color = MutedText, fontSize = 9.sp, modifier = Modifier.width(28.dp).padding(start = 8.dp))
                BoxWithConstraints(modifier = Modifier.weight(1f).height(laneHeight)) {
                    val viewportWidth = maxWidth
                    Row(
                        modifier = Modifier.horizontalScroll(scroll)
                            .width(contentWidth + viewportWidth)
                            .padding(horizontal = viewportWidth / 2f)
                            .height(laneHeight)
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            lane.forEach { layer ->
                                val left = (layer.startTimelineMs / 1000f * zoom).dp
                                val width = (layer.durationMs / 1000f * zoom).coerceAtLeast(34f).dp
                                Box(
                                    modifier = Modifier.offset(x = left, y = 3.dp).width(width).height(34.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (selectedLayerId == layer.id) Accent else Color(0xFF58634A))
                                        .border(if (selectedLayerId == layer.id) 2.dp else 0.dp, if (selectedLayerId == layer.id) Color.White else Color.Transparent, RoundedCornerShape(6.dp))
                                        .pointerInput(layer.id) { detectTapGestures(onTap = { onSelect(layer.id) }) }
                                        .pointerInput(layer.id, zoom) {
                                            var pendingStart = layer.startTimelineMs
                                            detectDragGestures(onDragStart = { pendingStart = layer.startTimelineMs; onSelect(layer.id) },
                                                onDrag = { change, drag ->
                                                    change.consume()
                                                    pendingStart += (drag.x / (zoom * density.density) * 1000f).toLong()
                                                    onMove(layer.id, pendingStart)
                                                })
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(Modifier.align(Alignment.CenterStart).width(6.dp).height(34.dp)
                                        .pointerInput(layer.id, zoom) {
                                            var pendingStart = layer.startTimelineMs
                                            detectDragGestures(onDragStart = { pendingStart = layer.startTimelineMs },
                                                onDrag = { change, drag ->
                                                    change.consume()
                                                    pendingStart = (pendingStart + (drag.x / (zoom * density.density) * 1000f).toLong()).coerceIn(0L, layer.endTimelineMs - 1L)
                                                    onTrim(layer.id, pendingStart, layer.endTimelineMs)
                                                })
                                        })
                                    Box(Modifier.align(Alignment.CenterEnd).width(6.dp).height(34.dp)
                                        .pointerInput(layer.id, zoom) {
                                            var pendingEnd = layer.endTimelineMs
                                            detectDragGestures(onDragStart = { pendingEnd = layer.endTimelineMs },
                                                onDrag = { change, drag ->
                                                    change.consume()
                                                    pendingEnd = (pendingEnd + (drag.x / (zoom * density.density) * 1000f).toLong()).coerceIn(layer.startTimelineMs + 1L, durationMs)
                                                    onTrim(layer.id, layer.startTimelineMs, pendingEnd)
                                                })
                                        })
                                    Text((if (layer.type == OverlayType.TEXT) "T " else "▧ ") + layer.name,
                                        color = if (selectedLayerId == layer.id) Color.Black else Color.White,
                                        fontSize = 9.sp, maxLines = 2, modifier = Modifier.padding(horizontal = 7.dp))
                                }
                            }
                        }
                    }
                }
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

private fun seekPlayerToTimeline(player: ExoPlayer, project: EditorProject, timeMs: Long) {
    val position = timelineToSourceTimeMs(project.clips, timeMs) ?: return
    player.seekTo(position.clipIndex, position.localTimeMs)
}

private fun formatTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0L) / 1000L).toInt()
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}
