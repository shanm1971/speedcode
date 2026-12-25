package com.shannon.slowdowndetector.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.shannon.slowdowndetector.analysis.SettingsTarget

object SettingsLauncher {
    fun open(context: Context, target: SettingsTarget, packageName: String? = null) {
        val intent = when (target) {
            SettingsTarget.STORAGE -> Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            SettingsTarget.BATTERY -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            SettingsTarget.USAGE_ACCESS -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            SettingsTarget.APP_INFO -> {
                if (packageName.isNullOrBlank()) {
                    Intent(Settings.ACTION_APPLICATION_SETTINGS)
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", packageName, null)
                    }
                }
            }
            SettingsTarget.NONE -> return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(fallback)
            } catch (_: ActivityNotFoundException) {
                // Nothing else to open.
            }
        }
    }

    fun label(target: SettingsTarget): String? = when (target) {
        SettingsTarget.STORAGE -> "Open storage settings"
        SettingsTarget.BATTERY -> "Open battery settings"
        SettingsTarget.USAGE_ACCESS -> "Open Usage Access"
        SettingsTarget.APP_INFO -> "Open app info"
        SettingsTarget.NONE -> null
    }
}
