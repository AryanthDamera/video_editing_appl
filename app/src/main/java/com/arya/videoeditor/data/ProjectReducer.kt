package com.arya.videoeditor.data

sealed interface EditorAction {
    data class ImportClips(val clips: List<VideoClip>) : EditorAction
    data class SelectClip(val clipId: String?) : EditorAction
    data class SetPlayhead(val timeMs: Long) : EditorAction
    data class SetZoom(val zoom: Float) : EditorAction
    data class MoveClip(val fromIndex: Int, val toIndex: Int) : EditorAction
    data class TrimClip(val clipId: String, val trimStartMs: Long, val trimEndMs: Long) : EditorAction
    data class SetClipAudio(val clipId: String, val muted: Boolean, val volume: Float) : EditorAction
    data class SplitAtPlayhead(val newClipId: String) : EditorAction
    data object DeleteSelectedClip : EditorAction
    data class DuplicateSelectedClip(val newClipId: String) : EditorAction
}

fun reduceProject(project: EditorProject, action: EditorAction): EditorProject {
    val trackIndex = project.tracks.indexOfFirst { it.kind == TrackKind.VIDEO }
    val track = project.tracks.getOrNull(trackIndex)
        ?: EditorTrack(id = "main-video", name = "Video", kind = TrackKind.VIDEO)
    var next = project

    when (action) {
        is EditorAction.ImportClips -> {
            if (action.clips.isNotEmpty()) {
                val clips = track.clips + action.clips
                next = project.withMainTrack(track.copy(clips = clips))
                    .copy(selectedClipId = action.clips.last().id, playheadMs = project.durationMs)
            }
        }
        is EditorAction.SelectClip -> next = project.copy(selectedClipId = action.clipId)
        is EditorAction.SetPlayhead -> next = project.copy(playheadMs = action.timeMs.coerceIn(0L, project.durationMs))
        is EditorAction.SetZoom -> next = project.copy(zoom = action.zoom.coerceIn(20f, 160f))
        is EditorAction.MoveClip -> {
            if (action.fromIndex in track.clips.indices && action.toIndex in track.clips.indices &&
                action.fromIndex != action.toIndex
            ) {
                val mutable = track.clips.toMutableList()
                val moved = mutable.removeAt(action.fromIndex)
                mutable.add(action.toIndex, moved)
                next = project.withMainTrack(track.copy(clips = mutable))
            }
        }
        is EditorAction.TrimClip -> {
            val updated = track.clips.map { clip ->
                if (clip.id != action.clipId) clip else {
                    val start = action.trimStartMs.coerceIn(0L, clip.sourceDurationMs - 1L)
                    val end = action.trimEndMs.coerceIn(start + 1L, clip.sourceDurationMs)
                    clip.copy(trimStartMs = start, trimEndMs = end)
                }
            }
            next = project.withMainTrack(track.copy(clips = updated))
        }
        is EditorAction.SetClipAudio -> {
            val updated = track.clips.map { clip ->
                if (clip.id == action.clipId) clip.copy(
                    isMuted = action.muted,
                    volume = action.volume.coerceIn(0f, 1f)
                ) else clip
            }
            next = project.withMainTrack(track.copy(clips = updated))
        }
        is EditorAction.SplitAtPlayhead -> {
            val position = timelineToSourceTimeMs(track.clips, project.playheadMs)
            if (position != null && position.localTimeMs in 1 until position.clip.durationMs) {
                val original = position.clip
                val splitSourceTime = position.sourceTimeMs
                val left = original.copy(trimEndMs = splitSourceTime)
                val right = original.copy(
                    id = action.newClipId,
                    trimStartMs = splitSourceTime
                )
                val updated = track.clips.toMutableList()
                updated.removeAt(position.clipIndex)
                updated.add(position.clipIndex, right)
                updated.add(position.clipIndex, left)
                next = project.withMainTrack(track.copy(clips = updated))
                    .copy(selectedClipId = right.id)
            }
        }
        EditorAction.DeleteSelectedClip -> {
            val index = track.clips.indexOfFirst { it.id == project.selectedClipId }
            if (index >= 0) {
                val updated = track.clips.toMutableList().also { it.removeAt(index) }
                val selected = updated.getOrNull(index.coerceAtMost(updated.lastIndex))?.id
                next = project.withMainTrack(track.copy(clips = updated))
                    .copy(selectedClipId = selected, playheadMs = project.playheadMs.coerceAtMost(updated.sumOf { it.durationMs }))
            }
        }
        is EditorAction.DuplicateSelectedClip -> {
            val index = track.clips.indexOfFirst { it.id == project.selectedClipId }
            if (index >= 0) {
                val original = track.clips[index]
                val copy = original.copy(id = action.newClipId, displayName = "${original.displayName} copy")
                val updated = track.clips.toMutableList().also { it.add(index + 1, copy) }
                next = project.withMainTrack(track.copy(clips = updated)).copy(selectedClipId = copy.id)
            }
        }
    }

    return if (next == project) project else next.copy(
        playheadMs = next.playheadMs.coerceIn(0L, next.durationMs),
        revision = project.revision + 1L
    )
}

private fun EditorProject.withMainTrack(updated: EditorTrack): EditorProject {
    val index = tracks.indexOfFirst { it.kind == TrackKind.VIDEO }
    return if (index < 0) copy(tracks = tracks + updated)
    else copy(tracks = tracks.toMutableList().also { it[index] = updated })
}
