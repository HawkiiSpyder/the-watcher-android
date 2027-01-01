package com.hawkii.jevwatcher.guard

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

enum class LockScope(val prefKey: String, val label: String) {
    DNS_SINKHOLE("lock_until_dns_ms", "DNS Sinkhole"),
    CUSTOM_BLOCKLIST("lock_until_custom_list_ms", "Custom Blocklist Removal"),
    SCHEDULES("lock_until_schedules_ms", "Focus & Strict Schedules"),
    ADD_USER_GUARD("lock_until_add_user_ms", "Block Adding New Profiles"),
    COOLDOWN("lock_until_cooldown_ms", "TimeLock Cooldown"),
    SCAN_INTERVAL("lock_until_scan_interval_ms", "Scan Interval"),
    AMBER_POLICY("lock_until_amber_policy_ms", "Amber Detection Policy"),
    DEVICE_OWNER("lock_until_device_owner_ms", "Device Owner");

    val monoKey: String get() = "${prefKey}_mono_until"
    val bootKey: String get() = "${prefKey}_boot_count"
}

data class GuardSchedule(
    val id: String,
    val name: String,
    val days: Set<Int>, // Calendar.SUNDAY (1) .. Calendar.SATURDAY (7)
    val startMin: Int,  // 0..1439
    val endMin: Int,    // 0..1439
    val enabled: Boolean = true,
)

enum class AmberPolicy(val prefValue: String, val label: String, val rank: Int) {
    LOG_ONLY("log_only", "Log Only", 0),
    BRIEF_OVERLAY("brief_overlay", "5s Blur / Pause Overlay", 1),
    CLOSE_APP("close_app", "Close App / Tab Immediately", 2);

    companion object {
        fun fromPref(v: String?): AmberPolicy = values().firstOrNull { it.prefValue == v } ?: BRIEF_OVERLAY
    }
}

/**
 * Centralized policy, per-feature independent extend-only Time-Locks
 * (hardened with monotonic clock + boot-count anti-rollback & synchronous commit),
 * Amber detection policy, and custom restricted apps/domains/keywords.
 */
object WatcherConfig {
    private const val PREFS = "jev_watcher_prefs"

    private const val KEY_COOLDOWN_SEC = "cooldown_seconds"
    private const val KEY_SCAN_INTERVAL_MS = "visual_scan_interval_ms"
    private const val KEY_MAX_SNAPSHOTS = "max_safe_snapshots"
    private const val KEY_RESULTS_ONLY_MODE = "results_only_no_text_mode"
    private const val KEY_AMBER_POLICY = "amber_detection_policy"
    private const val KEY_CUSTOM_DOMAINS = "custom_blocked_domains"
    private const val KEY_CUSTOM_KEYWORDS = "custom_blocked_keywords"
    private const val KEY_CUSTOM_APPS = "custom_blocked_apps"
    private const val KEY_DNS_AUTO_START = "dns_sinkhole_auto_start"
    private const val KEY_ONBOARDING_DONE = "onboarding_completed_v1"
    private const val KEY_BLOCK_ADD_USER_ENABLED = "block_add_user_enabled"
    private const val KEY_PROTECT_SETTINGS_OPT_IN = "protect_settings_tamper_opt_in"
    private const val KEY_TAMPER_WALL_UNTIL = "tamper_guard_wall_until_ms"
    private const val KEY_TAMPER_MONO_UNTIL = "tamper_guard_mono_until_ms"
    private const val KEY_TAMPER_BOOT_COUNT = "tamper_guard_boot_count"
    private const val KEY_OVERLAY_GALLERY_SHUFFLE = "overlay_gallery_shuffle_all"
    private const val KEY_OVERLAY_PICKED_URIS = "overlay_picked_photo_uris"
    private const val KEY_LATE_NIGHT_ENABLED = "late_night_strict_enabled"
    private const val KEY_LATE_NIGHT_START_MIN = "late_night_start_min"
    private const val KEY_LATE_NIGHT_END_MIN = "late_night_end_min"
    private const val KEY_LATE_NIGHT_APPS = "late_night_blocked_apps"
    private const val KEY_SCHEDULES_JSON = "custom_guard_schedules_json"
    private const val KEY_WHITELISTED_APPS = "safe_whitelisted_apps"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun currentBootCount(ctx: Context): Int {
        return try {
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (_: Exception) {
            -1
        }
    }

    /**
     * Pure anti-clock-rollback calculation (unit-tested directly on JVM).
     * Within the same boot session, advancing wall-clock time in Settings cannot defeat the lock
     * because the monotonic elapsedRealtime deadline still enforces the remaining duration.
     */
    fun computeRemainingLockMs(
        wallUntilMs: Long,
        nowWallMs: Long,
        monoUntilMs: Long,
        nowMonoMs: Long,
        sameBoot: Boolean,
    ): Long {
        val wallRem = (wallUntilMs - nowWallMs).coerceAtLeast(0L)
        val monoRem = if (sameBoot && monoUntilMs > 0L) {
            (monoUntilMs - nowMonoMs).coerceAtLeast(0L)
        } else {
            0L
        }
        return maxOf(wallRem, monoRem)
    }

    // Core invariant: automatic visual + OCR scanning on Android 11+
    fun isAutoVisualEnabled(@Suppress("UNUSED_PARAMETER") ctx: Context): Boolean = true

    // Block Adding New Profiles / Guests: OFF by default on fresh installs, configurable, with its own extend-only Time-Lock
    fun isBlockAddUserEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_BLOCK_ADD_USER_ENABLED, false) || isLocked(ctx, LockScope.ADD_USER_GUARD)

    fun canSetBlockAddUserEnabled(ctx: Context, enabled: Boolean): Boolean =
        enabled || !isLocked(ctx, LockScope.ADD_USER_GUARD)

    fun setBlockAddUserEnabled(ctx: Context, enabled: Boolean): Boolean {
        if (!canSetBlockAddUserEnabled(ctx, enabled)) return false
        prefs(ctx).edit().putBoolean(KEY_BLOCK_ADD_USER_ENABLED, enabled).commit()
        return true
    }

    // Uninstall & Settings Tamper Guard: OFF by default on fresh installs;
    // supports flexible timed durations (1h, 24h, 3d, 7d, 30d) OR Permanent, all extend-only & clock-tamper resistant.
    fun isTamperGuardPermanent(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_PROTECT_SETTINGS_OPT_IN, false)

    fun remainingTamperGuardMs(ctx: Context, nowMs: Long = System.currentTimeMillis()): Long {
        if (isTamperGuardPermanent(ctx)) return Long.MAX_VALUE
        val p = prefs(ctx)
        val wallUntil = p.getLong(KEY_TAMPER_WALL_UNTIL, 0L)
        val monoUntil = p.getLong(KEY_TAMPER_MONO_UNTIL, 0L)
        val savedBoot = p.getInt(KEY_TAMPER_BOOT_COUNT, -2)
        val curBoot = currentBootCount(ctx)
        val sameBoot = savedBoot >= 0 && curBoot == savedBoot
        return computeRemainingLockMs(
            wallUntilMs = wallUntil,
            nowWallMs = nowMs,
            monoUntilMs = monoUntil,
            nowMonoMs = SystemClock.elapsedRealtime(),
            sameBoot = sameBoot,
        )
    }

    fun isProtectSettingsEnabled(ctx: Context, nowMs: Long = System.currentTimeMillis()): Boolean =
        isTamperGuardPermanent(ctx) || remainingTamperGuardMs(ctx, nowMs) > 0L

    fun isValidTamperConfirmation(typed: String): Boolean = typed.trim() == "CONFIRM"

    fun armTamperGuardHours(ctx: Context, hours: Int): Long {
        val clamped = hours.coerceIn(1, 365 * 24)
        val durationMs = clamped * 60L * 60L * 1000L
        val nowWall = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()
        val curBoot = currentBootCount(ctx)
        val p = prefs(ctx)
        val currentWall = p.getLong(KEY_TAMPER_WALL_UNTIL, 0L)
        val currentMono = if (p.getInt(KEY_TAMPER_BOOT_COUNT, -2) == curBoot && curBoot >= 0) {
            p.getLong(KEY_TAMPER_MONO_UNTIL, 0L)
        } else {
            0L
        }
        val finalWall = maxOf(currentWall, nowWall + durationMs)
        val finalMono = maxOf(currentMono, nowMono + durationMs)
        p.edit()
            .putLong(KEY_TAMPER_WALL_UNTIL, finalWall)
            .putLong(KEY_TAMPER_MONO_UNTIL, finalMono)
            .putInt(KEY_TAMPER_BOOT_COUNT, curBoot)
            .commit()
        return finalWall
    }

    fun enableProtectSettingsPermanent(ctx: Context): Boolean {
        return prefs(ctx).edit().putBoolean(KEY_PROTECT_SETTINGS_OPT_IN, true).commit()
    }

    fun isDnsAutoStartEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_DNS_AUTO_START, false) || isLocked(ctx, LockScope.DNS_SINKHOLE)

    fun setDnsAutoStartEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_DNS_AUTO_START, enabled).commit()
    }

    fun isOnboardingCompleted(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ONBOARDING_DONE, false)
    fun setOnboardingCompleted(ctx: Context, done: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ONBOARDING_DONE, done).apply()
    }

    // Independent Per-Feature Time-Locks (extend-only while active, clock-tamper resistant, sync commit)
    fun getLockUntilMs(ctx: Context, scope: LockScope): Long = prefs(ctx).getLong(scope.prefKey, 0L)

    fun remainingLockMs(ctx: Context, scope: LockScope, nowMs: Long = System.currentTimeMillis()): Long {
        val p = prefs(ctx)
        val wallUntil = p.getLong(scope.prefKey, 0L)
        val monoUntil = p.getLong(scope.monoKey, 0L)
        val savedBoot = p.getInt(scope.bootKey, -2)
        val curBoot = currentBootCount(ctx)
        val sameBoot = savedBoot >= 0 && curBoot == savedBoot
        return computeRemainingLockMs(
            wallUntilMs = wallUntil,
            nowWallMs = nowMs,
            monoUntilMs = monoUntil,
            nowMonoMs = SystemClock.elapsedRealtime(),
            sameBoot = sameBoot,
        )
    }

    fun isLocked(ctx: Context, scope: LockScope, nowMs: Long = System.currentTimeMillis()): Boolean =
        remainingLockMs(ctx, scope, nowMs) > 0L

    fun armLockHours(ctx: Context, scope: LockScope, hours: Int): Long {
        val clamped = hours.coerceIn(1, 365 * 24)
        val durationMs = clamped * 60L * 60L * 1000L
        val nowWall = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()
        val curBoot = currentBootCount(ctx)

        val p = prefs(ctx)
        val currentWall = p.getLong(scope.prefKey, 0L)
        val currentMono = if (p.getInt(scope.bootKey, -2) == curBoot && curBoot >= 0) {
            p.getLong(scope.monoKey, 0L)
        } else {
            0L
        }

        val finalWall = maxOf(currentWall, nowWall + durationMs)
        val finalMono = maxOf(currentMono, nowMono + durationMs)

        p.edit()
            .putLong(scope.prefKey, finalWall)
            .putLong(scope.monoKey, finalMono)
            .putInt(scope.bootKey, curBoot)
            .apply {
                if (scope == LockScope.DNS_SINKHOLE) putBoolean(KEY_DNS_AUTO_START, true)
                if (scope == LockScope.ADD_USER_GUARD) putBoolean(KEY_BLOCK_ADD_USER_ENABLED, true)
            }
            .commit()
        return finalWall
    }

    /**
     * Master Lock: applies the chosen duration to EVERY LockScope at once.
     * Strictly extend-only: lengthens shorter/unlocked scopes, never shortens any existing lock.
     */
    fun armMasterLockHours(ctx: Context, hours: Int): Long {
        var furthest = 0L
        for (scope in LockScope.values()) {
            val until = armLockHours(ctx, scope, hours)
            if (until > furthest) furthest = until
        }
        return furthest
    }

    fun activeLocksCount(ctx: Context, nowMs: Long = System.currentTimeMillis()): Int =
        LockScope.values().count { isLocked(ctx, it, nowMs) }

    fun maxRemainingLockMs(ctx: Context, nowMs: Long = System.currentTimeMillis()): Long =
        LockScope.values().maxOfOrNull { remainingLockMs(ctx, it, nowMs) } ?: 0L

    // Cooldown: strictly non-weakening while COOLDOWN lock is active
    fun getCooldownSeconds(ctx: Context): Int = prefs(ctx).getInt(KEY_COOLDOWN_SEC, 30).coerceIn(10, 300)
    fun canSetCooldownSeconds(ctx: Context, newSec: Int): Boolean =
        !isLocked(ctx, LockScope.COOLDOWN) || newSec >= getCooldownSeconds(ctx)
    fun setCooldownSeconds(ctx: Context, sec: Int): Boolean {
        val clamped = sec.coerceIn(10, 300)
        if (!canSetCooldownSeconds(ctx, clamped)) return false
        prefs(ctx).edit().putInt(KEY_COOLDOWN_SEC, clamped).apply()
        return true
    }

    // Scan Interval: strictly non-weakening (cannot slow down) while SCAN_INTERVAL lock is active
    fun getScanIntervalMs(ctx: Context): Long = prefs(ctx).getLong(KEY_SCAN_INTERVAL_MS, 3000L).coerceIn(2000L, 10000L)
    fun canSetScanIntervalMs(ctx: Context, newMs: Long): Boolean =
        !isLocked(ctx, LockScope.SCAN_INTERVAL) || newMs <= getScanIntervalMs(ctx)
    fun setScanIntervalMs(ctx: Context, ms: Long): Boolean {
        val clamped = ms.coerceIn(2000L, 10000L)
        if (!canSetScanIntervalMs(ctx, clamped)) return false
        prefs(ctx).edit().putLong(KEY_SCAN_INTERVAL_MS, clamped).apply()
        return true
    }

    // Amber Detection Policy: strictly non-weakening while AMBER_POLICY lock is active
    fun getAmberPolicy(ctx: Context): AmberPolicy =
        AmberPolicy.fromPref(prefs(ctx).getString(KEY_AMBER_POLICY, AmberPolicy.BRIEF_OVERLAY.prefValue))
    fun canSetAmberPolicy(ctx: Context, next: AmberPolicy): Boolean =
        !isLocked(ctx, LockScope.AMBER_POLICY) || next.rank >= getAmberPolicy(ctx).rank
    fun setAmberPolicy(ctx: Context, next: AmberPolicy): Boolean {
        if (!canSetAmberPolicy(ctx, next)) return false
        prefs(ctx).edit().putString(KEY_AMBER_POLICY, next.prefValue).apply()
        return true
    }

    fun getMaxSnapshots(ctx: Context): Int = prefs(ctx).getInt(KEY_MAX_SNAPSHOTS, 20).coerceIn(0, 50)
    fun setMaxSnapshots(ctx: Context, max: Int) = prefs(ctx).edit().putInt(KEY_MAX_SNAPSHOTS, max.coerceIn(0, 50)).apply()

    // Privacy option: when true, drops all captured UI/OCR text and keeps classification results only
    fun isResultsOnlyMode(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_RESULTS_ONLY_MODE, false)
    fun setResultsOnlyMode(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean(KEY_RESULTS_ONLY_MODE, v).apply()

    // Custom Restricted Domains
    fun getCustomDomains(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_CUSTOM_DOMAINS, emptySet())?.toSet() ?: emptySet()

    fun addCustomDomain(ctx: Context, raw: String): Boolean {
        val clean = raw.trim().lowercase()
            .removePrefix("https://").removePrefix("http://").removePrefix("www.")
            .substringBefore("/").trim()
        if (clean.length < 3 || !clean.contains(".")) return false
        val next = getCustomDomains(ctx).toMutableSet().apply { add(clean) }
        prefs(ctx).edit().putStringSet(KEY_CUSTOM_DOMAINS, next).apply()
        return true
    }

    fun removeCustomDomain(ctx: Context, domain: String): Boolean {
        if (isLocked(ctx, LockScope.CUSTOM_BLOCKLIST)) return false
        val next = getCustomDomains(ctx).toMutableSet()
        if (!next.remove(domain)) return false
        prefs(ctx).edit().putStringSet(KEY_CUSTOM_DOMAINS, next).apply()
        return true
    }

    // Custom Restricted Keywords
    fun getCustomKeywords(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_CUSTOM_KEYWORDS, emptySet())?.toSet() ?: emptySet()

    fun addCustomKeyword(ctx: Context, raw: String): Boolean {
        val clean = raw.trim().lowercase()
        if (clean.length < 3) return false
        val next = getCustomKeywords(ctx).toMutableSet().apply { add(clean) }
        prefs(ctx).edit().putStringSet(KEY_CUSTOM_KEYWORDS, next).apply()
        return true
    }

    fun removeCustomKeyword(ctx: Context, keyword: String): Boolean {
        if (isLocked(ctx, LockScope.CUSTOM_BLOCKLIST)) return false
        val next = getCustomKeywords(ctx).toMutableSet()
        if (!next.remove(keyword)) return false
        prefs(ctx).edit().putStringSet(KEY_CUSTOM_KEYWORDS, next).apply()
        return true
    }

    // Custom Restricted Apps (package name or app token, enforced when app launches)
    fun getCustomApps(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_CUSTOM_APPS, emptySet())?.toSet() ?: emptySet()

    fun addCustomApp(ctx: Context, raw: String): Boolean {
        val clean = raw.trim().lowercase()
        if (clean.length < 3) return false
        val next = getCustomApps(ctx).toMutableSet().apply { add(clean) }
        // Blacklist always wins: automatically evict from Safe Whitelist if present
        val nextWhitelist = getWhitelistedApps(ctx).toMutableSet().apply { remove(clean) }
        prefs(ctx).edit()
            .putStringSet(KEY_CUSTOM_APPS, next)
            .putStringSet(KEY_WHITELISTED_APPS, nextWhitelist)
            .commit()
        return true
    }

    fun removeCustomApp(ctx: Context, app: String): Boolean {
        if (isLocked(ctx, LockScope.CUSTOM_BLOCKLIST)) return false
        val next = getCustomApps(ctx).toMutableSet()
        if (!next.remove(app)) return false
        prefs(ctx).edit().putStringSet(KEY_CUSTOM_APPS, next).apply()
        return true
    }

    // --- Feature 1: Cooldown Overlay Gallery Photo Shuffle ---
    fun isOverlayGalleryShuffleEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_OVERLAY_GALLERY_SHUFFLE, false)

    fun setOverlayGalleryShuffleEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_OVERLAY_GALLERY_SHUFFLE, enabled).apply()
    }

    fun getOverlayPickedUris(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_OVERLAY_PICKED_URIS, emptySet())?.toSet() ?: emptySet()

    fun setOverlayPickedUris(ctx: Context, uris: Set<String>) {
        prefs(ctx).edit().putStringSet(KEY_OVERLAY_PICKED_URIS, uris).apply()
    }

    // --- Feature 5: Late-Night / Scheduled Strict Mode ---
    fun isLateNightEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_LATE_NIGHT_ENABLED, false)

    fun setLateNightEnabled(ctx: Context, enabled: Boolean): Boolean {
        // Cannot disable Late-Night Strict Mode while Custom Blocklist or Amber Policy is time-locked
        if (!enabled && (isLocked(ctx, LockScope.CUSTOM_BLOCKLIST) || isLocked(ctx, LockScope.AMBER_POLICY))) {
            return false
        }
        prefs(ctx).edit().putBoolean(KEY_LATE_NIGHT_ENABLED, enabled).commit()
        return true
    }

    // Minutes from midnight (default 22:00 = 1320 to 06:00 = 360)
    fun getLateNightStartMin(ctx: Context): Int = prefs(ctx).getInt(KEY_LATE_NIGHT_START_MIN, 22 * 60)
    fun getLateNightEndMin(ctx: Context): Int = prefs(ctx).getInt(KEY_LATE_NIGHT_END_MIN, 6 * 60)

    fun setLateNightWindow(ctx: Context, startMin: Int, endMin: Int) {
        prefs(ctx).edit()
            .putInt(KEY_LATE_NIGHT_START_MIN, startMin.coerceIn(0, 1439))
            .putInt(KEY_LATE_NIGHT_END_MIN, endMin.coerceIn(0, 1439))
            .apply()
    }

    /**
     * Pure time-window check supporting overnight wrap (e.g. 22:00 -> 06:00). Unit-tested on JVM.
     */
    fun isTimeInWindow(nowMinutes: Int, startMinutes: Int, endMinutes: Int): Boolean {
        return if (startMinutes < endMinutes) {
            nowMinutes in startMinutes until endMinutes
        } else if (startMinutes > endMinutes) {
            nowMinutes >= startMinutes || nowMinutes < endMinutes
        } else {
            true
        }
    }

    fun isLateNightActiveNow(ctx: Context, cal: java.util.Calendar = java.util.Calendar.getInstance()): Boolean {
        if (!isLateNightEnabled(ctx)) return false
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        return isTimeInWindow(nowMin, getLateNightStartMin(ctx), getLateNightEndMin(ctx))
    }

    // --- General Focus & Strict Schedules (Any Day, Any Time, Lockable via LockScope.SCHEDULES) ---
    fun isScheduleActiveAt(schedule: GuardSchedule, dayOfWeek: Int, nowMinutes: Int): Boolean {
        if (!schedule.enabled || schedule.days.isEmpty()) return false
        if (schedule.startMin < schedule.endMin) {
            return dayOfWeek in schedule.days && nowMinutes in schedule.startMin until schedule.endMin
        }
        if (schedule.startMin > schedule.endMin) {
            // Overnight wrap: after startMin on a scheduled day, OR before endMin on the following day
            val prevDay = if (dayOfWeek == java.util.Calendar.SUNDAY) java.util.Calendar.SATURDAY else dayOfWeek - 1
            return (dayOfWeek in schedule.days && nowMinutes >= schedule.startMin) ||
                (prevDay in schedule.days && nowMinutes < schedule.endMin)
        }
        return dayOfWeek in schedule.days
    }

    fun getSchedules(ctx: Context): List<GuardSchedule> {
        val raw = prefs(ctx).getString(KEY_SCHEDULES_JSON, "[]") ?: "[]"
        val out = mutableListOf<GuardSchedule>()
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val daysArr = o.optJSONArray("days")
                val daysSet = mutableSetOf<Int>()
                if (daysArr != null) {
                    for (j in 0 until daysArr.length()) {
                        daysSet.add(daysArr.getInt(j))
                    }
                }
                out.add(
                    GuardSchedule(
                        id = o.optString("id", "sched_$i"),
                        name = o.optString("name", "Focus Schedule"),
                        days = daysSet.ifEmpty { (1..7).toSet() },
                        startMin = o.optInt("startMin", 22 * 60),
                        endMin = o.optInt("endMin", 6 * 60),
                        enabled = o.optBoolean("enabled", true),
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun saveSchedules(ctx: Context, list: List<GuardSchedule>) {
        val arr = org.json.JSONArray()
        for (s in list) {
            val o = org.json.JSONObject()
            o.put("id", s.id)
            o.put("name", s.name)
            val dArr = org.json.JSONArray()
            s.days.sorted().forEach { dArr.put(it) }
            o.put("days", dArr)
            o.put("startMin", s.startMin)
            o.put("endMin", s.endMin)
            o.put("enabled", s.enabled)
            arr.put(o)
        }
        prefs(ctx).edit().putString(KEY_SCHEDULES_JSON, arr.toString()).commit()
    }

    fun addSchedule(ctx: Context, schedule: GuardSchedule) {
        val next = getSchedules(ctx).toMutableList().apply { add(schedule) }
        saveSchedules(ctx, next)
    }

    fun removeSchedule(ctx: Context, id: String): Boolean {
        if (isLocked(ctx, LockScope.SCHEDULES)) return false
        val current = getSchedules(ctx)
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        saveSchedules(ctx, next)
        return true
    }

    fun isAnyScheduleActiveNow(ctx: Context, cal: java.util.Calendar = java.util.Calendar.getInstance()): Boolean {
        if (isLateNightActiveNow(ctx, cal)) return true
        val dow = cal.get(java.util.Calendar.DAY_OF_WEEK)
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        return getSchedules(ctx).any { isScheduleActiveAt(it, dow, nowMin) }
    }

    fun getLateNightApps(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_LATE_NIGHT_APPS, emptySet())?.toSet() ?: emptySet()

    fun addLateNightApp(ctx: Context, raw: String): Boolean {
        val clean = raw.trim().lowercase()
        if (clean.length < 3) return false
        val next = getLateNightApps(ctx).toMutableSet().apply { add(clean) }
        // Evict from Safe Whitelist so a scheduled locked app can never be whitelisted
        val nextWhitelist = getWhitelistedApps(ctx).toMutableSet().apply { remove(clean) }
        prefs(ctx).edit()
            .putStringSet(KEY_LATE_NIGHT_APPS, next)
            .putStringSet(KEY_WHITELISTED_APPS, nextWhitelist)
            .commit()
        return true
    }

    fun removeLateNightApp(ctx: Context, app: String): Boolean {
        if (isLocked(ctx, LockScope.CUSTOM_BLOCKLIST) || isLocked(ctx, LockScope.SCHEDULES)) return false
        val next = getLateNightApps(ctx).toMutableSet()
        if (!next.remove(app)) return false
        prefs(ctx).edit().putStringSet(KEY_LATE_NIGHT_APPS, next).apply()
        return true
    }

    // --- Feature 6: Safe App Whitelist (Strict Anti-Bypass: NEVER overrides blacklisted apps or browsers) ---
    fun getWhitelistedApps(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_WHITELISTED_APPS, emptySet())?.toSet() ?: emptySet()

    /**
     * Pure anti-bypass check: rejects whitelisting any browser or any already-blacklisted/late-night app.
     */
    fun canWhitelistApp(
        pkg: String,
        customBlockedApps: Set<String>,
        lateNightApps: Set<String>,
    ): Boolean {
        val clean = pkg.trim().lowercase()
        if (clean.length < 3) return false
        if (NsfwGuardEngine.isBrowserApp(clean)) return false
        if (clean in customBlockedApps.map { it.trim().lowercase() }) return false
        if (clean in lateNightApps.map { it.trim().lowercase() }) return false
        return true
    }

    fun addWhitelistedApp(ctx: Context, raw: String): Boolean {
        val clean = raw.trim().lowercase()
        if (!canWhitelistApp(clean, getCustomApps(ctx), getLateNightApps(ctx))) return false
        val next = getWhitelistedApps(ctx).toMutableSet().apply { add(clean) }
        prefs(ctx).edit().putStringSet(KEY_WHITELISTED_APPS, next).apply()
        return true
    }

    fun removeWhitelistedApp(ctx: Context, app: String): Boolean {
        val next = getWhitelistedApps(ctx).toMutableSet()
        if (!next.remove(app)) return false
        prefs(ctx).edit().putStringSet(KEY_WHITELISTED_APPS, next).apply()
        return true
    }
}
