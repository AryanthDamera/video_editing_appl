package com.arya.videoeditor.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

class ThumbnailCache(private val context: Context) {
    private val directory = File(context.cacheDir, "video_thumbnails").apply { mkdirs() }

    suspend fun get(uriString: String): Bitmap? = withContext(Dispatchers.IO) {
        val file = File(directory, "${sha256(uriString)}.jpg")
        if (file.exists()) return@withContext BitmapFactory.decodeFile(file.absolutePath)

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(uriString))
            val frame = retriever.getScaledFrameAtTime(700_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
                ?: retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
                ?: return@withContext null
            file.outputStream().use { output -> frame.compress(Bitmap.CompressFormat.JPEG, 78, output) }
            frame
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
