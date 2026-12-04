package com.multiroute.hook

/**
 * Pure policy, config serialization, and slot-routing helpers for experimental same-user
 * multi-VPN coexistence. Kept free of Android / LibXposed framework APIs for JVM unit testing.
 */
internal object MultiVpnPolicy {
    const val LEGACY_VPN = "[Legacy VPN]"
    const val TYPE_VPN_SERVICE = 1
    const val CONFIG_PATH = "/data/system/multiroute_multi_vpn"

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
    private const val MAX_PACKAGE_NAME_LENGTH = 192

    data class MultiVpnConfig(
        val enabled: Boolean = false,
        val secondaryPackages: Set<String> = emptySet()
    )

    enum class SlotRoute {
        PRIMARY,
        SECONDARY_CREATE,
        SECONDARY_EXISTING_ONLY
    }

    data class PrepareDecision(
        val route: SlotRoute,
        val targetPackage: String?
    )

    fun isValidPackageName(pkg: String): Boolean {
        val trimmed = pkg.trim()
        return trimmed.length <= MAX_PACKAGE_NAME_LENGTH && PACKAGE_NAME_REGEX.matches(trimmed)
    }

    fun parseConfig(raw: String?): MultiVpnConfig {
        if (raw.isNullOrBlank()) return MultiVpnConfig()
        var enabled = false
        val packages = sortedSetOf<String>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
            val idx = trimmed.indexOf('=')
            if (idx <= 0) continue
            val key = trimmed.substring(0, idx).trim()
            val value = trimmed.substring(idx + 1).trim()
            when (key) {
                "enabled" -> enabled = value == "1" || value.equals("true", ignoreCase = true)
                "packages" -> {
                    for (token in value.split(',')) {
                        val pkg = token.trim()
                        if (isValidPackageName(pkg)) {
                            packages.add(pkg)
                        }
                    }
                }
            }
        }
        return MultiVpnConfig(enabled = enabled, secondaryPackages = packages)
    }

    fun encodeConfig(config: MultiVpnConfig): String {
        val validPackages = config.secondaryPackages
            .map { it.trim() }
            .filter(::isValidPackageName)
            .distinct()
            .sorted()
        val enabledFlag = if (config.enabled) "1" else "0"
        return "enabled=$enabledFlag\npackages=${validPackages.joinToString(",")}\n"
    }

    fun resolvePrepareDecision(
        config: MultiVpnConfig,
        oldPackage: String?,
        newPackage: String?,
        lockdownEnabled: Boolean,
        primaryAlwaysOnPackage: String?,
        existingSecondaryPackages: Set<String>
    ): PrepareDecision {
        if (lockdownEnabled) {
            return PrepareDecision(SlotRoute.PRIMARY, null)
        }
        // Revocation (e.g. app disconnecting itself or being revoked)
        if (oldPackage != null && oldPackage != LEGACY_VPN && newPackage == LEGACY_VPN) {
            return if (oldPackage in existingSecondaryPackages) {
                PrepareDecision(SlotRoute.SECONDARY_EXISTING_ONLY, oldPackage)
            } else {
                PrepareDecision(SlotRoute.PRIMARY, null)
            }
        }
        if (!config.enabled) {
            return PrepareDecision(SlotRoute.PRIMARY, null)
        }
        val candidate = when {
            oldPackage != null && oldPackage != LEGACY_VPN && newPackage == null -> oldPackage
            oldPackage == null && newPackage != null && newPackage != LEGACY_VPN -> newPackage
            oldPackage != null && newPackage != null && oldPackage == newPackage && oldPackage != LEGACY_VPN -> oldPackage
            else -> null
        } ?: return PrepareDecision(SlotRoute.PRIMARY, null)

        if (candidate in config.secondaryPackages && candidate != primaryAlwaysOnPackage) {
            return PrepareDecision(SlotRoute.SECONDARY_CREATE, candidate)
        }
        return PrepareDecision(SlotRoute.PRIMARY, null)
    }

    fun resolveCallerSecondaryPackage(
        config: MultiVpnConfig,
        callerPackages: Collection<String>,
        existingSecondaryPackages: Set<String>,
        lockdownEnabled: Boolean,
        primaryAlwaysOnPackage: String?
    ): String? {
        if (lockdownEnabled) return null
        for (pkg in callerPackages) {
            if (pkg in existingSecondaryPackages) {
                return pkg
            }
        }
        if (!config.enabled) return null
        return callerPackages.firstOrNull { pkg ->
            pkg in config.secondaryPackages && pkg != primaryAlwaysOnPackage
        }
    }

    fun computeStaleSecondaryPackages(
        config: MultiVpnConfig,
        existingSecondaryPackages: Set<String>
    ): Set<String> {
        if (!config.enabled) return existingSecondaryPackages
        return existingSecondaryPackages - config.secondaryPackages
    }
}
