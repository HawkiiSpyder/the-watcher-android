package com.hawkii.jevwatcher.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable

/**
 * Shared Editorial High-Contrast Palette & Drawable Helpers for The Watcher:
 * Jet Black (#0A0A0A), Crisp White (#FFFFFF), Cool Gray (#D4D6DC),
 * Electric Yellow (#F4E426), Burnt Orange (#E85D04).
 */
object WatcherTheme {
    val BG_ROOT: Int = Color.parseColor("#0A0A0A")
    val BG_CARD: Int = Color.parseColor("#141414")
    val BG_CARD_ALT: Int = Color.parseColor("#1F1F1F")
    val BORDER_SUBTLE: Int = Color.parseColor("#2E2E2E")
    val TEXT_PRIMARY: Int = Color.parseColor("#FFFFFF")
    val TEXT_SECONDARY: Int = Color.parseColor("#D4D6DC")
    val ACCENT_YELLOW: Int = Color.parseColor("#F4E426")
    val ACCENT_ORANGE: Int = Color.parseColor("#E85D04")
    val ACCENT_GREEN: Int = Color.parseColor("#22C55E")
    val ACCENT_RED: Int = Color.parseColor("#EF4444")

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun roundedBg(ctx: Context, fill: Int, radiusPx: Int, stroke: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx.toFloat()
            if (stroke != Color.TRANSPARENT) {
                setStroke(dp(ctx, 1), stroke)
            }
        }
    }
}

