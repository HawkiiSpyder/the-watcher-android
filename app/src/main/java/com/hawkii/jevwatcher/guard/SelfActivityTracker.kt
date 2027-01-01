package com.hawkii.jevwatcher.guard

import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks whether any JEV Watcher Activity is currently visible on screen.
 * Guarantees ScreenScanService and JevAccessibilityService NEVER capture,
 * OCR, classify, or log JEV Watcher's own UI.
 */
object SelfActivityTracker {
    private val resumedCount = AtomicInteger(0)

    @Volatile
    var accessibilitySeesSelf: Boolean = false

    fun onActivityResumed() {
        resumedCount.incrementAndGet()
    }

    fun onActivityPaused() {
        val v = resumedCount.decrementAndGet()
        if (v < 0) resumedCount.set(0)
    }

    fun isSelfVisible(): Boolean = resumedCount.get() > 0 || accessibilitySeesSelf
}

