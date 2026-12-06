package com.nightlock.app.core

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.nightlock.app.receiver.AdminReceiver
import com.nightlock.app.service.BlockerAccessibilityService

data class PermState(val accessibility: Boolean, val overlay: Boolean, val admin: Boolean) {
    val all get() = accessibility && overlay && admin
}

object Perms {
    fun read(ctx: Context) = PermState(
        accessibility = accessibilityEnabled(ctx),
        overlay = Settings.canDrawOverlays(ctx),
        admin = adminActive(ctx),
    )

    fun adminComponent(ctx: Context) = ComponentName(ctx, AdminReceiver::class.java)

    fun accessibilityEnabled(ctx: Context): Boolean {
        val expected = ComponentName(ctx, BlockerAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(
            ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    fun adminActive(ctx: Context): Boolean {
        val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
        return dpm.isAdminActive(adminComponent(ctx))
    }

    fun accessibilityIntent() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    fun overlayIntent(ctx: Context) =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))

    fun adminIntent(ctx: Context) = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent(ctx))
        putExtra(
            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
            "While a lock is running, NightLock can't be uninstalled until you remove it from this list - and that screen is locked too."
        )
    }

    fun batteryIntent() = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
}

@Suppress("DEPRECATION")
fun PackageManager.queryActivitiesCompat(intent: Intent): List<ResolveInfo> =
    if (Build.VERSION.SDK_INT >= 33) queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    else queryIntentActivities(intent, 0)

/** Packages that act as the home screen (launchers). */
fun Context.homePackages(): Set<String> =
    packageManager
        .queryActivitiesCompat(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        .map { it.activityInfo.packageName }
        .toSet()
