package com.multiroute.util

/**
 * Parsing and evaluation of the LSPosed module state beacon.
 *
 * Why a beacon instead of the old marker file: a plain "module is loaded" marker cannot tell
 *
 *  * whether the hooks were actually installed (the marker was written *before* hooking), nor
 *  * whether system_server is still executing an **older module build** after an APK update
 *    (LSPosed cannot hot-reload a System Framework scoped module, so the app and the running hook
 *    code can silently diverge - that is precisely the trap this detects).
 *
 * The module (running inside system_server) therefore publishes a compact beacon and the app parses
 * it. The beacon is deliberately self-describing:
 *
 * ```
 * v=1;pid=3278;ver=5;bid=762e60d;boot=123456;ts=1791015204730;cs=3;slave=3;dual=1;stage=ready
 * ```
 *
 * `ver` / `bid` are the version code and source fingerprint **compiled into the loaded module code**
 * (not read back from the installed APK), which is what makes the version-skew detection sound.
 *
 * This file has no Android dependencies on purpose, so the decision logic stays unit-testable.
 */
object ModuleStateParser {

    /** Settings.Global key holding the beacon; readable by any app without permissions or root. */
    const val STATE_KEY = "multiroute_module_state"

    /**
     * System property holding a compact form of the beacon. Readable by any process without root,
     * permissions or a ContentResolver; the value must stay below the ~92 byte property limit, hence
     * the abbreviated keys and the boot time expressed in seconds.
     */
    const val STATE_PROPERTY = "sys.multiroute.state"

    /** Root-readable marker file kept for compatibility and for the no-settings fallback. */
    const val MARKER_PATH = "/data/system/multiroute_active"

    /**
     * Broadcast the app sends when the screen-off keep-alive switch changes, so the running module can
     * install the Xiaomi dual-Wi-Fi hooks immediately instead of waiting for the next boot. The module
     * re-checks the persistent flag when it arrives, so a stray broadcast cannot enable anything by itself.
     */
    const val ACTION_KEEPALIVE_CHANGED = "com.multiroute.ACTION_KEEPALIVE_CHANGED"
    const val ACTION_ROUTES_CHANGED = "com.multiroute.ACTION_ROUTES_CHANGED"
    const val ACTION_MULTI_VPN_CHANGED = "com.multiroute.ACTION_MULTI_VPN_CHANGED"
    const val ACTION_VPN_HIDE_CHANGED = "com.multiroute.ACTION_VPN_HIDE_CHANGED"

    /** Broadcast dispatched to system_server to initiate secondary Wi-Fi connection via SlaveWifiService. */
    const val ACTION_CONNECT_SLAVE_WIFI = "com.multiroute.ACTION_CONNECT_SLAVE_WIFI"

    /** Broadcast dispatched to system_server to disconnect secondary Wi-Fi via SlaveWifiService. */
    const val ACTION_DISCONNECT_SLAVE_WIFI = "com.multiroute.ACTION_DISCONNECT_SLAVE_WIFI"

    /** Broadcast dispatched to system_server to sync wireless ADB auto-start trigger config. */
    const val ACTION_ADB_TRIGGER_CHANGED = "com.multiroute.ACTION_ADB_TRIGGER_CHANGED"

    const val EXTRA_NET_ID = "netId"
    const val EXTRA_BSSID = "bssid"
    const val EXTRA_ADB_RESTORE_ON_BOOT = "adbRestoreOnBoot"
    const val EXTRA_ADB_AUTO_ON_WIFI = "adbAutoOnWifi"
    const val EXTRA_ADB_TAKE_OVER_SYSTEM = "adbTakeOverSystem"
    const val EXTRA_ADB_TRUSTED_SSIDS = "adbTrustedSsids"

    const val FORMAT_VERSION = 1

    private const val NO_PROC_SENTINEL = "__NO_PROC__"

    /** Parses the structured beacon; returns null when [raw] is absent or not a valid beacon. */
    fun parseBeacon(raw: String?): ModuleBeacon? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || !text.contains('=')) return null

        val fields = mutableMapOf<String, String>()
        var bareFormatVersion: Int? = null
        for ((index, part) in text.split(';').withIndex()) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue
            val idx = trimmed.indexOf('=')
            if (idx <= 0) {
                // Tolerate the compact leading token form ("v1;pid=..") in addition to "v=1".
                if (index == 0 && trimmed.length in 2..3 && trimmed[0] == 'v') {
                    bareFormatVersion = trimmed.substring(1).toIntOrNull()
                }
                continue
            }
            fields[trimmed.substring(0, idx)] = trimmed.substring(idx + 1)
        }

        val version = fields["v"]?.toIntOrNull() ?: bareFormatVersion ?: return null
        if (version <= 0 || version > FORMAT_VERSION) return null

        val pid = (fields["pid"] ?: fields["p"])?.toIntOrNull() ?: return null
        if (pid <= 0) return null

        return ModuleBeacon(
            formatVersion = version,
            systemServerPid = pid,
            moduleVersionCode = fields["ver"]?.toLongOrNull() ?: 0L,
            buildId = fields["bid"] ?: fields["b"] ?: "",
            // Full beacons carry epoch-independent milliseconds; the compact form carries seconds.
            bootElapsedMs = fields["boot"]?.toLongOrNull()
                ?: fields["bos"]?.toLongOrNull()?.times(1000L)
                ?: 0L,
            writtenAtMs = fields["ts"]?.toLongOrNull() ?: 0L,
            connectivityHooks = fields["cs"]?.toIntOrNull() ?: 0,
            slaveWifiHooks = (fields["slave"] ?: fields["s"])?.toIntOrNull() ?: 0,
            dualStaHooks = (fields["dual"] ?: fields["d"])?.toIntOrNull() ?: 0,
            stage = fields["stage"] ?: fields["st"] ?: "unknown",
            vpnUidHooks = (fields["vpnuid"] ?: fields["vu"])?.toIntOrNull() ?: -1,
            multiVpnHooks = (fields["mvpn"] ?: fields["mv"])?.toIntOrNull() ?: -1,
            vpnHideHooks = (fields["vpnhide"] ?: fields["vh"])?.toIntOrNull() ?: -1
        )
    }

    /**
     * Parses the legacy marker format `"<pid>:<timestamp>"` written by older module builds.
     * Returns the recorded PID, or null when the text is not a legacy marker.
     */
    fun parseLegacyMarkerPid(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.contains('=')) return null
        val pid = text.substringBefore(':').toIntOrNull() ?: return null
        return if (pid > 0) pid else null
    }

    /** Builds the beacon string; kept here so module and app share one definition of the format. */
    fun buildBeacon(
        pid: Int,
        moduleVersionCode: Long,
        buildId: String,
        bootElapsedMs: Long,
        writtenAtMs: Long,
        connectivityHooks: Int,
        slaveWifiHooks: Int,
        dualStaHooks: Int,
        stage: String,
        vpnUidHooks: Int = -1,
        multiVpnHooks: Int = -1,
        vpnHideHooks: Int = -1
    ): String = "v=$FORMAT_VERSION" +
            ";pid=$pid" +
            ";ver=$moduleVersionCode" +
            ";bid=$buildId" +
            ";boot=$bootElapsedMs" +
            ";ts=$writtenAtMs" +
            ";cs=$connectivityHooks" +
            ";slave=$slaveWifiHooks" +
            ";dual=$dualStaHooks" +
            ";stage=$stage" +
            (if (vpnUidHooks >= 0) ";vpnuid=$vpnUidHooks" else "") +
            (if (multiVpnHooks >= 0) ";mvpn=$multiVpnHooks" else "") +
            (if (vpnHideHooks >= 0) ";vpnhide=$vpnHideHooks" else "")

    internal fun noProcessSentinel(): String = NO_PROC_SENTINEL

    /**
     * Compact variant for the `sys.multiroute.*` property channel (value must stay under ~92 bytes).
     * Parsed by the same [parseBeacon] through the abbreviated key aliases.
     */
    fun buildCompactBeacon(
        pid: Int,
        moduleVersionCode: Long,
        buildId: String,
        bootElapsedMs: Long,
        connectivityHooks: Int,
        slaveWifiHooks: Int,
        dualStaHooks: Int,
        stage: String,
        vpnUidHooks: Int = -1,
        multiVpnHooks: Int = -1,
        vpnHideHooks: Int = -1
    ): String = "v=$FORMAT_VERSION" +
            ";p=$pid" +
            ";ver=$moduleVersionCode" +
            ";b=$buildId" +
            ";bos=${bootElapsedMs / 1000L}" +
            ";cs=$connectivityHooks" +
            ";s=$slaveWifiHooks" +
            ";d=$dualStaHooks" +
            ";st=$stage" +
            (if (vpnUidHooks >= 0) ";vu=$vpnUidHooks" else "") +
            (if (multiVpnHooks >= 0) ";mv=$multiVpnHooks" else "") +
            (if (vpnHideHooks >= 0) ";vh=$vpnHideHooks" else "")
}

/** Structured state published by the module running inside system_server. */
data class ModuleBeacon(
    val formatVersion: Int,
    val systemServerPid: Int,
    /** Version code compiled into the *loaded* module code (0 when unknown). */
    val moduleVersionCode: Long,
    /** Source fingerprint compiled into the *loaded* module code, e.g. `762e60d` or `762e60d-dirty`. */
    val buildId: String,
    /** `SystemClock.elapsedRealtime()` when the beacon was written (i.e. time since device boot). */
    val bootElapsedMs: Long,
    val writtenAtMs: Long,
    val connectivityHooks: Int,
    val slaveWifiHooks: Int,
    val dualStaHooks: Int,
    /** `loaded` while starting up, `hooks` after hook installation, `ready` for the final state. */
    val stage: String,
    /** Number of hooks installed by `VpnUidRoutingHook`, or -1 when omitted by older beacons. */
    val vpnUidHooks: Int = -1,
    /** Number of hooks installed by `MultiVpnHook`, or -1 when omitted by older beacons. */
    val multiVpnHooks: Int = -1,
    /** Number of hooks installed by `VpnHideHook`, or -1 when omitted by older beacons. */
    val vpnHideHooks: Int = -1
) {
    val totalHooks: Int get() = connectivityHooks + slaveWifiHooks + dualStaHooks
}

enum class ModuleStatus {
    /** No beacon, marker or property at all: module not enabled / not injected. */
    NOT_ACTIVE,

    /** Loaded, but only a legacy marker is available: hook state cannot be verified. */
    LEGACY_UNVERIFIED,

    /** Loaded, hooks installed, loaded build matches the installed APK. */
    ACTIVE,

    /** Loaded, but the ConnectivityService hooks are not installed: app-visible state is untouched. */
    PARTIAL,

    /** system_server still runs an older module build: hook changes need a soft reboot. */
    OUTDATED,

    /** The recorded owner process is gone or is no longer system_server (stale record). */
    STALE
}

data class ModuleState(
    val status: ModuleStatus,
    val beacon: ModuleBeacon? = null,
    /** Resource id of the translated detail, or 0 when only [detail] is available. */
    val detailRes: Int = 0,
    val detailArgs: List<Any> = emptyList()
) {
    /** The detail as it should be shown, in the app language whenever a resource was supplied. */
    fun detailLabel(context: android.content.Context): String =
        if (detailRes == 0) "" else context.getString(detailRes, *detailArgs.toTypedArray())
    /** True whenever the module code is (or was) present inside system_server. */
    val isLoadedInSystemServer: Boolean
        get() = status != ModuleStatus.NOT_ACTIVE

    /** True only when hook installation was positively verified. */
    val isFullyOperational: Boolean
        get() = status == ModuleStatus.ACTIVE
}

/**
 * Pure decision logic: maps observable inputs to a precise [ModuleStatus].
 * Kept free of Android APIs so every branch is unit-testable.
 */
object ModuleStateEvaluator {

    /** A beacon written on a "later" boot than the current one is considered stale. */
    const val BOOT_SKEW_TOLERANCE_MS = 60_000L

    data class Inputs(
        val beacon: ModuleBeacon?,
        val legacyMarkerPid: Int?,
        val installedVersionCode: Long,
        /** Source fingerprint of the installed APK; empty when unknown. */
        val installedBuildId: String = "",
        val nowElapsedMs: Long,
        /** null = could not be determined (e.g. no root); true/false = verified. */
        val ownerIsSystemServer: Boolean?
    )

    fun evaluate(inputs: Inputs): ModuleState {
        val beacon = inputs.beacon

        if (beacon == null) {
            return when {
                inputs.legacyMarkerPid == null -> ModuleState(
                    ModuleStatus.NOT_ACTIVE,
                    detailRes = com.multiroute.R.string.module_detail_not_active,
                )

                inputs.ownerIsSystemServer == false -> {
                    val pid = inputs.legacyMarkerPid
                    if (pid > 0) {
                        ModuleState(
                            ModuleStatus.STALE,
                            detailRes = com.multiroute.R.string.module_detail_marker_stale,
                            detailArgs = listOf(pid),
                        )
                    } else {
                        ModuleState(
                            ModuleStatus.STALE,
                            detailRes = com.multiroute.R.string.module_detail_marker_stale_no_pid,
                        )
                    }
                }

                else -> ModuleState(
                    ModuleStatus.LEGACY_UNVERIFIED,
                    detailRes = com.multiroute.R.string.module_detail_legacy,
                )
            }
        }

        if (inputs.ownerIsSystemServer == false) {
            return ModuleState(
                ModuleStatus.STALE,
                beacon,
                detailRes = com.multiroute.R.string.module_detail_beacon_stale,
                detailArgs = listOf(beacon.systemServerPid),
            )
        }

        if (beacon.bootElapsedMs > inputs.nowElapsedMs + BOOT_SKEW_TOLERANCE_MS) {
            return ModuleState(
                ModuleStatus.STALE,
                beacon,
                detailRes = com.multiroute.R.string.module_detail_late_boot,
                detailArgs = listOf(beacon.bootElapsedMs / 1000, inputs.nowElapsedMs / 1000),
            )
        }

        // Only a positive mismatch on both sides is a real version skew (0/blank means "unknown").
        val versionSkew = inputs.installedVersionCode > 0 && beacon.moduleVersionCode > 0 &&
                beacon.moduleVersionCode != inputs.installedVersionCode
        val buildSkew = inputs.installedBuildId.isNotBlank() && beacon.buildId.isNotBlank() &&
                beacon.buildId != inputs.installedBuildId
        if (versionSkew || buildSkew) {
            return ModuleState(
                ModuleStatus.OUTDATED,
                beacon,
                        detailRes = com.multiroute.R.string.module_detail_outdated,
                        detailArgs = listOf(beacon.moduleVersionCode, beacon.buildId.ifEmpty { "?" }, inputs.installedVersionCode, inputs.installedBuildId.ifEmpty { "?" }),
            )
        }

        if (beacon.connectivityHooks <= 0) {
            return ModuleState(
                ModuleStatus.PARTIAL,
                beacon,
                detailRes = com.multiroute.R.string.module_detail_partial,
            )
        }

        return ModuleState(
            ModuleStatus.ACTIVE,
            beacon,
                    detailRes = com.multiroute.R.string.module_detail_active,
                    detailArgs = listOf(beacon.connectivityHooks, beacon.slaveWifiHooks + beacon.dualStaHooks),
        )
    }
}
