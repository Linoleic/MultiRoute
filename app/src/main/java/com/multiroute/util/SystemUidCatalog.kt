package com.multiroute.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import com.multiroute.R
import java.util.Locale

data class SystemUidInfo(
    val uid: Int,
    val posixName: String,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
    val isMultiProcessShared: Boolean,
    val fixedProcessName: String? = null
)

data class StaticUidPackage(
    val packageName: String,
    val appLabel: String?,
    val hasInternetPermission: Boolean
)

data class StaticUidAttribution(
    val uid: Int,
    val systemInfo: SystemUidInfo?,
    val totalPackageCount: Int,
    val internetPackages: List<StaticUidPackage>
)

/**
 * Authoritative mapping of AOSP `android_filesystem_config.h` fixed system UIDs and
 * `android.net.TrafficStats` pseudo-UIDs, plus deterministic static `PackageManager`
 * attribution (no live `ps` / `ss` probing).
 */
object SystemUidCatalog {
    private val entries: Map<Int, SystemUidInfo> = listOf(
        SystemUidInfo(
            uid = 0,
            posixName = "root",
            titleRes = R.string.sys_uid_0_title,
            descriptionRes = R.string.sys_uid_0_desc,
            isMultiProcessShared = true
        ),
        SystemUidInfo(
            uid = 1000,
            posixName = "system",
            titleRes = R.string.sys_uid_1000_title,
            descriptionRes = R.string.sys_uid_1000_desc,
            isMultiProcessShared = true
        ),
        SystemUidInfo(
            uid = 1001,
            posixName = "radio",
            titleRes = R.string.sys_uid_1001_title,
            descriptionRes = R.string.sys_uid_1001_desc,
            isMultiProcessShared = true
        ),
        SystemUidInfo(
            uid = 1002,
            posixName = "bluetooth",
            titleRes = R.string.sys_uid_1002_title,
            descriptionRes = R.string.sys_uid_1002_desc,
            isMultiProcessShared = true
        ),
        SystemUidInfo(
            uid = 1010,
            posixName = "wifi",
            titleRes = R.string.sys_uid_1010_title,
            descriptionRes = R.string.sys_uid_1010_desc,
            isMultiProcessShared = false
        ),
        SystemUidInfo(
            uid = 1014,
            posixName = "dhcp",
            titleRes = R.string.sys_uid_1014_title,
            descriptionRes = R.string.sys_uid_1014_desc,
            isMultiProcessShared = false,
            fixedProcessName = "dhcp"
        ),
        SystemUidInfo(
            uid = 1020,
            posixName = "mdnsr",
            titleRes = R.string.sys_uid_1020_title,
            descriptionRes = R.string.sys_uid_1020_desc,
            isMultiProcessShared = false,
            fixedProcessName = "mdnsd"
        ),
        SystemUidInfo(
            uid = 1021,
            posixName = "gps",
            titleRes = R.string.sys_uid_1021_title,
            descriptionRes = R.string.sys_uid_1021_desc,
            isMultiProcessShared = true
        ),
        SystemUidInfo(
            uid = 1027,
            posixName = "nfc",
            titleRes = R.string.sys_uid_1027_title,
            descriptionRes = R.string.sys_uid_1027_desc,
            isMultiProcessShared = false
        ),
        SystemUidInfo(
            uid = 1029,
            posixName = "clat",
            titleRes = R.string.sys_uid_1029_title,
            descriptionRes = R.string.sys_uid_1029_desc,
            isMultiProcessShared = false,
            fixedProcessName = "clatd"
        ),
        SystemUidInfo(
            uid = 1051,
            posixName = "netd",
            titleRes = R.string.sys_uid_1051_title,
            descriptionRes = R.string.sys_uid_1051_desc,
            isMultiProcessShared = false,
            fixedProcessName = "netd"
        ),
        SystemUidInfo(
            uid = 1068,
            posixName = "secure_element",
            titleRes = R.string.sys_uid_1068_title,
            descriptionRes = R.string.sys_uid_1068_desc,
            isMultiProcessShared = false
        ),
        SystemUidInfo(
            uid = 1073,
            posixName = "network_stack",
            titleRes = R.string.sys_uid_1073_title,
            descriptionRes = R.string.sys_uid_1073_desc,
            isMultiProcessShared = false,
            fixedProcessName = "NetworkStack"
        ),
        SystemUidInfo(
            uid = 2000,
            posixName = "shell",
            titleRes = R.string.sys_uid_2000_title,
            descriptionRes = R.string.sys_uid_2000_desc,
            isMultiProcessShared = true
        ),
        SystemUidInfo(
            uid = 9999,
            posixName = "nobody",
            titleRes = R.string.sys_uid_9999_title,
            descriptionRes = R.string.sys_uid_9999_desc,
            isMultiProcessShared = true
        ),
        SystemUidInfo(
            uid = -4,
            posixName = "removed",
            titleRes = R.string.sys_uid_neg4_title,
            descriptionRes = R.string.sys_uid_neg4_desc,
            isMultiProcessShared = true
        ),
        SystemUidInfo(
            uid = -5,
            posixName = "tethering",
            titleRes = R.string.sys_uid_neg5_title,
            descriptionRes = R.string.sys_uid_neg5_desc,
            isMultiProcessShared = true
        )
    ).associateBy { it.uid }

    fun find(uid: Int): SystemUidInfo? = entries[uid]

    fun isSystemOrSpecialUid(uid: Int): Boolean = uid < 10000

    internal fun filterAndSortInternetPackages(packages: List<StaticUidPackage>): List<StaticUidPackage> {
        val seen = HashSet<String>()
        return packages.asSequence()
            .filter { it.hasInternetPermission && it.packageName.isNotBlank() && seen.add(it.packageName) }
            .sortedWith(
                compareBy<StaticUidPackage>(
                    { (it.appLabel?.takeIf { lbl -> lbl.isNotBlank() } ?: it.packageName).lowercase(Locale.ROOT) },
                    { it.packageName.lowercase(Locale.ROOT) }
                )
            )
            .toList()
    }

    fun resolveStaticAttribution(context: Context, uid: Int): StaticUidAttribution {
        val sysInfo = find(uid)
        if (uid < 0) {
            return StaticUidAttribution(
                uid = uid,
                systemInfo = sysInfo,
                totalPackageCount = 0,
                internetPackages = emptyList()
            )
        }
        val pm = context.packageManager
        val pkgs = runCatching { pm.getPackagesForUid(uid)?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .filter { it.isNotBlank() }
            .distinct()

        val rawPackages = pkgs.map { pkg ->
            val hasInternet = runCatching {
                @Suppress("DEPRECATION")
                val pkgInfo = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
                pkgInfo.requestedPermissions?.contains(Manifest.permission.INTERNET) == true
            }.getOrDefault(false)

            val label = runCatching {
                val ai = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(ai).toString()
            }.getOrNull()?.takeIf { it.isNotBlank() && it != pkg }

            StaticUidPackage(
                packageName = pkg,
                appLabel = label,
                hasInternetPermission = hasInternet
            )
        }

        return StaticUidAttribution(
            uid = uid,
            systemInfo = sysInfo,
            totalPackageCount = pkgs.size,
            internetPackages = filterAndSortInternetPackages(rawPackages)
        )
    }
}
