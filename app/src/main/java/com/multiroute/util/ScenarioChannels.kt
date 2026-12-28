package com.multiroute.util

import com.multiroute.cellular.CellularTargets
import com.multiroute.model.NetworkChannel
import com.multiroute.model.PolicyTargets

internal fun acceptsScenarioTarget(target: String, knownChannels: Set<String>): Boolean =
    PolicyTargets.isPolicyTarget(target) || CellularTargets.isSim(target) || VpnTargets.isVpn(target) ||
        knownChannels.isEmpty() || target in knownChannels

/** Same preference order for the routing engine and snapshot-based UI previews. */
internal val policyChannelOrder = compareByDescending<NetworkChannel> { it.isDefault }.thenBy { it.interfaceName }
