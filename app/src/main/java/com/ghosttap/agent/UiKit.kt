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
    // Matte Obsidian & Titanium Palette (Apple / Nothing OS / Linear / Gemini Dark)
    const val BG_VOID = 0xFF09090B.toInt()
    const val BG_CARD = 0xFF111114.toInt()
    const val BG_CARD_ALT = 0xFF18181D.toInt()
    const val BG_INPUT = 0xFF0D0D10.toInt()
    const val BORDER_SUBTLE = 0xFF24242B.toInt()
    const val BORDER_ACCENT = 0xFF34343E.toInt()

    const val TEXT_PRIMARY = 0xFFFAFAFA.toInt()
    const val TEXT_SECONDARY = 0xFFA1A1AA.toInt()
    const val TEXT_MUTED = 0xFF71717A.toInt()

    // Refined Muted Semantic Accents (never garish neon)
    const val CYAN = 0xFFE4E4E7.toInt()
    const val BLUE = 0xFF60A5FA.toInt()
    const val EMERALD = 0xFF34D399.toInt()
    const val AMBER = 0xFFEAB308.toInt()
    const val ROSE = 0xFFF87171.toInt()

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
        if (stroke != Color.TRANSPARENT) setStroke(ctx.dp(strokeDp), stroke)
    }

    fun heroCardBg(ctx: Context): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xFF17171C.toInt(), 0xFF0F0F12.toInt())
    ).apply {
        cornerRadius = ctx.dp(24).toFloat()
        setStroke(ctx.dp(1), BORDER_ACCENT)
    }

    // Refined Metallic Graphite Primary Pill (safe with white text across MainActivity)
    fun gradientPill(
        ctx: Context,
        startColor: Int = 0xFF2C2C36.toInt(),
        endColor: Int = 0xFF1E1E26.toInt(),
        radiusDp: Int = 16
    ): Drawable {
        val shape = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(startColor, endColor)
        ).apply {
            cornerRadius = ctx.dp(radiusDp).toFloat()
            setStroke(ctx.dp(1), 0xFF454554.toInt())
        }
        return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, null)
    }

    // Flagship High-Contrast White CTA Pill (for dark #09090B text)
    fun primaryWhitePill(ctx: Context, radiusDp: Int = 99): Drawable {
        val shape = GradientDrawable().apply {
            setColor(0xFFFAFAFA.toInt())
            cornerRadius = ctx.dp(radiusDp).toFloat()
        }
        return RippleDrawable(ColorStateList.valueOf(0x28000000), shape, null)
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
        return RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), shape, null)
    }

    fun styledInput(ctx: Context, hintText: String, mono: Boolean = false): EditText = EditText(ctx).apply {
        hint = hintText
        setTextColor(TEXT_PRIMARY)
        setHintTextColor(TEXT_MUTED)
        textSize = 14f
        typeface = if (mono) Typeface.MONOSPACE else Typeface.SANS_SERIF
        background = cardBg(ctx, fill = 0xFF141418.toInt(), stroke = BORDER_SUBTLE, radiusDp = 16)
        setPadding(ctx.dp(16), ctx.dp(13), ctx.dp(16), ctx.dp(13))
        isSingleLine = true
    }

    fun sectionTitle(ctx: Context, textStr: String): TextView = TextView(ctx).apply {
        text = textStr.uppercase()
        textSize = 10.5f
        letterSpacing = 0.14f
        setTextColor(TEXT_MUTED)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    fun badge(ctx: Context, label: String, fg: Int, bg: Int): TextView = TextView(ctx).apply {
        text = label
        textSize = 10.5f
        setTextColor(fg)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        gravity = Gravity.CENTER
        background = solidPill(ctx, fill = bg, stroke = fg and 0x38FFFFFF)
        setPadding(ctx.dp(10), ctx.dp(4), ctx.dp(10), ctx.dp(4))
    }
}
