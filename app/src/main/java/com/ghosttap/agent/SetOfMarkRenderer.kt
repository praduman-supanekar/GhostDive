package com.ghosttap.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Base64
import java.io.ByteArrayOutputStream

object SetOfMarkRenderer {

    fun annotate(
        base64Jpeg: String?,
        bounds: Map<Int, Rect>,
        screenW: Int,
        screenH: Int
    ): String? {
        if (base64Jpeg.isNullOrBlank() || bounds.isEmpty()) return base64Jpeg
        return try {
            val raw = Base64.decode(base64Jpeg, Base64.DEFAULT)
            val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return base64Jpeg
            val bmp = decoded.copy(Bitmap.Config.ARGB_8888, true)
            if (decoded !== bmp) decoded.recycle()

            val sw = if (screenW > 100) screenW.toFloat() else bmp.width.toFloat()
            val sh = if (screenH > 100) screenH.toFloat() else bmp.height.toFloat()
            val sx = bmp.width.toFloat() / sw
            val sy = bmp.height.toFloat() / sh

            val canvas = Canvas(bmp)
            val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = maxOf(2f, bmp.width / 360f)
                color = Color.argb(175, 255, 75, 75)
            }
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.argb(235, 220, 38, 38)
            }
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = maxOf(18f, bmp.width / 36f)
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }

            var drawn = 0
            for ((id, r) in bounds) {
                if (drawn >= 55) break
                val left = (r.left * sx).coerceIn(0f, bmp.width - 4f)
                val top = (r.top * sy).coerceIn(0f, bmp.height - 4f)
                val right = (r.right * sx).coerceIn(left + 4f, bmp.width.toFloat())
                val bottom = (r.bottom * sy).coerceIn(top + 4f, bmp.height.toFloat())
                if ((right - left) < 12f || (bottom - top) < 12f) continue

                canvas.drawRect(left, top, right, bottom, boxPaint)
                val label = "#$id"
                val tw = textPaint.measureText(label)
                val padX = 6f
                val padY = 4f
                val pillW = tw + padX * 2f
                val pillH = textPaint.textSize + padY * 2f
                val px = left.coerceIn(0f, (bmp.width - pillW).coerceAtLeast(0f))
                val py = top.coerceIn(0f, (bmp.height - pillH).coerceAtLeast(0f))
                canvas.drawRoundRect(RectF(px, py, px + pillW, py + pillH), 6f, 6f, pillPaint)
                canvas.drawText(label, px + padX, py + pillH - padY - 2f, textPaint)
                drawn++
            }

            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 72, out)
            bmp.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            base64Jpeg
        }
    }
}
