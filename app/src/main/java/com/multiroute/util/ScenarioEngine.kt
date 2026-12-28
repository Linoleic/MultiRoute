package com.multiroute.util

import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.ScenarioObservation
import com.multiroute.model.ScenarioProfile
import com.multiroute.model.ScenarioResolution
import com.multiroute.model.ScenarioTrigger
import com.multiroute.model.ScenarioVpnCondition
import com.multiroute.model.ScenarioVpnFilterMode

/**
 * Picks the profile that applies and folds its overrides into the base assignments.
 *
 * Pure by design: no Android types, no preferences, no I/O - the caller supplies the profile list, the
 * current observation and (when the user pinned a profile by hand) its id. That keeps the interesting
 * rules - priority, first match, forced-default overrides, falling back to the base - unit-testable, which
 * is where this feature is most likely to go subtly wrong.
 */
object ScenarioEngine {

    /** Apply persistent blocks after every scenario decision, including global pause. */
    fun withInternetBlocks(result: ScenarioResolution, blocked: Set<Int>): ScenarioResolution {
        if (blocked.isEmpty()) return result
        val rules = result.effectiveRules.toMutableMap()
        for (uid in blocked) {
            if (RouteRuleBuilder.isValidUid(uid)) rules[uid] = com.multiroute.model.CHANNEL_BLOCK
        }
        return result.copy(effectiveRules = rules)
    }

    /** Passed as [resolve]'s `manualId` when nothing is pinned. */
    const val MANUAL_NONE = ""

    /**
     * Prefix for an override that names a Wi-Fi network instead of an interface: `ssid:Hpkt` means "the
     * link that is connected to Hpkt right now". Resolved on every sync, so a plan keeps working when the
     * two Wi-Fi interfaces swap roles - which they do on device.
     */
    const val SYMBOLIC_SSID_PREFIX = "ssid:"

    fun symbolicSsid(ssid: String): String = SYMBOLIC_SSID_PREFIX + ssid

    fun isSymbolicChannel(value: String): Boolean = value.startsWith(SYMBOLIC_SSID_PREFIX)

    /** The SSID a symbolic channel names, or null for a plain interface name. */
    fun symbolicSsidOf(value: String): String? =
        if (isSymbolicChannel(value)) value.removePrefix(SYMBOLIC_SSID_PREFIX).takeIf { it.isNotEmpty() } else null

    /**
     * Turns an override value into the interface to use right now. A plain interface name is returned
     * unchanged; a symbolic one resolves through the links that are up, and null means "cannot be used now"
     * (the caller then leaves the base assignment alone rather than pointing at a link that is not there).
     */
    fun resolveOverrideChannel(value: String, observation: ScenarioObservation): String? {
        val ssid = symbolicSsidOf(value) ?: return value
        return observation.ssidToInterface.entries
            .firstOrNull { it.key.equals(ssid, ignoreCase = true) }
            ?.value
    }

    /** True when [trigger] applies to [observation]. */
    fun matches(trigger: ScenarioTrigger, observation: ScenarioObservation): Boolean = when (trigger) {
        is ScenarioTrigger.Always -> true
        is ScenarioTrigger.Manual -> false
        is ScenarioTrigger.CellularOnly -> observation.wifiLinkCount <= 0
        is ScenarioTrigger.SsidMatch -> observation.wifiSsids.any { connected ->
            trigger.ssids.any { it.equals(connected, ignoreCase = true) }
        }
        is ScenarioTrigger.WifiLinkCount -> {
            observation.wifiLinkCount >= trigger.min &&
                    (trigger.max == null || observation.wifiLinkCount <= trigger.max)
        }
    }

    /** Normalizes VPN filter scope so empty/ANY configs cleanly collapse to [ScenarioVpnFilterMode.ALL]. */
    fun normalizeVpnFilter(
        condition: ScenarioVpnCondition,
        mode: ScenarioVpnFilterMode,
        packages: Collection<String>
    ): Pair<ScenarioVpnFilterMode, Set<String>> {
        if (condition == ScenarioVpnCondition.ANY || mode == ScenarioVpnFilterMode.ALL) {
            return ScenarioVpnFilterMode.ALL to emptySet()
        }
        val sanitized = packages.asSequence()
            .map { it.trim() }
            .filter(com.multiroute.hook.MultiVpnPolicy::isValidPackageName)
            .toSortedSet()
        return if (sanitized.isEmpty()) ScenarioVpnFilterMode.ALL to emptySet() else mode to sanitized
    }

    /** True when [condition] holds for [observation]. */
    fun matchesVpn(condition: ScenarioVpnCondition, observation: ScenarioObservation): Boolean =
        matchesVpn(condition, ScenarioVpnFilterMode.ALL, emptySet(), observation)

    /** True when [condition] holds for [observation] after applying [filterMode] and [filterPackages]. */
    fun matchesVpn(
        condition: ScenarioVpnCondition,
        filterMode: ScenarioVpnFilterMode,
        filterPackages: Set<String>,
        observation: ScenarioObservation
    ): Boolean {
        if (condition == ScenarioVpnCondition.ANY) return true
        val (effectiveMode, effectivePackages) = normalizeVpnFilter(condition, filterMode, filterPackages)
        val hasRelevantVpn = when (effectiveMode) {
            ScenarioVpnFilterMode.ALL ->
                observation.hasVpn || observation.activeVpnPackages.isNotEmpty() || observation.hasUnknownVpn
            ScenarioVpnFilterMode.INCLUDE ->
                observation.activeVpnPackages.any { it in effectivePackages }
            ScenarioVpnFilterMode.EXCLUDE ->
                observation.hasUnknownVpn ||
                    (observation.hasVpn && observation.activeVpnPackages.isEmpty()) ||
                    observation.activeVpnPackages.any { it !in effectivePackages }
        }
        return if (condition == ScenarioVpnCondition.CONNECTED) hasRelevantVpn else !hasRelevantVpn
    }

    /** True when both [profile]'s primary trigger and its optional VPN constraint hold. */
    fun matches(profile: ScenarioProfile, observation: ScenarioObservation): Boolean =
        matches(profile.trigger, observation) &&
            matchesVpn(profile.vpnCondition, profile.vpnFilterMode, profile.vpnFilterPackages, observation)
    /** The SSID that made an SSID trigger match, for the UI to show. */
    fun matchedSsid(trigger: ScenarioTrigger, observation: ScenarioObservation): String? {
        if (trigger !is ScenarioTrigger.SsidMatch) return null
        return observation.wifiSsids.firstOrNull { connected ->
            trigger.ssids.any { it.equals(connected, ignoreCase = true) }
        }
    }

    /**
     * How the active plans are chosen. In [MANUAL] no trigger is evaluated at all: exactly the plans the
     * user switched on apply, and several may be on at once. [DISABLED] ignores all scenario plans so
     * only the base assignments apply.
     */
    enum class SelectionMode { AUTOMATIC, MANUAL, DISABLED }

    /**
     * Every profile that applies, lowest priority first.
     *
     * In [SelectionMode.AUTOMATIC] that is every enabled profile whose condition holds, so dual Wi-Fi with a
     * plan per link applies both. In [SelectionMode.MANUAL] the conditions are ignored entirely and the
     * hand-switched [manualIds] apply, again layered by priority. In [SelectionMode.DISABLED] no profile
     * applies.
     */
    fun selectProfiles(
        profiles: List<ScenarioProfile>,
        observation: ScenarioObservation,
        mode: SelectionMode,
        manualIds: Set<String> = emptySet(),
        routingPaused: Boolean = false
    ): List<ScenarioProfile> {
        // Pausing suspends activation without changing trigger matches or the manual selection.
        if (routingPaused) return emptyList()
        val candidates = when (mode) {
            SelectionMode.DISABLED -> emptyList()
            SelectionMode.MANUAL -> profiles.filter { it.enabled && it.id in manualIds }
            SelectionMode.AUTOMATIC -> profiles.filter { it.enabled && matches(it, observation) }
        }
        return candidates.sortedBy { it.priority }
    }

    /**
     * Legacy single-pin entry point: a non-empty [manualId] selects that plan alone. Kept so callers that
     * only know about the old pin model keep working; new code passes a [SelectionMode] instead.
     */
    fun selectProfiles(
        profiles: List<ScenarioProfile>,
        observation: ScenarioObservation,
        manualId: String? = null
    ): List<ScenarioProfile> {
        val pinned = manualId?.takeIf { it.isNotEmpty() && it != MANUAL_NONE }
        if (pinned != null) {
            profiles.firstOrNull { it.id == pinned && it.enabled }?.let { return listOf(it) }
        }
        return selectProfiles(profiles, observation, SelectionMode.AUTOMATIC)
    }

    /** The profile that applies first, for the places that show a single plan. */
    fun selectProfile(
        profiles: List<ScenarioProfile>,
        observation: ScenarioObservation,
        manualId: String? = null
    ): Pair<ScenarioProfile?, ScenarioTrigger?> {
        val selected = selectProfiles(profiles, observation, manualId).firstOrNull()
        return selected to selected?.trigger
    }

    /**
     * Folds [overrides] (uid to channel) into [base]. A channel of [CHANNEL_DEFAULT] removes the uid, i.e.
     * the app follows the system default while the profile is active.
     */
    fun applyOverrides(
        base: Map<Int, String>,
        overrides: Map<Int, String>
    ): Pair<Map<Int, String>, Int> {
        if (overrides.isEmpty()) return base to 0
        val effective = base.toMutableMap()
        var forcedDefault = 0
        for ((uid, channelId) in overrides) {
            if (channelId == CHANNEL_DEFAULT || channelId.isEmpty()) {
                if (effective.remove(uid) != null) forcedDefault++
            } else {
                effective[uid] = channelId
            }
        }
        return effective to forcedDefault
    }

    /**
     * Full evaluation. [overridesByUid] is the active profile's overrides already resolved from rule keys
     * to UIDs, and [hasChannel] lets the caller drop overrides pointing at channels that do not exist any
     * more (a channel can disappear when a link is disconnected and reconfigured).
     */
    fun resolve(
        base: Map<Int, String>,
        profiles: List<ScenarioProfile>,
        observation: ScenarioObservation,
        manualId: String? = null,
        overridesByUid: (ScenarioProfile) -> Map<Int, String> = { emptyMap() },
        hasChannel: (String) -> Boolean = { true },
        mode: SelectionMode = SelectionMode.AUTOMATIC,
        manualIds: Set<String> = emptySet(),
        routingPaused: Boolean = false
    ): ScenarioResolution {
        if (routingPaused) {
            return ScenarioResolution(effectiveRules = emptyMap(), forcedDefault = base.size)
        }
        // A legacy pin behaves as manual mode with that single plan switched on.
        val legacyPin = manualId?.takeIf { it.isNotEmpty() && it != MANUAL_NONE }
        val selected = if (legacyPin != null) {
            selectProfiles(profiles, observation, manualId = legacyPin)
        } else {
            selectProfiles(profiles, observation, mode, manualIds)
        }
        if (selected.isEmpty()) {
            return ScenarioResolution(effectiveRules = base)
        }
        val manualSelection = legacyPin != null || mode == SelectionMode.MANUAL

        // Fold every matching plan in priority order: a later plan can re-route an app an earlier one set,
        // and a later `default` can take one back out of routing.
        var effective = base
        var forcedDefault = 0
        var overridden = 0
        var unresolved = 0
        val overriddenBy = mutableMapOf<Int, String>()
        val lastPlanForUid = mutableMapOf<Int, String>()
        selected.forEach { profile ->
            if (profile.bypassBaseRules) {
                effective.keys.forEach { uid ->
                    lastPlanForUid[uid]?.takeIf { it != profile.name }?.let { previous ->
                        overriddenBy[uid] = previous
                    }
                    lastPlanForUid[uid] = profile.name
                }
                forcedDefault += effective.size
                effective = emptyMap()
            }
            val resolved = overridesByUid(profile).mapNotNull { (uid, raw) ->
                val channel = resolveOverrideChannel(raw, observation)
                when {
                    channel == null -> {
                        unresolved++
                        null
                    }
                    channel == CHANNEL_DEFAULT || hasChannel(channel) -> uid to channel
                    else -> null
                }
            }.toMap()
            // An app an earlier active plan already set: the later plan wins, and the loser is recorded so
            // the UI can say which plan was overridden instead of dropping it silently.
            resolved.keys.forEach { uid ->
                lastPlanForUid[uid]?.takeIf { it != profile.name }?.let { previous ->
                    overriddenBy[uid] = previous
                }
                lastPlanForUid[uid] = profile.name
            }
            val (next, forced) = applyOverrides(effective, resolved)
            effective = next
            forcedDefault += forced
            overridden += resolved.count { it.value != CHANNEL_DEFAULT }
        }

        val first = selected.first()
        val trigger = first.trigger
        val pinned = manualSelection

        return ScenarioResolution(
            activeId = first.id,
            activeName = first.name,
            activeNames = selected.map { it.name },
            matchedTrigger = trigger,
            matchedSsid = matchedSsid(trigger, observation),
            appliedManually = pinned,
            effectiveRules = effective,
            overridden = overridden,
            forcedDefault = forcedDefault,
            overriddenBy = overriddenBy,
            unresolved = unresolved
        )
    }

    /**
     * Reorders [profiles] according to [orderedIds], appending any unlisted profiles in their original order,
     * and assigns sequential priorities (`10, 20, ...`).
     */
    fun reorderProfiles(profiles: List<ScenarioProfile>, orderedIds: List<String>): List<ScenarioProfile> {
        if (profiles.isEmpty()) return emptyList()
        val byId = profiles.associateBy { it.id }
        val seen = linkedSetOf<String>()
        val reordered = mutableListOf<ScenarioProfile>()
        for (id in orderedIds) {
            val profile = byId[id] ?: continue
            if (seen.add(id)) reordered += profile
        }
        for (profile in profiles) {
            if (seen.add(profile.id)) reordered += profile
        }
        return reordered.mapIndexed { index, profile ->
            profile.copy(priority = (index + 1) * 10)
        }
    }

    /**
     * Counts configured targets/profiles that genuinely depend on background link transitions.
     * Disabled profiles, unpinned manual profiles, or standing Always profiles with no VPN or
     * dynamic-target dependency do not need background wakeups on link changes.
     */
    fun countBackgroundReactivePlans(
        profiles: List<ScenarioProfile>,
        baseTargets: Collection<String>,
        mode: SelectionMode,
        manualIds: Set<String> = emptySet(),
        routingPaused: Boolean = false,
        isDynamicTarget: (String) -> Boolean = ::isSymbolicChannel
    ): Int {
        if (routingPaused) return 0
        val dynamicBaseCount = baseTargets.count(isDynamicTarget)
        val reactiveProfileCount = when (mode) {
            SelectionMode.DISABLED -> 0
            SelectionMode.MANUAL -> profiles.count { profile ->
                profile.enabled && profile.id in manualIds && profile.overrides.values.any(isDynamicTarget)
            }
            SelectionMode.AUTOMATIC -> profiles.count { profile ->
                if (!profile.enabled) return@count false
                val linkDependentTrigger = profile.trigger !is ScenarioTrigger.Manual &&
                    profile.trigger !is ScenarioTrigger.Always
                val vpnDependent = profile.vpnCondition != ScenarioVpnCondition.ANY
                linkDependentTrigger || vpnDependent || profile.overrides.values.any(isDynamicTarget)
            }
        }
        return dynamicBaseCount + reactiveProfileCount
    }
}
