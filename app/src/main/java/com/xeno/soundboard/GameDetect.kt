package com.xeno.soundboard

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process

/** Free Fire / Free Fire MAX detection. Read-only; no game modification. */
object GameDetect {
    val ffPackages = listOf("com.dts.freefireth", "com.dts.freefiremax")

    fun isFreeFirePackage(pkg: String?): Boolean = pkg != null && pkg in ffPackages

    fun installedGames(ctx: Context): List<String> {
        val pm = ctx.packageManager
        return ffPackages.filter { pkg ->
            try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            } catch (_: Exception) {
                false
            }
        }
    }

    fun gameLabel(pkg: String): String =
        if (pkg == "com.dts.freefiremax") "Free Fire MAX" else "Free Fire"

    fun hasUsageAccess(ctx: Context): Boolean {
        return try {
            val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
            )
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    /** Foreground package via UsageStats (needs Usage Access permission), or null. */
    fun foregroundPackage(ctx: Context): String? {
        if (!hasUsageAccess(ctx)) return null
        return try {
            val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 60_000, now)
            stats?.maxByOrNull { it.lastTimeUsed }?.packageName
        } catch (_: Exception) {
            null
        }
    }

    fun isGameForeground(ctx: Context): Boolean = isFreeFirePackage(foregroundPackage(ctx))
}
