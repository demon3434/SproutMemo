package com.sproutmemo.android.ui.components.imageeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.media.FileUtils
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

internal object ImageEditorBitmapIo {

    fun loadEditableBitmap(
        context: Context,
        uri: Uri,
        initialRotation: Float = 0f,
        maxEdge: Int = 1920
    ): Bitmap? {
        val isRemote = uri.scheme.equals("http", ignoreCase = true) ||
            uri.scheme.equals("https", ignoreCase = true)
        val authToken = if (isRemote) ApiClient.getTokenManager(context).getAccessTokenSync() else null
        var tempDownloaded: File? = null
        val workingUri: Uri

        try {
            if (isRemote) {
                tempDownloaded = File(context.cacheDir, "EDT_DL_${System.nanoTime()}.tmp")
                FileUtils.openUriStream(context, uri, authToken)?.use { input ->
                    FileOutputStream(tempDownloaded).use { output -> input.copyTo(output) }
                }
                if (!tempDownloaded.exists() || tempDownloaded.length() == 0L) {
                    tempDownloaded.delete()
                    return null
                }
                workingUri = Uri.fromFile(tempDownloaded)
            } else {
                workingUri = uri
            }

            val transformMatrix = FileUtils.readExifTransformMatrix(context, workingUri)
            if (initialRotation % 360f != 0f) {
                transformMatrix.postRotate(initialRotation)
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            FileUtils.openUriStream(context, workingUri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var inSampleSize = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            if (longest > maxEdge) {
                inSampleSize = (longest.toFloat() / maxEdge.toFloat()).toInt().coerceAtLeast(1)
            }

            val decodeOpts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                this.inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var bitmap = FileUtils.openUriStream(context, workingUri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val currLongest = max(bitmap.width, bitmap.height)
            if (currLongest > maxEdge) {
                val scale = maxEdge.toFloat() / currLongest.toFloat()
                val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
                val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                if (scaled !== bitmap) {
                    bitmap.recycle()
                    bitmap = scaled
                }
            }

            if (!transformMatrix.isIdentity) {
                val transformed = Bitmap.createBitmap(
                    bitmap, 0, 0, bitmap.width, bitmap.height, transformMatrix, true
                )
                if (transformed !== bitmap) {
                    bitmap.recycle()
                    bitmap = transformed
                }
            }

            if (bitmap.config != Bitmap.Config.ARGB_8888 || !bitmap.isMutable) {
                val mutableCopy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                if (mutableCopy !== bitmap) bitmap.recycle()
                return mutableCopy
            }
            return bitmap
        } catch (e: Exception) {
            e.printStackTrace()
            return null
        } finally {
            tempDownloaded?.delete()
        }
    }

    fun saveCheckpointBitmap(bitmap: Bitmap, checkpointDir: File): File {
        if (!checkpointDir.exists()) checkpointDir.mkdirs()
        val file = File(checkpointDir, "CHK_${System.nanoTime()}.jpg")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            out.flush()
        }
        return file
    }

    fun loadCheckpointBitmap(file: File): Bitmap? {
        if (!file.exists()) return null
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val mutable = decoded.copy(Bitmap.Config.ARGB_8888, true)
        if (mutable !== decoded) decoded.recycle()
        return mutable
    }

    fun exportEditedImage(
        bitmap: Bitmap,
        annotations: List<ImageAnnotation>,
        outputDir: File
    ): File? {
        if (!outputDir.exists()) outputDir.mkdirs()
        val baked = ImageEditorRenderer.bakeBitmap(bitmap, annotations)
        val outFile = File(outputDir, "EDT_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.jpg")
        val saved = FileUtils.compressBitmapToJpeg(baked, outFile)
        baked.recycle()
        return saved
    }
}

