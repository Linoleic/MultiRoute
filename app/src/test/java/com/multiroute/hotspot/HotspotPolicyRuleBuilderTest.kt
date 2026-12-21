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
        assertTrue(script.contains("MULTIROUTE_TETHER_KILL"))
        assertTrue(script.contains("MULTIROUTE_TETHER_FWD"))
        assertTrue(script.contains("MULTIROUTE_TETHER_NAT"))
        assertTrue(script.contains("-D INPUT -j MULTIROUTE_TETHER_DNS6"))
        assertTrue(script.contains("-D OUTPUT -j MULTIROUTE_TETHER_IPMODE_OUT"))
        assertTrue(script.contains("-D INPUT -j MULTIROUTE_TETHER_IPMODE_IN"))
        assertTrue(script.contains("-D FORWARD -j MULTIROUTE_TETHER_IPMODE_FWD"))
        assertTrue(script.contains("/system/bin/tc filter del dev ap_br_wlan2 ingress pref 1200"))
        assertTrue(script.contains("/system/bin/tc filter del dev ap_br_wlan2 egress pref 1200"))
        assertFalse(script.contains("/system/bin/tc filter del dev ap_br_wlan2 ingress 2>/dev/null"))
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
                "/system/bin/ip rule add iif ap_br_wlan2 to 192.168.183.0/24 lookup ap_br_wlan2 pref 14250;"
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

    @Test
    fun wholeHotspotVpnShareAddsPref14350DnsDnatAndClientBypassReturn() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = listOf(
                HotspotPolicyRuleBuilder.ClientRouteSpec(
                    mac = "aa:bb:cc:dd:ee:02",
                    ipv4 = "192.168.183.20",
                    downstreamIface = "ap_br_wlan2",
                    targetIface = "wlan0",
                    blockIpv6Leak = false,
                    isVpnTarget = false
                )
            ),
            vpnShare = HotspotPolicyRuleBuilder.VpnShareSpec(
                vpnIface = "tun0",
                vpnDnsIpv4 = "198.18.0.2"
            )
        )
        assertTrue(script.contains("/system/bin/ip rule add iif ap_br_wlan2 lookup tun0 pref 14350;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_FWD -i ap_br_wlan2 -o tun0 -j ACCEPT;"))
        assertTrue(script.contains("/system/bin/iptables -t nat -A MULTIROUTE_TETHER_NAT -s 192.168.183.0/24 -o tun0 -j MASQUERADE;"))
        assertTrue(script.contains("/system/bin/iptables -t nat -A MULTIROUTE_TETHER_DNS -i ap_br_wlan2 -s 192.168.183.20/32 -j RETURN;"))
        assertTrue(script.contains("/system/bin/iptables -t nat -A MULTIROUTE_TETHER_DNS -i ap_br_wlan2 -p udp --dport 53 -j DNAT --to-destination 198.18.0.2:53;"))
        assertTrue(script.contains("/system/bin/iptables -t nat -I PREROUTING 1 -j MULTIROUTE_TETHER_DNS;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_FWD -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:02 -j RETURN;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_FWD -i ap_br_wlan2 -j REJECT --reject-with icmp6-adm-prohibited;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_DNS6 -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:02 -j RETURN;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_DNS6 -i ap_br_wlan2 -p udp --dport 53 -j REJECT --reject-with icmp6-port-unreachable;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_DNS6 -i ap_br_wlan2 -p tcp --dport 53 -j REJECT --reject-with tcp-reset;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_DNS6 -i ap_br_wlan2 -p udp --dport 853 -j REJECT --reject-with icmp6-port-unreachable;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_DNS6 -i ap_br_wlan2 -p tcp --dport 853 -j REJECT --reject-with tcp-reset;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -I INPUT 1 -j MULTIROUTE_TETHER_DNS6;"))
    }

    @Test
    fun perClientVpnRoutingAndFixedTtlEmitExpectedChains() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = listOf(
                HotspotPolicyRuleBuilder.ClientRouteSpec(
                    mac = "aa:bb:cc:dd:ee:03",
                    ipv4 = "192.168.183.30",
                    downstreamIface = "ap_br_wlan2",
                    targetIface = "tun0",
                    blockIpv6Leak = true,
                    isVpnTarget = true,
                    vpnDnsIpv4 = "198.18.0.2"
                )
            ),
            fixedTtlValue = 64
        )
        assertTrue(script.contains("/system/bin/ip rule add iif ap_br_wlan2 from 192.168.183.30/32 lookup tun0 pref 14300;"))
        assertTrue(script.contains("/system/bin/iptables -t nat -A MULTIROUTE_TETHER_DNS -i ap_br_wlan2 -s 192.168.183.30/32 -p udp --dport 53 -j DNAT --to-destination 198.18.0.2:53;"))
        assertTrue(script.contains("/system/bin/iptables -t mangle -A MULTIROUTE_TETHER_TTL -i ap_br_wlan2 -j TTL --ttl-set 64;"))
        assertTrue(script.contains("/system/bin/iptables -t mangle -I FORWARD 1 -j MULTIROUTE_TETHER_TTL;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_DNS6 -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:03 -p udp --dport 53 -j REJECT --reject-with icmp6-port-unreachable;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_DNS6 -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:03 -p tcp --dport 53 -j REJECT --reject-with tcp-reset;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_DNS6 -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:03 -p udp --dport 853 -j REJECT --reject-with icmp6-port-unreachable;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_DNS6 -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:03 -p tcp --dport 853 -j REJECT --reject-with tcp-reset;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -I INPUT 1 -j MULTIROUTE_TETHER_DNS6;"))
    }

    @Test
    fun statsAccountingCommandsEnableAndCleanupCleanly() {
        val clients = listOf(
            HotspotClient(
                mac = "aa:bb:cc:dd:ee:01",
                ipv4 = "192.168.183.10",
                ipv6Addresses = listOf("240e::10"),
                iface = "ap_br_wlan2"
            )
        )
        val enableCmds = HotspotPolicyRuleBuilder.buildStatsAccountingCommands(clients, enabled = true).joinToString(" ")
        assertTrue(enableCmds.contains("/system/bin/iptables -t mangle -A MULTIROUTE_TETHER_STATS -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:01 -j RETURN;"))
        assertTrue(enableCmds.contains("/system/bin/iptables -t mangle -A MULTIROUTE_TETHER_STATS -o ap_br_wlan2 -d 192.168.183.10/32 -j RETURN;"))
        assertTrue(enableCmds.contains("/system/bin/ip6tables -t mangle -A MULTIROUTE_TETHER_STATS -o ap_br_wlan2 -d 240e::10/128 -j RETURN;"))

        val disableCmds = HotspotPolicyRuleBuilder.buildStatsAccountingCommands(clients, enabled = false).joinToString(" ")
        assertTrue(disableCmds.contains("-D FORWARD -j MULTIROUTE_TETHER_STATS"))
        assertFalse(disableCmds.contains("-A MULTIROUTE_TETHER_STATS"))
    }

    @Test
    fun clientIsolationEmitsForwardAndBridgeIsolationAndCleansUp() {
        val dualTethered = listOf(
            TetheredInterface(iface = "ap_br_wlan2", type = TetherType.WIFI, ipv4Gateway = "192.168.183.1", ipv4Subnet = "192.168.183.0/24"),
            TetheredInterface(iface = "rndis0", type = TetherType.USB, ipv4Gateway = "10.200.35.1", ipv4Subnet = "10.200.35.0/24")
        )
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = dualTethered,
            blocks = emptyList(),
            routes = emptyList(),
            clientIsolationEnabled = true
        )
        assertTrue(script.contains("/system/bin/tc filter del dev ap_br_wlan2 ingress"))
        assertTrue(script.contains("/system/bin/tc filter del dev rndis0 ingress"))
        assertTrue(script.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_ISO -i ap_br_wlan2 -o ap_br_wlan2 -j DROP;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_ISO -i ap_br_wlan2 -o rndis0 -j DROP;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_ISO -i rndis0 -o ap_br_wlan2 -j DROP;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -I FORWARD 1 -j MULTIROUTE_TETHER_ISO;"))
        assertTrue(script.contains("/sys/class/net/ap_br_wlan2/brif/*/isolated"))

        val cleanup = HotspotPolicyRuleBuilder.buildCleanupCommands().joinToString(" ")
        assertTrue(cleanup.contains("-D FORWARD -j MULTIROUTE_TETHER_ISO"))
        assertTrue(cleanup.contains("-D FORWARD -j MULTIROUTE_TETHER_KILL"))
        assertTrue(cleanup.contains("echo 0 >"))
    }

    @Test
    fun vpnKillSwitchBlocksIpv4AndIpv6AndAllowsPhysicalBypassClient() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = listOf(
                HotspotPolicyRuleBuilder.ClientRouteSpec(
                    mac = "aa:bb:cc:dd:ee:02",
                    ipv4 = "192.168.183.20",
                    downstreamIface = "ap_br_wlan2",
                    targetIface = "wlan0",
                    blockIpv6Leak = false,
                    isVpnTarget = false
                )
            ),
            vpnShare = null,
            vpnKillSwitchActive = true
        )
        assertTrue(script.contains("/system/bin/tc filter del dev ap_br_wlan2 ingress"))
        assertTrue(script.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_KILL -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:02 -j RETURN;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_KILL -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:02 -j RETURN;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_KILL -i ap_br_wlan2 -j REJECT --reject-with icmp-admin-prohibited;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -A MULTIROUTE_TETHER_KILL -i ap_br_wlan2 -j REJECT --reject-with icmp6-adm-prohibited;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -I FORWARD 1 -j MULTIROUTE_TETHER_KILL;"))
        assertTrue(script.contains("/system/bin/ip6tables -t filter -I FORWARD 1 -j MULTIROUTE_TETHER_KILL;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -I FORWARD 2 -j MULTIROUTE_TETHER_FWD;"))
    }

    @Test
    fun vpnKillSwitchInactiveWhenVpnShareIsOnline() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = emptyList(),
            vpnShare = HotspotPolicyRuleBuilder.VpnShareSpec(vpnIface = "tun0", vpnDnsIpv4 = "198.18.0.2"),
            vpnKillSwitchActive = true
        )
        assertFalse(script.contains("-I FORWARD 1 -j MULTIROUTE_TETHER_KILL"))
        assertFalse(script.contains("-A MULTIROUTE_TETHER_KILL"))
    }

    @Test
    fun vpnCidrPassthroughStandaloneAndWithVpnShare() {
        val standalone = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = emptyList(),
            vpnCidrPassthroughs = listOf(
                HotspotPolicyRuleBuilder.VpnCidrPassthroughSpec(
                    vpnIface = "tun2",
                    prefixes = listOf("100.64.0.0/10", "fd7a:115c:a1e0::/48")
                )
            )
        )
        assertTrue(standalone.contains("/system/bin/tc filter del dev ap_br_wlan2 ingress"))
        assertTrue(standalone.contains("/system/bin/ip rule add iif ap_br_wlan2 to 192.168.183.0/24 lookup ap_br_wlan2 pref 14250;"))
        assertTrue(standalone.contains("/system/bin/ip rule add iif ap_br_wlan2 to 100.64.0.0/10 lookup tun2 pref 14275;"))
        assertTrue(standalone.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_FWD -i ap_br_wlan2 -d 100.64.0.0/10 -o tun2 -j ACCEPT;"))
        assertTrue(standalone.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_FWD -i tun2 -s 100.64.0.0/10 -o ap_br_wlan2 -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT;"))
        assertTrue(standalone.contains("/system/bin/iptables -t nat -A MULTIROUTE_TETHER_NAT -s 192.168.183.0/24 -d 100.64.0.0/10 -o tun2 -j MASQUERADE;"))
        assertFalse(standalone.contains("fd7a:115c:a1e0::/48"))

        // Combined with primary VPN share (tun0) — tun2 CIDR passthrough stays ahead at pref 14275 < 14350
        val combined = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = emptyList(),
            vpnShare = HotspotPolicyRuleBuilder.VpnShareSpec(vpnIface = "tun0", vpnDnsIpv4 = "198.18.0.2"),
            vpnCidrPassthroughs = listOf(
                HotspotPolicyRuleBuilder.VpnCidrPassthroughSpec(vpnIface = "tun2", prefixes = listOf("100.67.4.106/32")),
                HotspotPolicyRuleBuilder.VpnCidrPassthroughSpec(vpnIface = "tun0", prefixes = listOf("10.0.0.0/8"))
            )
        )
        assertTrue(combined.contains("to 100.67.4.106/32 lookup tun2 pref 14275;"))
        assertTrue(combined.contains("lookup tun0 pref 14350;"))
        // Primary shared VPN (tun0) must not be duplicated in CIDR passthroughs
        assertFalse(combined.contains("to 10.0.0.0/8 lookup tun0 pref 14275;"))
    }

    @Test
    fun dualStackVpnShareSuppressesRaRsOnlyWithoutPhysicalBypassClient() {
        val noBypass = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = emptyList(),
            vpnShare = HotspotPolicyRuleBuilder.VpnShareSpec(vpnIface = "tun0", vpnDnsIpv4 = "198.18.0.2"),
            ipMode = HotspotIpMode.DUAL_STACK
        )
        assertTrue(noBypass.contains("-A MULTIROUTE_TETHER_IPMODE_OUT -o ap_br_wlan2 -p icmpv6 --icmpv6-type router-advertisement -j DROP;"))
        assertTrue(noBypass.contains("-A MULTIROUTE_TETHER_IPMODE_IN -i ap_br_wlan2 -p icmpv6 --icmpv6-type router-solicitation -j DROP;"))

        val withBypass = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = listOf(
                HotspotPolicyRuleBuilder.ClientRouteSpec(
                    mac = "aa:bb:cc:dd:ee:02",
                    ipv4 = "192.168.183.20",
                    downstreamIface = "ap_br_wlan2",
                    targetIface = "wlan0",
                    blockIpv6Leak = false,
                    isVpnTarget = false
                )
            ),
            vpnShare = HotspotPolicyRuleBuilder.VpnShareSpec(vpnIface = "tun0", vpnDnsIpv4 = "198.18.0.2"),
            ipMode = HotspotIpMode.DUAL_STACK
        )
        assertFalse(withBypass.contains("-A MULTIROUTE_TETHER_IPMODE_OUT"))
        assertFalse(withBypass.contains("-A MULTIROUTE_TETHER_IPMODE_IN"))
    }

    @Test
    fun ipv4OnlySuppressesRaRsDns6AndIpv6Forward() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = emptyList(),
            routes = emptyList(),
            ipMode = HotspotIpMode.IPV4_ONLY
        )
        assertTrue(script.contains("/system/bin/tc filter del dev ap_br_wlan2 ingress 2>/dev/null || true;"))
        assertTrue(script.contains("-A MULTIROUTE_TETHER_IPMODE_OUT -o ap_br_wlan2 -p icmpv6 --icmpv6-type router-advertisement -j DROP;"))
        assertTrue(script.contains("-A MULTIROUTE_TETHER_IPMODE_IN -i ap_br_wlan2 -p icmpv6 --icmpv6-type router-solicitation -j DROP;"))
        assertTrue(script.contains("-A MULTIROUTE_TETHER_IPMODE_IN -i ap_br_wlan2 -p udp --dport 53 -j REJECT --reject-with icmp6-port-unreachable;"))
        assertTrue(script.contains("-A MULTIROUTE_TETHER_IPMODE_IN -i ap_br_wlan2 -p tcp --dport 853 -j REJECT --reject-with tcp-reset;"))
        assertTrue(script.contains("-A MULTIROUTE_TETHER_IPMODE_FWD -i ap_br_wlan2 -j REJECT --reject-with icmp6-adm-prohibited;"))
    }

    @Test
    fun ipv6OnlyBlocksDhcpv4AfterClearingBpfAndSkipsIpv4Policies() {
        val script = HotspotPolicyRuleBuilder.buildClientPolicyScript(
            tetheredInterfaces = tethered,
            blocks = listOf(HotspotPolicyRuleBuilder.ClientBlockSpec("aa:bb:cc:dd:ee:01", "ap_br_wlan2")),
            routes = listOf(
                HotspotPolicyRuleBuilder.ClientRouteSpec(
                    mac = "aa:bb:cc:dd:ee:02",
                    ipv4 = "192.168.183.20",
                    downstreamIface = "ap_br_wlan2",
                    targetIface = "rmnet_data5"
                )
            ),
            vpnShare = HotspotPolicyRuleBuilder.VpnShareSpec(vpnIface = "tun0", vpnDnsIpv4 = "198.18.0.2"),
            fixedTtlValue = 64,
            clientIsolationEnabled = true,
            vpnKillSwitchActive = true,
            vpnCidrPassthroughs = listOf(
                HotspotPolicyRuleBuilder.VpnCidrPassthroughSpec(vpnIface = "tun2", prefixes = listOf("100.64.0.0/10"))
            ),
            ipMode = HotspotIpMode.IPV6_ONLY
        )
        val clearIdx = script.indexOf("/system/bin/tc filter del dev ap_br_wlan2 ingress 2>/dev/null || true;")
        val addIngressIdx = script.indexOf("/system/bin/tc filter add dev ap_br_wlan2 ingress pref 1200 protocol ip u32 match ip protocol 17 0xff match ip dport 67 0xffff police rate 1bps burst 1 drop")
        val addEgressIdx = script.indexOf("/system/bin/tc filter add dev ap_br_wlan2 egress pref 1200 protocol ip u32 match ip protocol 17 0xff match ip sport 67 0xffff police rate 1bps burst 1 drop")
        assertTrue(clearIdx >= 0)
        assertTrue(addIngressIdx > clearIdx)
        assertTrue(addEgressIdx > clearIdx)
        assertTrue(script.contains("/system/bin/tc qdisc add dev ap_br_wlan2 clsact 2>/dev/null || true;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_IPMODE_IN -i ap_br_wlan2 -p udp --dport 67 -j DROP;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_IPMODE_OUT -o ap_br_wlan2 -p udp --sport 67 -j DROP;"))
        assertTrue(script.contains("/system/bin/iptables -t filter -A MULTIROUTE_TETHER_IPMODE_FWD -i ap_br_wlan2 -j REJECT --reject-with icmp-admin-prohibited;"))
        // Incompatible IPv4 policies must be skipped
        assertFalse(script.contains("lookup tun0 pref 14350"))
        assertFalse(script.contains("lookup rmnet_data5 pref 14300"))
        assertFalse(script.contains("lookup tun2 pref 14275"))
        assertFalse(script.contains("-j TTL --ttl-set 64"))
        assertFalse(script.contains("-I FORWARD 1 -j MULTIROUTE_TETHER_KILL"))
        // MAC block and isolation remain active
        assertTrue(script.contains("-A MULTIROUTE_TETHER_BLOCK -i ap_br_wlan2 -m mac --mac-source aa:bb:cc:dd:ee:01 -j DROP;"))
        assertTrue(script.contains("-A MULTIROUTE_TETHER_ISO -i ap_br_wlan2 -o ap_br_wlan2 -j DROP;"))
    }
}
