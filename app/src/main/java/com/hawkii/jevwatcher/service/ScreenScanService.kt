package com.hawkii.jevwatcher.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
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
import com.hawkii.jevwatcher.ui.MainActivity
import com.hawkii.jevwatcher.ui.TimeLockOverlayActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Layer 2 + Layer 3 Foreground Visual Scanner Service:
 * Captures RAM-only screen frames via MediaProjection (0 PNGs saved to disk),
 * runs local NudeNet 320n.onnx + local ML Kit OCR, and triggers TimeLock overlay on Red band.
 */
class ScreenScanService : Service() {

    companion object {
        const val CHANNEL_ID = "jev_visual_scanner"
        const val NOTIF_ID = 8770
        const val ACTION_START = "com.hawkii.jevwatcher.START_SCAN"
        const val ACTION_STOP = "com.hawkii.jevwatcher.STOP_SCAN"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var framesScanned: Int = 0
            private set

        @Volatile
        var lastLatencyMs: Long = 0L
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var scanJob: Job? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null

    private var detector: NudeNetDetector? = null
    private var ocrEngine: LocalOcrEngine? = null
    private lateinit var store: GuardLogStore
    private lateinit var declutter: DeclutterManager

    private var captureWidth = 360
    private var captureHeight = 760
    private var lastBlockTs = 0L

    override fun onCreate() {
        super.onCreate()
        store = GuardLogStore.getInstance(applicationContext)
        declutter = DeclutterManager(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification("Local Visual Guard + OCR active (RAM-only)")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        startProjection(resultCode, resultData)
        return START_STICKY
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mgr.getMediaProjection(resultCode, data) ?: run {
            stopSelf()
            return
        }
        mediaProjection = projection

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val scale = 360f / metrics.widthPixels.coerceAtLeast(360)
        captureWidth = (metrics.widthPixels * scale).toInt().coerceAtLeast(320)
        captureHeight = (metrics.heightPixels * scale).toInt().coerceAtLeast(320)

        handlerThread = HandlerThread("JevScreenReader").apply { start() }
        val handler = Handler(handlerThread!!.looper)
        imageReader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "JevVisualScanner",
            captureWidth,
            captureHeight,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface,
            null,
            handler,
        )

        isRunning = true
        scanJob?.cancel()
        scanJob = scope.launch {
            detector = NudeNetDetector(applicationContext)
            ocrEngine = LocalOcrEngine()
            val powerMgr = getSystemService(Context.POWER_SERVICE) as PowerManager

            while (isActive) {
                delay(WatcherConfig.getScanIntervalMs(applicationContext))
                if (!powerMgr.isInteractive) continue
                // Strictly never capture, OCR, or log while The Watcher itself is on screen
                if (SelfActivityTracker.isSelfVisible()) continue
                val bmp = acquireLatestBitmap() ?: continue
                try {
                    if (SelfActivityTracker.isSelfVisible()) continue
                    val vis = detector!!.detect(bmp)
                    lastLatencyMs = vis.latencyMs
                    framesScanned = store.incrementCounter(GuardLogStore.KEY_LIFETIME_L2_SCANS, 1L).toInt()

                    // Run OCR every 2nd frame to keep CPU/battery ultra-low
                    val ocrText = if (framesScanned % 2 == 0) {
                        ocrEngine!!.recognize(bmp).text
                    } else {
                        ""
                    }

                    val pkg = JevAccessibilityService.lastScannedPackage.ifBlank { "screen" }
                    val decision = NsfwGuardEngine.evaluate(
                        GuardInput(
                            packageName = pkg,
                            ocrText = ocrText,
                            visualDetections = vis.detections,
                            customBlockedDomains = WatcherConfig.getCustomDomains(applicationContext),
                            customBlockedKeywords = WatcherConfig.getCustomKeywords(applicationContext),
                            customBlockedApps = WatcherConfig.getCustomApps(applicationContext),
                            amberPolicy = WatcherConfig.getAmberPolicy(applicationContext),
                        )
                    )

                    // Belt-and-suspenders: if OCR caught The Watcher's own UI during a transition, discard completely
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

                    // Save capped low-res thumbnail ONLY for GREEN safe frames (privacy-first)
                    val snapPath = declutter.saveSafeThumbnailIfAllowed(bmp, decision.band, System.currentTimeMillis())

                    LiveObservationFeed.record(
                        source = "L2-Visual+OCR",
                        band = decision.band,
                        packageName = pkg,
                        summary = visSummary + ocrSummary,
                        verdict = "${decision.category} (${decision.reason})",
                        force = decision.shouldBlock || decision.band == GuardBand.AMBER || snapPath != null,
                        snapshotPath = snapPath,
                        ocrSnippet = ocrClean,
                        visualLabels = visLabelsText,
                        latencyMs = vis.latencyMs,
                    )

                    if (framesScanned % 10 == 0) {
                        declutter.runDeclutter(store)
                    }

                    if (decision.band == GuardBand.AMBER && !decision.shouldBlock) {
                        store.recordEvent(
                            category = decision.category,
                            band = decision.band.name,
                            packageName = pkg,
                            reason = decision.reason,
                            blocked = false,
                        )
                    }

                    val now = System.currentTimeMillis()
                    if (decision.shouldBlock && (now - lastBlockTs) > 4000L) {
                        lastBlockTs = now
                        store.recordEvent(
                            category = decision.category,
                            band = decision.band.name,
                            packageName = pkg,
                            reason = decision.reason,
                            blocked = true,
                        )
                        triggerBlock(decision.category, decision.reason)
                    }
                } finally {
                    bmp.recycle()
                }
            }
        }
    }

    private fun acquireLatestBitmap(): Bitmap? {
        val image = try {
            imageReader?.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return null

        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * captureWidth
            val paddedBmp = Bitmap.createBitmap(
                captureWidth + rowPadding / pixelStride,
                captureHeight,
                Bitmap.Config.ARGB_8888,
            )
            paddedBmp.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(paddedBmp, 0, 0, captureWidth, captureHeight)
            paddedBmp.recycle()
            cropped
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }
    }

    private fun triggerBlock(category: String, reason: String) {
        try {
            val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        } catch (_: Exception) {
        }

        val intent = Intent(this, TimeLockOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(TimeLockOverlayActivity.EXTRA_CATEGORY, category)
            putExtra(TimeLockOverlayActivity.EXTRA_REASON, reason)
            putExtra(TimeLockOverlayActivity.EXTRA_SECONDS, WatcherConfig.getCooldownSeconds(applicationContext))
        }
        startActivity(intent)
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "JEV Local Visual Scanner",
            NotificationManager.IMPORTANCE_LOW,
        )
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("The Watcher Active")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        scanJob?.cancel()
        scope.cancel()
        try { detector?.close() } catch (_: Exception) {}
        try { ocrEngine?.close() } catch (_: Exception) {}
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        try { mediaProjection?.stop() } catch (_: Exception) {}
        try { handlerThread?.quitSafely() } catch (_: Exception) {}
        super.onDestroy()
    }
}

