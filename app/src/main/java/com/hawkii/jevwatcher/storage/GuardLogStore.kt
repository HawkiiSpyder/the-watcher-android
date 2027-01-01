package com.hawkii.jevwatcher.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class GuardEvent(
    val id: Long,
    val timestampMs: Long,
    val category: String,
    val band: String,
    val packageName: String,
    val reason: String,
    val blocked: Boolean,
)

data class GuardStats(
    val totalBlocks: Int,
    val lastBlockTsMs: Long,
    val installTsMs: Long,
)

/**
 * Local SQLite store for JEV Android Watcher.
 * Privacy invariant: ZERO plaintext screenshots are ever written to disk.
 */
class GuardLogStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "jev_guard.db", null, 1) {

    companion object {
        const val KEY_LIFETIME_L1_SCANS = "lifetime_l1_scans"
        const val KEY_LIFETIME_L2_SCANS = "lifetime_l2_scans"
        const val KEY_LIFETIME_DNS_QUERIES = "lifetime_dns_queries"
        const val KEY_LIFETIME_DNS_BLOCKED = "lifetime_dns_blocked"

        @Volatile
        private var instance: GuardLogStore? = null

        fun getInstance(context: Context): GuardLogStore {
            return instance ?: synchronized(this) {
                instance ?: GuardLogStore(context.applicationContext).also {
                    it.setWriteAheadLoggingEnabled(true)
                    instance = it
                }
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS guard_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                category TEXT NOT NULL,
                band TEXT NOT NULL,
                package_name TEXT NOT NULL,
                reason TEXT NOT NULL,
                blocked INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS meta (
                k TEXT PRIMARY KEY,
                v TEXT NOT NULL
            )
            """.trimIndent()
        )
        val cv = ContentValues().apply {
            put("k", "install_ts_ms")
            put("v", System.currentTimeMillis().toString())
        }
        db.insertWithOnConflict("meta", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 schema
    }

    @Synchronized
    fun getCounter(key: String): Long {
        readableDatabase.rawQuery("SELECT v FROM meta WHERE k = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) return c.getString(0).toLongOrNull() ?: 0L
        }
        return 0L
    }

    @Synchronized
    fun incrementCounter(key: String, delta: Long = 1L): Long {
        val next = getCounter(key) + delta
        val cv = ContentValues().apply {
            put("k", key)
            put("v", next.toString())
        }
        writableDatabase.insertWithOnConflict("meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return next
    }

    /**
     * Records a Layer 0 DNS block to History (encrypted at rest) while grouping repeat lookups
     * of the same domain from the same app within 60 seconds into one row with a repeat count.
     */
    @Synchronized
    fun recordDnsBlockGrouped(domain: String, appPackage: String, windowMs: Long = 60_000L) {
        val now = System.currentTimeMillis()
        val cutoff = now - windowMs
        val cleanDomain = domain.trim().lowercase()
        val cleanApp = appPackage.ifBlank { "network" }

        // Check recent dns_sinkhole_block rows for same app & domain within 60s
        var matchId: Long = -1L
        var matchCount = 1
        readableDatabase.rawQuery(
            """
            SELECT id, reason FROM guard_events
            WHERE category = 'dns_sinkhole_block' AND package_name = ? AND timestamp_ms >= ?
            ORDER BY id DESC LIMIT 10
            """.trimIndent(),
            arrayOf(cleanApp, cutoff.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val decrypted = LocalCryptoStore.decryptString(c.getString(1))
                if (decrypted.contains("domain: $cleanDomain ", ignoreCase = true) ||
                    decrypted.endsWith("domain: $cleanDomain", ignoreCase = true)
                ) {
                    matchId = c.getLong(0)
                    val m = Regex("""\(x(\d+)""").find(decrypted)
                    matchCount = (m?.groupValues?.get(1)?.toIntOrNull() ?: 1) + 1
                    break
                }
            }
        }

        val reasonText = "[Layer 0 DNS] Blocked domain: $cleanDomain (x$matchCount in 60s)"
        val encReason = LocalCryptoStore.encryptString(reasonText)
        if (matchId > 0L) {
            val cv = ContentValues().apply {
                put("timestamp_ms", now)
                put("reason", encReason)
            }
            writableDatabase.update("guard_events", cv, "id = ?", arrayOf(matchId.toString()))
        } else {
            val cv = ContentValues().apply {
                put("timestamp_ms", now)
                put("category", "dns_sinkhole_block")
                put("band", "RED")
                put("package_name", cleanApp)
                put("reason", encReason)
                put("blocked", 1)
            }
            writableDatabase.insert("guard_events", null, cv)
        }
    }

    fun recordEvent(
        category: String,
        band: String,
        packageName: String,
        reason: String,
        blocked: Boolean,
    ) {
        val encryptedReason = LocalCryptoStore.encryptString(reason.take(300))
        val cv = ContentValues().apply {
            put("timestamp_ms", System.currentTimeMillis())
            put("category", category)
            put("band", band)
            put("package_name", packageName)
            put("reason", encryptedReason)
            put("blocked", if (blocked) 1 else 0)
        }
        writableDatabase.insert("guard_events", null, cv)
    }

    fun getStats(): GuardStats {
        var totalBlocks = 0
        var lastNsfwBlockTs = 0L
        var installTs = System.currentTimeMillis()

        // Count ALL stopped/blocked events (excluding self_test) so counter ALWAYS matches History!
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM guard_events WHERE blocked = 1 AND category != 'self_test'",
            null,
        ).use { c ->
            if (c.moveToFirst()) {
                totalBlocks = c.getInt(0)
            }
        }

        // Clean streak resets only on actual content blocks (not self_test or tamper/add-user blocks)
        readableDatabase.rawQuery(
            """
            SELECT COALESCE(MAX(timestamp_ms), 0)
            FROM guard_events
            WHERE blocked = 1
              AND category NOT IN ('self_test', 'add_user_blocked', 'settings_tamper_blocked')
            """.trimIndent(),
            null,
        ).use { c ->
            if (c.moveToFirst()) {
                lastNsfwBlockTs = c.getLong(0)
            }
        }

        readableDatabase.rawQuery(
            "SELECT v FROM meta WHERE k = 'install_ts_ms'",
            null,
        ).use { c ->
            if (c.moveToFirst()) {
                installTs = c.getString(0).toLongOrNull() ?: installTs
            }
        }

        return GuardStats(
            totalBlocks = totalBlocks,
            lastBlockTsMs = lastNsfwBlockTs,
            installTsMs = installTs,
        )
    }

    fun countEvents(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM guard_events", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun pruneOldEvents(keepNewest: Int): Int {
        val total = countEvents()
        if (total <= keepNewest) return 0
        val toDelete = total - keepNewest
        writableDatabase.execSQL(
            "DELETE FROM guard_events WHERE id NOT IN (SELECT id FROM guard_events ORDER BY id DESC LIMIT ?)",
            arrayOf(keepNewest.toString()),
        )
        return toDelete
    }

    fun recentEvents(limit: Int = 15): List<GuardEvent> {
        val out = mutableListOf<GuardEvent>()
        readableDatabase.rawQuery(
            "SELECT id, timestamp_ms, category, band, package_name, reason, blocked FROM guard_events ORDER BY id DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    GuardEvent(
                        id = c.getLong(0),
                        timestampMs = c.getLong(1),
                        category = c.getString(2),
                        band = c.getString(3),
                        packageName = c.getString(4),
                        reason = LocalCryptoStore.decryptString(c.getString(5)),
                        blocked = c.getInt(6) == 1,
                    )
                )
            }
        }
        return out
    }
}

