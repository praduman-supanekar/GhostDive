package com.ghosttap.agent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager

class GhostGuideOverlay(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var overlayView: GuideCanvasView? = null

    private var numberBounds: Map<Int, Rect> = emptyMap()
    private var spotlightRect: Rect? = null
    private var spotlightLabel: String = ""

    val isShowingNumbers: Boolean get() = numberBounds.isNotEmpty()

    fun showNumbers(bounds: Map<Int, Rect>) {
        numberBounds = bounds
        spotlightRect = null
        spotlightLabel = ""
        ensureAttached()
        overlayView?.invalidate()
    }

    fun showSpotlight(rect: Rect, label: String) {
        spotlightRect = Rect(rect)
        spotlightLabel = label.take(72)
        ensureAttached()
        overlayView?.invalidate()
    }

    fun clear() {
        numberBounds = emptyMap()
        spotlightRect = null
        spotlightLabel = ""
        val v = overlayView ?: return
        runCatching { wm.removeView(v) }
        overlayView = null
    }

    private fun ensureAttached() {
        if (overlayView != null) return
        val v = GuideCanvasView(context)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        runCatching {
            wm.addView(v, params)
            overlayView = v
        }
    }

    private inner class GuideCanvasView(ctx: Context) : View(ctx) {
        private val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(235, 220, 38, 38)
        }
        private val badgeBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.argb(220, 255, 255, 255)
        }
        private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        private val spotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(42, 56, 189, 248)
        }
        private val spotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 8f
            color = Color.argb(245, 56, 189, 248)
        }
        private val spotOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.argb(165, 244, 63, 94)
        }
        private val tipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(240, 15, 23, 42)
        }
        private val tipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(245, 244, 63, 94)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)

            // 1. Live Number Badges ("नंबर दाखव" -> "12 दाब")
            var drawn = 0
            for ((id, r) in numberBounds) {
                if (drawn >= 55) break
                if (r.width() < 16 || r.height() < 16) continue
                val label = "$id"
                val tw = badgeText.measureText(label)
                val padX = 12f
                val padY = 6f
                val pw = tw + padX * 2f
                val ph = badgeText.textSize + padY * 2f
                val x = r.left.toFloat().coerceIn(4f, (width - pw - 4f).coerceAtLeast(4f))
                val y = r.top.toFloat().coerceIn(4f, (height - ph - 4f).coerceAtLeast(4f))
                val rf = RectF(x, y, x + pw, y + ph)
                canvas.drawRoundRect(rf, 10f, 10f, badgeBg)
                canvas.drawRoundRect(rf, 10f, 10f, badgeBorder)
                canvas.drawText(label, x + padX, y + ph - padY - 3f, badgeText)
                drawn++
            }

            // 2. Skydive-Style Spotlight + Arrow + Tooltip (Guide Mode)
            val sr = spotlightRect ?: return
            val box = RectF(
                (sr.left - 8f).coerceAtLeast(4f),
                (sr.top - 8f).coerceAtLeast(4f),
                (sr.right + 8f).coerceAtMost(width - 4f),
                (sr.bottom + 8f).coerceAtMost(height - 4f)
            )
            canvas.drawRoundRect(box, 18f, 18f, spotFill)
            canvas.drawRoundRect(box, 18f, 18f, spotStroke)
            canvas.drawRoundRect(
                RectF(box.left - 8f, box.top - 8f, box.right + 8f, box.bottom + 8f),
                24f, 24f, spotOuter
            )

            val cx = box.centerX()
            val showAbove = box.top > 180f
            val tipY = if (showAbove) box.top - 110f else box.bottom + 42f
            val textToDraw = spotlightLabel.ifBlank { "Tap here" }
            val tw = tipText.measureText(textToDraw)
            val pillW = (tw + 48f).coerceAtMost(width - 32f)
            val pillH = 74f
            val pillX = (cx - pillW / 2f).coerceIn(16f, (width - pillW - 16f).coerceAtLeast(16f))
            val pillRf = RectF(pillX, tipY, pillX + pillW, tipY + pillH)
            canvas.drawRoundRect(pillRf, 18f, 18f, tipBg)
            canvas.drawRoundRect(pillRf, 18f, 18f, spotStroke)
            canvas.drawText(textToDraw, pillX + 24f, tipY + 48f, tipText)

            // Directional pointer triangle
            val tri = Path()
            if (showAbove) {
                tri.moveTo(cx, box.top - 10f)
                tri.lineTo(cx - 18f, pillRf.bottom)
                tri.lineTo(cx + 18f, pillRf.bottom)
            } else {
                tri.moveTo(cx, box.bottom + 10f)
                tri.lineTo(cx - 18f, pillRf.top)
                tri.lineTo(cx + 18f, pillRf.top)
            }
            tri.close()
            canvas.drawPath(tri, arrowPaint)
        }
    }
}
