package com.arya.videoeditor.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Detector-assisted correlation tracker.
 *
 * ML Kit runs once to identify the target at the selected frame. A small normalized
 * grayscale template then follows that detected region at 20 samples/second. This
 * avoids paying for face + object neural inference on every frame while preserving
 * target-specific initialization.
 */
object ObjectTrackingEngine {
    private const val STEP_MS = 50L
    private const val MAX_DIMENSION = 640f
    private const val TEMPLATE_GRID = 14
    private const val INITIAL_PICK_RADIUS = 0.24f
    private const val MIN_MATCH_SCORE = 0.48f

    private enum class Kind { FACE, OBJECT }

    private data class Candidate(
        val kind: Kind,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float
    )

    private data class GrayFrame(
        val width: Int,
        val height: Int,
        val pixels: IntArray
    ) {
        fun at(x: Int, y: Int): Float =
            (pixels[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)] and 0xff).toFloat()
    }

    private data class Template(
        val values: FloatArray,
        val halfWidth: Float,
        val halfHeight: Float
    )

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
        val faceDetector = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.05f)
                .build()
        )
        val objectDetector = ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .enableMultipleObjects()
                .build()
        )

        try {
            retriever.setDataSource(context, Uri.parse(sourceUri))
            currentCoroutineContext().ensureActive()

            val firstBitmap = retriever.getFrameAtTime(
                startSourceTimeMs * 1_000L,
                MediaMetadataRetriever.OPTION_CLOSEST
            ) ?: return@withContext emptyList()

            val firstFrame = toGrayFrame(firstBitmap)
            firstBitmap.recycle()

            // Run neural detection only on the initial frame to establish the target ROI.
            val initialBitmap = retriever.getFrameAtTime(
                startSourceTimeMs * 1_000L,
                MediaMetadataRetriever.OPTION_CLOSEST
            ) ?: return@withContext emptyList()
            val detectionBitmap = resize(initialBitmap, 1280f)
            if (detectionBitmap !== initialBitmap) initialBitmap.recycle()

            val candidates = mutableListOf<Candidate>()
            try {
                val image = InputImage.fromBitmap(detectionBitmap, 0)
                Tasks.await(faceDetector.process(image)).forEach { face ->
                    candidates += face.boundingBox.toCandidate(
                        Kind.FACE, detectionBitmap.width, detectionBitmap.height
                    )
                }
                val objects = try {
                    Tasks.await(objectDetector.process(image))
                } catch (error: Exception) {
                    if (candidates.none { it.kind == Kind.FACE }) throw error
                    emptyList()
                }
                objects.forEach { detected ->
                    candidates += detected.boundingBox.toCandidate(
                        Kind.OBJECT, detectionBitmap.width, detectionBitmap.height
                    )
                }
            } finally {
                detectionBitmap.recycle()
            }

            val selected = candidates.minByOrNull {
                distance(it.x, it.y, centerX, centerY)
            } ?: return@withContext emptyList()

            if (distance(selected.x, selected.y, centerX, centerY) > INITIAL_PICK_RADIUS) {
                return@withContext emptyList()
            }

            // Convert the detection rectangle to the correlation frame's coordinate space.
            var x = selected.x * firstFrame.width
            var y = selected.y * firstFrame.height
            var halfWidth = (selected.width * firstFrame.width * 0.5f)
                .coerceIn(5f, firstFrame.width * 0.35f)
            var halfHeight = (selected.height * firstFrame.height * 0.5f)
                .coerceIn(5f, firstFrame.height * 0.35f)
            var template = makeTemplate(firstFrame, x, y, halfWidth, halfHeight)
            val samples = mutableListOf<TrackingSample>()
            samples += selected.toSample(startSourceTimeMs)

            var time = startSourceTimeMs + STEP_MS
            var lostCount = 0
            while (time <= endSourceTimeMs) {
                currentCoroutineContext().ensureActive()
                val raw = retriever.getFrameAtTime(
                    time * 1_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST
                )
                if (raw == null) {
                    samples += lostSample(time, x, y, halfWidth, halfHeight, firstFrame)
                    time += STEP_MS
                    continue
                }

                val bitmap = resize(raw, MAX_DIMENSION)
                if (bitmap !== raw) raw.recycle()
                try {
                    val frame = toGrayFrame(bitmap)
                    val searchRadiusX = max(12f, min(frame.width * 0.14f, halfWidth * 1.1f))
                    val searchRadiusY = max(12f, min(frame.height * 0.14f, halfHeight * 1.1f))
                    val match = findBestMatch(frame, template, x, y, searchRadiusX, searchRadiusY)

                    if (match != null && match.second >= MIN_MATCH_SCORE) {
                        x = match.first.first
                        y = match.first.second
                        lostCount = 0

                        // Slowly adapt to lighting/appearance changes without allowing a
                        // weak match to corrupt the reference template.
                        if (match.second >= 0.68f) {
                            val updated = makeTemplate(frame, x, y, halfWidth, halfHeight)
                            template = blend(template, updated, 0.06f)
                        }
                        samples += TrackingSample(
                            sourceTimeMs = time,
                            normalizedCenterX = (x / frame.width).coerceIn(0f, 1f),
                            normalizedCenterY = (y / frame.height).coerceIn(0f, 1f),
                            normalizedWidth = (halfWidth * 2f / frame.width).coerceIn(0.01f, 1f),
                            normalizedHeight = (halfHeight * 2f / frame.height).coerceIn(0.01f, 1f)
                        )
                    } else {
                        lostCount++
                        samples += TrackingSample(
                            sourceTimeMs = time,
                            normalizedCenterX = (x / frame.width).coerceIn(0f, 1f),
                            normalizedCenterY = (y / frame.height).coerceIn(0f, 1f),
                            normalizedWidth = (halfWidth * 2f / frame.width).coerceIn(0.01f, 1f),
                            normalizedHeight = (halfHeight * 2f / frame.height).coerceIn(0.01f, 1f),
                            lost = true
                        )
                        // Keep the last known position during a brief occlusion. Widen the
                        // search window gradually so the same target can be reacquired.
                        if (lostCount > 3) {
                            halfWidth = (halfWidth * 1.03f).coerceAtMost(frame.width * 0.35f)
                            halfHeight = (halfHeight * 1.03f).coerceAtMost(frame.height * 0.35f)
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
                time += STEP_MS
            }
            samples
        } finally {
            faceDetector.close()
            objectDetector.close()
            retriever.release()
        }
    }

    private fun resize(bitmap: Bitmap, maxDimension: Float): Bitmap {
        val longest = max(bitmap.width, bitmap.height).toFloat()
        if (longest <= maxDimension) return bitmap
        val scale = maxDimension / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun toGrayFrame(bitmap: Bitmap): GrayFrame {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (i in pixels.indices) {
            val color = pixels[i]
            val red = (color shr 16) and 0xff
            val green = (color shr 8) and 0xff
            val blue = color and 0xff
            pixels[i] = (red * 30 + green * 59 + blue * 11) / 100
        }
        return GrayFrame(bitmap.width, bitmap.height, pixels)
    }

    private fun makeTemplate(
        frame: GrayFrame,
        centerX: Float,
        centerY: Float,
        halfWidth: Float,
        halfHeight: Float
    ): Template {
        val values = FloatArray(TEMPLATE_GRID * TEMPLATE_GRID)
        for (row in 0 until TEMPLATE_GRID) {
            for (column in 0 until TEMPLATE_GRID) {
                val nx = (column + 0.5f) / TEMPLATE_GRID * 1.5f - 0.75f
                val ny = (row + 0.5f) / TEMPLATE_GRID * 1.5f - 0.75f
                val px = (centerX + nx * halfWidth).toInt()
                val py = (centerY + ny * halfHeight).toInt()
                values[row * TEMPLATE_GRID + column] = frame.at(px, py)
            }
        }
        normalize(values)
        return Template(values, halfWidth, halfHeight)
    }

    private fun findBestMatch(
        frame: GrayFrame,
        template: Template,
        previousX: Float,
        previousY: Float,
        radiusX: Float,
        radiusY: Float
    ): Pair<Pair<Float, Float>, Float>? {
        val stepX = max(2, (template.halfWidth / 10f).toInt())
        val stepY = max(2, (template.halfHeight / 10f).toInt())
        val centerX = previousX.toInt()
        val centerY = previousY.toInt()
        var bestScore = -1f
        var bestX = centerX
        var bestY = centerY

        val minX = (centerX - radiusX.toInt()).coerceAtLeast(0)
        val maxX = (centerX + radiusX.toInt()).coerceAtMost(frame.width - 1)
        val minY = (centerY - radiusY.toInt()).coerceAtLeast(0)
        val maxY = (centerY + radiusY.toInt()).coerceAtMost(frame.height - 1)

        var candidateY = minY
        while (candidateY <= maxY) {
            var candidateX = minX
            while (candidateX <= maxX) {
                val values = FloatArray(TEMPLATE_GRID * TEMPLATE_GRID)
                for (row in 0 until TEMPLATE_GRID) {
                    for (column in 0 until TEMPLATE_GRID) {
                        val nx = (column + 0.5f) / TEMPLATE_GRID * 1.5f - 0.75f
                        val ny = (row + 0.5f) / TEMPLATE_GRID * 1.5f - 0.75f
                        val px = (candidateX + nx * template.halfWidth).toInt()
                        val py = (candidateY + ny * template.halfHeight).toInt()
                        values[row * TEMPLATE_GRID + column] = frame.at(px, py)
                    }
                }
                val score = correlation(template.values, values)
                if (score > bestScore) {
                    bestScore = score
                    bestX = candidateX
                    bestY = candidateY
                }
                candidateX += stepX
            }
            candidateY += stepY
        }
        return (bestX.toFloat() to bestY.toFloat()) to bestScore
    }

    private fun normalize(values: FloatArray) {
        val mean = values.average().toFloat()
        var energy = 0f
        for (i in values.indices) {
            values[i] -= mean
            energy += values[i] * values[i]
        }
        val scale = sqrt(energy).coerceAtLeast(0.001f)
        for (i in values.indices) values[i] /= scale
    }

    private fun correlation(reference: FloatArray, candidate: FloatArray): Float {
        val normalized = candidate.copyOf()
        normalize(normalized)
        var score = 0f
        for (i in reference.indices) score += reference[i] * normalized[i]
        return score.coerceIn(-1f, 1f)
    }

    private fun blend(old: Template, fresh: Template, amount: Float): Template {
        val values = FloatArray(old.values.size) { index ->
            old.values[index] * (1f - amount) + fresh.values[index] * amount
        }
        normalize(values)
        return Template(values, old.halfWidth, old.halfHeight)
    }

    private fun Rect.toCandidate(kind: Kind, imageWidth: Int, imageHeight: Int) = Candidate(
        kind = kind,
        x = (((left + right) / 2f) / imageWidth).coerceIn(0f, 1f),
        y = (((top + bottom) / 2f) / imageHeight).coerceIn(0f, 1f),
        width = (width().toFloat() / imageWidth).coerceIn(0.01f, 1f),
        height = (height().toFloat() / imageHeight).coerceIn(0.01f, 1f)
    )

    private fun distance(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = ax - bx
        val dy = ay - by
        return sqrt(dx * dx + dy * dy)
    }

    private fun Candidate.toSample(time: Long) = TrackingSample(
        sourceTimeMs = time,
        normalizedCenterX = x,
        normalizedCenterY = y,
        normalizedWidth = width,
        normalizedHeight = height
    )

    private fun lostSample(
        time: Long,
        x: Float,
        y: Float,
        halfWidth: Float,
        halfHeight: Float,
        frame: GrayFrame
    ) = TrackingSample(
        sourceTimeMs = time,
        normalizedCenterX = (x / frame.width).coerceIn(0f, 1f),
        normalizedCenterY = (y / frame.height).coerceIn(0f, 1f),
        normalizedWidth = (halfWidth * 2f / frame.width).coerceIn(0.01f, 1f),
        normalizedHeight = (halfHeight * 2f / frame.height).coerceIn(0.01f, 1f),
        lost = true
    )
}

fun positionAt(layer: OverlayLayer, clipId: String, sourceTimeMs: Long): LayerKeyframe? {
    if (layer.trackingClipId != clipId || layer.trackingSamples.isEmpty()) return null
    val samples = layer.trackingSamples
    val valid = samples.filterNot { it.lost }
    if (valid.isEmpty()) return null
    val before = valid.lastOrNull { it.sourceTimeMs <= sourceTimeMs }
    val after = valid.firstOrNull { it.sourceTimeMs >= sourceTimeMs }
    val latestLost = samples.lastOrNull { it.lost && it.sourceTimeMs <= sourceTimeMs }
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
        normalizedX = before.normalizedCenterX + (after.normalizedCenterX - before.normalizedCenterX) * fraction,
        normalizedY = before.normalizedCenterY + (after.normalizedCenterY - before.normalizedCenterY) * fraction
    )
}

private fun TrackingSample.toKeyframe() = LayerKeyframe(
    sourceTimeMs = sourceTimeMs,
    normalizedX = normalizedCenterX,
    normalizedY = normalizedCenterY
)
