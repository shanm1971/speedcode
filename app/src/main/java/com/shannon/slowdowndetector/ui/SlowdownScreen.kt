package com.shannon.slowdowndetector.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shannon.slowdowndetector.analysis.AnalysisResult
import com.shannon.slowdowndetector.analysis.AppUsage
import com.shannon.slowdowndetector.analysis.DeviceSnapshot
import com.shannon.slowdowndetector.analysis.HealthStatus
import com.shannon.slowdowndetector.analysis.SettingsTarget
import com.shannon.slowdowndetector.analysis.Severity
import com.shannon.slowdowndetector.analysis.SlowdownAnalyzer
import com.shannon.slowdowndetector.analysis.SlowdownFinding
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlowdownApp(viewModel: ScanViewModel = viewModel()) {
    val state = viewModel.state
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        var skipFirstResume = true
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (skipFirstResume) {
                    skipFirstResume = false
                } else {
                    viewModel.scan()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Slowdown Detector") })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Checks storage, memory, heat, Battery Saver, and recently active apps using this phone's own readings.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(
                onClick = { viewModel.scan() },
                enabled = !state.scanning,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (state.scanning) "Scanning…" else "Scan Now")
            }
            if (state.scanning && state.result == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Reading this phone…")
                }
            }
            state.error?.let {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(it, modifier = Modifier.padding(16.dp))
                }
            }
            val result = state.result
            val snapshot = state.snapshot
            if (result != null && snapshot != null) {
                StatusCard(result, state.scannedAtMillis)
                FindingsSection(result.findings)
                StorageCard(snapshot, result)
                RamCard(snapshot, result)
                BatteryCard(snapshot)
                AppsCard(snapshot)
                Text(
                    "Installed user apps with a launcher icon: ${snapshot.installedUserAppCount}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun StatusCard(result: AnalysisResult, scannedAt: Long?) {
    val color = when (result.status) {
        HealthStatus.HEALTHY -> Color(0xFF1E7A46)
        HealthStatus.MILD_SLOWDOWN -> Color(0xFF8A6A00)
        HealthStatus.LIKELY_SLOWING_DOWN -> Color(0xFFB85C00)
        HealthStatus.CRITICAL_BOTTLENECK -> Color(0xFF9B2C2C)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Overall status", style = MaterialTheme.typography.labelLarge)
            Text(result.status.label, style = MaterialTheme.typography.headlineMedium, color = color, fontWeight = FontWeight.Bold)
            Text("Health score ${result.score} / 100", style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = { result.score / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = color,
            )
            scannedAt?.let {
                Text(
                    "Last scan " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun FindingsSection(findings: List<SlowdownFinding>) {
    val context = LocalContext.current
    Text("Findings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    findings.forEach { finding ->
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    finding.severity.name,
                    color = severityColor(finding.severity),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(finding.title, style = MaterialTheme.typography.titleMedium)
                Text(finding.explanation, style = MaterialTheme.typography.bodyMedium)
                Text("What to do: ${finding.recommendedAction}", style = MaterialTheme.typography.bodyMedium)
                val label = SettingsLauncher.label(finding.settingsTarget)
                if (label != null) {
                    OutlinedButton(onClick = {
                        SettingsLauncher.open(context, finding.settingsTarget, finding.packageName)
                    }) {
                        Text(label)
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageCard(snapshot: DeviceSnapshot, result: AnalysisResult) {
    MetricCard("Storage") {
        MetricRow("Total", SlowdownAnalyzer.formatBytes(snapshot.storageTotalBytes))
        MetricRow("Available", SlowdownAnalyzer.formatBytes(snapshot.storageAvailableBytes))
        MetricRow("Used space", SlowdownAnalyzer.formatBytes(result.storageUsedBytes))
        MetricRow("Used percent", pct(result.storageUsedPercent))
        MetricRow("Free", pct(result.storageFreePercent))
    }
}

@Composable
private fun RamCard(snapshot: DeviceSnapshot, result: AnalysisResult) {
    MetricCard("Memory (RAM)") {
        MetricRow("Total", SlowdownAnalyzer.formatBytes(snapshot.ramTotalBytes))
        MetricRow("Available", SlowdownAnalyzer.formatBytes(snapshot.ramAvailableBytes))
        MetricRow("Used", pct(result.ramUsedPercent))
        MetricRow("Low-memory flag", if (snapshot.ramLowMemory) "On" else "Off")
        MetricRow("Low-memory threshold", SlowdownAnalyzer.formatBytes(snapshot.ramThresholdBytes))
    }
}

@Composable
private fun BatteryCard(snapshot: DeviceSnapshot) {
    MetricCard("Battery and heat") {
        MetricRow("Battery level", snapshot.batteryPercent?.let { "$it%" } ?: "Unavailable")
        MetricRow(
            "Battery temperature",
            snapshot.batteryTemperatureC?.let { String.format(Locale.US, "%.1f °C", it) } ?: "Unavailable",
        )
        MetricRow("Charging", if (snapshot.charging) "Yes" else "No")
        MetricRow("Battery Saver", if (snapshot.powerSaveMode) "On" else "Off")
        MetricRow(
            "Thermal status",
            snapshot.thermalLevel?.name ?: "Unavailable before Android 10",
        )
    }
}

@Composable
private fun AppsCard(snapshot: DeviceSnapshot) {
    val context = LocalContext.current
    MetricCard("Top active apps (last 24 hours)") {
        if (!snapshot.usageAccessGranted) {
            Text("Usage Access is not granted, so Android will not share per-app foreground time.")
            Spacer(Modifier.height(8.dp))
            Button(onClick = { SettingsLauncher.open(context, SettingsTarget.USAGE_ACCESS) }) {
                Text("Open Usage Access")
            }
        } else if (snapshot.topApps.isEmpty()) {
            Text("Usage Access is on, but no user app reported foreground time in the last 24 hours.")
        } else {
            snapshot.topApps.forEach { app ->
                AppRow(app)
            }
        }
    }
}

@Composable
private fun AppRow(app: AppUsage) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(app.label, fontWeight = FontWeight.SemiBold)
        Text(app.packageName, style = MaterialTheme.typography.bodySmall)
        Text("Foreground time: ${formatDuration(app.foregroundMillis)}")
        OutlinedButton(onClick = {
            SettingsLauncher.open(context, SettingsTarget.APP_INFO, app.packageName)
        }) {
            Text("Open app info")
        }
    }
}

@Composable
private fun MetricCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

private fun severityColor(severity: Severity): Color = when (severity) {
    Severity.CRITICAL -> Color(0xFF9B2C2C)
    Severity.WARNING -> Color(0xFFB85C00)
    Severity.INFO -> Color(0xFF1B4F72)
}

private fun pct(value: Double): String = String.format(Locale.US, "%.1f%%", value)

private fun formatDuration(millis: Long): String {
    val hours = TimeUnit.MILLISECONDS.toHours(millis)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(millis) % 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
}
