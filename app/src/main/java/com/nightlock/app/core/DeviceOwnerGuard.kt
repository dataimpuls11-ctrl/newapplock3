package com.nightlock.app.core

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.UserManager

/**
 * OPTIONAL hardening that only works if NightLock was made Device Owner via ADB
 * (see README). A plain Device Administrator cannot do any of this.
 *
 *  - setUninstallBlocked: the system itself refuses to uninstall NightLock
 *  - DISALLOW_SAFE_BOOT:  no Safe Mode (which would otherwise disable accessibility services)
 *  - DISALLOW_DEBUGGING_FEATURES: no ADB while locked
 *
 * Everything is lifted automatically when the lock period ends.
 */
object DeviceOwnerGuard {
    fun apply(ctx: Context, lockActive: Boolean) {
        val dpm = ctx.getSystemService(DevicePolicyManager::class.java) ?: return
        if (!dpm.isDeviceOwnerApp(ctx.packageName)) return
        val admin = Perms.adminComponent(ctx)
        try {
            dpm.setUninstallBlocked(admin, ctx.packageName, lockActive)
            listOf(UserManager.DISALLOW_SAFE_BOOT, UserManager.DISALLOW_DEBUGGING_FEATURES).forEach {
                if (lockActive) dpm.addUserRestriction(admin, it) else dpm.clearUserRestriction(admin, it)
            }
        } catch (_: SecurityException) {
            // not actually device owner any more
        }
    }

    fun isDeviceOwner(ctx: Context): Boolean =
        ctx.getSystemService(DevicePolicyManager::class.java)?.isDeviceOwnerApp(ctx.packageName) == true
}
