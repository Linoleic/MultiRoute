package com.multiroute.hotspot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotPolicyRuleBuilderTest {

    private val tethered = listOf(
        TetheredInterface(
            iface = "ap_br_wlan2",
            type = TetherType.WIFI,
            ipv4Gateway = "192.168.183.1",
            ipv4Subnet = "192.168.183.0/24"
        )
    )

    @Test
    fun emptyPoliciesEmitCleanupOnlyWithoutTouchingTc() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = emptyList()
        )
        assertTrue(script.contains("rule del pref 14250"))
        assertTrue(script.contains("rule del pref 14300"))
        assertTrue(script.contains("MULTIROUTE_TETHER_BLOCK"))
        assertTrue(script.contains("MULTIROUTE_TETHER_FWD"))
        assertTrue(script.contains("MULTIROUTE_TETHER_NAT"))
        assertFalse(script.contains("/system/bin/tc filter del"))
        assertFalse(script.contains("rule add"))
    }

    @Test
    fun blockPolicyDropsIpv4AndIpv6AndClearsTcOffload() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = listOf(HotspotPolicyRuleBuilder.ClientBlockSpec("AA:BB:CC:DD:EE:01", "ap_br_wlan2")),
            routes = emptyList()
        )
        assertTrue(script.contains("/system/bin/tc filter del dev ap_br_wlan2 ingress 2>/dev/null || true;"))
        assertTrue(
            script.contains(
                "/system/bin/iptables -t filter -A MULTIROUTE_TETHER_BLOCK -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:01 -j DROP;"
            )
        )
        assertTrue(
            script.contains(
                "/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_BLOCK -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:01 -j DROP;"
            )
        )
        assertTrue(script.contains("/system/bin/iptables -t filter -I FORWARD 1 -j MULTIROUTE_TETHER_BLOCK;"))
    }

    @Test
    fun routePolicyAddsSubnetBypassClientRuleForwardNatAndV6Guard() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = listOf(
                HotspotPolicyRuleBuilder.ClientRouteSpec(
                    mac = "aa:bb:cc:dd:ee:02",
                    ipv4 = "192.168.183.20",
                    downstreamIface = "ap_br_wlan2",
                    targetIface = "rmnet_data5",
                    blockIpv6Leak = true
                )
            )
        )
        assertTrue(script.contains("/system/bin/tc filter del dev ap_br_wlan2 ingress"))
        assertTrue(
            script.contains(
                "/system/bin/ip rule add iif ap_br_wlan2 to 192.168.183.0/24 lookup local_network pref 14250;"
            )
        )
        assertTrue(
            script.contains(
                "/system/bin/ip rule add iif ap_br_wlan2 from 192.168.183.20/32 lookup rmnet_data5 pref 14300;"
            )
        )
        assertTrue(
            script.contains(
                "/system/bin/iptables -t filter -A MULTIROUTE_TETHER_FWD -i ap_br_wlan2 -s 192.168.183.20/32 -o rmnet_data5 -j ACCEPT;"
            )
        )
        assertTrue(
            script.contains(
                "/system/bin/iptables -t filter -A MULTIROUTE_TETHER_FWD -i rmnet_data5 -d 192.168.183.20/32 -o ap_br_wlan2 -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT;"
            )
        )
        assertTrue(
            script.contains(
                "/system/bin/iptables -t nat -A MULTIROUTE_TETHER_NAT -s 192.168.183.20/32 -o rmnet_data5 -j MASQUERADE;"
            )
        )
        assertTrue(
            script.contains(
                "/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_FWD -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:02 -j REJECT --reject-with icmp6-adm-prohibited;"
            )
        )
        assertTrue(script.contains("/system/bin/iptables -t filter -I FORWARD 1 -j MULTIROUTE_TETHER_FWD;"))
        assertTrue(script.contains("/system/bin/iptables -t nat -I POSTROUTING 1 -j MULTIROUTE_TETHER_NAT;"))
    }

    @Test
    fun combinedBlockAndRouteOrdersBlockAt1AndForwardAt2() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = listOf(HotspotPolicyRuleBuilder.ClientBlockSpec("aa:bb:cc:dd:ee:01", "ap_br_wlan2")),
            routes = listOf(
                HotspotPolicyRuleBuilder.ClientRouteSpec(
                    mac = "aa:bb:cc:dd:ee:02",
                    ipv4 = "192.168.183.20",
                    downstreamIface = "ap_br_wlan2",
                    targetIface = "wlan0"
                )
            )
        )
        assertTrue(script.contains("/system/bin/iptables -t filter -I FORWARD 1 -j MULTIROUTE_TETHER_BLOCK;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -I FORWARD 2 -j MULTIROUTE_TETHER_FWD;"))
    }

    @Test
    fun rejectsMalformedOrInjectedInputs() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = listOf(HotspotPolicyRuleBuilder.ClientBlockSpec("aa:bb:cc:dd:ee:01; id", "ap_br_wlan2")),
            routes = listOf(
                HotspotPolicyRuleBuilder.ClientRouteSpec(
                    mac = "aa:bb:cc:dd:ee:02",
                    ipv4 = "192.168.183.20; reboot",
                    downstreamIface = "ap_br_wlan2",
                    targetIface = "wlan0 && id"
                )
            )
        )
        assertFalse(script.contains("reboot"))
        assertFalse(script.contains("&& id"))
        assertFalse(script.contains("rule add"))
    }
}
