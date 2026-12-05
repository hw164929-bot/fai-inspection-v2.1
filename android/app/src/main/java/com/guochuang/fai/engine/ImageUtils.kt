package com.guochuang.fai.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

object ImageUtils {

    fun loadOrientedBitmap(context: Context, uri: Uri, maxSide: Int = 2000): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        val longest = max(opts.outWidth, opts.outHeight)
        var sample = 1
        while (longest / sample > maxSide) sample *= 2

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val rotation = context.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        if (rotation == 0f) return raw
        val matrix = Matrix().apply { postRotate(rotation) }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated != raw) raw.recycle()
        return rotated
    }

    fun cropNormalized(src: Bitmap, normRect: RectF?): Bitmap {
        if (normRect == null || normRect.width() < 0.05f || normRect.height() < 0.05f) return src
        val x = (normRect.left * src.width).roundToInt().coerceIn(0, src.width - 1)
        val y = (normRect.top * src.height).roundToInt().coerceIn(0, src.height - 1)
        val w = (normRect.width() * src.width).roundToInt().coerceIn(1, src.width - x)
        val h = (normRect.height() * src.height).roundToInt().coerceIn(1, src.height - y)
        return Bitmap.createBitmap(src, x, y, w, h)
    }

    fun saveCompressedImage(context: Context, src: Bitmap, fileName: String, maxSide: Int = 1280, quality: Int = 75): String {
        val dir = File(context.filesDir, "images")
        if (!dir.exists()) dir.mkdirs()
        val outFile = File(dir, fileName)
        val scaled = scaleDown(src, maxSide)
        FileOutputStream(outFile).use { fos ->
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, fos)
        }
        if (scaled != src) scaled.recycle()
        return outFile.absolutePath
    }

    private fun scaleDown(src: Bitmap, maxSide: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxSide) return src
        val ratio = maxSide.toFloat() / longest.toFloat()
        val w = (src.width * ratio).roundToInt().coerceAtLeast(1)
        val h = (src.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }
}
