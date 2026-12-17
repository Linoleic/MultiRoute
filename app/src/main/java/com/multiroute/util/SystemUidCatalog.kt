package com.multiroute.util

import androidx.annotation.StringRes
import com.multiroute.R

data class SystemUidInfo(
    val uid: Int,
    val posixName: String,
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int,
    val isMultiProcessShared: Boolean
)

/**
 * Authoritative mapping of AOSP `android_filesystem_config.h` fixed system UIDs and
 * `android.net.TrafficStats` pseudo-UIDs. OEM-specific UIDs (e.g. 6xxx/9xxx) are intentionally
 * omitted and resolved dynamically via PackageManager or live process probing.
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
            isMultiProcessShared = false
        ),
        SystemUidInfo(
            uid = 1020,
            posixName = "mdnsr",
            titleRes = R.string.sys_uid_1020_title,
            descriptionRes = R.string.sys_uid_1020_desc,
            isMultiProcessShared = false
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
            isMultiProcessShared = false
        ),
        SystemUidInfo(
            uid = 1051,
            posixName = "netd",
            titleRes = R.string.sys_uid_1051_title,
            descriptionRes = R.string.sys_uid_1051_desc,
            isMultiProcessShared = false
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
            isMultiProcessShared = false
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
}
