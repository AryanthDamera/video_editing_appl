package com.arya.videoeditor.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

/**
 * Lightweight correlation tracker. It follows a user-positioned overlay-sized region
 * through decoded video frames. Work is always performed off the main thread.
 */
object ObjectTrackingEngine {
    private const val FRAME_WIDTH = 160
    private const val FRAME_HEIGHT = 90
    private const val STEP_MS = 200L
    private const val SEARCH_RADIUS = 16
    private const val SEARCH_STEP = 2
    private const val GRID = 9

    suspend fun track(
        context: Context,
        sourceUri: String,
        startSourceTimeMs: Long,
        endSourceTimeMs: Long,
        centerX: Float,
        centerY: Float,
        boxWidth: Float = 0.18f,
        boxHeight: Float = 0.18f
    ): List<TrackingSample> = withContext(Dispatchers.IO) {
        if (endSourceTimeMs <= startSourceTimeMs) return@withContext emptyList()
        val retriever = MediaMetadataRetriever()
        val results = mutableListOf<TrackingSample>()
        try {
            retriever.setDataSource(context, Uri.parse(sourceUri))
            var previousCenterX = (centerX.coerceIn(0f, 1f) * FRAME_WIDTH).toInt()
            var previousCenterY = (centerY.coerceIn(0f, 1f) * FRAME_HEIGHT).toInt()
            val halfW = max(3, (boxWidth.coerceIn(0.06f, 0.6f) * FRAME_WIDTH / 2f).toInt())
            val halfH = max(3, (boxHeight.coerceIn(0.06f, 0.6f) * FRAME_HEIGHT / 2f).toInt())
            val template = mutableListOf<Int>()

            var time = startSourceTimeMs
            while (time <= endSourceTimeMs) {
                currentCoroutineContext().ensureActive()
                val bitmap = retriever.getFrameAtTime(time * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                if (bitmap == null) {
                    results += lostSample(time, previousCenterX, previousCenterY, halfW, halfH)
                    time += STEP_MS
                    continue
                }
                val scaled = Bitmap.createScaledBitmap(bitmap, FRAME_WIDTH, FRAME_HEIGHT, true)
                if (scaled !== bitmap) bitmap.recycle()
                val pixels = IntArray(FRAME_WIDTH * FRAME_HEIGHT)
                scaled.getPixels(pixels, 0, FRAME_WIDTH, 0, 0, FRAME_WIDTH, FRAME_HEIGHT)
                scaled.recycle()
                val gray = IntArray(pixels.size) { index ->
                    val p = pixels[index]
                    ((android.graphics.Color.red(p) * 299 +
                        android.graphics.Color.green(p) * 587 +
                        android.graphics.Color.blue(p) * 114) / 1000)
                }

                if (template.isEmpty()) {
                    samplePatch(gray, previousCenterX, previousCenterY, halfW, halfH, template)
                    results += TrackingSample(
                        sourceTimeMs = time,
                        normalizedCenterX = previousCenterX / FRAME_WIDTH.toFloat(),
                        normalizedCenterY = previousCenterY / FRAME_HEIGHT.toFloat(),
                        normalizedWidth = (halfW * 2f) / FRAME_WIDTH,
                        normalizedHeight = (halfH * 2f) / FRAME_HEIGHT
                    )
                } else {
                    val best = findBest(gray, template, previousCenterX, previousCenterY, halfW, halfH)
                    if (best == null || best.third > 52.0) {
                        results += lostSample(time, previousCenterX, previousCenterY, halfW, halfH)
                    } else {
                        previousCenterX = best.first
                        previousCenterY = best.second
                        // Slowly adapt the appearance model after a confident match. This
                        // tolerates gradual lighting and pose changes without replacing the
                        // original target appearance in one noisy frame.
                        val currentPatch = mutableListOf<Int>()
                        samplePatch(gray, previousCenterX, previousCenterY, halfW, halfH, currentPatch)
                        for (index in template.indices) {
                            template[index] = (template[index] * 0.88f + currentPatch[index] * 0.12f).toInt()
                        }
                        results += TrackingSample(
                            sourceTimeMs = time,
                            normalizedCenterX = previousCenterX / FRAME_WIDTH.toFloat(),
                            normalizedCenterY = previousCenterY / FRAME_HEIGHT.toFloat(),
                            normalizedWidth = (halfW * 2f) / FRAME_WIDTH,
                            normalizedHeight = (halfH * 2f) / FRAME_HEIGHT
                        )
                    }
                }
                time += STEP_MS
            }
        } finally {
            retriever.release()
        }
        results
    }

    private fun samplePatch(
        frame: IntArray, cx: Int, cy: Int, halfW: Int, halfH: Int, output: MutableList<Int>
    ) {
        output.clear()
        for (gy in 0 until GRID) {
            for (gx in 0 until GRID) {
                val x = (cx - halfW + (2 * halfW * gx / (GRID - 1))).coerceIn(0, FRAME_WIDTH - 1)
                val y = (cy - halfH + (2 * halfH * gy / (GRID - 1))).coerceIn(0, FRAME_HEIGHT - 1)
                output += frame[y * FRAME_WIDTH + x]
            }
        }
    }

    private fun findBest(
        frame: IntArray, template: List<Int>, cx: Int, cy: Int, halfW: Int, halfH: Int
    ): Triple<Int, Int, Double>? {
        var best: Triple<Int, Int, Double>? = null
        for (dy in -SEARCH_RADIUS..SEARCH_RADIUS step SEARCH_STEP) {
            for (dx in -SEARCH_RADIUS..SEARCH_RADIUS step SEARCH_STEP) {
                val x = cx + dx
                val y = cy + dy
                if (x - halfW < 0 || x + halfW >= FRAME_WIDTH ||
                    y - halfH < 0 || y + halfH >= FRAME_HEIGHT) continue
                var error = 0.0
                var index = 0
                for (gy in 0 until GRID) {
                    for (gx in 0 until GRID) {
                        val px = x - halfW + (2 * halfW * gx / (GRID - 1))
                        val py = y - halfH + (2 * halfH * gy / (GRID - 1))
                        error += abs(frame[py * FRAME_WIDTH + px] - template[index++])
                    }
                }
                val score = error / template.size
                if (best == null || score < best.third) best = Triple(x, y, score)
            }
        }
        return best
    }

    private fun lostSample(time: Long, x: Int, y: Int, halfW: Int, halfH: Int) = TrackingSample(
        sourceTimeMs = time,
        normalizedCenterX = x / FRAME_WIDTH.toFloat(),
        normalizedCenterY = y / FRAME_HEIGHT.toFloat(),
        normalizedWidth = halfW * 2f / FRAME_WIDTH,
        normalizedHeight = halfH * 2f / FRAME_HEIGHT,
        lost = true
    )
}

/** Pure source-time interpolation shared by preview and later export rendering. */
fun positionAt(layer: OverlayLayer, clipId: String, sourceTimeMs: Long): LayerKeyframe? {
    if (layer.trackingClipId != clipId || layer.trackingSamples.isEmpty()) return null
    val samples = layer.trackingSamples
    val valid = samples.filterNot { it.lost }
    if (valid.isEmpty()) return null
    val before = valid.lastOrNull { it.sourceTimeMs <= sourceTimeMs }
    val after = valid.firstOrNull { it.sourceTimeMs >= sourceTimeMs }
    val latestLost = samples.lastOrNull { it.lost && it.sourceTimeMs <= sourceTimeMs }
    // If confidence is lost, hold the last reliable position rather than snapping the
    // overlay back to its untracked starting point. Tracking resumes at the next valid sample.
    if (latestLost != null && (before == null || latestLost.sourceTimeMs > before.sourceTimeMs)) {
        return before?.toKeyframe() ?: valid.first().toKeyframe()
    }
    if (before == null) return valid.first().toKeyframe()
    if (after == null) return valid.last().toKeyframe()
    if (before.sourceTimeMs == after.sourceTimeMs) return before.toKeyframe()
    val fraction = ((sourceTimeMs - before.sourceTimeMs).toFloat() /
        (after.sourceTimeMs - before.sourceTimeMs)).coerceIn(0f, 1f)
    return LayerKeyframe(
        sourceTimeMs = sourceTimeMs,
        normalizedX = before.normalizedCenterX +
            (after.normalizedCenterX - before.normalizedCenterX) * fraction,
        normalizedY = before.normalizedCenterY +
            (after.normalizedCenterY - before.normalizedCenterY) * fraction
    )
}

private fun TrackingSample.toKeyframe() = LayerKeyframe(
    sourceTimeMs = sourceTimeMs,
    normalizedX = normalizedCenterX,
    normalizedY = normalizedCenterY
)
