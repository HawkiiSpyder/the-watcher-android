package com.hawkii.jevwatcher.admin

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.hawkii.jevwatcher.guard.LockScope
import com.hawkii.jevwatcher.guard.WatcherConfig

/**
 * Official Android Device Admin / optional Device Owner receiver.
 *
 * Tier 1 (Device Admin — 1-tap in-app, no PC needed):
 *   Prevents casual uninstallation of JEV Watcher.
 *
 * Tier 2 (Device Owner — optional 1-time ADB setup):
 *   adb shell dpm set-device-owner com.hawkii.jevwatcher/.admin.JevDeviceAdminReceiver
 *   Enables OS-enforced DISALLOW_ADD_USER, DISALLOW_SAFE_BOOT, and uninstall lock.
 */
class JevDeviceAdminReceiver : DeviceAdminReceiver() {

    companion object {
        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, JevDeviceAdminReceiver::class.java)

        fun isAdminActive(context: Context): Boolean {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return false
            return dpm.isAdminActive(componentName(context))
        }

        fun isDeviceOwner(context: Context): Boolean {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return false
            return dpm.isDeviceOwnerApp(context.packageName)
        }

        fun applyDeviceOwnerHardening(context: Context): Boolean {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return false
            val admin = componentName(context)
            if (!dpm.isDeviceOwnerApp(context.packageName)) return false
            return try {
                dpm.addUserRestriction(admin, UserManager.DISALLOW_ADD_USER)
                @Suppress("DEPRECATION")
                dpm.addUserRestriction(admin, UserManager.DISALLOW_ADD_MANAGED_PROFILE)
                dpm.addUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT)
                dpm.addUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES)
                dpm.addUserRestriction(admin, UserManager.DISALLOW_CONFIG_VPN)
                dpm.setUninstallBlocked(admin, context.packageName, true)
                true
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Safely releases Device Owner ONLY after the user's time-locked commitment expires.
         */
        fun releaseDeviceOwnerIfUnlocked(context: Context): Boolean {
            if (WatcherConfig.isLocked(context, LockScope.DEVICE_OWNER)) return false
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return false
            val admin = componentName(context)
            if (!dpm.isDeviceOwnerApp(context.packageName)) return false
            return try {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_ADD_USER)
                @Suppress("DEPRECATION")
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_ADD_MANAGED_PROFILE)
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT)
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES)
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_VPN)
                dpm.setUninstallBlocked(admin, context.packageName, false)
                @Suppress("DEPRECATION")
                dpm.clearDeviceOwnerApp(context.packageName)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        return "Disabling The Watcher Device Admin removes uninstall protection."
    }
}

