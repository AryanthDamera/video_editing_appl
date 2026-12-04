package com.arya.videoeditor.data

data class ClipTimelinePosition(
    val clip: VideoClip,
    val clipIndex: Int,
    val timelineStartMs: Long,
    val localTimeMs: Long,
    val sourceTimeMs: Long
)

fun timelineToSourceTimeMs(clips: List<VideoClip>, timelineTimeMs: Long): ClipTimelinePosition? {
    if (clips.isEmpty()) return null
    val total = clips.sumOf { it.durationMs }
    val target = timelineTimeMs.coerceIn(0L, total)
    var cursor = 0L
    clips.forEachIndexed { index, clip ->
        val end = cursor + clip.durationMs
        val isLast = index == clips.lastIndex
        if (target < end || (isLast && target == end)) {
            val local = (target - cursor).coerceIn(0L, clip.durationMs)
            return ClipTimelinePosition(
                clip = clip,
                clipIndex = index,
                timelineStartMs = cursor,
                localTimeMs = local,
                sourceTimeMs = (clip.trimStartMs + local).coerceIn(clip.trimStartMs, clip.trimEndMs)
            )
        }
        cursor = end
    }
    return null
}

fun sourceToTimelineTimeMs(clips: List<VideoClip>, clipId: String, sourceTimeMs: Long): Long? {
    var cursor = 0L
    for (clip in clips) {
        if (clip.id == clipId) {
            if (sourceTimeMs < clip.trimStartMs || sourceTimeMs > clip.trimEndMs) return null
            return cursor + (sourceTimeMs - clip.trimStartMs)
        }
        cursor += clip.durationMs
    }
    return null
}

fun timelineStartForClip(clips: List<VideoClip>, clipIndex: Int): Long {
    if (clipIndex <= 0) return 0L
    return clips.take(clipIndex.coerceAtMost(clips.size)).sumOf { it.durationMs }
}
