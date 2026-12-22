package com.ghosttap.agent

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.EditText
import android.widget.TextView

object UiKit {
    const val BG_VOID = 0xFF06090F.toInt()
    const val BG_CARD = 0xFF0E1422.toInt()
    const val BG_CARD_ALT = 0xFF131B2E.toInt()
    const val BG_INPUT = 0xFF080C16.toInt()
    const val BORDER_SUBTLE = 0xFF1E293B.toInt()
    const val BORDER_ACCENT = 0xFF2B4263.toInt()

    const val TEXT_PRIMARY = 0xFFF8FAFC.toInt()
    const val TEXT_SECONDARY = 0xFF94A3B8.toInt()
    const val TEXT_MUTED = 0xFF64748B.toInt()

    const val CYAN = 0xFF38BDF8.toInt()
    const val BLUE = 0xFF3B82F6.toInt()
    const val EMERALD = 0xFF10B981.toInt()
    const val AMBER = 0xFFF59E0B.toInt()
    const val ROSE = 0xFFF43F5E.toInt()

    fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    fun cardBg(
        ctx: Context,
        fill: Int = BG_CARD,
        stroke: Int = BORDER_SUBTLE,
        radiusDp: Int = 20,
        strokeDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = ctx.dp(radiusDp).toFloat()
        setStroke(ctx.dp(strokeDp), stroke)
    }

    fun heroCardBg(ctx: Context): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xFF121C30.toInt(), 0xFF0B101C.toInt())
    ).apply {
        cornerRadius = ctx.dp(24).toFloat()
        setStroke(ctx.dp(1), BORDER_ACCENT)
    }

    fun gradientPill(
        ctx: Context,
        startColor: Int = 0xFF0EA5E9.toInt(),
        endColor: Int = 0xFF3B82F6.toInt(),
        radiusDp: Int = 16
    ): Drawable {
        val shape = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(startColor, endColor)
        ).apply {
            cornerRadius = ctx.dp(radiusDp).toFloat()
        }
        return RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape, null)
    }

    fun solidPill(
        ctx: Context,
        fill: Int,
        stroke: Int = Color.TRANSPARENT,
        radiusDp: Int = 99
    ): Drawable {
        val shape = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = ctx.dp(radiusDp).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(ctx.dp(1), stroke)
        }
        return RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), shape, null)
    }

    fun styledInput(ctx: Context, hintText: String, mono: Boolean = false): EditText = EditText(ctx).apply {
        hint = hintText
        setTextColor(TEXT_PRIMARY)
        setHintTextColor(TEXT_MUTED)
        textSize = 13.5f
        typeface = if (mono) Typeface.MONOSPACE else Typeface.SANS_SERIF
        background = cardBg(ctx, fill = BG_INPUT, stroke = BORDER_SUBTLE, radiusDp = 14)
        setPadding(ctx.dp(14), ctx.dp(12), ctx.dp(14), ctx.dp(12))
        isSingleLine = true
    }

    fun sectionTitle(ctx: Context, textStr: String): TextView = TextView(ctx).apply {
        text = textStr.uppercase()
        textSize = 11f
        letterSpacing = 0.12f
        setTextColor(TEXT_MUTED)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    fun badge(ctx: Context, label: String, fg: Int, bg: Int): TextView = TextView(ctx).apply {
        text = label
        textSize = 11f
        setTextColor(fg)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        gravity = Gravity.CENTER
        background = solidPill(ctx, fill = bg, stroke = fg and 0x55FFFFFF)
        setPadding(ctx.dp(10), ctx.dp(4), ctx.dp(10), ctx.dp(4))
    }
}
