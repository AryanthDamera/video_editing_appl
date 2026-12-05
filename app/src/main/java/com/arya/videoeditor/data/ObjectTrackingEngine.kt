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
import kotlin.math.sqrt

object ObjectTrackingEngine {
    private const val STEP_MS = 200L
    private const val MAX_DIMENSION = 1280f
    private const val INITIAL_RADIUS = 0.24f
    private const val FOLLOW_RADIUS = 0.30f

    private enum class Kind { FACE, OBJECT }
    private data class Candidate(
        val kind: Kind,
        val trackingId: Int?,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float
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
                .enableTracking()
                .build()
        )
        val objectDetector = ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .enableMultipleObjects()
                .build()
        )
        val samples = mutableListOf<TrackingSample>()
        var objectModelFailure: Exception? = null
        try {
            retriever.setDataSource(context, Uri.parse(sourceUri))
            var targetKind: Kind? = null
            var targetTrackingId: Int? = null
            var x = centerX.coerceIn(0f, 1f)
            var y = centerY.coerceIn(0f, 1f)
            var w = boxWidth.coerceIn(0.02f, 1f)
            var h = boxHeight.coerceIn(0.02f, 1f)
            var time = startSourceTimeMs

            while (time <= endSourceTimeMs) {
                currentCoroutineContext().ensureActive()
                val original = retriever.getFrameAtTime(time * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                if (original == null) {
                    if (targetKind != null) samples += lost(time, x, y, w, h)
                    time += STEP_MS
                    continue
                }
                val bitmap = resize(original)
                if (bitmap !== original) original.recycle()
                try {
                    val input = InputImage.fromBitmap(bitmap, 0)
                    val found = mutableListOf<Candidate>()
                    Tasks.await(faceDetector.process(input)).forEach { face ->
                        found += face.boundingBox.candidate(Kind.FACE, face.trackingId, bitmap.width, bitmap.height)
                    }
                    val detectedObjects = try {
                        Tasks.await(objectDetector.process(input)).also { objectModelFailure = null }
                    } catch (error: Exception) {
                        objectModelFailure = error
                        emptyList()
                    }
                    detectedObjects.forEach { obj ->
                        found += obj.boundingBox.candidate(Kind.OBJECT, obj.trackingId, bitmap.width, bitmap.height)
                    }
                    val objectModelRequired = targetKind == Kind.OBJECT ||
                        (targetKind == null && found.none { it.kind == Kind.FACE })
                    if (objectModelRequired && objectModelFailure != null) {
                        throw objectModelFailure!!
                    }

                    if (targetKind == null) {
                        val first = found.minByOrNull { distance(it.x, it.y, x, y) }
                        if (first == null || distance(first.x, first.y, x, y) > INITIAL_RADIUS) {
                            return@withContext emptyList()
                        }
                        targetKind = first.kind
                        targetTrackingId = first.trackingId
                        x = first.x
                        y = first.y
                        w = first.width
                        h = first.height
                        samples += first.sample(time)
                    } else {
                        val matchingKind = found.filter { it.kind == targetKind }
                        val next = targetTrackingId?.let { id ->
                            matchingKind.firstOrNull { it.trackingId == id }
                        } ?: matchingKind.minByOrNull { distance(it.x, it.y, x, y) }
                        if (next != null && distance(next.x, next.y, x, y) <= FOLLOW_RADIUS) {
                            targetTrackingId = next.trackingId
                            x = next.x
                            y = next.y
                            w = next.width
                            h = next.height
                            samples += next.sample(time)
                        } else {
                            samples += lost(time, x, y, w, h)
                        }
                    }
                } finally {
                    bitmap.recycle()
                }
                time += STEP_MS
            }
        } finally {
            faceDetector.close()
            objectDetector.close()
            retriever.release()
        }
        samples
    }

    private fun resize(bitmap: Bitmap): Bitmap {
        val longest = max(bitmap.width, bitmap.height).toFloat()
        if (longest <= MAX_DIMENSION) return bitmap
        val ratio = MAX_DIMENSION / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun Rect.candidate(kind: Kind, trackingId: Int?, imageWidth: Int, imageHeight: Int) = Candidate(
        kind = kind,
        trackingId = trackingId,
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

    private fun Candidate.sample(time: Long) = TrackingSample(
        sourceTimeMs = time,
        normalizedCenterX = x,
        normalizedCenterY = y,
        normalizedWidth = width,
        normalizedHeight = height
    )

    private fun lost(time: Long, x: Float, y: Float, width: Float, height: Float) = TrackingSample(
        sourceTimeMs = time,
        normalizedCenterX = x,
        normalizedCenterY = y,
        normalizedWidth = width,
        normalizedHeight = height,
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
