package com.hawkii.jevwatcher.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.hawkii.jevwatcher.guard.WatcherConfig
import com.hawkii.jevwatcher.service.JevAccessibilityService
import com.hawkii.jevwatcher.service.JevDnsVpnService

/**
 * Clean 3-Step First-Run Onboarding Wizard matching The Watcher's dark editorial palette.
 * Guides non-technical users smoothly past Android 13+ "Restricted Settings", Accessibility,
 * and Local DNS Network Shield setup.
 */
object OnboardingDialog {

    fun show(
        activity: Activity,
        onEnableDnsClick: () -> Unit,
        onDismissed: () -> Unit = {},
    ) {
        fun dp(v: Int) = WatcherTheme.dp(activity, v)
        fun rounded(fill: Int, r: Int, stroke: Int) = WatcherTheme.roundedBg(activity, fill, r, stroke)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(WatcherTheme.BG_ROOT, dp(20), WatcherTheme.BORDER_SUBTLE)
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }

        // Electric Yellow accent bar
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
            text = "3-Step Quick Setup"
            setTextColor(WatcherTheme.TEXT_PRIMARY)
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(activity).apply {
            text = "100% local on-device guard • takes ~2 minutes"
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
            setOnClickListener {
                WatcherConfig.setOnboardingCompleted(activity, true)
                dialog?.dismiss()
                onDismissed()
            }
        })
        root.addView(headerRow)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        val stepsCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(stepsCol)
        root.addView(scroll)

        fun addStepCard(
            stepNum: String,
            title: String,
            body: String,
            done: Boolean,
            btnLabel: String,
            btnBg: Int,
            onClick: () -> Unit,
        ) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(
                    WatcherTheme.BG_CARD,
                    dp(14),
                    if (done) WatcherTheme.ACCENT_GREEN else WatcherTheme.BORDER_SUBTLE,
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(10) }
            }

            val top = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(activity).apply {
                text = "$stepNum  $title"
                setTextColor(WatcherTheme.TEXT_PRIMARY)
                textSize = 14.5f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (done) {
                top.addView(TextView(activity).apply {
                    text = "DONE"
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(WatcherTheme.BG_ROOT)
                    background = rounded(WatcherTheme.ACCENT_GREEN, dp(999), WatcherTheme.ACCENT_GREEN)
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                })
            }
            card.addView(top)

            card.addView(TextView(activity).apply {
                text = body
                setTextColor(WatcherTheme.TEXT_SECONDARY)
                textSize = 12f
                setPadding(0, dp(6), 0, dp(10))
            })

            val isLight = btnBg == WatcherTheme.ACCENT_YELLOW
            card.addView(TextView(activity).apply {
                text = btnLabel
                gravity = Gravity.CENTER
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (isLight) WatcherTheme.BG_ROOT else Color.WHITE)
                background = rounded(btnBg, dp(10), if (btnBg == WatcherTheme.BG_CARD_ALT) WatcherTheme.BORDER_SUBTLE else btnBg)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener { onClick() }
            })
            stepsCol.addView(card)
        }

        val accDone = JevAccessibilityService.isRunning
        val dnsDone = JevDnsVpnService.isRunning

        addStepCard(
            stepNum = "1.",
            title = "Unlock Restricted Settings (Android 13+)",
            body = "If Android blocks Accessibility or Device Admin with 'Restricted setting', tap below → tap ⋮ (top-right) → 'Allow restricted settings'.",
            done = accDone,
            btnLabel = "Open App Info (⋮)",
            btnBg = WatcherTheme.BG_CARD_ALT,
        ) {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${activity.packageName}")
            }
            activity.startActivity(i)
        }

        addStepCard(
            stepNum = "2.",
            title = "Enable The Watcher Guard",
            body = "Turns on App & Browser blocking plus automatic on-device Visual & Text AI scanning (auto-starts on every reboot).",
            done = accDone,
            btnLabel = if (accDone) "Guard Active ✓" else "Open Accessibility Settings",
            btnBg = if (accDone) WatcherTheme.BG_CARD_ALT else WatcherTheme.ACCENT_YELLOW,
        ) {
            activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        addStepCard(
            stepNum = "3.",
            title = "Turn On Local Network Shield (DNS)",
            body = "Blocks explicit & custom domains on Wi-Fi + 5G before pages load.\n" +
                "Tip: Keep 'Block connections without VPN' OFF in Android VPN settings, and turn off browser 'Secure DNS (DoH)' for full DNS pre-blocking.",
            done = dnsDone,
            btnLabel = if (dnsDone) "Network Shield Active ✓" else "Enable Local Network Shield",
            btnBg = if (dnsDone) WatcherTheme.BG_CARD_ALT else WatcherTheme.ACCENT_ORANGE,
        ) {
            dialog?.dismiss()
            onEnableDnsClick()
        }

        root.addView(TextView(activity).apply {
            text = "Finish & Go to Dashboard"
            gravity = Gravity.CENTER
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(WatcherTheme.BG_ROOT)
            background = rounded(WatcherTheme.ACCENT_YELLOW, dp(12), WatcherTheme.ACCENT_YELLOW)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
            setOnClickListener {
                WatcherConfig.setOnboardingCompleted(activity, true)
                dialog?.dismiss()
                onDismissed()
            }
        })

        dialog = AlertDialog.Builder(activity)
            .setView(root)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
    }
}

