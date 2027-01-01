package com.hawkii.jevwatcher.ui

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.hawkii.jevwatcher.R
import com.hawkii.jevwatcher.admin.JevDeviceAdminReceiver
import com.hawkii.jevwatcher.guard.AmberPolicy
import com.hawkii.jevwatcher.guard.GuardBand
import com.hawkii.jevwatcher.guard.GuardSchedule
import com.hawkii.jevwatcher.guard.LiveObservationFeed
import com.hawkii.jevwatcher.guard.LockScope
import com.hawkii.jevwatcher.guard.SelfActivityTracker
import com.hawkii.jevwatcher.guard.TextObservation
import com.hawkii.jevwatcher.guard.WatcherConfig
import com.hawkii.jevwatcher.service.JevAccessibilityService
import com.hawkii.jevwatcher.service.JevDnsVpnService
import com.hawkii.jevwatcher.service.ScreenScanService
import com.hawkii.jevwatcher.storage.DeclutterManager
import com.hawkii.jevwatcher.storage.GuardLogStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PROMPT_VISUAL_SCAN = "prompt_visual_scan"

        // Shared Editorial High-Contrast Palette from WatcherTheme
        private val BG_ROOT = WatcherTheme.BG_ROOT
        private val BG_CARD = WatcherTheme.BG_CARD
        private val BG_CARD_ALT = WatcherTheme.BG_CARD_ALT
        private val BORDER_SUBTLE = WatcherTheme.BORDER_SUBTLE
        private val TEXT_PRIMARY = WatcherTheme.TEXT_PRIMARY
        private val TEXT_SECONDARY = WatcherTheme.TEXT_SECONDARY
        private val ACCENT_INDIGO = WatcherTheme.ACCENT_YELLOW   // Electric Yellow (primary)
        private val ACCENT_VIOLET = WatcherTheme.ACCENT_ORANGE   // Burnt Orange (secondary)
        private val ACCENT_CYAN = WatcherTheme.ACCENT_YELLOW     // Electric Yellow highlight
        private val ACCENT_TEAL = WatcherTheme.ACCENT_ORANGE     // Burnt Orange highlight
        private val ACCENT_GREEN = WatcherTheme.ACCENT_GREEN     // Semantic Safe/Active
        private val ACCENT_AMBER = WatcherTheme.ACCENT_ORANGE    // Burnt Orange Caution
        private val ACCENT_RED = WatcherTheme.ACCENT_RED         // Semantic Blocked
    }

    private enum class Tab { DASHBOARD, WATCHING, HISTORY, HARDENING }

    private lateinit var store: GuardLogStore
    private lateinit var declutter: DeclutterManager

    private var currentTab: Tab = Tab.DASHBOARD
    private var visualOnlyFilter: Boolean = false
    private var lastRenderedFeedVersion: Long = -1L
    private var lastRenderedFilter: Boolean? = null
    private val thumbCache = LruCache<String, Bitmap>(24)

    private lateinit var headerBadge: TextView
    private lateinit var tabDashboardBtn: TextView
    private lateinit var tabWatchingBtn: TextView
    private lateinit var tabHistoryBtn: TextView
    private lateinit var tabHardeningBtn: TextView

    private lateinit var dashboardContainer: LinearLayout
    private lateinit var watchingContainer: LinearLayout
    private lateinit var historyContainer: LinearLayout
    private lateinit var hardeningContainer: LinearLayout

    // Hardening tab dynamic views
    private var advancedExpanded: Boolean = false
    private lateinit var advancedToggleBtn: TextView
    private lateinit var advancedContainer: LinearLayout
    private lateinit var masterLockSummary: TextView
    private lateinit var setupBatteryBadge: TextView
    private lateinit var setupAdminBadge: TextView
    private lateinit var deviceOwnerLockStatus: TextView
    private lateinit var releaseOwnerBtn: TextView
    private lateinit var customListLockStatus: TextView
    private lateinit var customListContainer: LinearLayout
    private lateinit var cooldownLockStatus: TextView
    private lateinit var intervalLockStatus: TextView
    private lateinit var amberPolicyBtn: TextView
    private lateinit var amberLockStatus: TextView
    private lateinit var toggleAddUserBtn: TextView
    private lateinit var addUserLockStatus: TextView
    private lateinit var toggleSettingsShieldBtn: TextView
    private lateinit var cooldownCycleBtn: TextView
    private lateinit var intervalCycleBtn: TextView
    private lateinit var snapCapCycleBtn: TextView
    private lateinit var resultsOnlyBtn: TextView
    private lateinit var deviceOwnerBtn: TextView
    private lateinit var overlayShuffleStatus: TextView
    private lateinit var overlayFullGalleryBtn: TextView
    private lateinit var overlayClearPickedBtn: TextView
    private lateinit var scheduleLockStatus: TextView
    private lateinit var schedulesListContainer: LinearLayout
    private lateinit var lateNightAppsContainer: LinearLayout
    private lateinit var whitelistAppsContainer: LinearLayout

    // Dashboard dynamic views
    private lateinit var welcomeBannerCard: LinearLayout
    private lateinit var streakHeroValue: TextView
    private lateinit var streakHeroSub: TextView
    private lateinit var l0Badge: TextView
    private lateinit var l0Detail: TextView
    private lateinit var dnsLockStatus: TextView
    private lateinit var dnsToggleBtn: TextView
    private lateinit var l1Badge: TextView
    private lateinit var l1Detail: TextView
    private lateinit var l2Badge: TextView
    private lateinit var l2Detail: TextView
    private lateinit var scanToggleBtn: TextView
    private lateinit var storageSummary: TextView
    private lateinit var blocksStatView: TextView
    private lateinit var scansStatView: TextView

    // Watching dynamic views
    private lateinit var filterAllBtn: TextView
    private lateinit var filterVisualBtn: TextView
    private lateinit var watchingListLayout: LinearLayout

    // History dynamic views
    private lateinit var historyListLayout: LinearLayout

    private val uiHandler = Handler(Looper.getMainLooper())
    private val autoRefreshTask = object : Runnable {
        override fun run() {
            refreshUi()
            uiHandler.postDelayed(this, 2500L)
        }
    }

    private val vpnLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startDnsVpnService()
        }
    }

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val saved = mutableSetOf<String>()
        for (u in uris) {
            try {
                contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            saved.add(u.toString())
        }
        WatcherConfig.setOverlayPickedUris(this, saved)
        Toast.makeText(this, "Saved ${saved.size} photo(s) for Cooldown Overlay Shuffle", Toast.LENGTH_SHORT).show()
        refreshUi()
    }

    private val galleryPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            WatcherConfig.setOverlayGalleryShuffleEnabled(this, true)
            Toast.makeText(this, "Full Device Gallery Shuffle enabled on overlay!", Toast.LENGTH_SHORT).show()
            refreshUi()
        } else {
            Toast.makeText(this, "Gallery permission denied — you can still use 'Pick Photos' instead", Toast.LENGTH_LONG).show()
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(this, ScreenScanService::class.java).apply {
                action = ScreenScanService.ACTION_START
                putExtra(ScreenScanService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenScanService.EXTRA_RESULT_DATA, result.data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svcIntent)
            } else {
                startService(svcIntent)
            }
            refreshUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = GuardLogStore.getInstance(applicationContext)
        declutter = DeclutterManager(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG_ROOT)
        }

        // 1. Clean Top Header
        root.addView(buildHeader())

        // 2. Clean 3-Tab Segmented Bar
        root.addView(buildTabBar())

        // 3. Scrollable Content Area
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            isFillViewport = true
        }

        val contentWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(28))
        }

        dashboardContainer = buildDashboardTab()
        watchingContainer = buildWatchingTab()
        historyContainer = buildHistoryTab()
        hardeningContainer = buildHardeningTab()

        contentWrapper.addView(dashboardContainer)
        contentWrapper.addView(watchingContainer)
        contentWrapper.addView(historyContainer)
        contentWrapper.addView(hardeningContainer)
        scroll.addView(contentWrapper)
        root.addView(scroll)

        setContentView(root)
        selectTab(Tab.DASHBOARD)

        // Auto-prompt Visual Scanner if launched from BootReceiver notification
        if (intent?.getBooleanExtra(EXTRA_PROMPT_VISUAL_SCAN, false) == true && !ScreenScanService.isRunning) {
            launchVisualScannerPrompt()
        } else if (!JevAccessibilityService.isRunning && !WatcherConfig.isOnboardingCompleted(this)) {
            openOnboardingWizard()
        }
    }

    private fun openOnboardingWizard() {
        OnboardingDialog.show(
            activity = this,
            onEnableDnsClick = {
                val prep = VpnService.prepare(this)
                if (prep != null) vpnLauncher.launch(prep) else startDnsVpnService()
            },
            onDismissed = { refreshUi() },
        )
    }

    override fun onResume() {
        super.onResume()
        SelfActivityTracker.onActivityResumed()
        uiHandler.removeCallbacks(autoRefreshTask)
        uiHandler.post(autoRefreshTask)
    }

    override fun onPause() {
        SelfActivityTracker.onActivityPaused()
        uiHandler.removeCallbacks(autoRefreshTask)
        // Wipe decrypted thumbnail bitmaps promptly from memory when leaving UI
        thumbCache.evictAll()
        lastRenderedFeedVersion = -1L
        super.onPause()
    }

    private fun buildHeader(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(42), dp(20), dp(14))

            val icon = ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_jev_launcher)
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                    marginEnd = dp(12)
                }
            }

            val titleCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

                addView(TextView(this@MainActivity).apply {
                    text = "The Watcher"
                    setTextColor(TEXT_PRIMARY)
                    textSize = 21f
                    typeface = Typeface.DEFAULT_BOLD
                })
                addView(TextView(this@MainActivity).apply {
                    text = "On-Device Guard • 100% Local"
                    setTextColor(TEXT_SECONDARY)
                    textSize = 12f
                })
            }

            val aboutBtn = TextView(this@MainActivity).apply {
                text = "About"
                setTextColor(TEXT_PRIMARY)
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                background = roundedBg(BG_CARD_ALT, dp(999), BORDER_SUBTLE)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(8) }
                setOnClickListener { AboutWatcherDialog.show(this@MainActivity) }
            }

            headerBadge = pillText("ACTIVE", ACCENT_GREEN)

            addView(icon)
            addView(titleCol)
            addView(aboutBtn)
            addView(headerBadge)
        }
    }

    private fun buildTabBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(BG_CARD, dp(16), BORDER_SUBTLE)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(dp(18), dp(4), dp(18), dp(8))
            }
        }

        tabDashboardBtn = makeTabButton("🛡️ Home") { selectTab(Tab.DASHBOARD) }
        tabWatchingBtn = makeTabButton("👁️ Activity") { selectTab(Tab.WATCHING) }
        tabHistoryBtn = makeTabButton("📜 History") { selectTab(Tab.HISTORY) }
        tabHardeningBtn = makeTabButton("⚙️ Setup") { selectTab(Tab.HARDENING) }

        bar.addView(tabDashboardBtn)
        bar.addView(tabWatchingBtn)
        bar.addView(tabHistoryBtn)
        bar.addView(tabHardeningBtn)
        return bar
    }

    private fun makeTabButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onClick() }
        }
    }

    private fun selectTab(tab: Tab) {
        currentTab = tab
        dashboardContainer.visibility = if (tab == Tab.DASHBOARD) View.VISIBLE else View.GONE
        watchingContainer.visibility = if (tab == Tab.WATCHING) View.VISIBLE else View.GONE
        historyContainer.visibility = if (tab == Tab.HISTORY) View.VISIBLE else View.GONE
        hardeningContainer.visibility = if (tab == Tab.HARDENING) View.VISIBLE else View.GONE

        styleTabBtn(tabDashboardBtn, tab == Tab.DASHBOARD)
        styleTabBtn(tabWatchingBtn, tab == Tab.WATCHING)
        styleTabBtn(tabHistoryBtn, tab == Tab.HISTORY)
        styleTabBtn(tabHardeningBtn, tab == Tab.HARDENING)
        refreshUi()
    }

    private fun styleTabBtn(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.background = roundedBg(ACCENT_INDIGO, dp(12), Color.TRANSPARENT)
            tv.setTextColor(BG_ROOT)
        } else {
            tv.background = null
            tv.setTextColor(TEXT_SECONDARY)
        }
    }

    private fun buildDashboardTab(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // First-Time User Friendly Setup Banner (auto-hides once Layer 1 Accessibility Guard is active!)
        welcomeBannerCard = makeCard().apply {
            background = roundedBg(Color.parseColor("#1A1708"), dp(16), ACCENT_INDIGO)
        }
        welcomeBannerCard.addView(TextView(this).apply {
            text = "Welcome! 2-Minute Setup"
            setTextColor(TEXT_PRIMARY)
            textSize = 16.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        welcomeBannerCard.addView(TextView(this).apply {
            text = "1. Tap below and turn ON 'The Watcher Guard'.\n" +
                "   (If Android says 'Restricted setting': open Settings → Apps → The Watcher → tap ⋮ top-right → 'Allow restricted settings', then come back.)\n" +
                "2. Open the Setup tab to allow Unrestricted Battery & Device Admin.\n" +
                "3. Optionally enable Local DNS Sinkhole below for Wi-Fi + 5G blocking."
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(6), 0, dp(12))
        })
        welcomeBannerCard.addView(makeActionButton("🚀 Open 3-Step Setup Wizard", ACCENT_INDIGO) {
            openOnboardingWizard()
        })
        col.addView(welcomeBannerCard)

        // Clean Streak Hero Card (sharp black + electric yellow editorial accent)
        val streakCard = makeCard().apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#1E1B08"), Color.parseColor("#121212")),
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), ACCENT_INDIGO)
            }
        }
        streakCard.addView(TextView(this).apply {
            text = "🛡️ CLEAN STREAK"
            setTextColor(ACCENT_INDIGO)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        streakHeroValue = TextView(this).apply {
            text = "0d 0h 0m"
            setTextColor(TEXT_PRIMARY)
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(2))
        }
        streakHeroSub = TextView(this).apply {
            text = "100% private • everything runs locally on your phone"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
            gravity = Gravity.CENTER
        }
        streakCard.addView(streakHeroValue)
        streakCard.addView(streakHeroSub)
        col.addView(streakCard)

        // Stat pills row
        val statRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(14) }
        }
        blocksStatView = makeStatCard("0", "Stopped Events", ACCENT_GREEN)
        scansStatView = makeStatCard("0", "Total Scans", ACCENT_CYAN)
        statRow.addView(blocksStatView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        statRow.addView(scansStatView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        col.addView(statRow)

        // Layer 0: Network Shield Card (Burnt Orange accent)
        val l0Card = makeCard().apply {
            background = roundedBg(BG_CARD, dp(16), Color.argb(140, 232, 93, 4))
        }
        val l0Header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        l0Header.addView(TextView(this).apply {
            text = "🌐 Network Shield (Wi-Fi & 5G)"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        l0Badge = pillText("OFF", ACCENT_AMBER)
        l0Header.addView(l0Badge)
        l0Detail = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 12.5f
            setPadding(0, dp(8), 0, dp(12))
        }
        dnsToggleBtn = makeActionButton("Enable Local DNS Sinkhole (Wi-Fi + 5G)", ACCENT_INDIGO) {
            if (JevDnsVpnService.isRunning) {
                if (WatcherConfig.isLocked(this, LockScope.DNS_SINKHOLE)) {
                    Toast.makeText(
                        this,
                        "Local DNS Sinkhole is time-locked (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.DNS_SINKHOLE))} left)",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    startService(Intent(this, JevDnsVpnService::class.java).apply { action = JevDnsVpnService.ACTION_STOP })
                    refreshUi()
                }
            } else {
                val prep = VpnService.prepare(this)
                if (prep != null) {
                    vpnLauncher.launch(prep)
                } else {
                    startDnsVpnService()
                }
            }
        }
        dnsLockStatus = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 11.5f
            setPadding(0, dp(10), 0, dp(6))
        }
        l0Card.addView(l0Header)
        l0Card.addView(l0Detail)
        l0Card.addView(dnsToggleBtn)
        l0Card.addView(dnsLockStatus)
        l0Card.addView(buildScopeLockRow(LockScope.DNS_SINKHOLE))
        col.addView(l0Card)

        // Layer 1 Card (Electric Yellow accent)
        val l1Card = makeCard().apply {
            background = roundedBg(BG_CARD, dp(16), Color.argb(140, 244, 228, 38))
        }
        val l1Header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        l1Header.addView(TextView(this).apply {
            text = "🔍 App & Browser Guard"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        l1Badge = pillText("ACTIVE", ACCENT_GREEN)
        l1Header.addView(l1Badge)
        l1Detail = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 12.5f
            setPadding(0, dp(8), 0, 0)
        }
        l1Card.addView(l1Header)
        l1Card.addView(l1Detail)
        col.addView(l1Card)

        // Layer 2/3 Card (Crisp Gray-White accent)
        val l2Card = makeCard().apply {
            background = roundedBg(BG_CARD, dp(16), Color.argb(120, 212, 214, 220))
        }
        val l2Header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        l2Header.addView(TextView(this).apply {
            text = "🧠 On-Device Visual & Text AI"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        l2Badge = pillText("STOPPED", ACCENT_AMBER)
        l2Header.addView(l2Badge)
        l2Detail = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 12.5f
            setPadding(0, dp(8), 0, dp(14))
        }
        scanToggleBtn = makeActionButton("Always-On • Locked Active", BG_CARD_ALT, BORDER_SUBTLE) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && JevAccessibilityService.isRunning) {
                Toast.makeText(
                    this,
                    "Visual 320n + OCR is locked ALWAYS-ON (cannot be paused)",
                    Toast.LENGTH_SHORT,
                ).show()
            } else if (!ScreenScanService.isRunning) {
                launchVisualScannerPrompt()
            }
        }
        l2Card.addView(l2Header)
        l2Card.addView(l2Detail)
        l2Card.addView(scanToggleBtn)
        col.addView(l2Card)

        // Storage & Auto-Declutter Card (Burnt Orange subtle accent)
        val declutterCard = makeCard().apply {
            background = roundedBg(BG_CARD, dp(16), BORDER_SUBTLE)
        }
        declutterCard.addView(TextView(this).apply {
            text = "🧹 Privacy & Auto-Cleanup"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        })
        storageSummary = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 12.5f
            setPadding(0, dp(6), 0, dp(12))
        }
        val declutterBtn = makeActionButton("Declutter Snapshots & Old Logs Now", BG_CARD_ALT, BORDER_SUBTLE) {
            val res = declutter.runDeclutter(store, clearAllSnapshots = true)
            LiveObservationFeed.clear()
            Toast.makeText(
                this,
                "Cleaned ${res.deletedSnapshots} snapshots & ${res.deletedDbRows} old rows (${res.remainingKb} KB used)",
                Toast.LENGTH_SHORT,
            ).show()
            refreshUi()
        }
        declutterCard.addView(storageSummary)
        declutterCard.addView(declutterBtn)
        col.addView(declutterCard)

        // Compact Tools Row
        val toolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
        }
        val testBtn = makeActionButton("Run Self-Test", BG_CARD, BORDER_SUBTLE) {
            startActivity(Intent(this, SelfTestActivity::class.java))
        }
        val accBtn = makeActionButton("Accessibility", BG_CARD, BORDER_SUBTLE) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        toolsRow.addView(testBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        toolsRow.addView(accBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        col.addView(toolsRow)

        return col
    }

    private fun buildWatchingTab(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Filter bar
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }

        filterAllBtn = makeFilterChip("All Scans", true) {
            visualOnlyFilter = false
            updateFilterStyles()
            refreshWatchingList()
        }
        filterVisualBtn = makeFilterChip("Visual & OCR Only", false) {
            visualOnlyFilter = true
            updateFilterStyles()
            refreshWatchingList()
        }
        val clearBtn = makeFilterChip("Clear", false) {
            LiveObservationFeed.clear()
            refreshWatchingList()
        }

        filterRow.addView(filterAllBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        filterRow.addView(filterVisualBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        filterRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        filterRow.addView(clearBtn)
        col.addView(filterRow)

        col.addView(TextView(this).apply {
            text = "Safe frames show capped thumbnails (max 20, auto-purged >24h). Amber/Red frames are always redacted (metadata-only)."
            setTextColor(TEXT_SECONDARY)
            textSize = 11.5f
            setPadding(0, 0, 0, dp(12))
        })

        watchingListLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(watchingListLayout)
        return col
    }

    private fun buildHistoryTab(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        topRow.addView(TextView(this).apply {
            text = "Saved Blocks & Warnings"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(makeFilterChip("Prune Old", false) {
            val res = declutter.runDeclutter(store)
            Toast.makeText(this, "Pruned ${res.deletedSnapshots} snapshots, ${res.deletedDbRows} rows", Toast.LENGTH_SHORT).show()
            refreshUi()
        })
        col.addView(topRow)

        historyListLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(historyListLayout)
        return col
    }

    private fun buildHardeningTab(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Quick Setup Wizard + About App buttons at top of Setup
        val topHelpRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        val wizardBtn = makeActionButton("🚀 3-Step Setup", BG_CARD, ACCENT_INDIGO) {
            openOnboardingWizard()
        }
        val aboutSetupBtn = makeActionButton("📖 About App", BG_CARD, ACCENT_VIOLET) {
            AboutWatcherDialog.show(this)
        }
        topHelpRow.addView(wizardBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        topHelpRow.addView(aboutSetupBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(topHelpRow)

        // 0. Master Lock Card — Lock All Settings at Once (Extend-Only)
        val masterCard = makeCard().apply {
            background = roundedBg(Color.parseColor("#1A1708"), dp(16), ACCENT_INDIGO)
        }
        masterCard.addView(TextView(this).apply {
            text = "Master Lock • Lock All Settings"
            setTextColor(TEXT_PRIMARY)
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        masterLockSummary = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(6), 0, dp(10))
        }
        val masterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("1h" to 1, "24h" to 24, "7d" to 7 * 24, "30d" to 30 * 24).forEachIndexed { idx, (label, hours) ->
            val btn = TextView(this).apply {
                text = "All $label"
                gravity = Gravity.CENTER
                setTextColor(BG_ROOT)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                background = roundedBg(ACCENT_INDIGO, dp(10), Color.TRANSPARENT)
                setPadding(dp(6), dp(9), dp(6), dp(9))
                setOnClickListener {
                    WatcherConfig.armMasterLockHours(this@MainActivity, hours)
                    Toast.makeText(
                        this@MainActivity,
                        "Master Lock armed ($label) across all ${LockScope.values().size} settings (extend-only)",
                        Toast.LENGTH_SHORT,
                    ).show()
                    refreshUi()
                }
            }
            masterRow.addView(
                btn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(6)
                },
            )
        }
        masterCard.addView(masterLockSummary)
        masterCard.addView(masterRow)
        col.addView(masterCard)

        // 1. Universal Phone Setup Checklist Card
        val setupCard = makeCard()
        setupCard.addView(TextView(this).apply {
            text = "Device Setup Checklist (Any Android Phone)"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(10))
        })

        // Battery optimization row
        val batRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        batRow.addView(TextView(this).apply {
            text = "Unrestricted Background Battery"
            setTextColor(TEXT_SECONDARY)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        setupBatteryBadge = pillText("CHECK", ACCENT_AMBER)
        batRow.addView(setupBatteryBadge)
        setupCard.addView(batRow)

        setupCard.addView(makeActionButton("Allow Unrestricted Battery (Prevents OEM Kills)", BG_CARD_ALT, BORDER_SUBTLE) {
            try {
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(i)
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        })

        // Device Admin / Owner row
        val admRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(8))
        }
        admRow.addView(TextView(this).apply {
            text = "Uninstall & Profile Lock Tier"
            setTextColor(TEXT_SECONDARY)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        setupAdminBadge = pillText("STANDARD", ACCENT_AMBER)
        admRow.addView(setupAdminBadge)
        setupCard.addView(admRow)

        deviceOwnerBtn = makeActionButton("Enable Device Admin (Blocks Uninstall)", ACCENT_INDIGO) {
            if (JevDeviceAdminReceiver.isDeviceOwner(this)) {
                val ok = JevDeviceAdminReceiver.applyDeviceOwnerHardening(this)
                Toast.makeText(
                    this,
                    if (ok) "OS-level Device Owner restrictions applied!" else "Could not apply Device Owner restrictions",
                    Toast.LENGTH_SHORT,
                ).show()
                refreshUi()
            } else {
                showDeviceAdminWarningDialog()
            }
        }
        setupCard.addView(deviceOwnerBtn)
        setupCard.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(10)) })

        toggleSettingsShieldBtn = makeActionButton("Uninstall & Settings Tamper Guard: OFF (Tap to Opt In)", BG_CARD_ALT, ACCENT_AMBER) {
            if (WatcherConfig.isTamperGuardPermanent(this)) {
                Toast.makeText(this, "Settings Tamper Guard is PERMANENTLY locked ON", Toast.LENGTH_SHORT).show()
            } else {
                showTamperGuardConfirmDialog()
            }
        }
        setupCard.addView(toggleSettingsShieldBtn)
        setupCard.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(12)) })

        // Out-of-the-box Profile-Addition Guard with independent extend-only Time-Lock
        toggleAddUserBtn = makeActionButton("Block Adding New Profiles / Guests: ON", BG_CARD_ALT, ACCENT_GREEN) {
            val next = !WatcherConfig.isBlockAddUserEnabled(this)
            if (!WatcherConfig.setBlockAddUserEnabled(this, next)) {
                Toast.makeText(
                    this,
                    "Profile-Addition Guard is time-locked (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.ADD_USER_GUARD))} left)",
                    Toast.LENGTH_SHORT,
                ).show()
                return@makeActionButton
            }
            Toast.makeText(
                this,
                if (next) "Blocking new user profiles & guests: ON" else "Blocking new user profiles & guests: OFF",
                Toast.LENGTH_SHORT,
            ).show()
            refreshUi()
        }
        addUserLockStatus = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 11.5f
            setPadding(0, dp(6), 0, dp(4))
        }
        setupCard.addView(toggleAddUserBtn)
        setupCard.addView(addUserLockStatus)
        setupCard.addView(buildScopeLockRow(LockScope.ADD_USER_GUARD))
        col.addView(setupCard)

        // 2. Custom Blocklist Card (kept right up front for easy access)
        val customCard = makeCard()
        customCard.addView(TextView(this).apply {
            text = "Custom Blocklist (Domains, Apps & Keywords)"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        })
        val inputBox = EditText(this).apply {
            hint = "e.g. badsite.com, keyword, or app package"
            setHintTextColor(TEXT_SECONDARY)
            setTextColor(TEXT_PRIMARY)
            textSize = 13.5f
            background = roundedBg(BG_CARD_ALT, dp(10), BORDER_SUBTLE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8); bottomMargin = dp(8) }
        }
        val addRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val addDomainBtn = makeActionButton("+ Domain", ACCENT_INDIGO) {
            val v = inputBox.text.toString()
            if (WatcherConfig.addCustomDomain(this, v)) {
                inputBox.setText("")
                Toast.makeText(this, "Added restricted domain (works in browsers & DNS)", Toast.LENGTH_SHORT).show()
                refreshUi()
            } else {
                Toast.makeText(this, "Enter a valid domain like example.com", Toast.LENGTH_SHORT).show()
            }
        }
        val addAppBtn = makeActionButton("📱 Pick App", ACCENT_VIOLET) {
            showInstalledAppPicker()
        }
        val addKwBtn = makeActionButton("+ Keyword", BG_CARD_ALT, BORDER_SUBTLE) {
            val v = inputBox.text.toString()
            if (WatcherConfig.addCustomKeyword(this, v)) {
                inputBox.setText("")
                Toast.makeText(this, "Added restricted keyword", Toast.LENGTH_SHORT).show()
                refreshUi()
            } else {
                Toast.makeText(this, "Keyword must be at least 3 characters", Toast.LENGTH_SHORT).show()
            }
        }
        addRow.addView(addDomainBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        addRow.addView(addAppBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
        addRow.addView(addKwBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) })

        customListLockStatus = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 11.5f
            setPadding(0, dp(10), 0, dp(6))
        }
        customListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        customCard.addView(inputBox)
        customCard.addView(addRow)
        customCard.addView(customListLockStatus)
        customCard.addView(buildScopeLockRow(LockScope.CUSTOM_BLOCKLIST))
        customCard.addView(customListContainer)
        col.addView(customCard)

        // 2b. Cooldown Overlay Gallery Photo Shuffle Card
        val overlayCard = makeCard()
        overlayCard.addView(TextView(this).apply {
            text = "🖼️ Cooldown Overlay: Gallery Photo Shuffle"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        })
        overlayShuffleStatus = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(6), 0, dp(10))
        }
        overlayCard.addView(overlayShuffleStatus)

        val overlayBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pickPhotosBtn = makeActionButton("🖼️ Pick Photos", ACCENT_INDIGO) {
            photoPickerLauncher.launch(arrayOf("image/*"))
        }
        overlayFullGalleryBtn = makeActionButton("🎲 Full Gallery", BG_CARD_ALT, BORDER_SUBTLE) {
            val currentlyOn = WatcherConfig.isOverlayGalleryShuffleEnabled(this)
            if (currentlyOn) {
                WatcherConfig.setOverlayGalleryShuffleEnabled(this, false)
                Toast.makeText(this, "Full Gallery Shuffle turned OFF", Toast.LENGTH_SHORT).show()
                refreshUi()
            } else {
                val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.READ_MEDIA_IMAGES
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }
                if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
                    WatcherConfig.setOverlayGalleryShuffleEnabled(this, true)
                    Toast.makeText(this, "Full Device Gallery Shuffle enabled!", Toast.LENGTH_SHORT).show()
                    refreshUi()
                } else {
                    galleryPermLauncher.launch(perm)
                }
            }
        }
        val previewOverlayBtn = makeActionButton("👁️ Preview", ACCENT_VIOLET) {
            val i = Intent(this, TimeLockOverlayActivity::class.java).apply {
                putExtra(TimeLockOverlayActivity.EXTRA_CATEGORY, "preview")
                putExtra(TimeLockOverlayActivity.EXTRA_REASON, "Gallery Shuffle Cooldown Overlay Preview")
                putExtra(TimeLockOverlayActivity.EXTRA_SECONDS, 8)
            }
            startActivity(i)
        }
        overlayBtnRow.addView(pickPhotosBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        overlayBtnRow.addView(overlayFullGalleryBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
        overlayBtnRow.addView(previewOverlayBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) })
        overlayCard.addView(overlayBtnRow)

        overlayClearPickedBtn = makeActionButton("Clear Picked Photos", BG_CARD_ALT, BORDER_SUBTLE) {
            WatcherConfig.setOverlayPickedUris(this, emptySet())
            Toast.makeText(this, "Cleared picked overlay photos", Toast.LENGTH_SHORT).show()
            refreshUi()
        }
        overlayClearPickedBtn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(8) }
        overlayCard.addView(overlayClearPickedBtn)
        col.addView(overlayCard)

        // 2c. Lockable Focus & Strict Schedules Card (Any Day, Any Time, Extend-Only Undo-Lock)
        val schedCard = makeCard()
        schedCard.addView(TextView(this).apply {
            text = "📅 Lockable Schedules (Any Day & Time)"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        })
        schedCard.addView(TextView(this).apply {
            text = "Create custom schedules (Work, Study, Late-Night, Weekends). During any active schedule, scheduled apps are locked and Amber hits close immediately."
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(4), 0, dp(10))
        })

        val schedActionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val addSchedBtn = makeActionButton("+ Add Schedule", ACCENT_INDIGO) {
            showAddScheduleDialog()
        }
        val addSchedAppBtn = makeActionButton("📱 Pick Scheduled App", ACCENT_VIOLET) {
            showInstalledAppPicker(AppPickerMode.LATE_NIGHT)
        }
        schedActionRow.addView(addSchedBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        schedActionRow.addView(addSchedAppBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        schedCard.addView(schedActionRow)

        scheduleLockStatus = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 11.5f
            setPadding(0, dp(10), 0, dp(6))
        }
        schedCard.addView(scheduleLockStatus)
        schedCard.addView(buildScopeLockRow(LockScope.SCHEDULES))

        schedulesListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        schedCard.addView(schedulesListContainer)

        lateNightAppsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        schedCard.addView(lateNightAppsContainer)
        col.addView(schedCard)

        // 3. Collapsible Advanced Settings Toggle (keeps Setup clean & uncluttered for new users)
        advancedToggleBtn = makeActionButton("▸ Advanced Settings (Timers, Amber Policy, Privacy, Owner Mode)", BG_CARD, BORDER_SUBTLE) {
            advancedExpanded = !advancedExpanded
            advancedContainer.visibility = if (advancedExpanded) View.VISIBLE else View.GONE
            advancedToggleBtn.text = if (advancedExpanded) {
                "▾ Hide Advanced Settings"
            } else {
                "▸ Advanced Settings (Timers, Amber Policy, Privacy, Owner Mode)"
            }
        }
        col.addView(advancedToggleBtn)
        col.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(12)) })

        advancedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        // 3a. Configurable Anti-Bypass & Policy Toggles Card (inside Advanced Settings)
        val policyCard = makeCard()
        policyCard.addView(TextView(this).apply {
            text = "Configurable Hardening & Guard Policy"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(10))
        })

        cooldownCycleBtn = makeActionButton("TimeLock Cooldown: 30s", BG_CARD_ALT, BORDER_SUBTLE) {
            val opts = listOf(10, 30, 60, 120)
            val cur = WatcherConfig.getCooldownSeconds(this)
            val next = if (WatcherConfig.isLocked(this, LockScope.COOLDOWN)) {
                opts.firstOrNull { it > cur } ?: cur
            } else {
                opts[(opts.indexOf(cur) + 1) % opts.size]
            }
            if (next == cur || !WatcherConfig.setCooldownSeconds(this, next)) {
                Toast.makeText(this, "Cooldown is time-locked at strictest (${cur}s)", Toast.LENGTH_SHORT).show()
                return@makeActionButton
            }
            refreshUi()
        }
        cooldownLockStatus = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 11.5f
            setPadding(0, dp(6), 0, dp(4))
        }
        policyCard.addView(cooldownCycleBtn)
        policyCard.addView(cooldownLockStatus)
        policyCard.addView(buildScopeLockRow(LockScope.COOLDOWN))
        policyCard.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(12)) })

        intervalCycleBtn = makeActionButton("Visual + OCR Scan Interval: 3s", BG_CARD_ALT, BORDER_SUBTLE) {
            val opts = listOf(5000L, 3000L, 2000L)
            val cur = WatcherConfig.getScanIntervalMs(this)
            val next = if (WatcherConfig.isLocked(this, LockScope.SCAN_INTERVAL)) {
                opts.firstOrNull { it < cur } ?: cur
            } else {
                opts[(opts.indexOf(cur) + 1) % opts.size]
            }
            if (next == cur || !WatcherConfig.setScanIntervalMs(this, next)) {
                Toast.makeText(this, "Scan interval is time-locked at fastest (${cur / 1000L}s)", Toast.LENGTH_SHORT).show()
                return@makeActionButton
            }
            refreshUi()
        }
        intervalLockStatus = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 11.5f
            setPadding(0, dp(6), 0, dp(4))
        }
        policyCard.addView(intervalCycleBtn)
        policyCard.addView(intervalLockStatus)
        policyCard.addView(buildScopeLockRow(LockScope.SCAN_INTERVAL))
        policyCard.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(12)) })

        amberPolicyBtn = makeActionButton("Amber Detection Policy: 5s Blur / Pause Overlay", BG_CARD_ALT, BORDER_SUBTLE) {
            val opts = listOf(AmberPolicy.LOG_ONLY, AmberPolicy.BRIEF_OVERLAY, AmberPolicy.CLOSE_APP)
            val cur = WatcherConfig.getAmberPolicy(this)
            val next = if (WatcherConfig.isLocked(this, LockScope.AMBER_POLICY)) {
                opts.firstOrNull { it.rank > cur.rank } ?: cur
            } else {
                opts[(opts.indexOf(cur) + 1) % opts.size]
            }
            if (next == cur || !WatcherConfig.setAmberPolicy(this, next)) {
                Toast.makeText(this, "Amber policy is time-locked at strictest (${cur.label})", Toast.LENGTH_SHORT).show()
                return@makeActionButton
            }
            refreshUi()
        }
        amberLockStatus = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 11.5f
            setPadding(0, dp(6), 0, dp(4))
        }
        policyCard.addView(amberPolicyBtn)
        policyCard.addView(amberLockStatus)
        policyCard.addView(buildScopeLockRow(LockScope.AMBER_POLICY))
        policyCard.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(12)) })

        snapCapCycleBtn = makeActionButton("Safe Snapshot Cap: 20", BG_CARD_ALT, BORDER_SUBTLE) {
            val opts = listOf(0, 10, 20)
            val cur = WatcherConfig.getMaxSnapshots(this)
            val next = opts[(opts.indexOf(cur) + 1) % opts.size]
            WatcherConfig.setMaxSnapshots(this, next)
            declutter.pruneSnapshotsOnly()
            refreshUi()
        }
        policyCard.addView(snapCapCycleBtn)
        policyCard.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(8)) })

        resultsOnlyBtn = makeActionButton("Captured Text: Encrypted Text + Results", BG_CARD_ALT, BORDER_SUBTLE) {
            val next = !WatcherConfig.isResultsOnlyMode(this)
            WatcherConfig.setResultsOnlyMode(this, next)
            if (next) LiveObservationFeed.clear()
            Toast.makeText(
                this,
                if (next) "Results-Only Mode ON: captured screen/OCR text is dropped" else "Encrypted Text + Results Mode ON",
                Toast.LENGTH_SHORT,
            ).show()
            refreshUi()
        }
        policyCard.addView(resultsOnlyBtn)
        advancedContainer.addView(policyCard)

        // 3a-2. Safe App Whitelist Card (Anti-Bypass: never overrides blacklisted apps or browsers)
        val whitelistCard = makeCard()
        whitelistCard.addView(TextView(this).apply {
            text = "✅ Safe App Whitelist (Anti-Bypass)"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        })
        whitelistCard.addView(TextView(this).apply {
            text = "Phone & Emergency Call are always safe. Blacklisted apps, Late-Night apps, and browsers can NEVER be whitelisted."
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(4), 0, dp(10))
        })
        val addWhitelistBtn = makeActionButton("📱 Pick Safe App to Whitelist", BG_CARD_ALT, ACCENT_GREEN) {
            showInstalledAppPicker(AppPickerMode.SAFE_WHITELIST)
        }
        whitelistCard.addView(addWhitelistBtn)
        whitelistAppsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        whitelistCard.addView(whitelistAppsContainer)
        advancedContainer.addView(whitelistCard)

        // 3b. Device Owner Lock Card (inside Advanced Settings)
        val ownerCard = makeCard()
        ownerCard.addView(TextView(this).apply {
            text = "Device Owner Release Time-Lock"
            setTextColor(TEXT_PRIMARY)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        })
        deviceOwnerLockStatus = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(6), 0, dp(8))
        }
        releaseOwnerBtn = makeActionButton("Release Device Owner (Unlocks After Timer)", BG_CARD_ALT, BORDER_SUBTLE) {
            if (WatcherConfig.isLocked(this, LockScope.DEVICE_OWNER)) {
                Toast.makeText(this, "Device Owner is time-locked until timer expires", Toast.LENGTH_SHORT).show()
            } else if (JevDeviceAdminReceiver.releaseDeviceOwnerIfUnlocked(this)) {
                Toast.makeText(this, "Device Owner released cleanly", Toast.LENGTH_SHORT).show()
                refreshUi()
            } else {
                Toast.makeText(this, "Device Owner is not currently active", Toast.LENGTH_SHORT).show()
            }
        }
        ownerCard.addView(deviceOwnerLockStatus)
        ownerCard.addView(buildScopeLockRow(LockScope.DEVICE_OWNER))
        ownerCard.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(8)) })
        ownerCard.addView(releaseOwnerBtn)
        advancedContainer.addView(ownerCard)

        // 3c. Private DNS & Device Owner Tip Card (inside Advanced Settings)
        val dnsCard = makeCard()
        dnsCard.addView(TextView(this).apply {
            text = "Recommended Network & OS Lock Tips"
            setTextColor(TEXT_PRIMARY)
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        dnsCard.addView(TextView(this).apply {
            text = "• Private DNS (Settings -> Network): set family.cloudflare-dns.com or your NextDNS hostname for network-level blocking.\n" +
                "• Maximum OS Lock (optional PC ADB): remove Google accounts first, run:\n" +
                "  adb shell dpm set-device-owner com.hawkii.jevwatcher/.admin.JevDeviceAdminReceiver\n" +
                "  then sign back in and tap Apply OS-Level Lock."
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(6), 0, 0)
        })
        advancedContainer.addView(dnsCard)
        col.addView(advancedContainer)

        return col
    }

    private enum class AppPickerMode { BLOCK_ALWAYS, LATE_NIGHT, SAFE_WHITELIST }

    private data class PickerAppItem(
        val label: String,
        val packageName: String,
        val icon: Drawable?,
    )

    private fun showInstalledAppPicker(mode: AppPickerMode = AppPickerMode.BLOCK_ALWAYS) {
        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(mainIntent, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
                PickerAppItem(label = label, packageName = pkg, icon = icon)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }

        if (apps.isEmpty()) {
            Toast.makeText(this, "No launchable apps found", Toast.LENGTH_SHORT).show()
            return
        }

        val alreadyBlocked = WatcherConfig.getCustomApps(this).toSet()
        val alreadyNight = WatcherConfig.getLateNightApps(this).toSet()
        val alreadyWhitelisted = WatcherConfig.getWhitelistedApps(this).toSet()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(BG_ROOT, dp(20), BORDER_SUBTLE)
            setPadding(dp(16), dp(16), dp(16), dp(14))
        }

        // Top accent stripe
        root.addView(View(this).apply {
            background = roundedBg(ACCENT_INDIGO, dp(4), ACCENT_INDIGO)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(4)).apply {
                bottomMargin = dp(12)
            }
        })

        // Header row with title + close button
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val dialogTitle = when (mode) {
            AppPickerMode.BLOCK_ALWAYS -> "Pick an App to Restrict"
            AppPickerMode.LATE_NIGHT -> "Pick a Late-Night Locked App"
            AppPickerMode.SAFE_WHITELIST -> "Pick a Safe App to Whitelist"
        }
        val defaultSub = when (mode) {
            AppPickerMode.BLOCK_ALWAYS -> "${apps.size} installed apps • tap to block on launch"
            AppPickerMode.LATE_NIGHT -> "${apps.size} installed apps • locked during late-night hours"
            AppPickerMode.SAFE_WHITELIST -> "${apps.size} apps • blacklisted apps & browsers cannot be whitelisted"
        }
        titleCol.addView(TextView(this).apply {
            text = dialogTitle
            setTextColor(TEXT_PRIMARY)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        })
        val countSubtitle = TextView(this).apply {
            text = defaultSub
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        }
        titleCol.addView(countSubtitle)
        headerRow.addView(titleCol)

        var dialog: AlertDialog? = null

        val closeBtn = TextView(this).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(TEXT_PRIMARY)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(BG_CARD_ALT, dp(10), BORDER_SUBTLE)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { dialog?.dismiss() }
        }
        headerRow.addView(closeBtn)
        root.addView(headerRow)

        // Live search bar
        val searchBox = EditText(this).apply {
            hint = "Search apps by name or package…"
            setHintTextColor(Color.parseColor("#8A8E96"))
            setTextColor(TEXT_PRIMARY)
            textSize = 13.5f
            isSingleLine = true
            background = roundedBg(BG_CARD_ALT, dp(12), BORDER_SUBTLE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(12)
                bottomMargin = dp(10)
            }
        }
        root.addView(searchBox)

        // Scrollable app list
        val maxListHeight = (resources.displayMetrics.heightPixels * 0.56f).toInt().coerceAtLeast(dp(280))
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxListHeight,
            )
        }
        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        fun renderFilteredApps(query: String) {
            listContainer.removeAllViews()
            val q = query.trim().lowercase()
            val filtered = if (q.isEmpty()) {
                apps
            } else {
                apps.filter {
                    it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                }
            }
            countSubtitle.text = if (q.isEmpty()) {
                defaultSub
            } else {
                "${filtered.size} of ${apps.size} apps matching \"$query\""
            }

            if (filtered.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "No apps match \"$query\"."
                    setTextColor(TEXT_SECONDARY)
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(28), dp(12), dp(28))
                })
                return
            }

            for (item in filtered) {
                val lowPkg = item.packageName.lowercase()
                val isBlocked = lowPkg in alreadyBlocked
                val isNight = lowPkg in alreadyNight
                val isWhitelisted = lowPkg in alreadyWhitelisted
                val canWhitelist = WatcherConfig.canWhitelistApp(lowPkg, alreadyBlocked, alreadyNight)

                val (pillLabel, pillBg, pillFg, rowStroke) = when (mode) {
                    AppPickerMode.BLOCK_ALWAYS -> if (isBlocked) {
                        arrayOf("BLOCKED", ACCENT_VIOLET, Color.WHITE, ACCENT_VIOLET)
                    } else {
                        arrayOf("Restrict", ACCENT_INDIGO, BG_ROOT, BORDER_SUBTLE)
                    }
                    AppPickerMode.LATE_NIGHT -> if (isNight) {
                        arrayOf("NIGHT LOCK", ACCENT_VIOLET, Color.WHITE, ACCENT_VIOLET)
                    } else {
                        arrayOf("Add Night", ACCENT_INDIGO, BG_ROOT, BORDER_SUBTLE)
                    }
                    AppPickerMode.SAFE_WHITELIST -> when {
                        isWhitelisted -> arrayOf("SAFE", ACCENT_GREEN, BG_ROOT, ACCENT_GREEN)
                        !canWhitelist -> arrayOf("LOCKED", BG_CARD_ALT, TEXT_SECONDARY, BORDER_SUBTLE)
                        else -> arrayOf("Whitelist", ACCENT_INDIGO, BG_ROOT, BORDER_SUBTLE)
                    }
                }

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBg(BG_CARD, dp(12), rowStroke as Int)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(8) }
                    setOnClickListener {
                        when (mode) {
                            AppPickerMode.BLOCK_ALWAYS -> {
                                if (isBlocked) {
                                    Toast.makeText(this@MainActivity, "${item.label} is already restricted", Toast.LENGTH_SHORT).show()
                                } else if (WatcherConfig.addCustomApp(this@MainActivity, item.packageName)) {
                                    Toast.makeText(this@MainActivity, "Restricted ${item.label} (blocks on launch)", Toast.LENGTH_SHORT).show()
                                    refreshUi()
                                    dialog?.dismiss()
                                }
                            }
                            AppPickerMode.LATE_NIGHT -> {
                                if (isNight) {
                                    Toast.makeText(this@MainActivity, "${item.label} is already in Late-Night Lock", Toast.LENGTH_SHORT).show()
                                } else if (WatcherConfig.addLateNightApp(this@MainActivity, item.packageName)) {
                                    Toast.makeText(this@MainActivity, "Added ${item.label} to Late-Night Lock", Toast.LENGTH_SHORT).show()
                                    refreshUi()
                                    dialog?.dismiss()
                                }
                            }
                            AppPickerMode.SAFE_WHITELIST -> {
                                if (isWhitelisted) {
                                    Toast.makeText(this@MainActivity, "${item.label} is already whitelisted", Toast.LENGTH_SHORT).show()
                                } else if (!canWhitelist) {
                                    Toast.makeText(this@MainActivity, "Cannot whitelist a browser or restricted app — blacklist always wins!", Toast.LENGTH_LONG).show()
                                } else if (WatcherConfig.addWhitelistedApp(this@MainActivity, item.packageName)) {
                                    Toast.makeText(this@MainActivity, "Whitelisted ${item.label} as safe", Toast.LENGTH_SHORT).show()
                                    refreshUi()
                                    dialog?.dismiss()
                                }
                            }
                        }
                    }
                }

                val iconFrame = LinearLayout(this).apply {
                    gravity = Gravity.CENTER
                    background = roundedBg(BG_CARD_ALT, dp(10), BORDER_SUBTLE)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                        marginEnd = dp(12)
                    }
                }
                val iconView = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                    if (item.icon != null) {
                        setImageDrawable(item.icon)
                    } else {
                        setImageResource(android.R.drawable.sym_def_app_icon)
                    }
                }
                iconFrame.addView(iconView)
                row.addView(iconFrame)

                val textCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                textCol.addView(TextView(this).apply {
                    text = item.label
                    setTextColor(TEXT_PRIMARY)
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                textCol.addView(TextView(this).apply {
                    text = item.packageName
                    setTextColor(TEXT_SECONDARY)
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
                row.addView(textCol)

                val actionPill = TextView(this).apply {
                    text = pillLabel as String
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(pillFg as Int)
                    val bg = pillBg as Int
                    background = roundedBg(bg, dp(999), if (bg == BG_CARD_ALT) BORDER_SUBTLE else bg)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                }
                row.addView(actionPill)
                listContainer.addView(row)
            }
        }

        renderFilteredApps("")

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderFilteredApps(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        // Footer Close button
        val cancelBtn = makeActionButton("Close", BG_CARD_ALT, BORDER_SUBTLE) {
            dialog?.dismiss()
        }
        cancelBtn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(10) }
        root.addView(cancelBtn)

        dialog = AlertDialog.Builder(this)
            .setView(root)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
    }

    private fun formatTimeOfDay(minOfDay: Int): String {
        val h24 = (minOfDay / 60) % 24
        val m = minOfDay % 60
        val ampm = if (h24 < 12) "AM" else "PM"
        val h12 = when {
            h24 == 0 -> 12
            h24 > 12 -> h24 - 12
            else -> h24
        }
        return if (m == 0) "$h12 $ampm" else String.format(Locale.US, "%d:%02d %s", h12, m, ampm)
    }

    private fun formatScheduleDays(days: Set<Int>): String {
        if (days.size == 7) return "Daily"
        val weekdays = setOf(2, 3, 4, 5, 6)
        val weekends = setOf(1, 7)
        if (days == weekdays) return "Weekdays"
        if (days == weekends) return "Weekends"
        val names = mapOf(1 to "Sun", 2 to "Mon", 3 to "Tue", 4 to "Wed", 5 to "Thu", 6 to "Fri", 7 to "Sat")
        return days.sorted().mapNotNull { names[it] }.joinToString(", ")
    }

    private fun showAddScheduleDialog() {
        val selectedDays = mutableSetOf(1, 2, 3, 4, 5, 6, 7) // Daily by default
        var startMin = 9 * 60  // 9:00 AM
        var endMin = 17 * 60   // 5:00 PM

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(BG_ROOT, dp(20), ACCENT_INDIGO)
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }
        root.addView(View(this).apply {
            background = roundedBg(ACCENT_INDIGO, dp(4), ACCENT_INDIGO)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(4)).apply { bottomMargin = dp(12) }
        })
        root.addView(TextView(this).apply {
            text = "Create Lockable Schedule"
            setTextColor(TEXT_PRIMARY)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Pick any days and hours. Lock undoing schedules using the Schedule Lock buttons after saving."
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(4), 0, dp(10))
        })

        val nameInput = EditText(this).apply {
            hint = "Schedule name (e.g. Work Focus, Study, Late Night)"
            setHintTextColor(Color.parseColor("#8A8E96"))
            setTextColor(TEXT_PRIMARY)
            textSize = 13.5f
            isSingleLine = true
            background = roundedBg(BG_CARD_ALT, dp(12), BORDER_SUBTLE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
        }
        root.addView(nameInput)

        // Day chips (Sun..Sat)
        val dayPairs = listOf(1 to "S", 2 to "M", 3 to "T", 4 to "W", 5 to "T", 6 to "F", 7 to "S")
        val dayChipViews = mutableListOf<Pair<Int, TextView>>()

        fun refreshDayChips() {
            for ((dow, tv) in dayChipViews) {
                val on = dow in selectedDays
                tv.background = roundedBg(if (on) ACCENT_INDIGO else BG_CARD_ALT, dp(10), if (on) ACCENT_INDIGO else BORDER_SUBTLE)
                tv.setTextColor(if (on) BG_ROOT else TEXT_SECONDARY)
            }
        }

        // Quick preset row (Daily / Weekdays / Weekends)
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(6) }
        }
        listOf(
            "Daily" to setOf(1, 2, 3, 4, 5, 6, 7),
            "Weekdays" to setOf(2, 3, 4, 5, 6),
            "Weekends" to setOf(1, 7),
        ).forEachIndexed { idx, (lbl, set) ->
            val pBtn = makeActionButton(lbl, BG_CARD_ALT, BORDER_SUBTLE) {
                selectedDays.clear()
                selectedDays.addAll(set)
                refreshDayChips()
            }
            presetRow.addView(
                pBtn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(5)
                },
            )
        }
        root.addView(presetRow)

        val dayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        dayPairs.forEachIndexed { idx, (dow, lbl) ->
            val chip = TextView(this).apply {
                text = lbl
                gravity = Gravity.CENTER
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(9), dp(4), dp(9))
                setOnClickListener {
                    if (dow in selectedDays && selectedDays.size > 1) selectedDays.remove(dow) else selectedDays.add(dow)
                    refreshDayChips()
                }
            }
            dayChipViews.add(dow to chip)
            dayRow.addView(
                chip,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(4)
                },
            )
        }
        refreshDayChips()
        root.addView(dayRow)

        // Start & End Time pickers
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        lateinit var startBtn: TextView
        lateinit var endBtn: TextView
        startBtn = makeActionButton("Start: ${formatTimeOfDay(startMin)}", BG_CARD_ALT, BORDER_SUBTLE) {
            TimePickerDialog(this, { _, h, m ->
                startMin = h * 60 + m
                startBtn.text = "Start: ${formatTimeOfDay(startMin)}"
            }, startMin / 60, startMin % 60, false).show()
        }
        endBtn = makeActionButton("End: ${formatTimeOfDay(endMin)}", BG_CARD_ALT, BORDER_SUBTLE) {
            TimePickerDialog(this, { _, h, m ->
                endMin = h * 60 + m
                endBtn.text = "End: ${formatTimeOfDay(endMin)}"
            }, endMin / 60, endMin % 60, false).show()
        }
        timeRow.addView(startBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        timeRow.addView(endBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(timeRow)

        var dialog: AlertDialog? = null
        val saveBtn = makeActionButton("Save Schedule", ACCENT_INDIGO) {
            val name = nameInput.text?.toString()?.trim().orEmpty().ifBlank { "Focus Schedule" }
            val sched = GuardSchedule(
                id = "sched_${System.currentTimeMillis()}",
                name = name,
                days = selectedDays.toSet(),
                startMin = startMin,
                endMin = endMin,
                enabled = true,
            )
            WatcherConfig.addSchedule(this, sched)
            Toast.makeText(this, "Saved schedule: $name (${formatTimeOfDay(startMin)} – ${formatTimeOfDay(endMin)})", Toast.LENGTH_SHORT).show()
            refreshUi()
            dialog?.dismiss()
        }
        saveBtn.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(8) }
        root.addView(saveBtn)

        root.addView(makeActionButton("Cancel", BG_CARD_ALT, BORDER_SUBTLE) { dialog?.dismiss() })

        dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
    }

    private fun showTamperGuardConfirmDialog() {
        val options = listOf(
            "1 Hour" to 1,
            "24 Hours" to 24,
            "3 Days" to 3 * 24,
            "7 Days" to 7 * 24,
            "30 Days" to 30 * 24,
            "Permanent" to -1,
        )
        var selectedIdx = 1 // Default to 24 Hours so user must intentionally pick Permanent

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(BG_ROOT, dp(20), ACCENT_AMBER)
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }

        // Burnt Orange warning bar
        root.addView(View(this).apply {
            background = roundedBg(ACCENT_AMBER, dp(4), ACCENT_AMBER)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(4)).apply { bottomMargin = dp(12) }
        })

        val alreadyTimed = WatcherConfig.remainingTamperGuardMs(this) > 0L
        root.addView(TextView(this).apply {
            text = if (alreadyTimed) "Extend Settings Tamper Guard" else "Enable Settings Tamper Guard"
            setTextColor(TEXT_PRIMARY)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        })

        root.addView(TextView(this).apply {
            text = "Choose how long to lock Accessibility, Force-Stop & Uninstall protection (extend-only):"
            setTextColor(TEXT_SECONDARY)
            textSize = 12.5f
            setPadding(0, dp(6), 0, dp(10))
        })

        // 2x3 Duration selector grid
        val chipViews = mutableListOf<TextView>()
        val warningText = TextView(this).apply {
            setTextColor(TEXT_SECONDARY)
            textSize = 12f
            setPadding(0, dp(8), 0, dp(10))
        }

        var enableBtnRef: TextView? = null
        var confirmInputRef: EditText? = null

        fun updateSelectionUi() {
            val (label, hours) = options[selectedIdx]
            chipViews.forEachIndexed { idx, tv ->
                val isSelected = idx == selectedIdx
                val isPermChip = options[idx].second == -1
                if (isSelected) {
                    val fill = if (isPermChip) ACCENT_AMBER else ACCENT_INDIGO
                    tv.background = roundedBg(fill, dp(10), fill)
                    tv.setTextColor(if (isPermChip) Color.WHITE else BG_ROOT)
                } else {
                    tv.background = roundedBg(BG_CARD_ALT, dp(10), if (isPermChip) ACCENT_AMBER else BORDER_SUBTLE)
                    tv.setTextColor(if (isPermChip) ACCENT_AMBER else TEXT_PRIMARY)
                }
            }
            warningText.text = if (hours == -1) {
                "WARNING (PERMANENT MODE):\n" +
                    "• Permanently blocks disabling Accessibility, Force-Stopping, Clearing Data, or Uninstalling The Watcher.\n" +
                    "• Cannot be turned off inside the app once enabled (only a factory reset or PC ADB clears it).\n\n" +
                    "Type CONFIRM below to lock permanently:"
            } else {
                "WARNING ($label COMMITMENT):\n" +
                    "• Blocks disabling Accessibility, Force-Stopping, Clearing Data, or Uninstalling The Watcher for $label.\n" +
                    "• Extend-only: cannot be shortened or bypassed by changing the phone clock. Automatically unlocks after $label.\n\n" +
                    "Type CONFIRM below to activate for $label:"
            }
            if (WatcherConfig.isValidTamperConfirmation(confirmInputRef?.text?.toString().orEmpty())) {
                enableBtnRef?.text = "Activate Tamper Guard ($label)"
            }
        }

        for (rowIdx in 0..1) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(6) }
            }
            for (colIdx in 0..2) {
                val idx = rowIdx * 3 + colIdx
                val (label, _) = options[idx]
                val chip = TextView(this).apply {
                    text = label
                    gravity = Gravity.CENTER
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(6), dp(9), dp(6), dp(9))
                    setOnClickListener {
                        selectedIdx = idx
                        updateSelectionUi()
                    }
                }
                chipViews.add(chip)
                row.addView(
                    chip,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(6)
                    },
                )
            }
            root.addView(row)
        }

        root.addView(warningText)
        updateSelectionUi()

        val confirmInput = EditText(this).apply {
            hint = "Type CONFIRM"
            setHintTextColor(Color.parseColor("#8A8E96"))
            setTextColor(TEXT_PRIMARY)
            textSize = 14f
            isSingleLine = true
            background = roundedBg(BG_CARD_ALT, dp(12), BORDER_SUBTLE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        root.addView(confirmInput)
        confirmInputRef = confirmInput

        var dialog: AlertDialog? = null

        val enableBtn = TextView(this).apply {
            text = "Activate Tamper Guard (Type CONFIRM)"
            gravity = Gravity.CENTER
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TEXT_SECONDARY)
            background = roundedBg(BG_CARD_ALT, dp(12), BORDER_SUBTLE)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
            setOnClickListener {
                val typed = confirmInput.text?.toString().orEmpty()
                if (!WatcherConfig.isValidTamperConfirmation(typed)) {
                    Toast.makeText(this@MainActivity, "Please type CONFIRM in all caps to opt in", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val (label, hours) = options[selectedIdx]
                if (hours == -1) {
                    WatcherConfig.enableProtectSettingsPermanent(this@MainActivity)
                    Toast.makeText(this@MainActivity, "Settings Tamper Guard is now PERMANENTLY LOCKED ON", Toast.LENGTH_LONG).show()
                } else {
                    WatcherConfig.armTamperGuardHours(this@MainActivity, hours)
                    Toast.makeText(this@MainActivity, "Settings Tamper Guard active for $label (extend-only)", Toast.LENGTH_LONG).show()
                }
                refreshUi()
                dialog?.dismiss()
            }
        }
        root.addView(enableBtn)
        enableBtnRef = enableBtn

        confirmInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val valid = WatcherConfig.isValidTamperConfirmation(s?.toString().orEmpty())
                if (valid) {
                    val (label, _) = options[selectedIdx]
                    enableBtn.text = "Activate Tamper Guard ($label)"
                    enableBtn.background = roundedBg(ACCENT_INDIGO, dp(12), ACCENT_INDIGO)
                    enableBtn.setTextColor(BG_ROOT)
                } else {
                    enableBtn.text = "Activate Tamper Guard (Type CONFIRM)"
                    enableBtn.background = roundedBg(BG_CARD_ALT, dp(12), BORDER_SUBTLE)
                    enableBtn.setTextColor(TEXT_SECONDARY)
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        val cancelBtn = makeActionButton("Cancel", BG_CARD_ALT, BORDER_SUBTLE) {
            dialog?.dismiss()
        }
        root.addView(cancelBtn)

        dialog = AlertDialog.Builder(this)
            .setView(root)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
    }

    private fun showDeviceAdminWarningDialog() {
        AlertDialog.Builder(this)
            .setTitle("Permanent Uninstall Protection")
            .setMessage(
                "Enabling Device Admin (with The Watcher's Tamper Guard) blocks uninstalling The Watcher on this phone.\n\n" +
                    "Only turn this on if you are ready for permanent uninstall protection.\n\n" +
                    "Android 13+ tip: If Android says 'Restricted setting', tap 'Open App Info' below → tap ⋮ (top-right) → 'Allow restricted settings', then try again."
            )
            .setPositiveButton("Continue to Device Admin") { _, _ ->
                val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, JevDeviceAdminReceiver.componentName(this@MainActivity))
                    putExtra(
                        DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        "Prevents uninstallation of The Watcher on this device.",
                    )
                }
                startActivity(intent)
            }
            .setNeutralButton("Open App Info (⋮)") { _, _ ->
                val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(i)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun buildScopeLockRow(scope: LockScope): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("1h" to 1, "24h" to 24, "7d" to 7 * 24, "30d" to 30 * 24).forEachIndexed { idx, (label, hours) ->
            val btn = TextView(this).apply {
                text = "Lock $label"
                gravity = Gravity.CENTER
                setTextColor(TEXT_PRIMARY)
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                background = roundedBg(BG_CARD_ALT, dp(9), BORDER_SUBTLE)
                setPadding(dp(6), dp(7), dp(6), dp(7))
                setOnClickListener {
                    WatcherConfig.armLockHours(this@MainActivity, scope, hours)
                    Toast.makeText(this@MainActivity, "${scope.label} locked for $label (extend-only)", Toast.LENGTH_SHORT).show()
                    refreshUi()
                }
            }
            row.addView(
                btn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(5)
                },
            )
        }
        return row
    }

    private fun startDnsVpnService() {
        val intent = Intent(this, JevDnsVpnService::class.java).apply {
            action = JevDnsVpnService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        refreshUi()
    }

    private fun formatDuration(ms: Long): String {
        val totalMin = (ms.coerceAtLeast(0L) / 60_000L)
        val days = totalMin / (24L * 60L)
        val hours = (totalMin % (24L * 60L)) / 60L
        val mins = totalMin % 60L
        return "${days}d ${hours}h ${mins}m"
    }

    private fun launchVisualScannerPrompt() {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private fun updateFilterStyles() {
        styleFilterChip(filterAllBtn, !visualOnlyFilter)
        styleFilterChip(filterVisualBtn, visualOnlyFilter)
    }

    private fun refreshUi() {
        val stats = store.getStats()
        val storage = declutter.getStorageStats(store)
        val accActive = JevAccessibilityService.isRunning
        welcomeBannerCard.visibility = if (accActive) View.GONE else View.VISIBLE
        val autoVisActive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            accActive &&
            JevAccessibilityService.isAutoVisualEnabled(this)
        val visActive = autoVisActive || ScreenScanService.isRunning
        val totalVisualFrames = JevAccessibilityService.visualFramesScanned + ScreenScanService.framesScanned
        val lastLatency = if (JevAccessibilityService.lastVisualLatencyMs > 0L) {
            JevAccessibilityService.lastVisualLatencyMs
        } else {
            ScreenScanService.lastLatencyMs
        }

        if (accActive && visActive) {
            setPill(headerBadge, "PROTECTED", ACCENT_GREEN)
        } else if (accActive || visActive) {
            setPill(headerBadge, "PARTIAL", ACCENT_AMBER)
        } else {
            setPill(headerBadge, "INACTIVE", ACCENT_RED)
        }

        val streakBase = if (stats.lastBlockTsMs > 0L) stats.lastBlockTsMs else stats.installTsMs
        val streakMs = (System.currentTimeMillis() - streakBase).coerceAtLeast(0L)
        streakHeroValue.text = formatDuration(streakMs)
        val activeLocksCount = LockScope.values().count { WatcherConfig.isLocked(this, it) }
        streakHeroSub.text = if (activeLocksCount > 0) {
            "$activeLocksCount individual time-lock(s) active • 100% local guard"
        } else {
            "100% local on-device protection active"
        }

        val dnsActive = JevDnsVpnService.isRunning
        val dnsLocked = WatcherConfig.isLocked(this, LockScope.DNS_SINKHOLE)
        setPill(
            l0Badge,
            when {
                dnsActive && dnsLocked -> "LOCKED ON"
                dnsActive -> "ACTIVE"
                else -> "OFF"
            },
            if (dnsActive) ACCENT_GREEN else ACCENT_AMBER,
        )
        val lifetimeDnsQueries = maxOf(store.getCounter(GuardLogStore.KEY_LIFETIME_DNS_QUERIES), JevDnsVpnService.totalQueries.get().toLong())
        val lifetimeDnsBlocked = maxOf(store.getCounter(GuardLogStore.KEY_LIFETIME_DNS_BLOCKED), JevDnsVpnService.blockedQueries.get().toLong())
        val lifetimeL1 = maxOf(store.getCounter(GuardLogStore.KEY_LIFETIME_L1_SCANS), JevAccessibilityService.lastScanCount.toLong())
        val lifetimeL2 = maxOf(store.getCounter(GuardLogStore.KEY_LIFETIME_L2_SCANS), (JevAccessibilityService.visualFramesScanned + ScreenScanService.framesScanned).toLong())

        l0Detail.text = if (dnsActive && JevDnsVpnService.isLockdownWarning) {
            "⚠ 'Block connections without VPN' is ON in Android VPN Settings — turn it OFF so apps keep internet!"
        } else if (dnsActive) {
            "$lifetimeDnsQueries DNS lookups • $lifetimeDnsBlocked stopped (auto-restarts on boot • upstream 1.1.1.3)\n" +
                "Tip: Turn off browser 'Secure DNS (DoH)' if you want full DNS pre-blocking."
        } else {
            "Blocks adult & custom domains on Wi-Fi and 5G ($lifetimeDnsBlocked lifetime stopped).\n" +
                "Tip: Keep 'Block connections without VPN' OFF in Android VPN settings."
        }
        dnsLockStatus.text = if (dnsLocked) {
            "DNS Stop-Lock: ACTIVE (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.DNS_SINKHOLE))} left — extend-only)"
        } else {
            "DNS Stop-Lock: Unlocked (optionally lock stopping DNS below):"
        }
        if (dnsActive && dnsLocked) {
            dnsToggleBtn.text = "DNS Sinkhole Time-Locked (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.DNS_SINKHOLE))} left)"
            dnsToggleBtn.background = roundedBg(BG_CARD_ALT, dp(12), ACCENT_GREEN)
            dnsToggleBtn.setTextColor(ACCENT_GREEN)
        } else {
            dnsToggleBtn.text = if (dnsActive) "Stop Local DNS Sinkhole" else "Enable Local DNS Sinkhole (Wi-Fi + 5G)"
            dnsToggleBtn.background = roundedBg(
                if (dnsActive) BG_CARD_ALT else ACCENT_INDIGO,
                dp(12),
                if (dnsActive) BORDER_SUBTLE else Color.TRANSPARENT,
            )
            dnsToggleBtn.setTextColor(if (dnsActive) Color.WHITE else BG_ROOT)
        }

        blocksStatView.text = "${stats.totalBlocks}\nBlocks Logged"
        scansStatView.text = "${lifetimeL1 + lifetimeL2}\nTotal Scans"

        setPill(l1Badge, if (accActive) "ACTIVE" else "OFF", if (accActive) ACCENT_GREEN else ACCENT_RED)
        l1Detail.text = if (accActive) {
            "Auto-starts on reboot • $lifetimeL1 lifetime UI/URL checks"
        } else {
            "Enable Accessibility Guard to monitor browser URLs and on-screen text automatically."
        }

        setPill(l2Badge, if (visActive) "LOCKED ON" else "ENABLE L1", if (visActive) ACCENT_GREEN else ACCENT_AMBER)
        l2Detail.text = if (autoVisActive) {
            "Always-on (reboot auto-start + frame-diff battery saver) • $lifetimeL2 lifetime scans • Last: $lastLatency ms"
        } else if (ScreenScanService.isRunning) {
            "$lifetimeL2 lifetime frames scanned • Last NudeNet: $lastLatency ms"
        } else {
            "Enable Layer 1 Accessibility Guard to auto-activate Visual 320n + OCR."
        }

        if (autoVisActive) {
            scanToggleBtn.text = "Visual + OCR Locked Always-On (Cannot Pause)"
            scanToggleBtn.background = roundedBg(BG_CARD_ALT, dp(12), ACCENT_GREEN)
            scanToggleBtn.setTextColor(ACCENT_GREEN)
        } else {
            scanToggleBtn.text = "Start Visual + OCR Scanner"
            scanToggleBtn.background = roundedBg(ACCENT_INDIGO, dp(12), Color.TRANSPARENT)
            scanToggleBtn.setTextColor(Color.WHITE)
        }

        storageSummary.text =
            "Snapshots: ${storage.snapshotCount} / ${WatcherConfig.getMaxSnapshots(this)}  •  " +
                "Logs: ${storage.dbRows} / ${DeclutterManager.MAX_DB_ROWS}  •  " +
                "Disk: ${storage.totalKb} KB\n" +
                "Auto-declutter purges snapshots >24h and trims logs automatically."

        if (currentTab == Tab.WATCHING) refreshWatchingList()
        if (currentTab == Tab.HISTORY) refreshHistoryList()
        if (currentTab == Tab.HARDENING) refreshHardeningTab()
    }

    private fun refreshHardeningTab() {
        val totalScopes = LockScope.values().size
        val activeScopes = WatcherConfig.activeLocksCount(this)
        val maxRemMs = WatcherConfig.maxRemainingLockMs(this)
        val scopeDescriptions = listOf(
            LockScope.DNS_SINKHOLE to "Network Shield (DNS) — prevents turning off DNS blocking",
            LockScope.CUSTOM_BLOCKLIST to "Custom Blocklist — keeps added domains, apps & keywords",
            LockScope.SCHEDULES to "Lockable Schedules — prevents deleting or undoing schedules",
            LockScope.ADD_USER_GUARD to "Block Adding New Profiles — stops creating guest/extra users",
            LockScope.COOLDOWN to "Cooldown Timer — prevents shortening block cooldown",
            LockScope.SCAN_INTERVAL to "Visual & OCR Scan Speed — prevents slowing down scans",
            LockScope.AMBER_POLICY to "Caution (Amber) Policy — prevents weakening caution rules",
            LockScope.DEVICE_OWNER to "Device Owner Release — locks OS-level owner release",
        )
        val headerLine = if (activeScopes == 0) {
            "0/$totalScopes settings locked • Locks all 6 settings below at once (extend-only):"
        } else {
            val untilStr = SimpleDateFormat("MMM d, HH:mm", Locale.US)
                .format(Date(System.currentTimeMillis() + maxRemMs))
            "$activeScopes/$totalScopes settings locked • Longest until $untilStr (${formatDuration(maxRemMs)} left):"
        }
        val itemsText = scopeDescriptions.joinToString("\n") { (scope, desc) ->
            val rem = WatcherConfig.remainingLockMs(this, scope)
            if (rem > 0L) {
                "🔒 $desc (${formatDuration(rem)} left)"
            } else {
                "○ $desc"
            }
        }
        masterLockSummary.text = "$headerLine\n\n$itemsText\n\n(Note: Settings Tamper Guard is separate — opt in below with its own timer.)"

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batOk = pm.isIgnoringBatteryOptimizations(packageName)
        setPill(setupBatteryBadge, if (batOk) "EXEMPT" else "OPTIMIZED", if (batOk) ACCENT_GREEN else ACCENT_AMBER)

        val isOwner = JevDeviceAdminReceiver.isDeviceOwner(this)
        val isAdmin = JevDeviceAdminReceiver.isAdminActive(this)
        when {
            isOwner -> {
                setPill(setupAdminBadge, "DEVICE OWNER", ACCENT_GREEN)
                deviceOwnerBtn.text = "Apply OS-Level Lock (No Add User / Safe Boot / Uninstall)"
            }
            isAdmin -> {
                setPill(setupAdminBadge, "DEVICE ADMIN", ACCENT_GREEN)
                deviceOwnerBtn.text = "Device Admin Active (Blocks Uninstall)"
            }
            else -> {
                setPill(setupAdminBadge, "STANDARD", ACCENT_AMBER)
                deviceOwnerBtn.text = "Enable Device Admin (Blocks Uninstall)"
            }
        }

        val addUserOn = WatcherConfig.isBlockAddUserEnabled(this)
        val addUserLocked = WatcherConfig.isLocked(this, LockScope.ADD_USER_GUARD)
        toggleAddUserBtn.text = when {
            addUserLocked -> "Block Adding New Profiles: TIME-LOCKED ON"
            addUserOn -> "Block Adding New Profiles / Guests: ON (Tap to Toggle)"
            else -> "Block Adding New Profiles / Guests: OFF (Tap to Enable)"
        }
        toggleAddUserBtn.background = roundedBg(
            BG_CARD_ALT,
            dp(12),
            if (addUserOn) ACCENT_GREEN else BORDER_SUBTLE,
        )
        toggleAddUserBtn.setTextColor(if (addUserOn) ACCENT_GREEN else TEXT_SECONDARY)
        addUserLockStatus.text = if (addUserLocked) {
            "Profile-Addition Lock: ACTIVE (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.ADD_USER_GUARD))} left — extend-only)"
        } else {
            "Profile-Addition Lock: Unlocked (optionally time-lock blocking new profiles below):"
        }

        val tamperPerm = WatcherConfig.isTamperGuardPermanent(this)
        val tamperRem = WatcherConfig.remainingTamperGuardMs(this)
        when {
            tamperPerm -> {
                toggleSettingsShieldBtn.text = "Settings Tamper Guard: PERMANENTLY LOCKED ON"
                toggleSettingsShieldBtn.background = roundedBg(BG_CARD_ALT, dp(12), ACCENT_GREEN)
                toggleSettingsShieldBtn.setTextColor(ACCENT_GREEN)
            }
            tamperRem > 0L -> {
                toggleSettingsShieldBtn.text = "Settings Tamper Guard: ACTIVE (${formatDuration(tamperRem)} left • Extend)"
                toggleSettingsShieldBtn.background = roundedBg(BG_CARD_ALT, dp(12), ACCENT_GREEN)
                toggleSettingsShieldBtn.setTextColor(ACCENT_GREEN)
            }
            else -> {
                toggleSettingsShieldBtn.text = "Uninstall & Settings Tamper Guard: OFF (Tap to Opt In)"
                toggleSettingsShieldBtn.background = roundedBg(BG_CARD_ALT, dp(12), ACCENT_AMBER)
                toggleSettingsShieldBtn.setTextColor(ACCENT_AMBER)
            }
        }

        cooldownCycleBtn.text = "TimeLock Cooldown: ${WatcherConfig.getCooldownSeconds(this)}s (tap to change)"
        cooldownLockStatus.text = if (WatcherConfig.isLocked(this, LockScope.COOLDOWN)) {
            "Cooldown Lock: ACTIVE (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.COOLDOWN))} left — increase-only)"
        } else {
            "Cooldown Lock: Unlocked (lock shortening below):"
        }

        intervalCycleBtn.text = "Visual + OCR Scan Interval: ${WatcherConfig.getScanIntervalMs(this) / 1000L}s (tap to change)"
        intervalLockStatus.text = if (WatcherConfig.isLocked(this, LockScope.SCAN_INTERVAL)) {
            "Scan Interval Lock: ACTIVE (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.SCAN_INTERVAL))} left — cannot slow down)"
        } else {
            "Scan Interval Lock: Unlocked (lock speed below):"
        }

        amberPolicyBtn.text = "Amber Detection Policy: ${WatcherConfig.getAmberPolicy(this).label} (tap to change)"
        amberLockStatus.text = if (WatcherConfig.isLocked(this, LockScope.AMBER_POLICY)) {
            "Amber Policy Lock: ACTIVE (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.AMBER_POLICY))} left — tighten-only)"
        } else {
            "Amber Policy Lock: Unlocked (lock Amber policy below):"
        }

        val snapCap = WatcherConfig.getMaxSnapshots(this)
        snapCapCycleBtn.text = if (snapCap == 0) {
            "Safe Thumbnails: Metadata Only (0 saved) — tap to change"
        } else {
            "Safe Thumbnails: Max $snapCap Encrypted (.enc) — tap to change"
        }

        val resOnly = WatcherConfig.isResultsOnlyMode(this)
        resultsOnlyBtn.text = if (resOnly) {
            "Captured Text: Results Only (No Screen Text Stored) — tap to change"
        } else {
            "Captured Text: Encrypted Text + Results — tap to change"
        }
        resultsOnlyBtn.background = roundedBg(BG_CARD_ALT, dp(12), if (resOnly) ACCENT_GREEN else BORDER_SUBTLE)

        val ownerLocked = WatcherConfig.isLocked(this, LockScope.DEVICE_OWNER)
        deviceOwnerLockStatus.text = if (ownerLocked) {
            "Device Owner Lock: ACTIVE (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.DEVICE_OWNER))} left)"
        } else {
            "Device Owner Lock: Unlocked (independently lock Device Owner release below):"
        }
        releaseOwnerBtn.visibility = if (isOwner) View.VISIBLE else View.GONE

        val listLocked = WatcherConfig.isLocked(this, LockScope.CUSTOM_BLOCKLIST)
        customListLockStatus.text = if (listLocked) {
            "Removal Lock: ACTIVE (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.CUSTOM_BLOCKLIST))} left — can add, cannot remove)"
        } else {
            "Removal Lock: Unlocked (tap Remove next to any entry, or lock removals below):"
        }

        customListContainer.removeAllViews()
        val cDomains = WatcherConfig.getCustomDomains(this).sorted()
        val cApps = WatcherConfig.getCustomApps(this).sorted()
        val cKeywords = WatcherConfig.getCustomKeywords(this).sorted()
        if (cDomains.isEmpty() && cApps.isEmpty() && cKeywords.isEmpty()) {
            customListContainer.addView(TextView(this).apply {
                text = "(No custom domains, apps, or keywords added yet)"
                setTextColor(TEXT_SECONDARY)
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
            })
        } else {
            for (d in cDomains) {
                customListContainer.addView(buildCustomBlockRow("DOMAIN", d, listLocked) {
                    if (WatcherConfig.removeCustomDomain(this, d)) {
                        Toast.makeText(this, "Removed domain: $d", Toast.LENGTH_SHORT).show()
                        refreshUi()
                    } else {
                        Toast.makeText(this, "Custom blocklist removals are time-locked", Toast.LENGTH_SHORT).show()
                    }
                })
            }
            for (app in cApps) {
                customListContainer.addView(buildCustomBlockRow("APP", app, listLocked) {
                    if (WatcherConfig.removeCustomApp(this, app)) {
                        Toast.makeText(this, "Removed restricted app: $app", Toast.LENGTH_SHORT).show()
                        refreshUi()
                    } else {
                        Toast.makeText(this, "Custom blocklist removals are time-locked", Toast.LENGTH_SHORT).show()
                    }
                })
            }
            for (kw in cKeywords) {
                customListContainer.addView(buildCustomBlockRow("KEYWORD", kw, listLocked) {
                    if (WatcherConfig.removeCustomKeyword(this, kw)) {
                        Toast.makeText(this, "Removed keyword: $kw", Toast.LENGTH_SHORT).show()
                        refreshUi()
                    } else {
                        Toast.makeText(this, "Custom blocklist removals are time-locked", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }

        // Refresh Cooldown Overlay Gallery Photo Shuffle card
        val pickedPhotos = WatcherConfig.getOverlayPickedUris(this)
        val fullGalleryOn = WatcherConfig.isOverlayGalleryShuffleEnabled(this)
        overlayShuffleStatus.text = when {
            pickedPhotos.isNotEmpty() -> "Shuffling ${pickedPhotos.size} picked photo(s) on cooldown overlay (crossfades every 3.5s)."
            fullGalleryOn -> "Shuffling photos from your entire device gallery on cooldown overlay (100% local)."
            else -> "Default dark editorial backdrop. Pick favorite photos or enable Full Gallery Shuffle below!"
        }
        overlayFullGalleryBtn.text = if (fullGalleryOn) "🎲 Gallery: ON" else "🎲 Full Gallery"
        overlayFullGalleryBtn.background = roundedBg(
            BG_CARD_ALT,
            dp(12),
            if (fullGalleryOn) ACCENT_GREEN else BORDER_SUBTLE,
        )
        overlayFullGalleryBtn.setTextColor(if (fullGalleryOn) ACCENT_GREEN else TEXT_PRIMARY)
        overlayClearPickedBtn.visibility = if (pickedPhotos.isNotEmpty()) View.VISIBLE else View.GONE

        // Refresh Lockable Schedules card
        val schedLocked = WatcherConfig.isLocked(this, LockScope.SCHEDULES)
        scheduleLockStatus.text = if (schedLocked) {
            "Schedule Undo-Lock: ACTIVE (${formatDuration(WatcherConfig.remainingLockMs(this, LockScope.SCHEDULES))} left — can add, cannot undo/remove)"
        } else {
            "Schedule Undo-Lock: Unlocked (lock undoing/deleting your schedules below):"
        }

        schedulesListContainer.removeAllViews()
        val schedules = WatcherConfig.getSchedules(this)
        val calNow = java.util.Calendar.getInstance()
        val dowNow = calNow.get(java.util.Calendar.DAY_OF_WEEK)
        val minNow = calNow.get(java.util.Calendar.HOUR_OF_DAY) * 60 + calNow.get(java.util.Calendar.MINUTE)
        if (schedules.isEmpty()) {
            schedulesListContainer.addView(TextView(this).apply {
                text = "(No schedules added yet — tap '+ Add Schedule' to create one)"
                setTextColor(TEXT_SECONDARY)
                textSize = 11.5f
                setPadding(0, dp(2), 0, dp(4))
            })
        } else {
            for (s in schedules) {
                val activeNow = WatcherConfig.isScheduleActiveAt(s, dowNow, minNow)
                val tag = if (activeNow) "ACTIVE" else "SCHED"
                val desc = "${s.name} • ${formatScheduleDays(s.days)} ${formatTimeOfDay(s.startMin)}–${formatTimeOfDay(s.endMin)}"
                schedulesListContainer.addView(buildCustomBlockRow(tag, desc, schedLocked) {
                    if (WatcherConfig.removeSchedule(this, s.id)) {
                        Toast.makeText(this, "Removed schedule: ${s.name}", Toast.LENGTH_SHORT).show()
                        refreshUi()
                    } else {
                        Toast.makeText(this, "Schedules are time-locked — cannot undo until timer expires", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }

        lateNightAppsContainer.removeAllViews()
        val nightApps = WatcherConfig.getLateNightApps(this).sorted()
        val appRemovalLocked = listLocked || schedLocked
        if (nightApps.isEmpty()) {
            lateNightAppsContainer.addView(TextView(this).apply {
                text = "(No scheduled locked apps yet — tap 'Pick Scheduled App' to lock apps during active schedules)"
                setTextColor(TEXT_SECONDARY)
                textSize = 11.5f
                setPadding(0, dp(4), 0, 0)
            })
        } else {
            for (app in nightApps) {
                lateNightAppsContainer.addView(buildCustomBlockRow("SCHED APP", app, appRemovalLocked) {
                    if (WatcherConfig.removeLateNightApp(this, app)) {
                        Toast.makeText(this, "Removed scheduled app: $app", Toast.LENGTH_SHORT).show()
                        refreshUi()
                    } else {
                        Toast.makeText(this, "Removals are time-locked", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }

        // Refresh Safe App Whitelist card (inside Advanced Settings)
        whitelistAppsContainer.removeAllViews()
        val safeApps = WatcherConfig.getWhitelistedApps(this).sorted()
        if (safeApps.isEmpty()) {
            whitelistAppsContainer.addView(TextView(this).apply {
                text = "(Only built-in Phone / Emergency Call whitelisted)"
                setTextColor(TEXT_SECONDARY)
                textSize = 11.5f
                setPadding(0, dp(4), 0, 0)
            })
        } else {
            for (app in safeApps) {
                whitelistAppsContainer.addView(buildCustomBlockRow("SAFE", app, false) {
                    if (WatcherConfig.removeWhitelistedApp(this, app)) {
                        Toast.makeText(this, "Removed from Safe Whitelist: $app", Toast.LENGTH_SHORT).show()
                        refreshUi()
                    }
                })
            }
        }
    }

    private fun buildCustomBlockRow(type: String, value: String, locked: Boolean, onRemove: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(BG_CARD_ALT, dp(10), BORDER_SUBTLE)
            setPadding(dp(12), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }

            addView(TextView(this@MainActivity).apply {
                text = "[$type] $value"
                setTextColor(TEXT_PRIMARY)
                textSize = 12.5f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })

            if (locked) {
                addView(pillText("LOCKED", ACCENT_GREEN))
            } else {
                addView(TextView(this@MainActivity).apply {
                    text = "Remove"
                    setTextColor(ACCENT_RED)
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    background = roundedBg(Color.argb(32, 239, 68, 68), dp(8), ACCENT_RED)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    setOnClickListener { onRemove() }
                })
            }
        }
    }

    private fun refreshWatchingList(force: Boolean = false) {
        val ver = LiveObservationFeed.version()
        if (!force && ver == lastRenderedFeedVersion && visualOnlyFilter == lastRenderedFilter) {
            return
        }
        lastRenderedFeedVersion = ver
        lastRenderedFilter = visualOnlyFilter
        watchingListLayout.removeAllViews()
        val list = if (visualOnlyFilter) {
            LiveObservationFeed.visualSnapshots(20)
        } else {
            LiveObservationFeed.snapshot(25)
        }

        if (list.isEmpty()) {
            watchingListLayout.addView(makeCard().apply {
                addView(TextView(this@MainActivity).apply {
                    text = "No observations yet.\nStart the Visual + OCR Scanner or switch to another app, then return here to inspect every frame and classification."
                    setTextColor(TEXT_SECONDARY)
                    textSize = 13f
                })
            })
            return
        }

        for (obs in list) {
            watchingListLayout.addView(buildObservationCard(obs))
        }
    }

    private fun buildObservationCard(obs: TextObservation): LinearLayout {
        val card = makeCard(bottomMarginDp = 10)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Left: Snapshot thumbnail (GREEN only) or redacted/text badge
        val snapFile = obs.snapshotPath?.let { File(it) }
        if (obs.band == GuardBand.GREEN && snapFile != null && snapFile.exists()) {
            val key = snapFile.absolutePath
            val bmp = thumbCache.get(key) ?: declutter.loadDecryptedThumbnail(key)?.also { thumbCache.put(key, it) }
            if (bmp != null) {
                val img = ImageView(this).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = roundedBg(BG_CARD_ALT, dp(10), BORDER_SUBTLE)
                    clipToOutline = true
                    layoutParams = LinearLayout.LayoutParams(dp(58), dp(84)).apply {
                        marginEnd = dp(12)
                    }
                }
                row.addView(img)
            }
        } else if (obs.source == "L2-Visual+OCR") {
            val redacted = TextView(this).apply {
                text = if (obs.band == GuardBand.GREEN) "PURGED" else "REDACTED"
                setTextColor(if (obs.band == GuardBand.RED) ACCENT_RED else TEXT_SECONDARY)
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = roundedBg(BG_CARD_ALT, dp(10), BORDER_SUBTLE)
                layoutParams = LinearLayout.LayoutParams(dp(58), dp(84)).apply {
                    marginEnd = dp(12)
                }
            }
            row.addView(redacted)
        }

        // Right: Classification + Details
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val topLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val (bandLabel, bandColor) = when (obs.band) {
            GuardBand.GREEN -> "SAFE" to ACCENT_GREEN
            GuardBand.AMBER -> "CAUTION" to ACCENT_AMBER
            GuardBand.RED -> "BLOCKED" to ACCENT_RED
        }
        val friendlySource = when (obs.source) {
            "L0-DNS" -> "Network Shield"
            "L1-UI" -> "App/Browser Guard"
            "L2-Visual+OCR" -> "Visual & Text AI"
            else -> obs.source
        }
        topLine.addView(pillText(bandLabel, bandColor))
        topLine.addView(TextView(this).apply {
            text = "  ${obs.formattedTime()} • ${obs.appLabel} ($friendlySource)"
            setTextColor(TEXT_PRIMARY)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
        })
        infoCol.addView(topLine)

        val details = buildString {
            if (obs.visualLabels.isNotBlank()) {
                appendLine("Visual: ${obs.visualLabels} (${obs.latencyMs}ms)")
            }
            if (obs.ocrSnippet.isNotBlank()) {
                appendLine("OCR: \"${obs.ocrSnippet}\"")
            }
            if (obs.visualLabels.isBlank() && obs.ocrSnippet.isBlank()) {
                appendLine(obs.summary)
            }
            append("Classified: ${obs.verdict}")
        }
        infoCol.addView(TextView(this).apply {
            text = details
            setTextColor(TEXT_SECONDARY)
            textSize = 11.5f
            setPadding(0, dp(6), 0, 0)
        })

        row.addView(infoCol)
        card.addView(row)
        return card
    }

    private fun refreshHistoryList() {
        historyListLayout.removeAllViews()
        val events = store.recentEvents(25)
        if (events.isEmpty()) {
            historyListLayout.addView(makeCard().apply {
                addView(TextView(this@MainActivity).apply {
                    text = "Clean record — no blocks or warnings logged."
                    setTextColor(ACCENT_GREEN)
                    textSize = 13f
                })
            })
            return
        }

        val fmt = SimpleDateFormat("MMM d, HH:mm:ss", Locale.US)
        for (ev in events) {
            val card = makeCard(bottomMarginDp = 10)
            val color = when {
                ev.blocked || ev.band == "RED" -> ACCENT_RED
                ev.band == "AMBER" -> ACCENT_AMBER
                else -> ACCENT_GREEN
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(pillText(if (ev.blocked) "BLOCK" else ev.band, color))
            top.addView(TextView(this).apply {
                text = "  ${fmt.format(Date(ev.timestampMs))} • ${ev.category}"
                setTextColor(TEXT_PRIMARY)
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
            })
            card.addView(top)
            card.addView(TextView(this).apply {
                text = "${ev.reason} (${ev.packageName})"
                setTextColor(TEXT_SECONDARY)
                textSize = 12f
                setPadding(0, dp(6), 0, 0)
            })
            historyListLayout.addView(card)
        }
    }

    private fun makeCard(bottomMarginDp: Int = 14): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(BG_CARD, dp(16), BORDER_SUBTLE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(bottomMarginDp)
            }
        }
    }

    private fun makeStatCard(value: String, label: String, accent: Int): TextView {
        return TextView(this).apply {
            text = "$value\n$label"
            gravity = Gravity.CENTER
            setTextColor(accent)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(BG_CARD, dp(16), BORDER_SUBTLE)
            setPadding(dp(12), dp(14), dp(12), dp(14))
        }
    }

    private fun makeActionButton(
        label: String,
        bgColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        onClick: () -> Unit,
    ): TextView {
        val textColor = if (bgColor == ACCENT_INDIGO) BG_ROOT else Color.WHITE
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(textColor)
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(bgColor, dp(12), strokeColor)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { onClick() }
        }
    }

    private fun makeFilterChip(label: String, selected: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener { onClick() }
        }.also { styleFilterChip(it, selected) }
    }

    private fun styleFilterChip(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.background = roundedBg(ACCENT_INDIGO, dp(10), Color.TRANSPARENT)
            tv.setTextColor(BG_ROOT)
        } else {
            tv.background = roundedBg(BG_CARD, dp(10), BORDER_SUBTLE)
            tv.setTextColor(TEXT_SECONDARY)
        }
    }

    private fun pillText(label: String, accent: Int): TextView {
        return TextView(this).apply {
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }.also { setPill(it, label, accent) }
    }

    private fun setPill(tv: TextView, label: String, accent: Int) {
        tv.text = label
        tv.setTextColor(accent)
        val tint = Color.argb(36, Color.red(accent), Color.green(accent), Color.blue(accent))
        tv.background = roundedBg(tint, dp(99), accent)
    }

    private fun roundedBg(fill: Int, radiusPx: Int, stroke: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx.toFloat()
            if (stroke != Color.TRANSPARENT) {
                setStroke(dp(1), stroke)
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
