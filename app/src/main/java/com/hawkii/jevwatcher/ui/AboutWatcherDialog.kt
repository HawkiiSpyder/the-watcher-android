package com.hawkii.jevwatcher.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

/**
 * Plain-English "About The Watcher" guide explaining what the app does,
 * every feature users can use, and how it helps in everyday life.
 */
object AboutWatcherDialog {

    const val SUPPORT_URL = "https://github.com/sponsors/HawkiiSpyder"

    fun show(activity: Activity) {
        fun dp(v: Int) = WatcherTheme.dp(activity, v)
        fun rounded(fill: Int, r: Int, stroke: Int) = WatcherTheme.roundedBg(activity, fill, r, stroke)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(WatcherTheme.BG_ROOT, dp(20), WatcherTheme.ACCENT_YELLOW)
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }

        // Electric Yellow accent stripe
        root.addView(View(activity).apply {
            background = rounded(WatcherTheme.ACCENT_YELLOW, dp(4), WatcherTheme.ACCENT_YELLOW)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(4)).apply { bottomMargin = dp(12) }
        })

        var dialog: AlertDialog? = null

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(activity).apply {
            text = "About The Watcher"
            setTextColor(WatcherTheme.TEXT_PRIMARY)
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(activity).apply {
            text = "Your private on-device guardian for focus & discipline"
            setTextColor(WatcherTheme.TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        })
        headerRow.addView(titleCol)
        headerRow.addView(TextView(activity).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(WatcherTheme.TEXT_PRIMARY)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(WatcherTheme.BG_CARD_ALT, dp(10), WatcherTheme.BORDER_SUBTLE)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { dialog?.dismiss() }
        })
        root.addView(headerRow)

        val maxHeight = (activity.resources.displayMetrics.heightPixels * 0.64f).toInt().coerceAtLeast(dp(320))
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxHeight,
            ).apply { topMargin = dp(12); bottomMargin = dp(10) }
        }
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(col)
        root.addView(scroll)

        fun addSection(title: String, body: String, accentBorder: Int = WatcherTheme.BORDER_SUBTLE) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(WatcherTheme.BG_CARD, dp(14), accentBorder)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(10) }
            }
            card.addView(TextView(activity).apply {
                text = title
                setTextColor(WatcherTheme.TEXT_PRIMARY)
                textSize = 14.5f
                typeface = Typeface.DEFAULT_BOLD
            })
            card.addView(TextView(activity).apply {
                text = body
                setTextColor(WatcherTheme.TEXT_SECONDARY)
                textSize = 12.5f
                setPadding(0, dp(6), 0, 0)
                setLineSpacing(dp(2).toFloat(), 1.0f)
            })
            col.addView(card)
        }

        addSection(
            "🛡️ What Is The Watcher?",
            "The Watcher is a free, 100% private guard that lives directly on your phone. It helps you cut out explicit content and distracting apps automatically—so you don't have to rely on willpower alone when you're tired, stressed, or scrolling late at night.",
            WatcherTheme.ACCENT_YELLOW,
        )

        addSection(
            "✨ How It Helps In Everyday Life",
            "• Breaks impulsive habits: Catches unwanted websites, videos, and apps in real time and gives you a calm pause screen to reset.\n" +
                "• Reclaims your time: Lock distracting apps during work, study, or bedtime so you can focus and be present with family.\n" +
                "• Builds real momentum: Your Clean Streak on the Home screen tracks your progress day by day.\n" +
                "• Removes the battle with yourself: Extend-only timers mean you make the smart decision once—and the app holds the line for you.",
        )

        addSection(
            "🧰 Everything You Can Do With It",
            "• 🌐 Network Shield: Blocks unwanted websites on both Wi-Fi and 5G before pages even load.\n" +
                "• 📱 Block Apps, Sites & Keywords: Pick any installed app (with icons!) or type any website/keyword you want off-limits.\n" +
                "• 🧠 On-Device Visual & Text AI: Quietly checks what's on screen right on your phone—works offline and catches things even inside apps.\n" +
                "• 📅 Lockable Schedules: Set Work, Study, Late-Night, or Weekend schedules for any day & time—and lock undoing them so you stick to your plan.\n" +
                "• ⏱️ Master Lock & Time-Locks: Commit to your settings for 1 hour, 24 hours, 7 days, or 30 days. You can always extend a lock, never shorten it.\n" +
                "• 🖼️ Gallery Photo Shuffle Pause Screen: Pick your favorite photos (family, goals, memories) to peacefully shuffle on screen whenever a cooldown pauses you.\n" +
                "• 🔒 Optional Anti-Uninstall Tamper Guard: Off by default. When you're ready for serious accountability, opt in for 1 hour up to 30 days—or Permanent.\n" +
                "• ✅ Safe App Whitelist: Keeps Phone & Emergency Calls always safe, and lets you whitelist trusted utility apps without ever allowing blacklisted apps or browsers to sneak past.",
        )

        addSection(
            "🔐 100% Local & Private — Always",
            "No account, no subscription, no ads, and no cloud servers. Every scan runs locally on your phone's chip, logs are encrypted with your device's hardware keystore, and old data cleans itself automatically.",
            WatcherTheme.ACCENT_ORANGE,
        )

        addSection(
            "💛 Free & Open Source — Optional Support",
            "The Watcher is 100% free for everyone with zero paywalls. If this app helps you stay focused and free, you can optionally chip in to support future Android, Linux, and Windows updates.",
            WatcherTheme.BORDER_SUBTLE,
        )

        val supportBtn = TextView(activity).apply {
            text = "💛 Support Free Development (Optional)"
            gravity = Gravity.CENTER
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(WatcherTheme.ACCENT_YELLOW)
            background = rounded(WatcherTheme.BG_CARD_ALT, dp(12), WatcherTheme.ACCENT_YELLOW)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
            setOnClickListener {
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_URL)))
                } catch (_: Exception) {
                    Toast.makeText(activity, "Support page: $SUPPORT_URL", Toast.LENGTH_LONG).show()
                }
            }
        }
        root.addView(supportBtn)

        root.addView(TextView(activity).apply {
            text = "Got It"
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(WatcherTheme.BG_ROOT)
            background = rounded(WatcherTheme.ACCENT_YELLOW, dp(12), WatcherTheme.ACCENT_YELLOW)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            setOnClickListener { dialog?.dismiss() }
        })

        dialog = AlertDialog.Builder(activity).setView(root).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
    }
}

