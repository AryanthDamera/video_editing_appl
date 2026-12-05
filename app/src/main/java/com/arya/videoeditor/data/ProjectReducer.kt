package com.arya.videoeditor.data

sealed interface EditorAction {
    data class ImportClips(val clips: List<VideoClip>) : EditorAction
    data class SelectClip(val clipId: String?) : EditorAction
    data class SetPlayhead(val timeMs: Long) : EditorAction
    data class SetZoom(val zoom: Float) : EditorAction
    data class MoveClip(val fromIndex: Int, val toIndex: Int) : EditorAction
    data class TrimClip(val clipId: String, val trimStartMs: Long, val trimEndMs: Long) : EditorAction
    data class SetClipAudio(val clipId: String, val muted: Boolean, val volume: Float) : EditorAction
    data class ReplaceClip(val clipId: String, val replacement: VideoClip) : EditorAction
    data class SplitAtPlayhead(val newClipId: String) : EditorAction
    data object DeleteSelectedClip : EditorAction
    data class DuplicateSelectedClip(val newClipId: String) : EditorAction

    data class AddTextLayer(
        val newLayerId: String,
        val text: String,
        val startTimelineMs: Long,
        val durationMs: Long = 3_000L
    ) : EditorAction
    data class AddImageLayer(
        val newLayerId: String,
        val imageUri: String,
        val startTimelineMs: Long,
        val durationMs: Long = 3_000L
    ) : EditorAction
    data class SelectLayer(val layerId: String?) : EditorAction
    data class UpdateLayerText(val layerId: String, val text: String) : EditorAction
    data class ReplaceLayerImage(val layerId: String, val imageUri: String, val name: String = "Image") : EditorAction
    data class SetLayerTrackingSamples(val layerId: String, val clipId: String, val samples: List<TrackingSample>) : EditorAction
    data class ClearLayerTracking(val layerId: String) : EditorAction
    data class UpdateLayerTransform(
        val layerId: String,
        val normalizedX: Float,
        val normalizedY: Float,
        val scale: Float,
        val rotationDegrees: Float
    ) : EditorAction
    data class MoveLayer(val layerId: String, val startTimelineMs: Long) : EditorAction
    data class TrimLayer(val layerId: String, val startTimelineMs: Long, val endTimelineMs: Long) : EditorAction
    data class SplitSelectedLayer(val newLayerId: String) : EditorAction
    data object DeleteSelectedLayer : EditorAction
    data class DuplicateSelectedLayer(val newLayerId: String) : EditorAction
}

fun reduceProject(project: EditorProject, action: EditorAction): EditorProject {
    val videoTrackIndex = project.tracks.indexOfFirst { it.kind == TrackKind.VIDEO }
    val videoTrack = project.tracks.getOrNull(videoTrackIndex)
        ?: EditorTrack(id = "main-video", name = "Video", kind = TrackKind.VIDEO)
    val overlayTrack = project.overlayTrack
    var next = project

    when (action) {
        is EditorAction.ImportClips -> {
            if (action.clips.isNotEmpty()) {
                next = project.withVideoTrack(videoTrack.copy(clips = videoTrack.clips + action.clips))
                    .copy(selectedClipId = null, selectedLayerId = null, playheadMs = 0L)
            }
        }
        is EditorAction.SelectClip -> next = project.copy(selectedClipId = action.clipId, selectedLayerId = null)
        is EditorAction.SetPlayhead -> next = project.copy(playheadMs = action.timeMs.coerceIn(0L, project.durationMs))
        is EditorAction.SetZoom -> next = project.copy(zoom = action.zoom.coerceIn(20f, 160f))
        is EditorAction.MoveClip -> {
            if (action.fromIndex in videoTrack.clips.indices &&
                action.toIndex in videoTrack.clips.indices && action.fromIndex != action.toIndex
            ) {
                val mutable = videoTrack.clips.toMutableList()
                val moved = mutable.removeAt(action.fromIndex)
                mutable.add(action.toIndex, moved)
                next = project.withVideoTrack(videoTrack.copy(clips = mutable))
            }
        }
        is EditorAction.TrimClip -> {
            val updated = videoTrack.clips.map { clip ->
                if (clip.id != action.clipId) clip else {
                    val start = action.trimStartMs.coerceIn(0L, (clip.sourceDurationMs - 1L).coerceAtLeast(0L))
                    val end = action.trimEndMs.coerceIn(start + 1L, clip.sourceDurationMs.coerceAtLeast(start + 1L))
                    clip.copy(trimStartMs = start, trimEndMs = end)
                }
            }
            next = project.withVideoTrack(videoTrack.copy(clips = updated))
        }
        is EditorAction.SetClipAudio -> {
            val updated = videoTrack.clips.map { clip ->
                if (clip.id == action.clipId) clip.copy(
                    isMuted = action.muted,
                    volume = action.volume.coerceIn(0f, 1f)
                ) else clip
            }
            next = project.withVideoTrack(videoTrack.copy(clips = updated))
        }
        is EditorAction.ReplaceClip -> {
            val updated = videoTrack.clips.map { clip ->
                if (clip.id != action.clipId) clip else {
                    val replacement = action.replacement
                    val start = clip.trimStartMs.coerceIn(0L, (replacement.sourceDurationMs - 1L).coerceAtLeast(0L))
                    val preferredEnd = start + clip.durationMs
                    val end = preferredEnd.coerceIn(start + 1L, replacement.sourceDurationMs.coerceAtLeast(start + 1L))
                    replacement.copy(
                        id = clip.id,
                        trimStartMs = start,
                        trimEndMs = end,
                        isMuted = clip.isMuted,
                        volume = clip.volume
                    )
                }
            }
            next = project.withVideoTrack(videoTrack.copy(clips = updated))
        }
        is EditorAction.SplitAtPlayhead -> {
            val position = timelineToSourceTimeMs(videoTrack.clips, project.playheadMs)
            if (position != null && position.localTimeMs in 1 until position.clip.durationMs) {
                val original = position.clip
                val splitSourceTime = position.sourceTimeMs
                val left = original.copy(trimEndMs = splitSourceTime)
                val right = original.copy(id = action.newClipId, trimStartMs = splitSourceTime)
                val updated = videoTrack.clips.toMutableList()
                updated.removeAt(position.clipIndex)
                updated.add(position.clipIndex, right)
                updated.add(position.clipIndex, left)
                next = project.withVideoTrack(videoTrack.copy(clips = updated)).copy(selectedClipId = right.id)
            }
        }
        EditorAction.DeleteSelectedClip -> {
            val index = videoTrack.clips.indexOfFirst { it.id == project.selectedClipId }
            if (index >= 0) {
                val updated = videoTrack.clips.toMutableList().also { it.removeAt(index) }
                val selected = updated.getOrNull(index.coerceAtMost(updated.lastIndex))?.id
                next = project.withVideoTrack(videoTrack.copy(clips = updated))
                    .copy(selectedClipId = selected, playheadMs = project.playheadMs.coerceAtMost(updated.sumOf { it.durationMs }))
            }
        }
        is EditorAction.DuplicateSelectedClip -> {
            val index = videoTrack.clips.indexOfFirst { it.id == project.selectedClipId }
            if (index >= 0) {
                val original = videoTrack.clips[index]
                val copy = original.copy(id = action.newClipId, displayName = "${original.displayName} copy")
                val updated = videoTrack.clips.toMutableList().also { it.add(index + 1, copy) }
                next = project.withVideoTrack(videoTrack.copy(clips = updated)).copy(selectedClipId = copy.id)
            }
        }

        is EditorAction.AddTextLayer -> {
            if (project.durationMs > 0L) {
                val start = action.startTimelineMs.coerceIn(0L, project.durationMs - 1L)
                val end = (start + action.durationMs.coerceAtLeast(1L)).coerceAtMost(project.durationMs)
                val layer = OverlayLayer(
                    id = action.newLayerId,
                    name = action.text.ifBlank { "Text" }.take(40),
                    text = action.text,
                    startTimelineMs = start,
                    endTimelineMs = end,
                    type = OverlayType.TEXT
                )
                next = project.withOverlayTrack(overlayTrack.copy(layers = overlayTrack.layers + layer))
                    .copy(selectedLayerId = layer.id, selectedClipId = null)
            }
        }
        is EditorAction.AddImageLayer -> {
            if (project.durationMs > 0L) {
                val start = action.startTimelineMs.coerceIn(0L, project.durationMs - 1L)
                val end = (start + action.durationMs.coerceAtLeast(1L)).coerceAtMost(project.durationMs)
                val layer = OverlayLayer(
                    id = action.newLayerId,
                    name = "Image",
                    imageUri = action.imageUri,
                    startTimelineMs = start,
                    endTimelineMs = end,
                    type = OverlayType.IMAGE
                )
                next = project.withOverlayTrack(overlayTrack.copy(layers = overlayTrack.layers + layer))
                    .copy(selectedLayerId = layer.id, selectedClipId = null)
            }
        }
        is EditorAction.SelectLayer -> next = project.copy(selectedLayerId = action.layerId, selectedClipId = null)
        is EditorAction.ReplaceLayerImage -> {
            val updated = overlayTrack.layers.map { layer ->
                if (layer.id == action.layerId && layer.type == OverlayType.IMAGE) {
                    layer.copy(imageUri = action.imageUri, name = action.name, trackingSamples = emptyList(), trackingClipId = null)
                } else layer
            }
            next = project.withOverlayTrack(overlayTrack.copy(layers = updated))
        }
        is EditorAction.UpdateLayerText -> {
            val updated = overlayTrack.layers.map { layer ->
                if (layer.id == action.layerId && layer.type == OverlayType.TEXT) {
                    layer.copy(text = action.text, name = action.text.ifBlank { "Text" }.take(40))
                } else layer
            }
            next = project.withOverlayTrack(overlayTrack.copy(layers = updated))
        }
        is EditorAction.SetLayerTrackingSamples -> {
            val updated = overlayTrack.layers.map { layer ->
                if (layer.id == action.layerId) layer.copy(
                    trackingClipId = action.clipId,
                    trackingSamples = action.samples.sortedBy { it.sourceTimeMs }
                ) else layer
            }
            next = project.withOverlayTrack(overlayTrack.copy(layers = updated))
        }
        is EditorAction.ClearLayerTracking -> {
            val updated = overlayTrack.layers.map { layer ->
                if (layer.id == action.layerId) layer.copy(
                    trackingClipId = null,
                    trackingSamples = emptyList()
                ) else layer
            }
            next = project.withOverlayTrack(overlayTrack.copy(layers = updated))
        }
        is EditorAction.UpdateLayerTransform -> {
            val updated = overlayTrack.layers.map { layer ->
                if (layer.id == action.layerId) layer.copy(
                    normalizedX = action.normalizedX.coerceIn(0f, 1f),
                    normalizedY = action.normalizedY.coerceIn(0f, 1f),
                    scale = action.scale.coerceIn(0.05f, 10f),
                    rotationDegrees = action.rotationDegrees.coerceIn(-180f, 180f)
                ) else layer
            }
            next = project.withOverlayTrack(overlayTrack.copy(layers = updated))
        }
        is EditorAction.MoveLayer -> {
            val updated = overlayTrack.layers.map { layer ->
                if (layer.id != action.layerId) layer else {
                    val maxStart = (project.durationMs - layer.durationMs).coerceAtLeast(0L)
                    val snapped = ((action.startTimelineMs.coerceAtLeast(0L) + 50L) / 100L) * 100L
                    val start = snapped.coerceIn(0L, maxStart)
                    layer.copy(startTimelineMs = start, endTimelineMs = start + layer.durationMs)
                }
            }
            next = project.withOverlayTrack(overlayTrack.copy(layers = updated))
        }
        is EditorAction.TrimLayer -> {
            val updated = overlayTrack.layers.map { layer ->
                if (layer.id != action.layerId) layer else {
                    val start = action.startTimelineMs.coerceIn(0L, (layer.endTimelineMs - 1L).coerceAtLeast(0L))
                    val end = action.endTimelineMs.coerceIn(start + 1L, project.durationMs.coerceAtLeast(start + 1L))
                    layer.copy(startTimelineMs = start, endTimelineMs = end)
                }
            }
            next = project.withOverlayTrack(overlayTrack.copy(layers = updated))
        }
        is EditorAction.SplitSelectedLayer -> {
            val layer = overlayTrack.layers.firstOrNull { it.id == project.selectedLayerId }
            if (layer != null && project.playheadMs in (layer.startTimelineMs + 1L) until layer.endTimelineMs) {
                val left = layer.copy(endTimelineMs = project.playheadMs)
                val right = layer.copy(
                    id = action.newLayerId,
                    name = "${layer.name} (2)",
                    startTimelineMs = project.playheadMs
                )
                val updated = overlayTrack.layers.flatMap { if (it.id == layer.id) listOf(left, right) else listOf(it) }
                next = project.withOverlayTrack(overlayTrack.copy(layers = updated)).copy(selectedLayerId = right.id)
            }
        }
        EditorAction.DeleteSelectedLayer -> {
            if (project.selectedLayerId != null) {
                next = project.withOverlayTrack(
                    overlayTrack.copy(layers = overlayTrack.layers.filterNot { it.id == project.selectedLayerId })
                ).copy(selectedLayerId = null)
            }
        }
        is EditorAction.DuplicateSelectedLayer -> {
            val layer = overlayTrack.layers.firstOrNull { it.id == project.selectedLayerId }
            if (layer != null) {
                val start = (layer.startTimelineMs + 500L).coerceAtMost((project.durationMs - layer.durationMs).coerceAtLeast(0L))
                val copy = layer.copy(
                    id = action.newLayerId,
                    name = "${layer.name} copy",
                    startTimelineMs = start,
                    endTimelineMs = start + layer.durationMs
                )
                next = project.withOverlayTrack(overlayTrack.copy(layers = overlayTrack.layers + copy))
                    .copy(selectedLayerId = copy.id)
            }
        }
    }

    // Keep overlay timing valid when the main video sequence is shortened or deleted.
    val projectDuration = next.durationMs
    val currentOverlayTrack = next.overlayTrack
    val boundedLayers = if (projectDuration <= 0L) {
        emptyList()
    } else {
        currentOverlayTrack.layers.mapNotNull { layer ->
            if (layer.startTimelineMs >= projectDuration) {
                null
            } else {
                val boundedEnd = layer.endTimelineMs.coerceAtMost(projectDuration)
                if (boundedEnd <= layer.startTimelineMs) null
                else layer.copy(endTimelineMs = boundedEnd)
            }
        }
    }
    if (boundedLayers != currentOverlayTrack.layers) {
        next = next.withOverlayTrack(currentOverlayTrack.copy(layers = boundedLayers))
    }
    if (next.selectedLayerId != null && next.layers.none { it.id == next.selectedLayerId }) {
        next = next.copy(selectedLayerId = null)
    }

    return if (next == project) project else next.copy(
        playheadMs = next.playheadMs.coerceIn(0L, next.durationMs),
        revision = project.revision + 1L
    )
}

private fun EditorProject.withVideoTrack(updated: EditorTrack): EditorProject {
    val index = tracks.indexOfFirst { it.kind == TrackKind.VIDEO }
    return if (index < 0) copy(tracks = tracks + updated)
    else copy(tracks = tracks.toMutableList().also { it[index] = updated })
}

private fun EditorProject.withOverlayTrack(updated: EditorTrack): EditorProject {
    val index = tracks.indexOfFirst { it.kind == TrackKind.OVERLAY }
    return if (index < 0) copy(tracks = tracks + updated)
    else copy(tracks = tracks.toMutableList().also { it[index] = updated })
}
