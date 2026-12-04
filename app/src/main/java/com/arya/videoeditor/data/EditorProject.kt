package com.arya.videoeditor.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class TrackKind { VIDEO, OVERLAY }

@Serializable
enum class OverlayType { TEXT, IMAGE }

@Serializable
data class EditorProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Untitled project",
    val tracks: List<EditorTrack> = listOf(EditorTrack(id = "main-video", name = "Video", kind = TrackKind.VIDEO)),
    val playheadMs: Long = 0L,
    val selectedClipId: String? = null,
    val selectedLayerId: String? = null,
    val zoom: Float = 48f,
    val revision: Long = 0L
) {
    val mainVideoTrack: EditorTrack
        get() = tracks.firstOrNull { it.kind == TrackKind.VIDEO }
            ?: EditorTrack(id = "main-video", name = "Video", kind = TrackKind.VIDEO)

    val overlayTrack: EditorTrack
        get() = tracks.firstOrNull { it.kind == TrackKind.OVERLAY }
            ?: EditorTrack(id = "overlay-main", name = "Overlays", kind = TrackKind.OVERLAY)

    val clips: List<VideoClip>
        get() = mainVideoTrack.clips

    val layers: List<OverlayLayer>
        get() = tracks.filter { it.kind == TrackKind.OVERLAY }.flatMap { it.layers }

    // Assign overlapping overlays to separate visual lanes, like a multitrack editor.
    val overlayLanes: List<List<OverlayLayer>>
        get() {
            val lanes = mutableListOf<MutableList<OverlayLayer>>()
            val laneEndTimes = mutableListOf<Long>()
            layers.sortedWith(compareBy<OverlayLayer> { it.startTimelineMs }.thenBy { it.endTimelineMs })
                .forEach { layer ->
                    val laneIndex = laneEndTimes.indexOfFirst { it <= layer.startTimelineMs }
                    if (laneIndex < 0) {
                        lanes += mutableListOf(layer)
                        laneEndTimes += layer.endTimelineMs
                    } else {
                        lanes[laneIndex] += layer
                        laneEndTimes[laneIndex] = layer.endTimelineMs
                    }
                }
            return lanes.map { it.toList() }
        }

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
    val type: OverlayType = OverlayType.TEXT,
    val text: String = "Text",
    val imageUri: String? = null,
    val fontSizeSp: Float = 32f,
    val colorArgb: Long = 0xFFFFFFFF,
    val normalizedX: Float = 0.5f,
    val normalizedY: Float = 0.5f,
    val scale: Float = 1f,
    val rotationDegrees: Float = 0f,
    val keyframes: List<LayerKeyframe> = emptyList(),
    val trackingClipId: String? = null,
    val trackingSamples: List<TrackingSample> = emptyList()
) {
    val durationMs: Long
        get() = (endTimelineMs - startTimelineMs).coerceAtLeast(0L)

    fun isVisibleAt(timelineMs: Long): Boolean =
        timelineMs in startTimelineMs until endTimelineMs
}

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
