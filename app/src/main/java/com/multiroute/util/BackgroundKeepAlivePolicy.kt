package com.multiroute.util

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.multiroute.hook.MultiVpnPolicy

enum class OemBackgroundGuide {
    COLOROS,
    HYPEROS,
    ORIGINOS,
    GENERIC
}

data class BackgroundKeepAliveStatus(
    val ignoringBatteryOptimizations: Boolean,
    val backgroundRestricted: Boolean,
    val oemGuide: OemBackgroundGuide
) {
    val needsAttention: Boolean
        get() = !ignoringBatteryOptimizations || backgroundRestricted
}

/**
 * Inspects Android battery-optimization / background-restriction state and provides
 * OEM-specific guidance plus safe root whitelist commands to keep background rule syncs alive.
 */
object BackgroundKeepAlivePolicy {

    fun detectOemGuide(
        manufacturer: String?,
        brand: String?,
        oplusProp: String? = null,
        miuiProp: String? = null,
        vivoProp: String? = null
    ): OemBackgroundGuide {
        val m = manufacturer?.lowercase().orEmpty()
        val b = brand?.lowercase().orEmpty()
        return when {
            !oplusProp.isNullOrBlank() ||
                m.contains("oppo") || m.contains("oneplus") || m.contains("realme") ||
                b.contains("oppo") || b.contains("oneplus") || b.contains("realme") -> OemBackgroundGuide.COLOROS
            !miuiProp.isNullOrBlank() ||
                m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") ||
                b.contains("xiaomi") || b.contains("redmi") || b.contains("poco") -> OemBackgroundGuide.HYPEROS
            !vivoProp.isNullOrBlank() ||
                m.contains("vivo") || m.contains("iqoo") ||
                b.contains("vivo") || b.contains("iqoo") -> OemBackgroundGuide.ORIGINOS
            else -> OemBackgroundGuide.GENERIC
        }
    }

    fun parseDeviceIdleWhitelistContains(outputLines: List<String>, packageName: String): Boolean {
        if (packageName.isBlank()) return false
        return outputLines.any { raw ->
            val parts = raw.trim().split(',')
            parts.getOrNull(1)?.trim() == packageName
        }
    }

    fun parseProcessCgroupSummary(lines: List<String>): String {
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return ""
        val selected = mutableListOf<String>()
        for (line in cleaned) {
            val parts = line.split(':', limit = 3)
            if (parts.size != 3) continue
            val id = parts[0]
            val controller = parts[1]
            val path = parts[2]
            val isInteresting = controller == "freezer" || controller == "cpuset" || (id == "0" && controller.isEmpty())
            if (isInteresting) {
                val label = controller.ifEmpty { "cgroup2" }
                selected += "$label:$path"
            }
        }
        return (if (selected.isNotEmpty()) selected else cleaned.take(3)).joinToString(" · ")
    }

    fun buildWhitelistCommands(packageName: String): String? {
        if (!MultiVpnPolicy.isValidPackageName(packageName)) return null
        return "/system/bin/dumpsys deviceidle whitelist +$packageName; " +
            "/system/bin/cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow"
    }

    fun inspect(context: Context): BackgroundKeepAliveStatus {
        val pkg = context.packageName
        val ignoring = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(pkg) == true
        }.getOrDefault(false)
        val restricted = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.isBackgroundRestricted == true
        }.getOrDefault(false)
        val guide = detectOemGuide(
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
            oplusProp = readSystemProperty("ro.build.version.oplusrom"),
            miuiProp = readSystemProperty("ro.miui.ui.version.name"),
            vivoProp = readSystemProperty("ro.vivo.os.version")
        )
        return BackgroundKeepAliveStatus(
            ignoringBatteryOptimizations = ignoring,
            backgroundRestricted = restricted,
            oemGuide = guide
        )
    }

    fun buildAppDetailsIntent(packageName: String): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun readSystemProperty(name: String): String? = runCatching {
        val sp = Class.forName("android.os.SystemProperties")
        sp.getMethod("get", String::class.java, String::class.java)
            .invoke(null, name, "") as? String
    }.getOrNull()?.takeIf { it.isNotBlank() }
}
