package com.arya.videoeditor.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class TrackKind { VIDEO, OVERLAY }

@Serializable
data class EditorProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Untitled project",
    val tracks: List<EditorTrack> = listOf(EditorTrack(id = "main-video", name = "Video", kind = TrackKind.VIDEO)),
    val playheadMs: Long = 0L,
    val selectedClipId: String? = null,
    val zoom: Float = 48f,
    val revision: Long = 0L
) {
    val mainVideoTrack: EditorTrack
        get() = tracks.firstOrNull { it.kind == TrackKind.VIDEO }
            ?: EditorTrack(id = "main-video", name = "Video", kind = TrackKind.VIDEO)

    val clips: List<VideoClip>
        get() = mainVideoTrack.clips

    val durationMs: Long
        get() = clips.sumOf { it.durationMs }

    companion object {
        fun empty(): EditorProject = EditorProject()
    }
}

@Serializable
data class EditorTrack(
    val id: String,
    val name: String,
    val kind: TrackKind,
    val clips: List<VideoClip> = emptyList(),
    val layers: List<OverlayLayer> = emptyList()
)

@Serializable
data class VideoClip(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: String,
    val displayName: String,
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val isMuted: Boolean = false,
    val volume: Float = 1f
) {
    val durationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
}

@Serializable
data class OverlayLayer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val startTimelineMs: Long,
    val endTimelineMs: Long,
    val keyframes: List<LayerKeyframe> = emptyList(),
    val trackingSamples: List<TrackingSample> = emptyList()
)

@Serializable
data class LayerKeyframe(
    val sourceTimeMs: Long,
    val normalizedX: Float,
    val normalizedY: Float,
    val scale: Float = 1f,
    val rotationDegrees: Float = 0f
)

@Serializable
data class TrackingSample(
    val sourceTimeMs: Long,
    val normalizedCenterX: Float,
    val normalizedCenterY: Float,
    val normalizedWidth: Float,
    val normalizedHeight: Float,
    val lost: Boolean = false
)
