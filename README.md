# Slowdown Detector

Slowdown Detector is an Android app that checks why a phone may feel slow. It reads live values from standard Android APIs. It does not need root, and it does not invent metrics.

Package: `com.shannon.slowdowndetector`

## What it checks

- **Storage pressure.** `StatFs` on the internal data partition: total, available, and used space, plus percent used. Free space under 15%, or under 2 GB, is a warning. Free space under 10%, or under 1 GB, is critical.
- **Memory pressure.** `ActivityManager.MemoryInfo`: total RAM, available RAM, the low-memory flag, and the low-memory threshold.
- **Heat and battery throttling.** The sticky `ACTION_BATTERY_CHANGED` broadcast gives battery temperature, level, and charging state. `PowerManager.isPowerSaveMode` shows whether Battery Saver is limiting performance. On Android 10 and newer, `PowerManager.getCurrentThermalStatus()` reports `NONE`, `LIGHT`, `MODERATE`, `SEVERE`, `CRITICAL`, and the more severe emergency states.
- **Recently active apps.** `UsageStatsManager` over the last 24 hours, but only after Usage Access is granted. The check uses `AppOpsManager` and `OPSTR_GET_USAGE_STATS`. If access is missing, the app shows a card that opens Usage Access settings. Each listed app has a button that opens its Android App Info page, where you can clear cache or force-stop it.
- **Installed user apps.** Counts launchable apps that are not plain system apps.

`SlowdownAnalyzer` is plain Kotlin with no Android imports. It turns those readings into a health score from 0 to 100, a status (`Healthy`, `Mild Slowdown`, `Likely Slowing Down`, or `Critical Bottleneck`), and a prioritized list of findings. Each finding has a severity, a plain-English explanation that uses the measured numbers, and a recommended action.

This is a snapshot of current conditions, not a benchmark and not a guarantee of the cause.

## Download the APK from GitHub Actions

You do not need Android Studio to install the app.

1. Open the repository on GitHub and go to the **Actions** tab.
2. Open the latest **Build debug APK** run that finished successfully.
3. Under **Artifacts**, download **slowdown-detector-debug-apk**.
4. Unzip it to get `app-debug.apk`.
5. Copy the APK to the phone and open it. Allow installs from that source if Android asks.

The workflow runs `./gradlew testDebugUnitTest assembleDebug` on every push to `main`.

## Build in Android Studio

1. Open this folder in Android Studio.
2. Let Gradle sync. Use JDK 17.
3. Run the app on a phone or emulator, or use **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

From a terminal with JDK 17 and the Android SDK installed:

```bash
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Enable Usage Access

Per-app foreground time is protected by Android.

1. In Slowdown Detector, tap **Open Usage Access** on the Top active apps card, or open Android **Settings > Apps > Special app access > Usage access**.
2. Select **Slowdown Detector** and turn **Allow usage access** on.
3. Return to the app and tap **Scan Now**.

Without that permission, storage, memory, battery, and thermal checks still run. Only the recent-app list is unavailable.

## Requirements

- Android 8.0 (API 26) or newer
- Target SDK 35
- JDK 17
