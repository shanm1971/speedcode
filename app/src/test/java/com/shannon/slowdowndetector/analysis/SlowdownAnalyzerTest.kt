package com.shannon.slowdowndetector.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlowdownAnalyzerTest {

    private val analyzer = SlowdownAnalyzer()
    private val gb = 1024L * 1024L * 1024L

    private fun healthy(
        storageTotal: Long = 128 * gb,
        storageAvailable: Long = 64 * gb,
        ramTotal: Long = 8 * gb,
        ramAvailable: Long = 4 * gb,
        ramLowMemory: Boolean = false,
        ramThreshold: Long = 512L * 1024L * 1024L,
        temperature: Double? = 31.0,
        batteryPercent: Int? = 80,
        charging: Boolean = false,
        powerSave: Boolean = false,
        thermal: ThermalLevel? = ThermalLevel.NONE,
        usageGranted: Boolean = true,
        topApps: List<AppUsage> = listOf(AppUsage("com.example.notes", "Notes", 20 * 60_000L)),
        installed: Int = 25,
    ) = DeviceSnapshot(
        storageTotalBytes = storageTotal,
        storageAvailableBytes = storageAvailable,
        ramTotalBytes = ramTotal,
        ramAvailableBytes = ramAvailable,
        ramLowMemory = ramLowMemory,
        ramThresholdBytes = ramThreshold,
        batteryTemperatureC = temperature,
        batteryPercent = batteryPercent,
        charging = charging,
        powerSaveMode = powerSave,
        thermalLevel = thermal,
        usageAccessGranted = usageGranted,
        topApps = topApps,
        installedUserAppCount = installed,
    )

    @Test
    fun healthyDeviceScoresHighAndHasNoWarnings() {
        val result = analyzer.analyze(healthy())
        assertEquals(100, result.score)
        assertEquals(HealthStatus.HEALTHY, result.status)
        assertEquals("Healthy", result.status.label)
        assertTrue(result.findings.none { it.severity == Severity.CRITICAL || it.severity == Severity.WARNING })
        assertTrue(result.findings.any { it.id == "no_bottleneck" })
        assertEquals(50.0, result.storageFreePercent, 0.01)
        assertEquals(50.0, result.ramAvailablePercent, 0.01)
    }

    @Test
    fun criticalLowStorageByPercent() {
        // 5% free of 128 GB is about 6.4 GB, so the percent rule is what trips.
        val result = analyzer.analyze(healthy(storageAvailable = (128 * gb * 5) / 100))
        val finding = result.findings.first { it.id == "storage_critical" }
        assertEquals(Severity.CRITICAL, finding.severity)
        assertEquals(SettingsTarget.STORAGE, finding.settingsTarget)
        assertTrue(finding.explanation.contains("free"))
        assertEquals(HealthStatus.LIKELY_SLOWING_DOWN, result.status)
        assertEquals(60, result.score)
    }

    @Test
    fun criticalLowStorageByAbsoluteFreeSpace() {
        // 800 MB free on a large disk is still under 1 GB.
        val result = analyzer.analyze(
            healthy(storageTotal = 256 * gb, storageAvailable = 800L * 1024L * 1024L),
        )
        assertTrue(result.findings.any { it.id == "storage_critical" && it.severity == Severity.CRITICAL })
    }

    @Test
    fun warningLowStorageUnderFifteenPercent() {
        val result = analyzer.analyze(healthy(storageAvailable = (128 * gb * 12) / 100))
        val finding = result.findings.first { it.id == "storage_warning" }
        assertEquals(Severity.WARNING, finding.severity)
        assertEquals(80, result.score)
        assertEquals(HealthStatus.HEALTHY, result.status)
    }

    @Test
    fun warningLowStorageUnderTwoGigabytes() {
        // 1.5 GB free of 16 GB is about 9.4%? Use 1.8 GB of 16 GB = 11.25% free:
        // above the 10% critical line, but under 2 GB, so this is the absolute warning.
        val result = analyzer.analyze(
            healthy(storageTotal = 16 * gb, storageAvailable = (18 * gb) / 10),
        )
        assertTrue(result.findings.any { it.id == "storage_warning" })
        assertFalse(result.findings.any { it.id == "storage_critical" })
    }

    @Test
    fun lowMemoryFlagIsCritical() {
        val result = analyzer.analyze(healthy(ramAvailable = 300L * 1024L * 1024L, ramLowMemory = true))
        val finding = result.findings.first { it.id == "ram_low_memory" }
        assertEquals(Severity.CRITICAL, finding.severity)
        assertTrue(finding.explanation.contains("low-memory flag"))
        assertEquals(70, result.score)
        assertEquals(HealthStatus.LIKELY_SLOWING_DOWN, result.status)
    }

    @Test
    fun lowAvailableRamIsWarning() {
        val result = analyzer.analyze(healthy(ramAvailable = (8 * gb * 8) / 100))
        assertTrue(result.findings.any { it.id == "ram_pressure" && it.severity == Severity.WARNING })
    }

    @Test
    fun thermalSevereIsCritical() {
        val result = analyzer.analyze(healthy(thermal = ThermalLevel.SEVERE))
        val finding = result.findings.first { it.id == "thermal_severe" }
        assertEquals(Severity.CRITICAL, finding.severity)
        assertEquals(SettingsTarget.BATTERY, finding.settingsTarget)
        assertTrue(finding.explanation.contains("SEVERE"))
        assertEquals(HealthStatus.LIKELY_SLOWING_DOWN, result.status)
    }

    @Test
    fun thermalModerateIsWarning() {
        val result = analyzer.analyze(healthy(thermal = ThermalLevel.MODERATE))
        assertTrue(result.findings.any { it.id == "thermal_moderate" && it.severity == Severity.WARNING })
        assertEquals(82, result.score)
    }

    @Test
    fun hotBatteryIsCritical() {
        val result = analyzer.analyze(healthy(temperature = 46.5, charging = true))
        val finding = result.findings.first { it.id == "battery_hot" }
        assertEquals(Severity.CRITICAL, finding.severity)
        assertTrue(finding.explanation.contains("46.5"))
        assertTrue(finding.explanation.contains("charging"))
    }

    @Test
    fun batterySaverIsWarning() {
        val result = analyzer.analyze(healthy(powerSave = true, batteryPercent = 18))
        val finding = result.findings.first { it.id == "power_save" }
        assertEquals(Severity.WARNING, finding.severity)
        assertEquals(SettingsTarget.BATTERY, finding.settingsTarget)
        assertTrue(finding.explanation.contains("Battery Saver") || finding.explanation.contains("Power Saver"))
        assertEquals(88, result.score)
        assertEquals(HealthStatus.HEALTHY, result.status)
    }

    @Test
    fun missingUsagePermissionIsInformational() {
        val result = analyzer.analyze(healthy(usageGranted = false, topApps = emptyList()))
        val finding = result.findings.first { it.id == "usage_permission" }
        assertEquals(Severity.INFO, finding.severity)
        assertEquals(SettingsTarget.USAGE_ACCESS, finding.settingsTarget)
        assertEquals(100, result.score)
        assertEquals(HealthStatus.HEALTHY, result.status)
    }

    @Test
    fun combinedBottlenecksAreCritical() {
        val result = analyzer.analyze(
            healthy(
                storageAvailable = gb / 2,
                ramAvailable = 200L * 1024L * 1024L,
                ramLowMemory = true,
                thermal = ThermalLevel.CRITICAL,
                powerSave = true,
                temperature = 47.0,
            ),
        )
        assertTrue(result.findings.count { it.severity == Severity.CRITICAL } >= 2)
        assertEquals(HealthStatus.CRITICAL_BOTTLENECK, result.status)
        assertTrue(result.score < 40)
        val severities = result.findings.map { it.severity }
        assertEquals(severities.sortedBy { it.ordinal }, severities)
    }

    @Test
    fun heavyForegroundAppIsListedWhenMemoryIsTight() {
        val result = analyzer.analyze(
            healthy(
                ramAvailable = gb,
                topApps = listOf(AppUsage("com.example.video", "Video", 5 * 3_600_000L)),
            ),
        )
        val finding = result.findings.first { it.id == "heavy_app" }
        assertEquals(Severity.WARNING, finding.severity)
        assertEquals("com.example.video", finding.packageName)
        assertEquals(SettingsTarget.APP_INFO, finding.settingsTarget)
    }

    @Test
    fun findingsAreOrderedBySeverity() {
        val result = analyzer.analyze(
            healthy(
                storageAvailable = (128 * gb * 12) / 100,
                powerSave = true,
                usageGranted = false,
                topApps = emptyList(),
            ),
        )
        val ranks = result.findings.map { it.severity.ordinal }
        assertEquals(ranks.sorted(), ranks)
        assertTrue(result.findings.any { it.id == "storage_warning" })
        assertTrue(result.findings.any { it.id == "power_save" })
        assertTrue(result.findings.any { it.id == "usage_permission" })
    }

    @Test
    fun thermalCodesMatchAndroid() {
        assertEquals(ThermalLevel.NONE, ThermalLevel.fromAndroid(0))
        assertEquals(ThermalLevel.LIGHT, ThermalLevel.fromAndroid(1))
        assertEquals(ThermalLevel.MODERATE, ThermalLevel.fromAndroid(2))
        assertEquals(ThermalLevel.SEVERE, ThermalLevel.fromAndroid(3))
        assertEquals(ThermalLevel.CRITICAL, ThermalLevel.fromAndroid(4))
        assertEquals(ThermalLevel.EMERGENCY, ThermalLevel.fromAndroid(5))
        assertEquals(ThermalLevel.SHUTDOWN, ThermalLevel.fromAndroid(6))
        assertEquals(ThermalLevel.UNKNOWN, ThermalLevel.fromAndroid(99))
    }
}
