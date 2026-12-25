package com.shannon.slowdowndetector.analysis

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

enum class Severity { CRITICAL, WARNING, INFO }

enum class HealthStatus(val label: String) {
    HEALTHY("Healthy"),
    MILD_SLOWDOWN("Mild Slowdown"),
    LIKELY_SLOWING_DOWN("Likely Slowing Down"),
    CRITICAL_BOTTLENECK("Critical Bottleneck"),
}

enum class SettingsTarget { STORAGE, BATTERY, USAGE_ACCESS, APP_INFO, NONE }

/** Mirrors [android.os.PowerManager] thermal status codes without importing Android. */
enum class ThermalLevel {
    NONE,
    LIGHT,
    MODERATE,
    SEVERE,
    CRITICAL,
    EMERGENCY,
    SHUTDOWN,
    UNKNOWN,
    ;

    companion object {
        fun fromAndroid(code: Int): ThermalLevel = when (code) {
            0 -> NONE
            1 -> LIGHT
            2 -> MODERATE
            3 -> SEVERE
            4 -> CRITICAL
            5 -> EMERGENCY
            6 -> SHUTDOWN
            else -> UNKNOWN
        }
    }
}

data class AppUsage(
    val packageName: String,
    val label: String,
    val foregroundMillis: Long,
)

/**
 * One point-in-time reading of the phone. Every field comes from a real Android API
 * in [com.shannon.slowdowndetector.data.DeviceDiagnostics], or from a test fixture.
 */
data class DeviceSnapshot(
    val storageTotalBytes: Long,
    val storageAvailableBytes: Long,
    val ramTotalBytes: Long,
    val ramAvailableBytes: Long,
    val ramLowMemory: Boolean,
    val ramThresholdBytes: Long,
    val batteryTemperatureC: Double?,
    val batteryPercent: Int?,
    val charging: Boolean,
    val powerSaveMode: Boolean,
    /** Null when the device is below Android 10, where thermal status is unavailable. */
    val thermalLevel: ThermalLevel?,
    val usageAccessGranted: Boolean,
    val topApps: List<AppUsage>,
    val installedUserAppCount: Int,
)

data class SlowdownFinding(
    val id: String,
    val severity: Severity,
    val title: String,
    val explanation: String,
    val recommendedAction: String,
    val settingsTarget: SettingsTarget,
    val packageName: String? = null,
)

data class AnalysisResult(
    val score: Int,
    val status: HealthStatus,
    val findings: List<SlowdownFinding>,
    val storageUsedBytes: Long,
    val storageUsedPercent: Double,
    val storageFreePercent: Double,
    val ramUsedPercent: Double,
    val ramAvailablePercent: Double,
)

/**
 * Turns a [DeviceSnapshot] into a health score and prioritized findings.
 * Pure Kotlin: no Android framework imports, so it runs in plain JVM unit tests.
 */
class SlowdownAnalyzer {

    fun analyze(snapshot: DeviceSnapshot): AnalysisResult {
        val findings = mutableListOf<SlowdownFinding>()
        var penalty = 0

        val storageTotal = snapshot.storageTotalBytes.coerceAtLeast(0L)
        val storageAvailable = snapshot.storageAvailableBytes.coerceIn(0L, if (storageTotal > 0) storageTotal else snapshot.storageAvailableBytes.coerceAtLeast(0L))
        val storageUsed = (storageTotal - storageAvailable).coerceAtLeast(0L)
        val storageUsedPercent = percent(storageUsed, storageTotal)
        val storageFreePercent = if (storageTotal > 0) 100.0 - storageUsedPercent else 0.0

        val ramTotal = snapshot.ramTotalBytes.coerceAtLeast(0L)
        val ramAvailable = snapshot.ramAvailableBytes.coerceAtLeast(0L).let { if (ramTotal > 0) min(it, ramTotal) else it }
        val ramUsed = (ramTotal - ramAvailable).coerceAtLeast(0L)
        val ramUsedPercent = percent(ramUsed, ramTotal)
        val ramAvailablePercent = if (ramTotal > 0) 100.0 - ramUsedPercent else 0.0

        penalty += scoreStorage(storageTotal, storageAvailable, storageFreePercent, storageUsedPercent, findings)
        penalty += scoreRam(snapshot, ramTotal, ramAvailable, ramAvailablePercent, ramUsedPercent, findings)
        penalty += scoreThermal(snapshot, findings)
        penalty += scorePowerSave(snapshot, findings)
        penalty += scoreUsage(snapshot, findings)
        penalty += scoreInstalledApps(snapshot, findings)

        if (findings.none { it.severity == Severity.CRITICAL || it.severity == Severity.WARNING }) {
            findings += SlowdownFinding(
                id = "no_bottleneck",
                severity = Severity.INFO,
                title = "No strong slowdown signal",
                explanation = "Storage is ${fmtPct(storageFreePercent)}% free, RAM is ${fmtPct(ramAvailablePercent)}% available" +
                    thermalPhrase(snapshot) +
                    ". Nothing measured right now looks like a bottleneck.",
                recommendedAction = "Scan again later if the phone still feels slow. A slowdown that comes and goes may only show up while it is happening.",
                settingsTarget = SettingsTarget.NONE,
            )
        }

        val score = (100 - penalty).coerceIn(0, 100)
        val status = statusFor(score, findings)
        val ordered = findings.sortedWith(
            compareBy<SlowdownFinding> { severityRank(it.severity) }.thenBy { it.id },
        )
        return AnalysisResult(
            score = score,
            status = status,
            findings = ordered,
            storageUsedBytes = storageUsed,
            storageUsedPercent = storageUsedPercent,
            storageFreePercent = storageFreePercent,
            ramUsedPercent = ramUsedPercent,
            ramAvailablePercent = ramAvailablePercent,
        )
    }

    private fun scoreStorage(
        total: Long,
        available: Long,
        freePercent: Double,
        usedPercent: Double,
        findings: MutableList<SlowdownFinding>,
    ): Int {
        if (total <= 0L) {
            findings += SlowdownFinding(
                id = "storage_unknown",
                severity = Severity.INFO,
                title = "Storage could not be measured",
                explanation = "The phone did not report a usable internal-storage size.",
                recommendedAction = "Scan again. If this keeps happening, check storage in Android Settings.",
                settingsTarget = SettingsTarget.STORAGE,
            )
            return 0
        }
        val critical = freePercent < 10.0 || available < ONE_GB
        val warning = freePercent < 15.0 || available < TWO_GB
        val detail = "Internal storage is ${fmtPct(usedPercent)}% used: ${formatBytes(available)} free of ${formatBytes(total)} (${fmtPct(freePercent)}% free)."
        return when {
            critical -> {
                findings += SlowdownFinding(
                    id = "storage_critical",
                    severity = Severity.CRITICAL,
                    title = "Storage is critically low",
                    explanation = "$detail Android slows down when free space drops under about 10%, or under 1 GB, because apps and the system cannot write caches and updates.",
                    recommendedAction = "Free several gigabytes: delete unused apps, large videos, and downloads, then empty the trash in Files or Photos.",
                    settingsTarget = SettingsTarget.STORAGE,
                )
                40
            }
            warning -> {
                findings += SlowdownFinding(
                    id = "storage_warning",
                    severity = Severity.WARNING,
                    title = "Storage is getting low",
                    explanation = "$detail Free space under 15%, or under 2 GB, is a common reason phones start to lag.",
                    recommendedAction = "Clear unused apps, downloads, and cached media so free space stays comfortably above 15%.",
                    settingsTarget = SettingsTarget.STORAGE,
                )
                20
            }
            else -> 0
        }
    }

    private fun scoreRam(
        snapshot: DeviceSnapshot,
        total: Long,
        available: Long,
        availablePercent: Double,
        usedPercent: Double,
        findings: MutableList<SlowdownFinding>,
    ): Int {
        if (total <= 0L) {
            findings += SlowdownFinding(
                id = "ram_unknown",
                severity = Severity.INFO,
                title = "Memory could not be measured",
                explanation = "The phone did not report a usable RAM size.",
                recommendedAction = "Scan again in a moment.",
                settingsTarget = SettingsTarget.NONE,
            )
            return 0
        }
        val detail = "RAM is ${fmtPct(usedPercent)}% used: ${formatBytes(available)} available of ${formatBytes(total)}."
        val atThreshold = snapshot.ramThresholdBytes > 0L && available <= snapshot.ramThresholdBytes
        return when {
            snapshot.ramLowMemory -> {
                findings += SlowdownFinding(
                    id = "ram_low_memory",
                    severity = Severity.CRITICAL,
                    title = "Android reports low memory",
                    explanation = "$detail The system low-memory flag is on, which means Android is already under memory pressure and may be closing background apps.",
                    recommendedAction = "Close apps you are not using, and review recently active apps. Restarting the phone clears memory pressure until apps fill it again.",
                    settingsTarget = SettingsTarget.APP_INFO,
                    packageName = snapshot.topApps.firstOrNull()?.packageName,
                )
                30
            }
            atThreshold || availablePercent < 10.0 -> {
                findings += SlowdownFinding(
                    id = "ram_pressure",
                    severity = Severity.WARNING,
                    title = "Available memory is very low",
                    explanation = "$detail Available RAM is under 10% or at the system's low-memory threshold (${formatBytes(snapshot.ramThresholdBytes)}), so apps may reload instead of resuming.",
                    recommendedAction = "Close heavy apps you are not using. Check the recently active list and force-stop ones that stay busy in the background.",
                    settingsTarget = SettingsTarget.APP_INFO,
                    packageName = snapshot.topApps.firstOrNull()?.packageName,
                )
                18
            }
            availablePercent < 20.0 -> {
                findings += SlowdownFinding(
                    id = "ram_tight",
                    severity = Severity.WARNING,
                    title = "Memory is tight",
                    explanation = "$detail Less than 20% of RAM is available, which can make switching between apps feel slow.",
                    recommendedAction = "Close apps you are not using and see which recently active apps have been in the foreground the longest.",
                    settingsTarget = SettingsTarget.APP_INFO,
                    packageName = snapshot.topApps.firstOrNull()?.packageName,
                )
                12
            }
            else -> 0
        }
    }

    private fun scoreThermal(snapshot: DeviceSnapshot, findings: MutableList<SlowdownFinding>): Int {
        var penalty = 0
        when (snapshot.thermalLevel) {
            ThermalLevel.SEVERE, ThermalLevel.CRITICAL, ThermalLevel.EMERGENCY, ThermalLevel.SHUTDOWN -> {
                findings += SlowdownFinding(
                    id = "thermal_severe",
                    severity = Severity.CRITICAL,
                    title = "Phone is thermally throttling",
                    explanation = "Android thermal status is ${snapshot.thermalLevel}. At this level the system reduces CPU and GPU speed to cool down, which feels like lag.",
                    recommendedAction = "Stop heavy apps, unplug the charger if it is charging, and let the phone cool before using it hard again.",
                    settingsTarget = SettingsTarget.BATTERY,
                )
                penalty += 30
            }
            ThermalLevel.MODERATE -> {
                findings += SlowdownFinding(
                    id = "thermal_moderate",
                    severity = Severity.WARNING,
                    title = "Phone is warm enough to slow down",
                    explanation = "Android thermal status is MODERATE. The system may already be limiting performance to manage heat.",
                    recommendedAction = "Give the phone a few minutes to cool, and avoid charging while gaming or recording video.",
                    settingsTarget = SettingsTarget.BATTERY,
                )
                penalty += 18
            }
            ThermalLevel.LIGHT -> {
                findings += SlowdownFinding(
                    id = "thermal_light",
                    severity = Severity.INFO,
                    title = "Mild heat detected",
                    explanation = "Android thermal status is LIGHT. This is usually not enough to throttle, but heat can build from here.",
                    recommendedAction = "If the phone feels warm, pause heavy apps for a bit.",
                    settingsTarget = SettingsTarget.NONE,
                )
                penalty += 4
            }
            else -> Unit
        }

        val temp = snapshot.batteryTemperatureC
        if (temp != null) {
            val chargingNote = if (snapshot.charging) " The phone is charging, which adds heat." else ""
            when {
                temp >= 45.0 -> {
                    findings += SlowdownFinding(
                        id = "battery_hot",
                        severity = Severity.CRITICAL,
                        title = "Battery is very hot",
                        explanation = "Battery temperature is ${fmtTemp(temp)}°C.${chargingNote} High battery temperature often comes with thermal throttling.",
                        recommendedAction = "Unplug the charger, close heavy apps, and let the phone cool. Avoid leaving it in direct sun or a hot car.",
                        settingsTarget = SettingsTarget.BATTERY,
                    )
                    penalty += 18
                }
                temp >= 40.0 -> {
                    findings += SlowdownFinding(
                        id = "battery_warm",
                        severity = Severity.WARNING,
                        title = "Battery is warm",
                        explanation = "Battery temperature is ${fmtTemp(temp)}°C.${chargingNote} Warm batteries can lead the phone to reduce performance.",
                        recommendedAction = "Let the phone cool and avoid charging while using demanding apps.",
                        settingsTarget = SettingsTarget.BATTERY,
                    )
                    penalty += 10
                }
            }
        }
        return penalty
    }

    private fun scorePowerSave(snapshot: DeviceSnapshot, findings: MutableList<SlowdownFinding>): Int {
        if (!snapshot.powerSaveMode) return 0
        val level = snapshot.batteryPercent?.let { " Battery is at $it%." } ?: ""
        findings += SlowdownFinding(
            id = "power_save",
            severity = Severity.WARNING,
            title = "Battery Saver is on",
            explanation = "Power Saver mode is enabled.$level Android limits CPU speed and background work in this mode, which can make the phone feel slow even when storage and memory are fine.",
            recommendedAction = "If you do not need the extra battery life, turn Battery Saver off.",
            settingsTarget = SettingsTarget.BATTERY,
        )
        return 12
    }

    private fun scoreUsage(snapshot: DeviceSnapshot, findings: MutableList<SlowdownFinding>): Int {
        if (!snapshot.usageAccessGranted) {
            findings += SlowdownFinding(
                id = "usage_permission",
                severity = Severity.INFO,
                title = "Usage Access is off",
                explanation = "Android only shares which apps were recently active after you grant Usage Access. Without it, this scan cannot list heavy apps.",
                recommendedAction = "Open Usage Access settings, allow Slowdown Detector, then scan again.",
                settingsTarget = SettingsTarget.USAGE_ACCESS,
            )
            return 0
        }
        val top = snapshot.topApps.firstOrNull() ?: return 0
        val hours = top.foregroundMillis / 3_600_000.0
        if (hours < 3.0) return 0
        val memoryTight = snapshot.ramLowMemory || (snapshot.ramTotalBytes > 0 && snapshot.ramAvailableBytes.toDouble() / snapshot.ramTotalBytes < 0.20)
        findings += SlowdownFinding(
            id = "heavy_app",
            severity = if (memoryTight) Severity.WARNING else Severity.INFO,
            title = "${top.label} was in the foreground a long time",
            explanation = "${top.label} was in the foreground for ${fmtHours(hours)} hours in the last 24 hours." +
                if (memoryTight) " Memory is also tight, so a heavily used app is worth reviewing." else " Long foreground time does not prove the app is the cause, but it is the best place to look.",
            recommendedAction = "Open this app's info page to clear its cache or force-stop it if it is misbehaving.",
            settingsTarget = SettingsTarget.APP_INFO,
            packageName = top.packageName,
        )
        return if (memoryTight) 6 else 0
    }

    private fun scoreInstalledApps(snapshot: DeviceSnapshot, findings: MutableList<SlowdownFinding>): Int {
        val count = snapshot.installedUserAppCount
        return when {
            count >= 120 -> {
                findings += SlowdownFinding(
                    id = "many_apps",
                    severity = Severity.WARNING,
                    title = "A large number of apps are installed",
                    explanation = "$count user apps with a launcher icon are installed. Many apps can mean more background updates, sync, and storage use.",
                    recommendedAction = "Uninstall apps you no longer use, starting from Internal storage or each app's info page.",
                    settingsTarget = SettingsTarget.STORAGE,
                )
                8
            }
            count >= 60 -> {
                findings += SlowdownFinding(
                    id = "many_apps_info",
                    severity = Severity.INFO,
                    title = "Quite a few apps are installed",
                    explanation = "$count user apps with a launcher icon are installed. This is not a problem by itself, but unused apps can still use storage and run in the background.",
                    recommendedAction = "Consider removing apps you have not opened in a long time.",
                    settingsTarget = SettingsTarget.STORAGE,
                )
                2
            }
            else -> 0
        }
    }

    private fun statusFor(score: Int, findings: List<SlowdownFinding>): HealthStatus {
        val criticalCount = findings.count { it.severity == Severity.CRITICAL }
        if (criticalCount >= 2) return HealthStatus.CRITICAL_BOTTLENECK
        var status = when {
            score >= 80 -> HealthStatus.HEALTHY
            score >= 60 -> HealthStatus.MILD_SLOWDOWN
            score >= 40 -> HealthStatus.LIKELY_SLOWING_DOWN
            else -> HealthStatus.CRITICAL_BOTTLENECK
        }
        if (criticalCount == 1 && (status == HealthStatus.HEALTHY || status == HealthStatus.MILD_SLOWDOWN)) {
            status = HealthStatus.LIKELY_SLOWING_DOWN
        }
        return status
    }

    private fun thermalPhrase(snapshot: DeviceSnapshot): String {
        val thermal = snapshot.thermalLevel?.let { ", thermal status $it" } ?: ""
        val saver = if (snapshot.powerSaveMode) ", and Battery Saver is on" else ""
        return thermal + saver
    }

    private fun severityRank(severity: Severity): Int = when (severity) {
        Severity.CRITICAL -> 0
        Severity.WARNING -> 1
        Severity.INFO -> 2
    }

    companion object {
        const val ONE_GB: Long = 1024L * 1024L * 1024L
        const val TWO_GB: Long = 2L * ONE_GB

        fun percent(part: Long, total: Long): Double {
            if (total <= 0L) return 0.0
            return part.toDouble() * 100.0 / total.toDouble()
        }

        fun formatBytes(bytes: Long): String {
            val safe = max(0L, bytes)
            val gb = safe / (1024.0 * 1024.0 * 1024.0)
            return if (gb >= 1.0) {
                String.format(Locale.US, "%.1f GB", gb)
            } else {
                String.format(Locale.US, "%.0f MB", safe / (1024.0 * 1024.0))
            }
        }

        private fun fmtPct(value: Double): String = String.format(Locale.US, "%.1f", value)
        private fun fmtTemp(value: Double): String = String.format(Locale.US, "%.1f", value)
        private fun fmtHours(value: Double): String = String.format(Locale.US, "%.1f", value)
    }
}
