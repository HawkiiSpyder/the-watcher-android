package com.hawkii.jevwatcher.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.hawkii.jevwatcher.guard.AmberPolicy
import com.hawkii.jevwatcher.guard.GuardBand
import com.hawkii.jevwatcher.guard.GuardInput
import com.hawkii.jevwatcher.guard.LiveObservationFeed
import com.hawkii.jevwatcher.guard.NsfwGuardEngine
import com.hawkii.jevwatcher.guard.SelfActivityTracker
import com.hawkii.jevwatcher.guard.WatcherConfig
import com.hawkii.jevwatcher.ml.LocalOcrEngine
import com.hawkii.jevwatcher.ml.NudeNetDetector
import com.hawkii.jevwatcher.storage.DeclutterManager
import com.hawkii.jevwatcher.storage.GuardLogStore
import com.hawkii.jevwatcher.ui.TimeLockOverlayActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Unified Always-On Auto-Start Guard Service (survives & auto-starts on every reboot):
 *  - Layer 1: Reads active package, browser URLs, and visible UI text (<5ms).
 *  - Layer 2 + 3 (Android 11+): Uses official AccessibilityService.takeScreenshot()
 *    to run local NudeNet 320n.onnx + local ML Kit Offline OCR automatically on boot
 *    with ZERO MediaProjection dialog and ZERO user taps required!
 *  - Strictly excludes JEV Watcher itself across all layers.
 */
class JevAccessibilityService : AccessibilityService() {

    companion object {
        const val PREFS_NAME = "jev_watcher_prefs"
        const val KEY_AUTO_VISUAL_ENABLED = "auto_visual_ocr_enabled"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isAutoVisualRunning: Boolean = false
            private set

        @Volatile
        var lastScannedPackage: String = ""
            private set

        @Volatile
        var lastScanCount: Int = 0
            private set

        @Volatile
        var visualFramesScanned: Int = 0
            private set

        @Volatile
        var lastVisualLatencyMs: Long = 0L
            private set

        fun isAutoVisualEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_VISUAL_ENABLED, true)
        }

        fun setAutoVisualEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_AUTO_VISUAL_ENABLED, enabled)
                .apply()
        }

        private val IGNORED_SYSTEM_PACKAGES = setOf(
            NsfwGuardEngine.SELF_PACKAGE,
            "android",
            "com.android.systemui",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
            "com.sec.android.app.launcher",
            "com.miui.home",
            "com.oneplus.launcher",
            "com.google.android.inputmethod.latin",
            "com.android.inputmethod.latin",
        )

        private val SELF_UI_MARKERS = listOf(
            "the watcher",
            "jev watcher",
            "jev timelock guard",
            "jev on-device self-test",
            "layer 1 (accessibility",
            "auto-declutter",
        )

        private val ADD_USER_GUARD_PACKAGES = setOf(
            "com.android.systemui",
            "com.android.settings",
            "android",
        )

        // Strictly Settings / Package Installer / Play Store / OEM App Managers ONLY — never systemui or chat apps!
        private val SETTINGS_TAMPER_PACKAGES = setOf(
            "com.android.settings",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.android.vending",
            "com.samsung.android.lool",
            "com.samsung.android.sm",
            "com.miui.securitycenter",
            "com.oplus.safecenter",
            "com.coloros.safecenter",
            "com.iqoo.secure",
        )

        // Matches Android "Add new user" / "Create user" screens across Pixel/Samsung/OnePlus & major languages,
        // while allowing the normal Owner <-> Work user switcher menu to work freely.
        private val ADD_USER_DIALOG_RE = Regex(
            """(add\s+new\s+user|create\s+new\s+user|add\s+a\s+new\s+user|add\s+user\s+or\s+profile|you\s+can\s+share\s+this\s+device\s+with\s+other\s+people|add\s+guest\s+user|set\s+up\s+new\s+user|""" +
                """añadir\s+usuario|agregar\s+usuario|ajouter\s+un\s+utilisateur|nutzer\s+hinzufügen|adicionar\s+usuário)""",
            RegexOption.IGNORE_CASE,
        )

        // Always-on Uninstall / Settings / Accessibility / Device Admin / VPN Tamper Guard:
        // Prevents uninstalling, force-stopping, clearing data, disabling The Watcher, or disconnecting locked DNS VPN.
        internal val SETTINGS_TAMPER_JEV_RE = Regex(
            """(the\s+watcher|the\s+watcher\s+guard|the\s+watcher\s+device\s+guard|the\s+watcher\s+local\s+dns|jev\s+watcher|jev\s+screen\s+watcher|jev\s+watcher\s+device\s+guard|jev\s+local\s+dns\s+guard|com\.hawkii\.jevwatcher)""",
            RegexOption.IGNORE_CASE,
        )
        internal val SETTINGS_TAMPER_ACTION_RE = Regex(
            """(do\s+you\s+want\s+to\s+uninstall|uninstall|force\s+stop|clear\s+storage|clear\s+data|delete\s+app\s+data|deactivate\s+this\s+device\s+admin|deactivate|""" +
                """use\s+the\s+watcher|the\s+watcher\s+guard\s+shortcut|turn\s+off\s+the\s+watcher|stop\s+the\s+watcher|tapping\s+stop|stop\s+service|app\s+info|""" +
                """turn\s+off\s+jev|stop\s+jev|use\s+jev\s+screen\s+watcher|disconnect\s+vpn|forget\s+vpn|delete\s+vpn|""" +
                """desinstalar|forzar\s+detención|borrar\s+datos|désinstaller|forcer\s+l'arrêt|effacer\s+les\s+données|deinstallieren|stopp\s+erzwingen|daten\s+löschen)""",
            RegexOption.IGNORE_CASE,
        )
        // Secondary confirmation dialog without app name (guarded for 25s after visiting The Watcher's Settings page)
        internal val SETTINGS_CONFIRM_ONLY_RE = Regex(
            """(delete\s+app\s+data\?|clear\s+all\s+data|if\s+you\s+force\s+stop|deactivate\s+and\s+uninstall|all\s+this\s+app's\s+data\s+will\s+be\s+deleted|""" +
                """tapping\s+stop\s+will\s+stop|turn\s+off\s+service|stop\s+accessibility|do\s+you\s+want\s+to\s+stop|stop\s+the\s+watcher|""" +
                """\bstop\b.*\bcancel\b|\bcancel\b.*\bstop\b|\bturn\s+off\b.*\bcancel\b|\bcancel\b.*\bturn\s+off\b)""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Pure tamper-screen classifier (unit-tested on JVM).
         */
        fun isSettingsTamperScreen(
            sysText: String,
            recentWatcherContext: Boolean,
        ): Boolean {
            val mentionsWatcher = SETTINGS_TAMPER_JEV_RE.containsMatchIn(sysText)
            if (mentionsWatcher && SETTINGS_TAMPER_ACTION_RE.containsMatchIn(sysText)) return true
            if (recentWatcherContext && SETTINGS_CONFIRM_ONLY_RE.containsMatchIn(sysText)) return true
            return false
        }
        // System Date & Time tampering guard (only active while at least one Time-Lock is armed)
        private val DATE_TIME_TAMPER_RE = Regex(
            """(set\s+time\s+automatically|use\s+network-provided\s+time|set\s+date|change\s+date|fecha\s+y\s+hora|date\s+et\s+heure|datum\s+&\s+uhrzeit)""",
            RegexOption.IGNORE_CASE,
        )

        private val BROWSER_PACKAGES = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.brave.browser",
            "com.microsoft.emmx",
            "com.opera.browser",
            "com.opera.mini.native",
            "com.vivaldi.browser",
            "org.mozilla.firefox",
            "org.mozilla.fenix",
            "org.mozilla.focus",
            "com.duckduckgo.mobile.android",
            "com.sec.android.app.sbrowser",
            "com.kiwibrowser.browser",
        )

        private val BROWSER_URL_BAR_IDS = listOf(
            "com.android.chrome:id/url_bar",
            "com.brave.browser:id/url_bar",
            "com.microsoft.emmx:id/url_bar",
            "com.opera.browser:id/url_field",
            "com.vivaldi.browser:id/url_bar",
            "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
            "org.mozilla.fenix:id/mozac_browser_toolbar_url_view",
            "com.duckduckgo.mobile.android:id/omnibarTextInput",
            "com.sec.android.app.sbrowser:id/location_bar_edit_text",
            "com.kiwibrowser.browser:id/url_bar",
        )

        private val BROWSER_TAB_SWITCHER_IDS = listOf(
            "com.android.chrome:id/tab_switcher_button",
            "com.brave.browser:id/tab_switcher_button",
            "com.microsoft.emmx:id/tab_switcher_button",
            "com.vivaldi.browser:id/tab_switcher_button",
            "com.kiwibrowser.browser:id/tab_switcher_button",
            "org.mozilla.firefox:id/counter_root",
            "org.mozilla.fenix:id/counter_root",
            "com.duckduckgo.mobile.android:id/tabsMenu",
        )
    }

    private lateinit var store: GuardLogStore
    private lateinit var declutter: DeclutterManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var visualLoopJob: Job? = null
    private var detector: NudeNetDetector? = null
    private var ocrEngine: LocalOcrEngine? = null

    private var lastEvalMs = 0L
    private var lastBlockMs = 0L
    private var lastTamperOverlayMs = 0L
    private var lastWatcherSettingsSeenMs = 0L

    // Bypass-proof frame-diff state (saves battery on static screens without ever creating blind spots)
    private var prevFrameLuma: IntArray? = null
    private var lastVisualPkg: String = ""
    private var lastFullScanElapsedMs: Long = 0L
    private var lastVisualWasClean: Boolean = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = GuardLogStore.getInstance(applicationContext)
        declutter = DeclutterManager(applicationContext)
        // Restore persistent lifetime counters so app updates/restarts never reset them
        lastScanCount = store.getCounter(GuardLogStore.KEY_LIFETIME_L1_SCANS).toInt()
        visualFramesScanned = store.getCounter(GuardLogStore.KEY_LIFETIME_L2_SCANS).toInt()
        isRunning = true

        // Auto-start Visual 320n + Offline OCR immediately on service connect (including after reboot!)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startAutoVisualOcrLoop()
        }
    }

    private fun startAutoVisualOcrLoop() {
        visualLoopJob?.cancel()
        visualLoopJob = scope.launch {
            val powerMgr = getSystemService(Context.POWER_SERVICE) as PowerManager
            while (isActive) {
                delay(WatcherConfig.getScanIntervalMs(applicationContext))
                if (!WatcherConfig.isAutoVisualEnabled(applicationContext) || ScreenScanService.isRunning) {
                    isAutoVisualRunning = false
                    continue
                }
                isAutoVisualRunning = true
                if (!powerMgr.isInteractive) continue
                if (SelfActivityTracker.isSelfVisible()) continue

                // Lazily initialize local ONNX & ML Kit models on first active scan
                if (detector == null) {
                    detector = try { NudeNetDetector(applicationContext) } catch (_: Exception) { null }
                }
                if (ocrEngine == null) {
                    ocrEngine = try { LocalOcrEngine() } catch (_: Exception) { null }
                }
                val det = detector ?: continue
                val ocr = ocrEngine ?: continue

                val bmp = captureAccessibleBitmap() ?: continue
                try {
                    if (SelfActivityTracker.isSelfVisible()) continue

                    val pkg = lastScannedPackage.ifBlank { "screen" }
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val curLuma = computeTinyLumaGrid(bmp)
                    val shouldSkipStatic = lastVisualWasClean &&
                        pkg == lastVisualPkg &&
                        (nowElapsed - lastFullScanElapsedMs) < 15_000L &&
                        isFrameUnchanged(prevFrameLuma, curLuma)

                    if (shouldSkipStatic) {
                        continue
                    }

                    prevFrameLuma = curLuma
                    lastVisualPkg = pkg
                    lastFullScanElapsedMs = nowElapsed

                    val vis = det.detect(bmp)
                    lastVisualLatencyMs = vis.latencyMs
                    visualFramesScanned = store.incrementCounter(GuardLogStore.KEY_LIFETIME_L2_SCANS, 1L).toInt()

                    // Run offline ML Kit OCR every 2nd frame for low battery usage
                    val ocrText = if (visualFramesScanned % 2 == 0) {
                        ocr.recognize(bmp).text
                    } else {
                        ""
                    }

                    val decision = NsfwGuardEngine.evaluate(
                        GuardInput(
                            packageName = pkg,
                            ocrText = ocrText,
                            visualDetections = vis.detections,
                            customBlockedDomains = WatcherConfig.getCustomDomains(applicationContext),
                            customBlockedKeywords = WatcherConfig.getCustomKeywords(applicationContext),
                            customBlockedApps = WatcherConfig.getCustomApps(applicationContext),
                            lateNightActive = WatcherConfig.isAnyScheduleActiveNow(applicationContext),
                            lateNightBlockedApps = WatcherConfig.getLateNightApps(applicationContext),
                            whitelistedApps = WatcherConfig.getWhitelistedApps(applicationContext),
                            amberPolicy = WatcherConfig.getAmberPolicy(applicationContext),
                        )
                    )
                    lastVisualWasClean = (decision.band == GuardBand.GREEN && !decision.shouldBlock)

                    // Strictly discard if JEV Watcher UI was caught during transition
                    if (decision.category == "self" || SelfActivityTracker.isSelfVisible()) {
                        continue
                    }

                    val visLabelsText = if (vis.detections.isEmpty()) {
                        "Clean (0 detections)"
                    } else {
                        vis.detections.take(4).joinToString(", ") {
                            "${it.label} (${"%.2f".format(it.score)})"
                        }
                    }
                    val visSummary = "Visual: $visLabelsText (${vis.latencyMs}ms)"
                    val resultsOnly = WatcherConfig.isResultsOnlyMode(applicationContext)
                    val ocrClean = if (resultsOnly) "" else ocrText.replace("\n", " ").trim().take(120)
                    val ocrSummary = if (ocrClean.isNotBlank()) " | OCR: \"$ocrClean\"" else ""

                    val snapPath = declutter.saveSafeThumbnailIfAllowed(bmp, decision.band, System.currentTimeMillis())

                    LiveObservationFeed.record(
                        source = "L2-Visual+OCR",
                        band = decision.band,
                        packageName = pkg,
                        summary = if (resultsOnly) "$visSummary (results-only mode)" else (visSummary + ocrSummary),
                        verdict = "${decision.category} (${decision.reason})",
                        force = decision.shouldBlock || decision.band == GuardBand.AMBER || snapPath != null,
                        snapshotPath = snapPath,
                        ocrSnippet = ocrClean,
                        visualLabels = visLabelsText,
                        latencyMs = vis.latencyMs,
                    )

                    if (visualFramesScanned % 10 == 0) {
                        declutter.runDeclutter(store)
                    }

                    val now = SystemClock.elapsedRealtime()
                    if (decision.band == GuardBand.AMBER && !decision.shouldBlock) {
                        store.recordEvent(
                            category = decision.category,
                            band = decision.band.name,
                            packageName = pkg,
                            reason = decision.reason,
                            blocked = false,
                        )
                        if (decision.amberAction == AmberPolicy.BRIEF_OVERLAY && (now - lastBlockMs) > 6000L) {
                            lastBlockMs = now
                            val intent = Intent(this@JevAccessibilityService, TimeLockOverlayActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(TimeLockOverlayActivity.EXTRA_CATEGORY, "amber_caution")
                                putExtra(TimeLockOverlayActivity.EXTRA_REASON, decision.reason)
                                putExtra(TimeLockOverlayActivity.EXTRA_SECONDS, 5)
                            }
                            startActivity(intent)
                        }
                    }

                    if (decision.shouldBlock && (now - lastBlockMs) > 3500L) {
                        lastBlockMs = now
                        store.recordEvent(
                            category = decision.category,
                            band = decision.band.name,
                            packageName = pkg,
                            reason = decision.reason,
                            blocked = true,
                        )
                        enforceBlock(decision.category, decision.reason, pkg)
                    }
                } catch (_: Exception) {
                } finally {
                    bmp.recycle()
                }
            }
        }
    }

    private fun computeTinyLumaGrid(bitmap: Bitmap): IntArray {
        val w = 32
        val h = 32
        val small = Bitmap.createScaledBitmap(bitmap, w, h, false)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()
        val luma = IntArray(w * h)
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            luma[i] = (r * 30 + g * 59 + b * 11) / 100
        }
        return luma
    }

    private fun isFrameUnchanged(prev: IntArray?, cur: IntArray): Boolean {
        if (prev == null || prev.size != cur.size) return false
        var sumDiff = 0L
        var changedPixels = 0
        for (i in cur.indices) {
            val d = kotlin.math.abs(cur[i] - prev[i])
            sumDiff += d
            if (d >= 12) changedPixels++
        }
        val meanDiff = sumDiff.toFloat() / cur.size
        // Strictly require BOTH tiny mean diff (< 2.5/255) AND < 2% changed pixels
        return meanDiff < 2.5f && changedPixels < (cur.size / 50)
    }

    private suspend fun captureAccessibleBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val hb = screenshot.hardwareBuffer
                            val bmp = try {
                                val hwBmp = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                                val swBmp = hwBmp?.copy(Bitmap.Config.ARGB_8888, false)
                                hwBmp?.recycle()
                                swBmp
                            } catch (_: Exception) {
                                null
                            } finally {
                                try { hb.close() } catch (_: Exception) {}
                            }
                            if (cont.isActive) cont.resume(bmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    },
                )
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val eventPkg = event.packageName?.toString().orEmpty()
        if (eventPkg == NsfwGuardEngine.SELF_PACKAGE) {
            SelfActivityTracker.accessibilitySeesSelf = true
            return
        }
        val root = rootInActiveWindow
        val rootPkg = root?.packageName?.toString().orEmpty()
        if (rootPkg == NsfwGuardEngine.SELF_PACKAGE) {
            SelfActivityTracker.accessibilitySeesSelf = true
            return
        }
        if (rootPkg.isNotBlank() && rootPkg != "com.android.systemui") {
            SelfActivityTracker.accessibilitySeesSelf = false
        }

        // Surgical guard 1: block "Add new user" / "Add guest" creation dialogs (only when root window IS Settings/SystemUI)
        if (root != null && rootPkg in ADD_USER_GUARD_PACKAGES) {
            val sysText = collectVisibleText(root, maxChars = 700)
            val nowMs = SystemClock.elapsedRealtime()
            if (WatcherConfig.isBlockAddUserEnabled(applicationContext)) {
                val addUserHit = ADD_USER_DIALOG_RE.find(sysText)
                if (addUserHit != null && (nowMs - lastBlockMs) > 2500L) {
                    lastBlockMs = nowMs
                    store.recordEvent(
                        category = "add_user_blocked",
                        band = GuardBand.RED.name,
                        packageName = rootPkg,
                        reason = "Blocked new user/guest creation dialog: ${addUserHit.value}",
                        blocked = true,
                    )
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    val intent = Intent(this, TimeLockOverlayActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra(TimeLockOverlayActivity.EXTRA_CATEGORY, "add_user_blocked")
                        putExtra(TimeLockOverlayActivity.EXTRA_REASON, "Adding new user profiles is restricted by The Watcher")
                        putExtra(TimeLockOverlayActivity.EXTRA_SECONDS, 10)
                    }
                    startActivity(intent)
                    return
                }
            }
        }

        // Surgical guard 2: ZERO-COOLDOWN Uninstall / Force-Stop / Accessibility / Device Admin / Clock Tamper Guard
        // Strictly checks rootPkg in SETTINGS_TAMPER_PACKAGES so chats (e.g. Sesame AI) NEVER false-trigger!
        if (root != null && rootPkg in SETTINGS_TAMPER_PACKAGES) {
            val sysText = buildString {
                append(collectVisibleText(root, maxChars = 800))
                val evText = event.text?.joinToString(" ").orEmpty()
                if (evText.isNotBlank()) {
                    append(" | ")
                    append(evText.take(200))
                }
            }
            val nowMs = SystemClock.elapsedRealtime()
            val mentionsWatcher = SETTINGS_TAMPER_JEV_RE.containsMatchIn(sysText)
            if (mentionsWatcher) {
                lastWatcherSettingsSeenMs = nowMs
            }
            val recentWatcherContext = (nowMs - lastWatcherSettingsSeenMs) < 25_000L
            val isWatcherTamper = isSettingsTamperScreen(sysText, recentWatcherContext)
            val isClockTamper = rootPkg == "com.android.settings" &&
                (WatcherConfig.activeLocksCount(applicationContext) > 0 || WatcherConfig.remainingTamperGuardMs(applicationContext) > 0L) &&
                DATE_TIME_TAMPER_RE.containsMatchIn(sysText)

            val shouldEjectWatcher = WatcherConfig.isProtectSettingsEnabled(applicationContext) && isWatcherTamper
            if (shouldEjectWatcher || isClockTamper) {
                // ZERO cooldown on immediate ejection: dismiss confirmation dialog & back out of Settings
                // BEFORE going Home so reopening Settings from Recents never leaves the switch/dialog parked!
                performGlobalAction(GLOBAL_ACTION_BACK)
                performGlobalAction(GLOBAL_ACTION_HOME)
                scope.launch(Dispatchers.Main) {
                    delay(55L)
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    delay(45L)
                    performGlobalAction(GLOBAL_ACTION_HOME)
                }

                // Throttle only the DB log write & overlay relaunch so rapid spam doesn't flood History
                if ((nowMs - lastTamperOverlayMs) > 2000L) {
                    lastTamperOverlayMs = nowMs
                    lastBlockMs = nowMs
                    val tamperReason = if (isClockTamper) {
                        "Blocked Date & Time change in Settings while Time-Lock is active"
                    } else {
                        "Blocked attempt to disable/uninstall The Watcher in Settings"
                    }
                    store.recordEvent(
                        category = if (isClockTamper) "clock_tamper_blocked" else "settings_tamper_blocked",
                        band = GuardBand.RED.name,
                        packageName = rootPkg,
                        reason = tamperReason,
                        blocked = true,
                    )
                    val intent = Intent(this, TimeLockOverlayActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra(TimeLockOverlayActivity.EXTRA_CATEGORY, if (isClockTamper) "clock_tamper_blocked" else "settings_tamper_blocked")
                        putExtra(TimeLockOverlayActivity.EXTRA_REASON, tamperReason)
                        putExtra(TimeLockOverlayActivity.EXTRA_SECONDS, 15)
                    }
                    startActivity(intent)
                }
                return
            }
        }

        if (eventPkg.isBlank() || eventPkg in IGNORED_SYSTEM_PACKAGES) return
        if (root == null || rootPkg.isBlank() || rootPkg in IGNORED_SYSTEM_PACKAGES) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastEvalMs < 350L) return
        lastEvalMs = now

        val url = extractBrowserUrl(root)
        val uiText = collectVisibleText(root, maxChars = 900)
        val lowUi = uiText.lowercase()
        if (SELF_UI_MARKERS.any { it in lowUi }) return

        lastScannedPackage = rootPkg
        lastScanCount = store.incrementCounter(GuardLogStore.KEY_LIFETIME_L1_SCANS, 1L).toInt()

        val decision = NsfwGuardEngine.evaluate(
            GuardInput(
                packageName = rootPkg,
                url = url,
                title = event.contentDescription?.toString().orEmpty(),
                uiText = uiText,
                customBlockedDomains = WatcherConfig.getCustomDomains(applicationContext),
                customBlockedKeywords = WatcherConfig.getCustomKeywords(applicationContext),
                customBlockedApps = WatcherConfig.getCustomApps(applicationContext),
                lateNightActive = WatcherConfig.isLateNightActiveNow(applicationContext),
                lateNightBlockedApps = WatcherConfig.getLateNightApps(applicationContext),
                whitelistedApps = WatcherConfig.getWhitelistedApps(applicationContext),
                amberPolicy = WatcherConfig.getAmberPolicy(applicationContext),
            )
        )

        val resultsOnly = WatcherConfig.isResultsOnlyMode(applicationContext)
        val textSummary = if (resultsOnly) {
            "Classification only (screen text dropped)"
        } else {
            buildString {
                if (url.isNotBlank()) append("URL: ${url.take(90)} | ")
                val snippet = uiText.replace("\n", " ").trim().take(120)
                if (snippet.isNotBlank()) append("UI: \"$snippet\"") else append("UI: (no text)")
            }
        }
        LiveObservationFeed.record(
            source = "L1-UI",
            band = decision.band,
            packageName = rootPkg,
            summary = textSummary,
            verdict = "${decision.category} (${decision.reason})",
            force = decision.shouldBlock,
        )

        if (decision.shouldBlock && (now - lastBlockMs) > 2500L) {
            lastBlockMs = now
            store.recordEvent(
                category = decision.category,
                band = decision.band.name,
                packageName = rootPkg,
                reason = decision.reason,
                blocked = true,
            )
            enforceBlock(decision.category, decision.reason, rootPkg)
        }
    }

    private fun enforceBlock(category: String, reason: String, offendingPkg: String = "") {
        try {
            val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        } catch (_: Exception) {
        }

        val isBrowser = offendingPkg in BROWSER_PACKAGES ||
            offendingPkg.contains("chrome", ignoreCase = true) ||
            offendingPkg.contains("browser", ignoreCase = true) ||
            offendingPkg.contains("firefox", ignoreCase = true) ||
            offendingPkg.contains("fenix", ignoreCase = true)

        scope.launch(Dispatchers.Main) {
            if (isBrowser) {
                val cleared = tryNeutralizeBrowserTab()
                if (!cleared) {
                    // Fallback: back out of explicit page before showing overlay
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    delay(180L)
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    delay(120L)
                }
            } else {
                performGlobalAction(GLOBAL_ACTION_HOME)
            }

            val intent = Intent(this@JevAccessibilityService, TimeLockOverlayActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(TimeLockOverlayActivity.EXTRA_CATEGORY, category)
                putExtra(TimeLockOverlayActivity.EXTRA_REASON, reason)
                putExtra(TimeLockOverlayActivity.EXTRA_SECONDS, WatcherConfig.getCooldownSeconds(applicationContext))
            }
            startActivity(intent)
        }
    }

    /**
     * Surgically clears or closes ONLY the offending browser tab (keeping other safe tabs open):
     *   1. Replaces the active tab's URL bar with "about:blank" and submits IME Enter.
     *   2. If the URL bar isn't editable, opens the tab switcher and clicks Close on the active tab.
     */
    private suspend fun tryNeutralizeBrowserTab(): Boolean {
        // Strategy 1: Replace active tab URL with about:blank
        try {
            val root = rootInActiveWindow ?: return false
            val urlNode = findFirstNodeByIds(root, BROWSER_URL_BAR_IDS)
            if (urlNode != null) {
                urlNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                urlNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                delay(140L)

                val activeRoot = rootInActiveWindow ?: root
                val editNode = findFirstNodeByIds(activeRoot, BROWSER_URL_BAR_IDS) ?: urlNode
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "about:blank")
                }
                val setOk = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (setOk) {
                    delay(100L)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        editNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    }
                    delay(180L)
                    return true
                }
            }
        } catch (_: Exception) {
        }

        // Strategy 2: Open tab switcher & click Close on the current tab
        try {
            val root = rootInActiveWindow ?: return false
            val switcher = findFirstNodeByIds(root, BROWSER_TAB_SWITCHER_IDS)
            if (switcher != null && switcher.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                delay(280L)
                val switcherRoot = rootInActiveWindow ?: return false
                val closeBtn = findCloseTabNode(switcherRoot)
                if (closeBtn != null && closeBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    delay(180L)
                    return true
                }
            }
        } catch (_: Exception) {
        }

        return false
    }

    private fun findFirstNodeByIds(root: AccessibilityNodeInfo, ids: List<String>): AccessibilityNodeInfo? {
        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            if (!nodes.isNullOrEmpty() && nodes[0] != null) {
                return nodes[0]
            }
        }
        return null
    }

    private fun findCloseTabNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < 120) {
            val node = stack.removeLast()
            visited++
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            val id = node.viewIdResourceName?.lowercase().orEmpty()
            if ((desc.startsWith("close ") || desc == "close tab" || id.endsWith("action_button") || id.endsWith("close_tab_button")) &&
                node.isClickable
            ) {
                return node
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) stack.addLast(child)
            }
        }
        return null
    }

    private fun extractBrowserUrl(root: AccessibilityNodeInfo): String {
        for (id in BROWSER_URL_BAR_IDS) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            if (!nodes.isNullOrEmpty()) {
                val txt = nodes[0]?.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty()) return txt
            }
        }
        // Generic fallback for any OEM browser / WebView / Chrome Custom Tab whose URL bar uses a custom ID
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < 60) {
            val node = stack.removeLast()
            visited++
            val vid = node.viewIdResourceName?.lowercase().orEmpty()
            val txt = node.text?.toString()?.trim().orEmpty()
            if (txt.length in 4..240 && !txt.contains(" ") && txt.contains(".") &&
                (vid.contains("url") || vid.contains("omnibox") || vid.contains("address") || vid.contains("location") || node.isEditable)
            ) {
                return txt
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) stack.addLast(child)
            }
        }
        return ""
    }

    private fun collectVisibleText(root: AccessibilityNodeInfo, maxChars: Int): String {
        val sb = StringBuilder()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var visited = 0

        while (stack.isNotEmpty() && sb.length < maxChars && visited < 80) {
            val node = stack.removeLast()
            visited++
            val t = node.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && t.length >= 2) {
                if (sb.isNotEmpty()) sb.append(" | ")
                sb.append(t.take(160))
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) stack.addLast(child)
            }
        }
        return sb.toString().take(maxChars)
    }

    override fun onInterrupt() {
        // Required override
    }

    override fun onDestroy() {
        isRunning = false
        isAutoVisualRunning = false
        visualLoopJob?.cancel()
        scope.cancel()
        try { detector?.close() } catch (_: Exception) {}
        try { ocrEngine?.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
