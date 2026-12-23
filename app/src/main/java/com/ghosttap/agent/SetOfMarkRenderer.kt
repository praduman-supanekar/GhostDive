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
        if (base64Jpeg.isNullOrBlank()) return base64Jpeg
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

            // Mode A: Sparse AX / Games / Canvas (< 4 clickable nodes) -> Draw 10x10 Pixel Coordinate Grid!
            if (bounds.size < 4) {
                val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f
                    color = Color.argb(115, 56, 189, 248)
                }
                val coordBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.argb(190, 15, 23, 42)
                }
                val coordText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(125, 211, 252)
                    textSize = maxOf(14f, bmp.width / 46f)
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                }
                for (i in 1..9) {
                    val gx = bmp.width * (i / 10f)
                    val gy = bmp.height * (i / 10f)
                    canvas.drawLine(gx, 0f, gx, bmp.height.toFloat(), gridPaint)
                    canvas.drawLine(0f, gy, bmp.width.toFloat(), gy, gridPaint)
                    val xReal = (sw * (i / 10f)).toInt().toString()
                    val yReal = (sh * (i / 10f)).toInt().toString()
                    canvas.drawRect(gx - 22f, 2f, gx + 26f, coordText.textSize + 8f, coordBg)
                    canvas.drawText(xReal, gx - 18f, coordText.textSize + 4f, coordText)
                    canvas.drawRect(2f, gy - coordText.textSize / 2f - 3f, 56f, gy + coordText.textSize / 2f + 5f, coordBg)
                    canvas.drawText(yReal, 5f, gy + coordText.textSize / 2f, coordText)
                }
            }

            // Mode B: Crisp Red [#ID] Set-of-Mark Badges for all detected UI controls
            if (bounds.isNotEmpty()) {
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
