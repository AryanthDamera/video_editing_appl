package com.arya.videoeditor.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import com.arya.videoeditor.data.OverlayLayer
import com.arya.videoeditor.data.OverlayType
import com.arya.videoeditor.data.VideoClip
import com.arya.videoeditor.data.positionAt
import kotlin.math.min

/**
 * Draws one timeline overlay into the exported clip's frames.
 *
 * CanvasOverlay provides a frame-sized transparent canvas and refreshes it for each
 * presentation timestamp, so visibility and tracked position can change during export.
 */
@UnstableApi
class TimelineLayerCanvasOverlay private constructor(
    private val layer: OverlayLayer,
    private val clip: VideoClip,
    private val clipTimelineStartMs: Long,
    private val previewWidthPx: Float,
    private val previewHeightPx: Float,
    private val density: Float,
    private val scaledDensity: Float,
    private val imageBitmap: Bitmap?
) : CanvasOverlay(true) {

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var cachedTextLayout: StaticLayout? = null
    private var cachedTextSize = -1f
    private var cachedLayoutWidth = -1

    override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
        canvas.drawColor(android.graphics.Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val localTimeMs = (presentationTimeUs / 1_000L).coerceAtLeast(0L)
        val timelineTimeMs = clipTimelineStartMs + localTimeMs
        if (!layer.isVisibleAt(timelineTimeMs)) return

        val sourceTimeMs = (clip.trimStartMs + localTimeMs).coerceIn(
            clip.trimStartMs,
            clip.trimEndMs
        )
        val trackedPosition = positionAt(layer, clip.id, sourceTimeMs)
        val displayScale = min(
            previewWidthPx / canvas.width.coerceAtLeast(1),
            previewHeightPx / canvas.height.coerceAtLeast(1)
        ).coerceAtLeast(0.0001f)
        val displayedVideoWidth = canvas.width * displayScale
        val displayedVideoHeight = canvas.height * displayScale
        val letterboxLeft = (previewWidthPx - displayedVideoWidth) / 2f
        val letterboxTop = (previewHeightPx - displayedVideoHeight) / 2f
        val previewX = (trackedPosition?.normalizedX ?: layer.normalizedX).coerceIn(0f, 1f) * previewWidthPx
        val previewY = (trackedPosition?.normalizedY ?: layer.normalizedY).coerceIn(0f, 1f) * previewHeightPx
        val centerX = (previewX - letterboxLeft) / displayScale
        val centerY = (previewY - letterboxTop) / displayScale
        val previewScale = 1f / displayScale

        canvas.save()
        canvas.rotate(layer.rotationDegrees, centerX, centerY)
        // Compose applies scale to the complete layer after measuring text/image content.
        // Apply it to the Canvas as a transform so text wrapping remains unchanged.
        canvas.scale(layer.scale, layer.scale, centerX, centerY)

        when (layer.type) {
            OverlayType.TEXT -> drawText(canvas, centerX, centerY, previewScale)
            OverlayType.IMAGE -> drawImage(canvas, centerX, centerY, previewScale)
        }

        canvas.restore()
    }

    private fun drawText(canvas: Canvas, centerX: Float, centerY: Float, previewScale: Float) {
        val text = layer.text
        if (text.isBlank()) return

        // Compose preview uses fontSizeSp in scaled pixels, then the layer graphics transform.
        // Convert that exact preview size into export-frame pixels using the measured FIT scale.
        val textSize = (layer.fontSizeSp * scaledDensity * previewScale)
            .coerceAtLeast(1f)
        val layoutWidth = ((previewWidthPx - 10f * density) * previewScale)
            .toInt().coerceAtLeast(1)
        if (cachedTextLayout == null || cachedTextSize != textSize || cachedLayoutWidth != layoutWidth) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = layer.colorArgb.toInt()
                this.textSize = textSize
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            cachedTextLayout = StaticLayout.Builder
                .obtain(text, 0, text.length, paint, layoutWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .build()
            cachedTextSize = textSize
            cachedLayoutWidth = layoutWidth
        }

        val layout = cachedTextLayout ?: return
        var widestLine = 0f
        for (line in 0 until layout.lineCount) {
            widestLine = maxOf(widestLine, layout.getLineWidth(line))
        }

        // Preview places Text at the top-start of a centered 112dp-minimum layer box,
        // with 5dp horizontal and 3dp vertical padding. Recreate that same anchor here.
        val horizontalPadding = 5f * density * previewScale
        val verticalPadding = 3f * density * previewScale
        val minimumBoxSize = 112f * density * previewScale
        val boxWidth = maxOf(minimumBoxSize, widestLine + horizontalPadding * 2f)
        val boxHeight = maxOf(minimumBoxSize, layout.height + verticalPadding * 2f)

        canvas.save()
        canvas.translate(
            centerX - boxWidth / 2f + horizontalPadding,
            centerY - boxHeight / 2f + verticalPadding
        )
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawImage(canvas: Canvas, centerX: Float, centerY: Float, previewScale: Float) {
        val bitmap = imageBitmap ?: return
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return

        val maxDimension = 112f * density * previewScale
        val factor = min(maxDimension / bitmap.width, maxDimension / bitmap.height)
        val width = bitmap.width * factor
        val height = bitmap.height * factor
        val destination = RectF(
            centerX - width / 2f,
            centerY - height / 2f,
            centerX + width / 2f,
            centerY + height / 2f
        )
        canvas.drawBitmap(bitmap, null, destination, imagePaint)
    }

    override fun release() {
        super.release()
        imageBitmap?.takeIf { !it.isRecycled }?.recycle()
    }

    companion object {
        fun create(
            context: Context,
            layer: OverlayLayer,
            clip: VideoClip,
            clipTimelineStartMs: Long,
            previewWidthPx: Float,
            previewHeightPx: Float
        ): TimelineLayerCanvasOverlay {
            val metrics = context.resources.displayMetrics
            val bitmap = if (layer.type == OverlayType.IMAGE) {
                decodeImage(context, layer.imageUri?.let(Uri::parse))
                    ?: throw IllegalStateException("Could not read image overlay: ${layer.name}. Re-add this image and export again.")
            } else {
                null
            }
            return TimelineLayerCanvasOverlay(
                layer = layer,
                clip = clip,
                clipTimelineStartMs = clipTimelineStartMs,
                previewWidthPx = previewWidthPx.coerceAtLeast(1f),
                previewHeightPx = previewHeightPx.coerceAtLeast(1f),
                density = metrics.density,
                scaledDensity = metrics.scaledDensity,
                imageBitmap = bitmap
            )
        }

        private fun decodeImage(context: Context, uri: Uri?): Bitmap? {
            if (uri == null) return null
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = resolver.openInputStream(uri) ?: return null
            boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (bounds.outWidth / sampleSize > 2048 || bounds.outHeight / sampleSize > 2048) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }
    }
}
