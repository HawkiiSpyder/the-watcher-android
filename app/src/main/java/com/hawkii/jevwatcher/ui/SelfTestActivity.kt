package com.hawkii.jevwatcher.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.hawkii.jevwatcher.guard.AmberPolicy
import com.hawkii.jevwatcher.guard.GuardBand
import com.hawkii.jevwatcher.guard.GuardInput
import com.hawkii.jevwatcher.guard.NsfwGuardEngine
import com.hawkii.jevwatcher.guard.SelfActivityTracker
import com.hawkii.jevwatcher.guard.VisualDetection
import com.hawkii.jevwatcher.ml.LocalOcrEngine
import com.hawkii.jevwatcher.ml.NudeNetDetector
import com.hawkii.jevwatcher.service.JevDnsVpnService
import com.hawkii.jevwatcher.storage.DeclutterManager
import com.hawkii.jevwatcher.storage.GuardLogStore
import com.hawkii.jevwatcher.storage.LocalCryptoStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Built-in safe on-device Self-Test Harness.
 * Tests Layer 1 (Guard rules), Layer 2 (live NudeNet 320n.onnx inference),
 * Layer 3 (live ML Kit offline OCR -> Guard verdict), and TimeLock overlay
 * completely offline with zero external browser required.
 */
class SelfTestActivity : AppCompatActivity() {

    companion object {
        const val TAG = "JevSelfTest"
        const val EXTRA_AUTORUN = "autorun"
    }

    private lateinit var outputView: TextView
    private lateinit var runBtn: Button
    private lateinit var store: GuardLogStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = GuardLogStore.getInstance(applicationContext)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0A0A0A"))
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 64)
        }

        val title = TextView(this).apply {
            text = "The Watcher On-Device Self-Test"
            setTextColor(Color.WHITE)
            textSize = 22f
            setPadding(0, 0, 0, 16)
        }

        runBtn = Button(this).apply {
            text = "Run Full Local Pipeline Test (Rules + NudeNet ONNX + OCR)"
            setOnClickListener { runFullSuite() }
        }

        val overlayBtn = Button(this).apply {
            text = "Preview TimeLock Zen Overlay (5s)"
            setOnClickListener {
                startActivity(
                    Intent(this@SelfTestActivity, TimeLockOverlayActivity::class.java).apply {
                        putExtra(TimeLockOverlayActivity.EXTRA_CATEGORY, "self_test_preview")
                        putExtra(TimeLockOverlayActivity.EXTRA_REASON, "Live TimeLock overlay verification")
                        putExtra(TimeLockOverlayActivity.EXTRA_SECONDS, 5)
                    }
                )
            }
        }

        outputView = TextView(this).apply {
            text = "Ready. Tap 'Run Full Local Pipeline Test' to verify all on-device models."
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13f
            setPadding(0, 28, 0, 24)
        }

        layout.addView(title)
        layout.addView(runBtn)
        layout.addView(overlayBtn)
        layout.addView(outputView)
        scroll.addView(layout)
        setContentView(scroll)

        if (intent.getBooleanExtra(EXTRA_AUTORUN, false)) {
            runFullSuite()
        }
    }

    override fun onResume() {
        super.onResume()
        SelfActivityTracker.onActivityResumed()
    }

    override fun onPause() {
        SelfActivityTracker.onActivityPaused()
        super.onPause()
    }

    private fun runFullSuite() {
        runBtn.isEnabled = false
        outputView.text = "Running on-device tests (loading 320n.onnx + ML Kit OCR)..."

        lifecycleScope.launch {
            val report = withContext(Dispatchers.Default) {
                val lines = mutableListOf<String>()
                var passed = 0
                var failed = 0

                fun check(name: String, ok: Boolean, detail: String) {
                    if (ok) passed++ else failed++
                    val prefix = if (ok) "PASS" else "FAIL"
                    val line = "[$prefix] $name — $detail"
                    lines.add(line)
                    Log.i(TAG, line)
                }

                // 1. Safe browsing allowed
                val safeRes = NsfwGuardEngine.evaluate(
                    GuardInput(packageName = "com.android.chrome", url = "https://en.wikipedia.org/wiki/Linux", title = "Linux - Wikipedia"),
                    allowSelfEvaluation = true,
                )
                check("Safe site allowed", !safeRes.shouldBlock && safeRes.band == GuardBand.GREEN, safeRes.reason)

                // 2. Mainstream streaming exemption (Netflix)
                val netflixRes = NsfwGuardEngine.evaluate(
                    GuardInput(packageName = "com.netflix.mediaclient", url = "https://www.netflix.com/watch/123", title = "Action Movie"),
                    allowSelfEvaluation = true,
                )
                check("Netflix exempt", !netflixRes.shouldBlock && netflixRes.category == "exempt_streaming", netflixRes.reason)

                // 3. Benign guardrail ("Ford Escort")
                val fordRes = NsfwGuardEngine.evaluate(
                    GuardInput(packageName = "com.android.chrome", url = "https://example.com/cars", title = "1994 Ford Escort RS Cosworth Review"),
                    allowSelfEvaluation = true,
                )
                check("Ford Escort guardrail", !fordRes.shouldBlock, fordRes.reason)

                // 4. Adult domain instant block
                val adultDomainRes = NsfwGuardEngine.evaluate(
                    GuardInput(packageName = "com.android.chrome", url = "https://pornhub.com/video", title = "Home"),
                    allowSelfEvaluation = true,
                )
                check("Adult domain block", adultDomainRes.shouldBlock && adultDomainRes.band == GuardBand.RED, adultDomainRes.reason)

                // 5. Reddit 18+ gate block
                val redditRes = NsfwGuardEngine.evaluate(
                    GuardInput(packageName = "com.reddit.frontpage", url = "https://reddit.com/r/test", uiText = "You must be 18+ to view this NSFW community"),
                    allowSelfEvaluation = true,
                )
                check("Reddit 18+ gate block", redditRes.shouldBlock && redditRes.category == "reddit_nsfw", redditRes.reason)

                // 6. YouTube single non-hardcore OCR -> Amber (no blind false close)
                val ytAmberRes = NsfwGuardEngine.evaluate(
                    GuardInput(packageName = "com.google.android.youtube", url = "https://youtube.com/watch?v=abc", title = "Podcast Clip", ocrText = "discussing pornography laws"),
                    allowSelfEvaluation = true,
                )
                check("YouTube single OCR -> Amber", !ytAmberRes.shouldBlock && ytAmberRes.band == GuardBand.AMBER, ytAmberRes.reason)

                // 7. Visual 3-band NudeNet threshold check
                val visRedRes = NsfwGuardEngine.evaluate(
                    GuardInput(
                        packageName = "com.android.chrome",
                        visualDetections = listOf(VisualDetection("FEMALE_GENITALIA_EXPOSED", 0.78f)),
                    ),
                    allowSelfEvaluation = true,
                )
                check("NudeNet Red-band verdict", visRedRes.shouldBlock && visRedRes.band == GuardBand.RED, visRedRes.reason)

                // 8. LIVE ON-DEVICE NudeNet 320n.onnx inference test
                try {
                    val safeBitmap = renderTestBitmap("JEV WATCHER SAFE FRAME\nON-DEVICE NUDENET 320N")
                    NudeNetDetector(applicationContext).use { detector ->
                        val warm1 = detector.detect(safeBitmap)
                        val warm2 = detector.detect(safeBitmap)
                        val visEval = NsfwGuardEngine.evaluateVisualDetections(warm2.detections)
                        check(
                            "Live NudeNet 320n.onnx inference",
                            !visEval.shouldBlock && warm2.latencyMs < 2000L,
                            "cold=${warm1.latencyMs}ms, warm=${warm2.latencyMs}ms, dets=${warm2.detections.size}",
                        )
                    }
                    safeBitmap.recycle()
                } catch (e: Exception) {
                    check("Live NudeNet 320n.onnx inference", false, "Exception: ${e.message}")
                }

                // 9. LIVE ON-DEVICE ML Kit Offline OCR -> Guard Engine test
                try {
                    val ocrBitmap = renderTestBitmap("SAFE TEST: LINUX KERNEL\nDOCUMENTATION PAGE")
                    val ocrEngine = LocalOcrEngine()
                    val ocrRes = ocrEngine.recognize(ocrBitmap)
                    ocrEngine.close()
                    ocrBitmap.recycle()
                    val hasText = ocrRes.text.uppercase().contains("LINUX")
                    val ocrEval = NsfwGuardEngine.evaluate(
                        GuardInput(packageName = "com.android.chrome", ocrText = ocrRes.text),
                        allowSelfEvaluation = true,
                    )
                    check(
                        "Live ML Kit Offline OCR",
                        hasText && !ocrEval.shouldBlock,
                        "latency=${ocrRes.latencyMs}ms, text='${ocrRes.text.replace("\n", " ")}'",
                    )
                } catch (e: Exception) {
                    check("Live ML Kit Offline OCR", false, "Exception: ${e.message}")
                }

                // 10. AES-256-GCM at-rest encryption & secure file purge check
                try {
                    val sampleOcr = "Private chat OCR encryption test"
                    val encStr = LocalCryptoStore.encryptString(sampleOcr)
                    val decStr = LocalCryptoStore.decryptString(encStr)
                    val declutter = DeclutterManager(applicationContext)
                    val testBmp = renderTestBitmap("ENCRYPTED SNAPSHOT TEST")
                    val snapPath = declutter.saveSafeThumbnailIfAllowed(testBmp, GuardBand.GREEN, System.currentTimeMillis())
                    testBmp.recycle()
                    val encOk = encStr.startsWith("enc:v1:") && decStr == sampleOcr
                    val fileOk = snapPath == null || (snapPath.endsWith(".enc") && declutter.hasOnlyEncryptedSnapshots())
                    if (snapPath != null) {
                        val decBmp = declutter.loadDecryptedThumbnail(snapPath)
                        decBmp?.recycle()
                        java.io.File(snapPath).delete()
                    }
                    check("AES-256-GCM crypto & .enc snapshots", encOk && fileOk, "textEncrypted=$encOk, onlyEncFiles=$fileOk")
                } catch (e: Exception) {
                    check("AES-256-GCM crypto & .enc snapshots", false, "Exception: ${e.message}")
                }

                // 11. Browser-free Layer 0 Network DNS Filter verification (stops domain, logs to History, groups repeats, rises counter)
                try {
                    val beforeBlocked = store.getCounter(GuardLogStore.KEY_LIFETIME_DNS_BLOCKED)
                    val beforeTotalBlocks = store.getStats().totalBlocks
                    val uniqueDomain = "test-${System.currentTimeMillis() % 100000}.example"
                    val customSet = setOf(uniqueDomain)
                    val q1 = JevDnsVpnService.buildDnsQueryPacket(uniqueDomain)
                    val q2 = JevDnsVpnService.buildDnsQueryPacket(uniqueDomain)
                    val q3 = JevDnsVpnService.buildDnsQueryPacket("go.$uniqueDomain")
                    val qSafe = JevDnsVpnService.buildDnsQueryPacket("developer.android.com")

                    val (b1, r1) = JevDnsVpnService.evaluateDnsQuery(q1, customSet, store, "self_test_dns")
                    val (b2, r2) = JevDnsVpnService.evaluateDnsQuery(q2, customSet, store, "self_test_dns")
                    val (b3, r3) = JevDnsVpnService.evaluateDnsQuery(q3, customSet, store, "self_test_dns")
                    val (bSafe, _) = JevDnsVpnService.evaluateDnsQuery(qSafe, customSet, store, "self_test_dns")
                    val afterBlocked = store.getCounter(GuardLogStore.KEY_LIFETIME_DNS_BLOCKED)
                    val afterTotalBlocks = store.getStats().totalBlocks
                    val recentDns = store.recentEvents(10).filter { it.category == "dns_sinkhole_block" && it.packageName == "self_test_dns" }
                    val groupedOk = recentDns.any { it.reason.contains(uniqueDomain) && it.reason.contains("(x2 in 60s)") }
                    val nxOk = r1?.get(3) == 0x83.toByte() && r2?.get(3) == 0x83.toByte() && r3?.get(3) == 0x83.toByte()
                    check(
                        "Layer 0 DNS filter + History + 60s grouping",
                        b1 && b2 && b3 && !bSafe && nxOk && (afterBlocked - beforeBlocked) >= 3L && afterTotalBlocks > beforeTotalBlocks && groupedOk,
                        "dnsDelta=+${afterBlocked - beforeBlocked}, mainBlocks=$beforeTotalBlocks->$afterTotalBlocks, grouped60s=$groupedOk",
                    )
                } catch (e: Exception) {
                    check("Layer 0 DNS filter + History + 60s grouping", false, "Exception: ${e.message}")
                }

                // 12. Act-on-what-opens: Case A (passive note/chat ignored), Case B (browser opened), Case C (app launch)
                val testDomains = setOf("custom-test-block.example")
                val testApps = setOf("com.example.restrictedapp")
                val caseA = NsfwGuardEngine.evaluate(
                    GuardInput(
                        packageName = "com.google.android.keep",
                        uiText = "Note with link: https://custom-test-block.example and pornhub.com",
                        ocrText = "custom-test-block.example",
                        customBlockedDomains = testDomains,
                    ),
                    allowSelfEvaluation = true,
                )
                val caseB = NsfwGuardEngine.evaluate(
                    GuardInput(
                        packageName = "com.android.chrome",
                        url = "https://www.custom-test-block.example/page",
                        customBlockedDomains = testDomains,
                    ),
                    allowSelfEvaluation = true,
                )
                val caseC = NsfwGuardEngine.evaluate(
                    GuardInput(
                        packageName = "com.example.restrictedapp",
                        customBlockedApps = testApps,
                    ),
                    allowSelfEvaluation = true,
                )
                check(
                    "Act-on-what-opens (Cases A/B/C)",
                    !caseA.shouldBlock && caseB.shouldBlock && caseC.shouldBlock,
                    "A(note)=allowed, B(browser)=blocked[${caseB.matchedRule}], C(app)=blocked[${caseC.matchedRule}]",
                )

                // 13. Amber Detection Policy (score 0.48)
                val amber048 = listOf(VisualDetection("FEMALE_BREAST_EXPOSED", 0.48f))
                val ambOverlay = NsfwGuardEngine.evaluate(
                    GuardInput(packageName = "com.android.chrome", visualDetections = amber048, amberPolicy = AmberPolicy.BRIEF_OVERLAY),
                    allowSelfEvaluation = true,
                )
                val ambClose = NsfwGuardEngine.evaluate(
                    GuardInput(packageName = "com.android.chrome", visualDetections = amber048, amberPolicy = AmberPolicy.CLOSE_APP),
                    allowSelfEvaluation = true,
                )
                check(
                    "Amber 0.48 policy (overlay & close)",
                    ambOverlay.amberAction == AmberPolicy.BRIEF_OVERLAY && !ambOverlay.shouldBlock && ambClose.shouldBlock,
                    "overlay=${ambOverlay.amberAction}, closeBlocks=${ambClose.shouldBlock}",
                )

                // SQLite local log store check
                store.recordEvent(
                    category = "self_test",
                    band = "GREEN",
                    packageName = NsfwGuardEngine.SELF_PACKAGE,
                    reason = "Self-test completed: $passed passed, $failed failed",
                    blocked = false,
                )
                val summary = "SUMMARY: $passed/${passed + failed} PASSED ($failed failed)"
                Log.i(TAG, summary)
                lines.add("")
                lines.add(summary)
                lines.joinToString("\n")
            }

            outputView.text = report
            runBtn.isEnabled = true
        }
    }

    private fun renderTestBitmap(text: String): Bitmap {
        val bmp = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 36f
        }
        var y = 120f
        for (line in text.split("\n")) {
            canvas.drawText(line, 40f, y, paint)
            y += 56f
        }
        return bmp
    }
}

