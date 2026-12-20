package com.premraj.safeshake.photo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import com.premraj.safeshake.core.EmergencyLocation
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** Produces an ordinary JPEG with a readable GPS/time panel, not a fabricated map screenshot. */
object GpsPhotoStamp {
    fun stamp(
        jpeg: ByteArray,
        location: EmergencyLocation?,
        address: String? = null,
        capturedAt: Long = System.currentTimeMillis(),
    ): ByteArray {
        require(jpeg.isNotEmpty() && jpeg.size <= PhotoPolicy.MAX_RAW_JPEG_BYTES)
        val bitmaps = linkedSetOf<Bitmap>()
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Camera did not return a JPEG image" }
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = 1
                while (max(bounds.outWidth, bounds.outHeight) / inSampleSize > MAX_EDGE * 2) inSampleSize *= 2
            }
            var source = requireNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)) {
                "Camera image could not be decoded"
            }.also { bitmaps.add(it) }
            val matrix = exifMatrix(jpeg)
            if (!matrix.isIdentity) {
                source = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true).also { bitmaps.add(it) }
            }
            val scale = min(1f, MAX_EDGE.toFloat() / max(source.width, source.height))
            val width = max(1, (source.width * scale).toInt())
            val height = max(1, (source.height * scale).toInt())
            var stamped = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmaps.add(it) }
            Canvas(stamped).apply {
                drawBitmap(source, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                drawPanel(this, width, height, PhotoStampText.lines(location, address, capturedAt))
            }
            var quality = 88
            repeat(8) {
                val output = ByteArrayOutputStream()
                check(stamped.compress(Bitmap.CompressFormat.JPEG, quality, output)) { "Photo encoding failed" }
                val encoded = output.toByteArray()
                if (encoded.size <= PhotoPolicy.MAX_PHOTO_BYTES) return encoded
                if (quality > 58) quality -= 10
                else {
                    stamped = Bitmap.createScaledBitmap(stamped, max(1, stamped.width * 4 / 5), max(1, stamped.height * 4 / 5), true)
                        .also { bitmaps.add(it) }
                }
            }
            error("Photo could not fit the private storage limit")
        } finally {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun drawPanel(canvas: Canvas, width: Int, height: Int, details: List<String>) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
        val padding = max(8f, width / 48f)
        val available = max(1f, width - padding * 2)
        var textSize = (width / 42f).coerceIn(12f, 40f)
        var lines: List<String>
        var lineHeight: Float
        var panelHeight: Float
        do {
            paint.textSize = textSize
            lines = listOf("SafeShake · SOS photo") + details.flatMap { wrap(it, paint, available) }
            lineHeight = paint.fontSpacing * 1.08f
            panelHeight = padding * 2 + lines.size * lineHeight
            if (panelHeight <= height * .82f || textSize <= 8f) break
            textSize -= 1f
        } while (true)
        val top = max(0f, height - panelHeight)
        paint.color = Color.argb(220, 14, 24, 32)
        canvas.drawRect(0f, top, width.toFloat(), height.toFloat(), paint)
        paint.color = Color.rgb(84, 224, 208)
        canvas.drawRect(0f, top, max(3f, width / 320f), height.toFloat(), paint)
        var baseline = top + padding - paint.fontMetrics.top
        lines.forEachIndexed { index, line ->
            paint.color = if (index == 0) Color.rgb(125, 238, 224) else Color.WHITE
            canvas.drawText(line, padding, baseline, paint)
            baseline += lineHeight
        }
    }

    private fun wrap(text: String, paint: Paint, width: Float): List<String> {
        val output = mutableListOf<String>()
        var remaining = text
        while (remaining.isNotEmpty()) {
            var count = paint.breakText(remaining, true, width, null).coerceAtLeast(1)
            if (count < remaining.length) {
                val space = remaining.lastIndexOf(' ', count - 1)
                if (space > count / 2) count = space
            }
            output.add(remaining.take(count).trim())
            remaining = remaining.drop(count).trimStart()
        }
        return output
    }

    private fun exifMatrix(jpeg: ByteArray): Matrix {
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(jpeg)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
            }
        }
    }

    private const val MAX_EDGE = 1600
}
