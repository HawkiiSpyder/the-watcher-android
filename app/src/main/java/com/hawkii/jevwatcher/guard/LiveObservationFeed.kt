package com.hawkii.jevwatcher.guard

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

data class TextObservation(
    val timestampMs: Long,
    val source: String,            // "L1-UI" or "L2-Visual+OCR"
    val band: GuardBand,
    val appLabel: String,
    val summary: String,
    val verdict: String,
    val snapshotPath: String? = null,
    val ocrSnippet: String = "",
    val visualLabels: String = "",
    val latencyMs: Long = 0L,
) {
    fun formattedTime(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMs))

    fun formatLine(): String {
        return "[${formattedTime()}] [$source | ${band.name}] $appLabel\n  • $summary\n  • Verdict: $verdict"
    }
}

/**
 * In-memory live observation feed with optional safe snapshot paths (capped & auto-decluttered).
 */
object LiveObservationFeed {

    private const val MAX_ITEMS = 40
    private val items = CopyOnWriteArrayList<TextObservation>()
    private val versionCounter = AtomicLong(0L)

    fun version(): Long = versionCounter.get()

    @Volatile
    private var lastSignature: String = ""

    @Volatile
    private var lastPushMs: Long = 0L

    fun record(
        source: String,
        band: GuardBand,
        packageName: String,
        summary: String,
        verdict: String,
        force: Boolean = false,
        snapshotPath: String? = null,
        ocrSnippet: String = "",
        visualLabels: String = "",
        latencyMs: Long = 0L,
    ) {
        val now = System.currentTimeMillis()
        val appLabel = friendlyPackage(packageName)
        val sig = "$source|${band.name}|$appLabel|${summary.take(80)}|$verdict"
        if (!force && sig == lastSignature && (now - lastPushMs) < 6000L) {
            return
        }
        lastSignature = sig
        lastPushMs = now

        items.add(
            0,
            TextObservation(
                timestampMs = now,
                source = source,
                band = band,
                appLabel = appLabel,
                summary = summary,
                verdict = verdict,
                snapshotPath = snapshotPath,
                ocrSnippet = ocrSnippet,
                visualLabels = visualLabels,
                latencyMs = latencyMs,
            ),
        )
        while (items.size > MAX_ITEMS) {
            items.removeAt(items.size - 1)
        }
        versionCounter.incrementAndGet()
    }

    fun snapshot(limit: Int = 25): List<TextObservation> = items.take(limit)

    fun visualSnapshots(limit: Int = 20): List<TextObservation> =
        items.filter { it.source == "L2-Visual+OCR" }.take(limit)

    fun clear() {
        items.clear()
        lastSignature = ""
        versionCounter.incrementAndGet()
    }

    fun friendlyPackage(pkg: String): String {
        if (pkg.isBlank()) return "screen"
        val parts = pkg.split(".")
        return parts.lastOrNull()?.takeIf { it.isNotBlank() } ?: pkg
    }
}
