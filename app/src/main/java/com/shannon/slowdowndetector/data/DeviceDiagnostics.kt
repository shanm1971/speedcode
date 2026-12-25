package com.shannon.slowdowndetector.data

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import com.shannon.slowdowndetector.analysis.AppUsage
import com.shannon.slowdowndetector.analysis.DeviceSnapshot
import com.shannon.slowdowndetector.analysis.ThermalLevel

/**
 * Reads live device metrics from standard Android APIs. No root, no fabricated values.
 */
class DeviceDiagnostics(private val context: Context) {

    fun capture(): DeviceSnapshot {
        val storage = readStorage()
        val memory = readMemory()
        val battery = readBattery()
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val usageGranted = hasUsageAccess()
        val topApps = if (usageGranted) readTopApps() else emptyList()
        return DeviceSnapshot(
            storageTotalBytes = storage.total,
            storageAvailableBytes = storage.available,
            ramTotalBytes = memory.total,
            ramAvailableBytes = memory.available,
            ramLowMemory = memory.lowMemory,
            ramThresholdBytes = memory.threshold,
            batteryTemperatureC = battery.temperatureC,
            batteryPercent = battery.percent,
            charging = battery.charging,
            powerSaveMode = power.isPowerSaveMode,
            thermalLevel = readThermal(power),
            usageAccessGranted = usageGranted,
            topApps = topApps,
            installedUserAppCount = countUserLauncherApps(),
        )
    }

    private data class StorageReading(val total: Long, val available: Long)
    private data class MemoryReading(val total: Long, val available: Long, val lowMemory: Boolean, val threshold: Long)
    private data class BatteryReading(val temperatureC: Double?, val percent: Int?, val charging: Boolean)

    private fun readStorage(): StorageReading {
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        return StorageReading(total = stat.totalBytes, available = stat.availableBytes)
    }

    private fun readMemory(): MemoryReading {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return MemoryReading(
            total = info.totalMem,
            available = info.availMem,
            lowMemory = info.lowMemory,
            threshold = info.threshold,
        )
    }

    private fun readBattery(): BatteryReading {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return BatteryReading(null, null, false)
        val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val temperature = if (tenths == Int.MIN_VALUE) null else tenths / 10.0
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else null
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return BatteryReading(temperature, percent, charging)
    }

    private fun readThermal(power: PowerManager): ThermalLevel? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return ThermalLevel.fromAndroid(power.currentThermalStatus)
    }

    fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun readTopApps(): List<AppUsage> {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        val start = end - DAY_MS
        val aggregated = usm.queryAndAggregateUsageStats(start, end) ?: return emptyList()
        val pm = context.packageManager
        return aggregated.values
            .asSequence()
            .filter { it.totalTimeInForeground > 0L }
            .filter { it.packageName != context.packageName }
            .mapNotNull { stats ->
                val info = applicationInfoOrNull(pm, stats.packageName) ?: return@mapNotNull null
                if (!isUserApp(info)) return@mapNotNull null
                val label = pm.getApplicationLabel(info).toString().ifBlank { stats.packageName }
                AppUsage(stats.packageName, label, stats.totalTimeInForeground)
            }
            .sortedByDescending { it.foregroundMillis }
            .take(8)
            .toList()
    }

    private fun countUserLauncherApps(): Int {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcher, 0)
        }
        return resolved
            .map { it.activityInfo.packageName }
            .distinct()
            .count { pkg ->
                if (pkg == context.packageName) return@count false
                val info = applicationInfoOrNull(pm, pkg) ?: return@count false
                isUserApp(info)
            }
    }

    private fun applicationInfoOrNull(pm: PackageManager, packageName: String): ApplicationInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    private fun isUserApp(info: ApplicationInfo): Boolean {
        val system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0
        val updatedSystem = info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
        return !system || updatedSystem
    }

    companion object {
        private const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
