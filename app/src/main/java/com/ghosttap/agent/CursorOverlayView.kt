package com.ghosttap.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View

class CursorOverlayView(context: Context) : View(context) {
    private var cursorX = -200f
    private var cursorY = -200f
    private var rippleProgress = 1f
    private val trail = mutableListOf<PointF>()

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22D3EE")
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A78BFA")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F472B6")
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
    }

    fun showTap(x: Float, y: Float) {
        cursorX = x
        cursorY = y
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 550L
            addUpdateListener {
                rippleProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun showDrawTrail(points: List<PointF>) {
        trail.clear()
        trail.addAll(points)
        if (points.isNotEmpty()) {
            cursorX = points.last().x
            cursorY = points.last().y
        }
        invalidate()
        postDelayed({
            trail.clear()
            invalidate()
        }, 1200L)
    }

    fun hideCursor() {
        cursorX = -200f
        cursorY = -200f
        trail.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (trail.size >= 2) {
            val path = Path()
            path.moveTo(trail[0].x, trail[0].y)
            for (i in 1 until trail.size) path.lineTo(trail[i].x, trail[i].y)
            canvas.drawPath(path, trailPaint)
        }
        if (cursorX >= 0f && cursorY >= 0f) {
            ringPaint.alpha = ((1f - rippleProgress) * 230).toInt()
            canvas.drawCircle(cursorX, cursorY, 22f + rippleProgress * 54f, ringPaint)
            canvas.drawCircle(cursorX, cursorY, 14f, corePaint)
        }
    }
}
