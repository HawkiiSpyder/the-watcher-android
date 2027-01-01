package com.hawkii.jevwatcher.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.hawkii.jevwatcher.guard.GuardBand
import com.hawkii.jevwatcher.guard.WatcherConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Arrays

data class StorageStats(
    val snapshotCount: Int,
    val snapshotBytes: Long,
    val dbRows: Int,
    val dbBytes: Long,
) {
    val totalKb: Long get() = (snapshotBytes + dbBytes) / 1024L
}

data class DeclutterResult(
    val deletedSnapshots: Int,
    val deletedDbRows: Int,
    val remainingKb: Long,
)

/**
 * Automatic rolling declutter & encrypted-at-rest snapshot manager.
 *
 * Rules:
 *  - Hard cap: at most WatcherConfig.getMaxSnapshots() (default 20) low-res safe thumbnails.
 *  - Encrypted at rest: ALL saved thumbnails are encrypted with device-bound AES-256-GCM (.enc).
 *  - Hard age limit: auto-deletes any snapshot older than 24h.
 *  - Privacy invariant: NEVER saves thumbnails for AMBER or RED frames (metadata-only).
 *  - Database cap: trims guard_events to MAX_DB_ROWS (200) newest rows.
 */
class DeclutterManager(private val context: Context) {

    companion object {
        const val MAX_SNAPSHOTS = 20
        const val MAX_AGE_MS = 24L * 60L * 60L * 1000L
        const val MAX_DB_ROWS = 200
        const val THUMB_WIDTH = 240
    }

    private val snapDir: File
        get() = File(context.filesDir, "visual_snaps").apply { if (!exists()) mkdirs() }

    /**
     * Save an AES-256-GCM encrypted JPEG thumbnail ONLY for GREEN (safe) frames.
     * Plaintext JPEG bytes are wiped from memory immediately after encryption.
     */
    fun saveSafeThumbnailIfAllowed(bitmap: Bitmap, band: GuardBand, timestampMs: Long): String? {
        val cap = WatcherConfig.getMaxSnapshots(context)
        if (band != GuardBand.GREEN || cap <= 0) return null
        val baos = ByteArrayOutputStream()
        var jpegBytes: ByteArray? = null
        return try {
            val scale = THUMB_WIDTH.toFloat() / bitmap.width.coerceAtLeast(1)
            val targetH = (bitmap.height * scale).toInt().coerceAtLeast(120)
            val thumb = Bitmap.createScaledBitmap(bitmap, THUMB_WIDTH, targetH, true)
            thumb.compress(Bitmap.CompressFormat.JPEG, 68, baos)
            if (thumb !== bitmap) thumb.recycle()

            jpegBytes = baos.toByteArray()
            val encrypted = LocalCryptoStore.encryptBytes(jpegBytes) ?: return null
            val outFile = File(snapDir, "snap_${timestampMs}.enc")
            outFile.writeBytes(encrypted)
            pruneSnapshotsOnly()
            outFile.absolutePath
        } catch (_: Exception) {
            null
        } finally {
            jpegBytes?.let { Arrays.fill(it, 0.toByte()) }
        }
    }

    /**
     * Decrypts an encrypted (.enc) thumbnail into a transient Bitmap and wipes plaintext bytes immediately.
     */
    fun loadDecryptedThumbnail(path: String): Bitmap? {
        val file = File(path)
        if (!file.exists()) return null
        var plainBytes: ByteArray? = null
        return try {
            if (path.endsWith(".enc")) {
                val enc = file.readBytes()
                plainBytes = LocalCryptoStore.decryptBytes(enc) ?: return null
                BitmapFactory.decodeByteArray(plainBytes, 0, plainBytes.size)
            } else {
                // Legacy unencrypted file: remove it so only encrypted captures remain
                file.delete()
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            plainBytes?.let { Arrays.fill(it, 0.toByte()) }
        }
    }

    fun hasOnlyEncryptedSnapshots(): Boolean {
        val files = snapDir.listFiles() ?: return true
        return files.all { it.name.endsWith(".enc") }
    }

    fun pruneSnapshotsOnly(): Int {
        val cap = WatcherConfig.getMaxSnapshots(context)
        val files = snapDir.listFiles()?.sortedByDescending { it.lastModified() } ?: return 0
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        var deleted = 0
        files.forEachIndexed { idx, file ->
            // Always purge any legacy unencrypted .jpg files as well
            if (!file.name.endsWith(".enc") || idx >= cap || file.lastModified() < cutoff) {
                if (secureDelete(file)) deleted++
            }
        }
        return deleted
    }

    fun runDeclutter(store: GuardLogStore, clearAllSnapshots: Boolean = false): DeclutterResult {
        var deletedSnaps = 0
        if (clearAllSnapshots) {
            snapDir.listFiles()?.forEach { f ->
                if (secureDelete(f)) deletedSnaps++
            }
        } else {
            deletedSnaps = pruneSnapshotsOnly()
        }
        val deletedRows = store.pruneOldEvents(MAX_DB_ROWS)
        val stats = getStorageStats(store)
        return DeclutterResult(
            deletedSnapshots = deletedSnaps,
            deletedDbRows = deletedRows,
            remainingKb = stats.totalKb,
        )
    }

    private fun secureDelete(file: File): Boolean {
        return try {
            if (file.isFile && file.length() > 0L) {
                file.writeBytes(ByteArray(0))
            }
            file.delete()
        } catch (_: Exception) {
            file.delete()
        }
    }

    fun getStorageStats(store: GuardLogStore): StorageStats {
        val files = snapDir.listFiles() ?: emptyArray()
        val snapBytes = files.sumOf { it.length() }
        val dbFile = context.getDatabasePath("jev_guard.db")
        val dbBytes = if (dbFile.exists()) dbFile.length() else 0L
        return StorageStats(
            snapshotCount = files.size,
            snapshotBytes = snapBytes,
            dbRows = store.countEvents(),
            dbBytes = dbBytes,
        )
    }
}
