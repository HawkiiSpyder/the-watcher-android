package com.hawkii.jevwatcher.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import androidx.core.app.NotificationCompat
import com.hawkii.jevwatcher.guard.WatcherConfig
import com.hawkii.jevwatcher.storage.DeclutterManager
import com.hawkii.jevwatcher.storage.GuardLogStore
import com.hawkii.jevwatcher.ui.MainActivity

/**
 * Runs automatically on phone reboot:
 *  - Layer 1 (JevAccessibilityService) auto-restarts via Android OS.
 *  - Runs auto-declutter to keep storage clean.
 *  - Posts a 1-tap notification to resume Layer 2 MediaProjection visual scanning
 *    (Android requires user tap to re-grant screen capture after reboot).
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        const val BOOT_CHANNEL_ID = "jev_boot_resume"
        const val BOOT_NOTIF_ID = 8771
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        // Run automatic storage declutter on boot
        try {
            val store = GuardLogStore.getInstance(context.applicationContext)
            DeclutterManager(context.applicationContext).runDeclutter(store)
        } catch (_: Exception) {
        }

        // Auto-restart Layer 0 Local DNS Sinkhole if previously enabled or time-locked
        try {
            val appCtx = context.applicationContext
            if (WatcherConfig.isDnsAutoStartEnabled(appCtx) && VpnService.prepare(appCtx) == null) {
                val vpnIntent = Intent(appCtx, JevDnsVpnService::class.java).apply {
                    setAction(JevDnsVpnService.ACTION_START)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(vpnIntent)
                } else {
                    appCtx.startService(vpnIntent)
                }
            }
        } catch (_: Exception) {
        }

        // Notify user with 1-tap launch to resume Layer 2 Visual Scanner
        try {
            val mgr = context.getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                BOOT_CHANNEL_ID,
                "JEV Watcher Boot Startup",
                NotificationManager.IMPORTANCE_HIGH,
            )
            mgr.createNotificationChannel(channel)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_PROMPT_VISUAL_SCAN, true)
            }
            val pi = PendingIntent.getActivity(
                context,
                8771,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            val notif = NotificationCompat.Builder(context, BOOT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("The Watcher Active After Reboot")
                .setContentText("Layer 1 URL/Text + Layer 2/3 Visual 320n & OCR running automatically")
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()

            mgr.notify(BOOT_NOTIF_ID, notif)
        } catch (_: Exception) {
        }
    }
}

