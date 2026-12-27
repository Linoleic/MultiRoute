package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteRuleBuilderTest {

    private fun resolveBlocks(keys: Set<String>, vararg lines: String) =
        RouteRuleBuilder.resolveInternetBlockUids(keys, {
            RouteRuleBuilder.parseSecondaryUserListingWithSentinel(lines.toList())
        }, { 10123 })

    @Test fun incompleteScanDefersWholeUpdateUntilFreshUidIsKnown() {
        val keys = setOf("app.main", "app.clone@10")
        assertEquals(null, resolveBlocks(keys, "USER 10", "package:app.clone uid:1010123"))
        assertEquals(setOf(10123, 1010456), resolveBlocks(keys, "USER 10",
            "package:app.clone uid:1010456", RouteRuleBuilder.SECONDARY_QUERY_SENTINEL))
    }

    @Test fun confirmedUninstallDoesNotBlockReusedUidOrAnotherProfile() {
        assertEquals(emptySet<Int>(), resolveBlocks(setOf("app.clone@10"),
            "USER 10", "package:app.other uid:1010123",
            "USER 11", "package:app.clone uid:1110123", RouteRuleBuilder.SECONDARY_QUERY_SENTINEL))
    }

    @Test fun sharedUidStaysBlockedUntilLastSelectedPackageIsRemoved() {
        val lines = arrayOf("USER 10", "package:app.one uid:1010123",
            "package:app.two uid:1010123", RouteRuleBuilder.SECONDARY_QUERY_SENTINEL)
        assertEquals(setOf(1010123), resolveBlocks(setOf("app.one@10", "app.two@10"), *lines))
        assertEquals(setOf(1010123), resolveBlocks(setOf("app.two@10"), *lines))
        assertEquals(emptySet<Int>(), resolveBlocks(emptySet(), *lines))
    }

    @Test fun malformedOrWrongProfileListingIsNotAnUninstall() {
        for (line in listOf("Error", "package:app.one", "package:app.one uid:1110123")) {
            assertEquals(null, resolveBlocks(setOf("app.one@10"), "USER 10", line,
                RouteRuleBuilder.SECONDARY_QUERY_SENTINEL))
        }
    }

    @Test fun primaryOnlyDoesNotDependOnProfileScan() {
        assertEquals(setOf(10123), RouteRuleBuilder.resolveInternetBlockUids(
            setOf("app.main"), { error("unexpected scan") }, { 10123 }))
    }

    @Test fun missingIpv6RulesStillBlocksIpv4() {
        val caps = Ipv6KernelCapabilities(probed = true, ip6Rule = false)
        val ipv4 = RouteRuleBuilder.buildOfflineBlockCommands(listOf(10123), capabilities = caps)
        assertEquals(1, ipv4.size)
        assertTrue(ipv4.single().contains("ip rule add unreachable uidrange 10123-10123"))
        val dual = RouteRuleBuilder.buildOfflineBlockCommands(listOf(10123), capabilities = caps.copy(ip6Rule = true))
        assertEquals(ipv4.single(), dual.first())
        assertTrue(dual.last().contains("ip -6 rule add unreachable uidrange 10123-10123"))
    }

    @Test fun physicalIpv6FallbackIsScopedToAssignedUidAndSkipsVpnTunnels() {
        for (physicalIface in listOf("rmnet_data2", "wlan0", "eth0")) {
            val commands = RouteRuleBuilder.buildUidRoutingCommands(mapOf(physicalIface to listOf(10596)))
            assertEquals("Expected 3 commands for $physicalIface", 3, commands.size)
            // Unconditional: a default may exist during sync and disappear before the next sync.
            assertFalse(commands.last().contains("route show"))
            assertTrue(commands[1].contains("lookup $physicalIface"))
            assertTrue(commands.last().contains("-6 rule add unreachable uidrange 10596-10596 pref 14500"))
        }

        for (tunnelIface in listOf("tun0", "wg0")) {
            val commands = RouteRuleBuilder.buildUidRoutingCommands(mapOf(tunnelIface to listOf(10698)))
            assertEquals("Expected 2 commands for $tunnelIface", 2, commands.size)
            assertFalse(commands.any { it.contains("unreachable") })
        }

        val customVpnCommands = RouteRuleBuilder.buildUidRoutingCommands(
            mapOf("vpn0" to listOf(10699)),
            vpnInterfaces = setOf("vpn0")
        )
        assertEquals(2, customVpnCommands.size)
        assertFalse(customVpnCommands.any { it.contains("unreachable") })

        assertTrue(RouteRuleBuilder.buildCleanupCommands().any {
            it.contains("-6 rule del pref 14500")
        })
    }

    @Test
    fun testIsLinkLocalIpv6Prefix() {
        assertTrue(RouteRuleBuilder.isLinkLocalIpv6Prefix("fe80::/64"))
        assertTrue(RouteRuleBuilder.isLinkLocalIpv6Prefix("FE80::/64"))
        assertTrue(RouteRuleBuilder.isLinkLocalIpv6Prefix("febf::/16"))

        assertFalse(RouteRuleBuilder.isLinkLocalIpv6Prefix("fec0::/10"))
        assertFalse(RouteRuleBuilder.isLinkLocalIpv6Prefix("240e::/64"))
        assertFalse(RouteRuleBuilder.isLinkLocalIpv6Prefix("fc00::/7"))
        assertFalse(RouteRuleBuilder.isLinkLocalIpv6Prefix("192.168.1.0/24"))
    }

    @Test
    fun testInterfaceNameSanitization() {
        // Valid interface names
        assertTrue(RouteRuleBuilder.isValidInterfaceName("wlan0"))
        assertTrue(RouteRuleBuilder.isValidInterfaceName("wlan1"))
        assertTrue(RouteRuleBuilder.isValidInterfaceName("rmnet_data0"))
        assertTrue(RouteRuleBuilder.isValidInterfaceName("ccmni.0"))
        assertTrue(RouteRuleBuilder.isValidInterfaceName("dummy0"))

        // Malicious or invalid injection attempts
        assertFalse(RouteRuleBuilder.isValidInterfaceName("wlan0; rm -rf /"))
        assertFalse(RouteRuleBuilder.isValidInterfaceName("wlan0 && id"))
        assertFalse(RouteRuleBuilder.isValidInterfaceName("wlan0\nid"))
        assertFalse(RouteRuleBuilder.isValidInterfaceName("wlan0`id`"))
        assertFalse(RouteRuleBuilder.isValidInterfaceName("wlan0\$(id)"))
        assertFalse(RouteRuleBuilder.isValidInterfaceName("wlan0|reboot"))
        assertFalse(RouteRuleBuilder.isValidInterfaceName("wlan0 wlan1"))
        assertFalse(RouteRuleBuilder.isValidInterfaceName(""))
        assertFalse(RouteRuleBuilder.isValidInterfaceName("very_long_interface_name_that_exceeds_15_chars"))
    }

    @Test
    fun testPrefixSanitization() {
        // Valid IPv4 prefixes
        assertTrue(RouteRuleBuilder.isValidPrefix("192.168.1.0/24"))
        assertTrue(RouteRuleBuilder.isValidPrefix("10.0.0.0/8"))
        assertTrue(RouteRuleBuilder.isValidPrefix("172.16.0.0/12"))
        assertTrue(RouteRuleBuilder.isValidPrefix("192.168.124.0/24"))
        assertTrue(RouteRuleBuilder.isValidPrefix("192.168.137.0/24"))

        // Valid IPv6 prefixes
        assertTrue(RouteRuleBuilder.isValidPrefix("240e:3b4:9244:af51::/64"))
        assertTrue(RouteRuleBuilder.isValidPrefix("fe80::/64"))
        assertTrue(RouteRuleBuilder.isValidPrefix("fc00::/7"))

        // Malicious injection in prefix
        assertFalse(RouteRuleBuilder.isValidPrefix("192.168.1.0/24; rm -rf /"))
        assertFalse(RouteRuleBuilder.isValidPrefix("192.168.1.0/24\nid"))
        assertFalse(RouteRuleBuilder.isValidPrefix("240e::/64 && reboot"))
        assertFalse(RouteRuleBuilder.isValidPrefix("999.999.999.999/24"))
        assertFalse(RouteRuleBuilder.isValidPrefix(""))
    }

    @Test
    fun testUidValidation() {
        // System and invalid UIDs
        assertFalse(RouteRuleBuilder.isValidUid(0)) // root
        assertFalse(RouteRuleBuilder.isValidUid(1000)) // system
        assertFalse(RouteRuleBuilder.isValidUid(-1))
        assertFalse(RouteRuleBuilder.isValidUid(9999))

        // Normal Android user apps
        assertTrue(RouteRuleBuilder.isValidUid(10000))
        assertTrue(RouteRuleBuilder.isValidUid(10123))
        assertTrue(RouteRuleBuilder.isValidUid(10540))
        assertTrue(RouteRuleBuilder.isValidUid(99910123)) // Dual app / work profile
    }

    @Test
    fun testCommandInjectionRejectionInRoutingCommands() {
        val maliciousMap = mapOf(
            "wlan0; id > /tmp/pwned; #" to listOf(10100),
            "rmnet0 && reboot" to listOf(10200)
        )

        val commands = RouteRuleBuilder.buildUidRoutingCommands(maliciousMap)
        // All malicious keys should be completely rejected
        assertTrue(commands.isEmpty())
    }

    @Test
    fun testDualStackIpv4AndIpv6CommandsGenerated() {
        val rules = mapOf("wlan1" to listOf(10150))
        val commands = RouteRuleBuilder.buildUidRoutingCommands(rules, pref = 14500)

        assertEquals(3, commands.size)
        assertEquals("/system/bin/ip rule add uidrange 10150-10150 lookup wlan1 pref 14500;", commands[0])
        assertEquals("/system/bin/ip -6 rule add uidrange 10150-10150 lookup wlan1 pref 14500;", commands[1])
        assertEquals("/system/bin/ip -6 rule add unreachable uidrange 10150-10150 pref 14500;", commands[2])
    }

    @Test
    fun testLanBypassWithConnectedPrefixes() {
        val rules = mapOf("wlan1" to listOf(10150), "tun0" to listOf(1010358), "vpn0" to listOf(10151))
        val prefixes = mapOf(
            "wlan0" to listOf("192.168.124.0/24", "240e:3b4:9244:af51::/64", "fe80::/64", "FE80::/64"),
            "wlan1" to listOf("192.168.137.0/24"),
            "tun0" to listOf("1.0.0.0/8"),
            "vpn0" to listOf("2.0.0.0/8")
        )
        val script = RouteRuleBuilder.buildFullSyncScript(
            rules, connectedPrefixes = prefixes, vpnInterfaces = setOf("vpn0")
        )

        // Verify direct subnet bypass rules exist at pref 14400 (and fe80::/64 is filtered)
        assertTrue(script.contains("/system/bin/ip rule add uidrange 10150-10150 to 192.168.124.0/24 lookup wlan0 pref 14400;"))
        assertTrue(script.contains("/system/bin/ip -6 rule add uidrange 10150-10150 to 240e:3b4:9244:af51::/64 lookup wlan0 pref 14400;"))
        assertFalse(script.contains("to fe80::/64 lookup wlan0"))
        assertFalse(script.contains("to FE80::/64 lookup wlan0"))
        assertTrue(script.contains("/system/bin/ip rule add uidrange 10150-10150 to 192.168.137.0/24 lookup wlan1 pref 14400;"))

        // Verify standard fallback rules exist at pref 14400
        assertTrue(script.contains("/system/bin/ip rule add uidrange 10150-10150 to 192.168.0.0/16 lookup main pref 14400;"))
        assertTrue(script.contains("/system/bin/ip -6 rule add uidrange 10150-10150 to fe80::/10 lookup local pref 14400;"))

        // Verify UID rules exist at pref 14500: physical wlan1 gets unreachable guard, VPN/tunnels do not
        assertTrue(script.contains("/system/bin/ip rule add uidrange 10150-10150 lookup wlan1 pref 14500;"))
        assertTrue(script.contains("/system/bin/ip -6 rule add uidrange 10150-10150 lookup wlan1 pref 14500;"))
        assertTrue(script.contains("/system/bin/ip -6 rule add unreachable uidrange 10150-10150 pref 14500;"))
        assertFalse(script.contains("unreachable uidrange 1010358-1010358"))
        assertFalse(script.contains("unreachable uidrange 10151-10151"))

        val bypassRules = script.split(';').filter { it.contains("rule add") && it.contains("pref 14400") }
        assertTrue(bypassRules.all { it.contains("uidrange 10150-10150") })
        assertTrue(bypassRules.none { it.contains("lookup tun0") || it.contains("lookup vpn0") })
    }

    @Test
    fun testEmptyMapOnlyGeneratesCleanup() {
        val emptyMap = emptyMap<String, List<Int>>()
        val script = RouteRuleBuilder.buildFullSyncScript(emptyMap)

        assertTrue(script.contains("while /system/bin/ip rule del pref 14499 2>/dev/null; do :; done;"))
        assertTrue(script.contains("while /system/bin/ip rule del pref 14500 2>/dev/null; do :; done;"))
        assertFalse(script.contains("/system/bin/ip rule add"))
        assertFalse(script.contains("/system/bin/ip -6 rule add"))
    }

    @Test
    fun testFullSyncUsesMakeBeforeBreakTransientGuard() {
        val script = RouteRuleBuilder.buildFullSyncScript(
            channelToUidsMap = mapOf("rmnet_data2" to listOf(10251))
        )
        val addGuardIdx = script.indexOf("/system/bin/ip rule add uidrange 10251-10251 lookup rmnet_data2 pref 14499;")
        val delMainIdx = script.indexOf("while /system/bin/ip rule del pref 14500 2>/dev/null; do :; done;")
        val addMainIdx = script.indexOf("/system/bin/ip rule add uidrange 10251-10251 lookup rmnet_data2 pref 14500;")
        val finalDelGuardIdx = script.lastIndexOf("while /system/bin/ip rule del pref 14499 2>/dev/null; do :; done;")

        assertTrue(addGuardIdx >= 0)
        assertTrue(delMainIdx > addGuardIdx)
        assertTrue(addMainIdx > delMainIdx)
        assertTrue(finalDelGuardIdx > addMainIdx)
    }

    @Test
    fun testDeduplicationAndSorting() {
        val rules = mapOf("wlan0" to listOf(10500, 10200, 10500, 10100))
        val commands = RouteRuleBuilder.buildUidRoutingCommands(rules)

        // 3 unique UIDs * 3 (IPv4 + IPv6 + IPv6 unreachable) = 9 commands, sorted by UID
        assertEquals(9, commands.size)
        assertEquals("/system/bin/ip rule add uidrange 10100-10100 lookup wlan0 pref 14500;", commands[0])
        assertEquals("/system/bin/ip -6 rule add uidrange 10100-10100 lookup wlan0 pref 14500;", commands[1])
        assertEquals("/system/bin/ip -6 rule add unreachable uidrange 10100-10100 pref 14500;", commands[2])
        assertEquals("/system/bin/ip rule add uidrange 10200-10200 lookup wlan0 pref 14500;", commands[3])
        assertEquals("/system/bin/ip -6 rule add uidrange 10200-10200 lookup wlan0 pref 14500;", commands[4])
        assertEquals("/system/bin/ip -6 rule add unreachable uidrange 10200-10200 pref 14500;", commands[5])
        assertEquals("/system/bin/ip rule add uidrange 10500-10500 lookup wlan0 pref 14500;", commands[6])
        assertEquals("/system/bin/ip -6 rule add uidrange 10500-10500 lookup wlan0 pref 14500;", commands[7])
        assertEquals("/system/bin/ip -6 rule add unreachable uidrange 10500-10500 pref 14500;", commands[8])
    }

    @Test
    fun testBootRestoreScriptWaitsForRoutingTablesAndWatchesChanges() {
        val apply = "/system/bin/ip rule add uidrange 10150-10150 lookup wlan1 pref 14500; /system/bin/ip -6 rule add uidrange 10150-10150 lookup wlan1 pref 14500;"
        val script = RouteRuleBuilder.buildBootRestoreScript(apply, listOf("wlan1", "wlan0"))

        // Executable POSIX shell with a shebang
        assertTrue(script.startsWith("#!/system/bin/sh"))

        // Readiness probing must exist: service.d runs before the interfaces are connected.
        // Absolute paths are required because service.d runs under busybox, whose `ip` applet does
        // not understand `ip route show table <name>`.
        assertTrue(script.contains("is_ready()"))
        assertTrue(script.contains("/system/bin/ip -4 route show table wlan0"))
        assertTrue(script.contains("/system/bin/ip -6 route show table wlan0"))
        assertTrue(script.contains("/system/bin/grep -Eq '^default([[:space:]]|\$)'"))

        // Interfaces are validated, deduplicated and sorted
        assertTrue(script.contains("for _f in wlan0 wlan1; do"))

        // The snapshot is embedded verbatim and indented inside the function body
        assertTrue(script.contains("  $apply"))

        // Bounded wait, then apply only when every channel is ready; logging either way.
        assertTrue(script.contains("while [ \"\$_n\" -lt 36 ]; do"))
        assertTrue(script.contains("sleep 5"))
        assertTrue(script.contains("all channels ready (mask \$_state); applying rules"))
        assertTrue(script.contains("apply finished (rc=\$?)"))
        assertTrue(script.contains("skipping apply"))
        assertTrue(script.contains(RouteRuleBuilder.BOOT_LOG_PATH))
        assertTrue(script.contains("exit 0"))

        // No long-running watch loop: the shell reads the script incrementally, so the app rewriting it
        // (which happens on every sync) used to kill the running interpreter mid-flight.
        assertFalse(script.contains("_w="))
        assertFalse(script.contains("channel readiness changed"))

        // Every placeholder must have been substituted
        assertFalse(script.contains("@@"))
    }

    @Test
    fun bootReadinessAcceptsSplitRoutesOnlyForIdentifiedVpn() {
        val script = RouteRuleBuilder.buildBootRestoreScript(
            ":", listOf("tun0", "wg0", "wlan0"), vpnInterfaces = setOf("tun0")
        )
        val tunProbe = script.lineSequence().first { it.trimStart().startsWith("tun0)") }
        val wgProbe = script.lineSequence().first { it.trimStart().startsWith("wg0)") }
        val wifiProbe = script.lineSequence().first { it.trimStart().startsWith("wlan0)") }
        assertTrue(tunProbe.contains("type unicast dev tun0"))
        assertFalse(tunProbe.contains("^default"))
        assertTrue(wgProbe.contains("^default"))
        assertTrue(wifiProbe.contains("^default"))
    }

    @Test
    fun testBootRestoreScriptRejectsUnsafeInterfaces() {
        val script = RouteRuleBuilder.buildBootRestoreScript(
            "/system/bin/ip rule add uidrange 10150-10150 lookup wlan1 pref 14500;",
            listOf("wlan1", "wlan0; rm -rf /", "wlan0 && id", "")
        )

        assertTrue(script.contains("for _f in wlan1; do"))
        assertFalse(script.contains("rm -rf"))
        assertFalse(script.contains("&& id"))
    }

    @Test
    fun testBootRestoreScriptWithoutChannelsIsANoOp() {
        val script = RouteRuleBuilder.buildBootRestoreScript("", emptyList())

        assertTrue(script.contains("nothing to restore"))
        assertTrue(script.contains("exit 0"))
        // An empty `for` list would be a shell syntax error, so it must not be emitted at all
        assertFalse(script.contains("for _f in"))
        assertFalse(script.contains("@@"))
    }

    @Test
    fun testBootRestoreScriptKeepsShellVariablesLiteral() {
        val script = RouteRuleBuilder.buildBootRestoreScript(
            "/system/bin/ip rule add uidrange 10150-10150 lookup wlan1 pref 14500;",
            listOf("wlan1")
        )

        // Shell expansions must survive generation untouched (no Kotlin-side interpolation)
        assertTrue(script.contains("\$(/system/bin/date '+%Y-%m-%d %H:%M:%S')"))
        assertTrue(script.contains("(rc=\$?)"))
        assertTrue(script.contains("_st=\"\$_st\"\"1\""))
    }

    /**
     * Emits the generated boot-restore script into the build directory so it can be validated with a
     * real shell (`sh -n`, and an actual dry run). The generated text is non-trivial POSIX sh
     * (functions, `case`, arithmetic, nested loops) and a syntax error there would silently break
     * boot-time rule recovery on every reboot.
     */
    @Test
    fun testDumpGeneratedBootRestoreScriptForShellValidation() {
        val script = RouteRuleBuilder.buildBootRestoreScript(
            applyScript = "/system/bin/ip rule add uidrange 59999-59999 lookup wlan1 pref 14500; " +
                    "/system/bin/ip -6 rule add uidrange 59999-59999 lookup wlan1 pref 14500;",
            interfaces = listOf("wlan0", "wlan1", "rmnet_data3")
        )

        assertTrue(script.contains("for _f in rmnet_data3 wlan0 wlan1; do"))

        val out = java.io.File("build/generated-boot-restore.sh")
        out.parentFile?.mkdirs()
        out.writeText(script)
        assertTrue(out.length() > 0L)
    }

    @Test
    fun testParsePackageUidOutputKeepsCloneUidsAndRejectsJunk() {
        val lines = listOf(
            "package:com.tencent.mm uid:99910309", // XSpace (user 999) clone
            "package:com.discord uid:10531",       // primary install of a user app
            "package:android uid:1000",            // system uid -> rejected
            "package:com.android.nfc uid:1027",    // system uid -> rejected (same policy as syncAllRouteRules)
            "package:com.foo uid:",                // missing uid
            "garbage line"
        )

        val parsed = RouteRuleBuilder.parsePackageUidOutput(lines)

        assertEquals(2, parsed.size)
        assertEquals(99910309, parsed["com.tencent.mm"])
        assertEquals(10531, parsed["com.discord"])
        assertFalse(parsed.containsKey("android"))
        assertFalse(parsed.containsKey("com.android.nfc"))
        assertFalse(parsed.containsKey("com.foo"))
    }

    @Test
    fun testParsePackageUidOutputFiltersToWantedPackages() {
        val lines = listOf(
            "package:com.tencent.mm uid:99910309",
            "package:com.other.app uid:10500"
        )

        val parsed = RouteRuleBuilder.parsePackageUidOutput(lines, setOf("com.tencent.mm"))

        assertEquals(1, parsed.size)
        assertEquals(99910309, parsed["com.tencent.mm"])
        assertFalse(parsed.containsKey("com.other.app"))
    }

    @Test
    fun testSecondaryUserListingQueryAndParser() {
        val query = RouteRuleBuilder.buildSecondaryUserListingQuery()
        assertTrue(query.contains("cmd user list"))
        assertTrue(query.contains("users=\$(cmd user list 2>/dev/null) || exit \$?"))
        // Only numeric ids are iterated (word-splitting safety); user names are not collected, the UI
        // shows the numeric space id instead.
        assertTrue(query.contains("ids=\$(printf '%s\\n' \"\$users\""))
        assertTrue(query.contains("for id in \$ids"))
        assertTrue(query.contains("[ \"\$id\" = \"0\" ] && continue"))
        assertTrue(query.contains("echo \"USER \$id\""))
        assertTrue(query.contains("cmd package list packages -U --user \"\$id\""))
        assertTrue(query.contains("packages=\$(cmd package list packages -U --user \"\$id\" 2>/dev/null) || exit \$?"))
        assertTrue(query.contains("printf '%s\\n' \"\$packages\""))
        assertFalse(query.contains("USERNAME"))

        val parsed = RouteRuleBuilder.parseSecondaryUserListing(
            listOf(
                "USER 999",
                "package:com.tencent.mm uid:99910309",
                "package:android uid:99901000",
                "USER 10",
                "package:com.tencent.mm uid:1010309",
                "package:com.android.shell uid:1002000",
                "package:com.example.wronguser uid:10309"
            )
        )

        assertEquals(2, parsed.size)
        assertEquals(999, parsed[0].userId)
        assertEquals(mapOf("com.tencent.mm" to 99910309), parsed[0].packageUids)
        assertEquals(10, parsed[1].userId)
        assertEquals(mapOf("com.tencent.mm" to 1010309), parsed[1].packageUids)

        val emptyWithSentinel = RouteRuleBuilder.parseSecondaryUserListingWithSentinel(
            listOf(RouteRuleBuilder.SECONDARY_QUERY_SENTINEL)
        )
        assertTrue(emptyWithSentinel.succeeded)
        assertTrue(emptyWithSentinel.installs.isEmpty())

        val timedOut = RouteRuleBuilder.parseSecondaryUserListingWithSentinel(
            listOf("USER 10", "package:com.tencent.mm uid:1010309")
        )
        assertFalse(timedOut.succeeded)
        assertTrue(timedOut.installs.isEmpty())
    }

    @Test
    fun testRuleKeyRoundTrip() {
        assertEquals("com.tencent.mm", RouteRuleBuilder.ruleKey("com.tencent.mm", 0))
        assertEquals("com.tencent.mm@999", RouteRuleBuilder.ruleKey("com.tencent.mm", 999))

        assertEquals("com.tencent.mm" to 0, RouteRuleBuilder.parseRuleKey("com.tencent.mm"))
        assertEquals("com.tencent.mm" to 999, RouteRuleBuilder.parseRuleKey("com.tencent.mm@999"))
        // malformed / absent suffix falls back to a primary-user key
        assertEquals("com.tencent.mm@abc" to 0, RouteRuleBuilder.parseRuleKey("com.tencent.mm@abc"))
        assertEquals("@999" to 0, RouteRuleBuilder.parseRuleKey("@999"))
    }

    @Test
    fun testRuleCacheRoundTripAndValidation() {
        val cache = RouteRuleBuilder.buildRuleCacheText(
            mapOf(
                10530 to "wlan1",
                99910309 to "wlan1",
                10309 to "rmnet_data3",
                1030 to "wlan1",           // system uid -> dropped
                10531 to "wlan0;rm -rf /"  // malformed interface -> dropped
            )
        )

        assertEquals("10309 rmnet_data3\n10530 wlan1\n99910309 wlan1", cache)

        val parsed = RouteRuleBuilder.parseRuleCache(cache)
        assertEquals(3, parsed.size)
        assertEquals("rmnet_data3", parsed[10309])
        assertEquals("wlan1", parsed[10530])
        assertEquals("wlan1", parsed[99910309])
    }

    @Test
    fun testRuleCacheParsingIgnoresJunk() {
        val parsed = RouteRuleBuilder.parseRuleCache(
            "# published by MultiRoute\n" +
                    "10530 wlan1\n" +
                    "999 wlan1\n" +              // system uid -> dropped
                    "garbage line\n" +
                    "10531\n" +                  // no interface -> dropped
                    "10532 wlan0 extra-column\n" +
                    "10533 wlan0;rm -rf /\n"     // injection attempt -> dropped
        )

        assertEquals(2, parsed.size)
        assertEquals("wlan1", parsed[10530])
        assertEquals("wlan0", parsed[10532])
        assertFalse(parsed.containsKey(10531))
        assertFalse(parsed.containsKey(10533))
        assertTrue(RouteRuleBuilder.parseRuleCache(null).isEmpty())
        assertTrue(RouteRuleBuilder.parseRuleCache("").isEmpty())
    }

    @Test
    fun testUidListRoundTrip() {
        assertEquals(setOf(10530, 10301), RouteRuleBuilder.parseUidList("10530;10301"))
        assertEquals(setOf(10530), RouteRuleBuilder.parseUidList(" 10530 ; 999 ; junk ; 10530 "))
        assertTrue(RouteRuleBuilder.parseUidList(null).isEmpty())

        assertEquals("10301;10530", RouteRuleBuilder.buildUidList(listOf(10530, 10301, 10530, 999)))
        assertEquals("", RouteRuleBuilder.buildUidList(emptyList()))
    }

    @Test
    fun testMergeCellularUidsOnlyTakesBackOurOwnEntries() {
        // The platform list already holds a UID owned by something else; we add one for an assignment.
        val (platform1, ours1) = RouteRuleBuilder.mergeCellularUids(
            platform = setOf(20001), assigned = setOf(10301), ours = emptySet()
        )
        assertEquals(setOf(10301, 20001), platform1)
        assertEquals(setOf(10301), ours1)

        // Unassigning takes back only what we added; the foreign entry survives.
        val (platform2, ours2) = RouteRuleBuilder.mergeCellularUids(
            platform = platform1, assigned = emptySet(), ours = ours1
        )
        assertEquals(setOf(20001), platform2)
        assertTrue(ours2.isEmpty())

        // A UID that was present before we ever touched it is never recorded as ours, so it can never be
        // removed by us later.
        val (platform3, ours3) = RouteRuleBuilder.mergeCellularUids(
            platform = setOf(20001), assigned = setOf(20001), ours = emptySet()
        )
        assertEquals(setOf(20001), platform3)
        assertTrue(ours3.isEmpty())
        val (platform4, _) = RouteRuleBuilder.mergeCellularUids(
            platform = platform3, assigned = emptySet(), ours = ours3
        )
        assertEquals(setOf(20001), platform4)
    }

    @Test
    fun testBuildMobileDataPreferredUidsCommandQuotesAndDeletesWhenEmpty() {
        assertEquals(
            "/system/bin/settings delete secure mobile_data_preferred_uids",
            RouteRuleBuilder.buildMobileDataPreferredUidsCommand(emptyList())
        )
        assertEquals(
            "/system/bin/settings put secure mobile_data_preferred_uids '10251;10530'",
            RouteRuleBuilder.buildMobileDataPreferredUidsCommand(listOf(10530, 10251, 10530, 999))
        )
    }

    @Test
    fun testBootRestoreScriptIncludesUninstallCellularCleanupAcrossAllBranches() {
        val managed = setOf(10251, 10405)

        val emptyNoop = RouteRuleBuilder.buildBootRestoreScript("", emptyList(), managedCellularUids = managed)
        assertTrue(emptyNoop.contains("case \";10251;10405;\" in"))
        assertTrue(emptyNoop.contains("/system/bin/settings delete secure mobile_data_preferred_uids"))
        assertTrue(emptyNoop.indexOf("10251;10405") < emptyNoop.indexOf("rm -f /data/adb/service.d/00-multiroute-restore.sh"))

        val independent = RouteRuleBuilder.buildBootRestoreScript(
            "/system/bin/ip -6 rule add unreachable uidrange 10251-10251 pref 12850;",
            emptyList(),
            managedCellularUids = managed
        )
        assertTrue(independent.contains("case \";10251;10405;\" in"))
        assertTrue(independent.contains("/system/bin/settings put secure mobile_data_preferred_uids"))

        val normal = RouteRuleBuilder.buildBootRestoreScript(
            "/system/bin/ip rule add uidrange 10251-10251 lookup rmnet_data1 pref 14500;",
            listOf("rmnet_data1"),
            managedCellularUids = managed
        )
        assertTrue(normal.contains("case \";10251;10405;\" in"))
        assertTrue(normal.indexOf("10251;10405") < normal.indexOf("rm -f /data/adb/service.d/00-multiroute-restore.sh"))

        val withoutManaged = RouteRuleBuilder.buildBootRestoreScript(
            "/system/bin/ip rule add uidrange 10251-10251 lookup rmnet_data1 pref 14500;",
            listOf("rmnet_data1")
        )
        assertFalse(withoutManaged.contains("_mr_mdp="))
    }

    @Test
    fun testBootRestoreScriptClearsStaleDynamicCellularUidsBeforeFirstSync() {
        val stale = setOf(10148, 10168)

        val stub = RouteRuleBuilder.buildBootRestoreScript(
            "",
            emptyList(),
            managedCellularUids = stale,
            clearCellularOnBootUids = stale
        )
        assertTrue(stub.contains("_mr_boot=\$(/system/bin/settings get global boot_count 2>/dev/null)"))
        assertTrue(stub.contains("\"\$_mr_cache_boot\" != \"#boot:\$_mr_boot\""))
        assertTrue(stub.contains("case \";10148;10168;\" in"))
        assertTrue(stub.contains("cleared stale dynamic cellular preferred UIDs"))
        assertTrue(stub.contains("no channels configured; nothing to restore"))
        assertFalse(stub.contains("@@"))

        val withChannels = RouteRuleBuilder.buildBootRestoreScript(
            "/system/bin/ip rule add uidrange 10251-10251 lookup wlan1 pref 14500;",
            listOf("wlan1"),
            managedCellularUids = stale,
            clearCellularOnBootUids = stale
        )
        assertTrue(withChannels.contains("\"\$_mr_cache_boot\" != \"#boot:\$_mr_boot\""))
        assertTrue(withChannels.contains("case \";10148;10168;\" in"))
        assertFalse(withChannels.contains("@@"))

        val independent = RouteRuleBuilder.buildBootRestoreScript(
            "/system/bin/ip -6 rule add unreachable uidrange 10251-10251 pref 12850;",
            emptyList(),
            managedCellularUids = stale,
            clearCellularOnBootUids = stale
        )
        assertTrue(independent.contains("\"\$_mr_cache_boot\" != \"#boot:\$_mr_boot\""))
        assertTrue(independent.contains("case \";10148;10168;\" in"))
        assertFalse(independent.contains("@@"))
    }

    @Test
    fun testParseKernelUidRules() {
        val parsed = RouteRuleBuilder.parseKernelUidRules(
            listOf(
                "14500:\tfrom all uidrange 10530-10530 lookup wlan1",
                "14500:\tfrom all uidrange 99910315-99910315 lookup wlan0",
                "14400:\tfrom all to 192.168.0.0/16 lookup main",   // other preference -> ignored
                "14500:\tfrom all uidrange 1-2 lookup wlan0",       // range instead of one UID -> ignored
                "14500:\tfrom all uidrange 1030-1030 lookup wlan0", // system UID -> ignored
                "14500:\tfrom all uidrange 10315-10315 lookup 1056" // numeric table name is kept as is
            )
        )

        assertEquals(
            mapOf(10530 to "wlan1", 99910315 to "wlan0", 10315 to "1056"),
            parsed
        )
        assertTrue(RouteRuleBuilder.parseKernelUidRules(emptyList()).isEmpty())
    }

    @Test
    fun testDnsRedirectCommands() {
        // Nothing to redirect: the chain is flushed and the jump dropped, so the feature can be turned off
        // without leaving NAT rules behind.
        val empty = RouteRuleBuilder.buildDnsRedirectCommands(emptyMap())
        assertTrue(empty.any { it.contains("nat -F ${RouteRuleBuilder.DNS_NAT_CHAIN}") })
        assertTrue(empty.any { it.contains("nat -D OUTPUT -j ${RouteRuleBuilder.DNS_NAT_CHAIN}") })
        assertFalse(empty.any { it.contains("DNAT") })

        val cmds = RouteRuleBuilder.buildDnsRedirectCommands(
            mapOf(
                10530 to listOf("192.168.124.1"),
                99910315 to listOf("192.168.137.1")
            )
        ).joinToString("\n")
        assertTrue(cmds.contains("-m owner --uid-owner 10530 -p udp --dport 53 -j DNAT --to-destination 192.168.124.1:53"))
        assertTrue(cmds.contains("-m owner --uid-owner 10530 -p tcp --dport 53 -j DNAT --to-destination 192.168.124.1:53"))
        assertTrue(cmds.contains("--uid-owner 99910315 -p udp --dport 53 -j DNAT --to-destination 192.168.137.1:53"))
        assertTrue(cmds.contains("nat -C OUTPUT -j ${RouteRuleBuilder.DNS_NAT_CHAIN}"))

        // A useless resolver or a system UID must not produce a rule.
        assertFalse(
            RouteRuleBuilder.buildDnsRedirectCommands(mapOf(10530 to listOf("not-an-ip")))
                .any { it.contains("DNAT") }
        )
        assertFalse(
            RouteRuleBuilder.buildDnsRedirectCommands(mapOf(1000 to listOf("1.1.1.1")))
                .any { it.contains("DNAT") }
        )
    }

    @Test
    fun testResolveUidResolvers() {
        val resolvers = RouteRuleBuilder.resolveUidResolvers(
            channelToUidsMap = mapOf("wlan1" to listOf(10530), "rmnet_data3" to listOf(10301)),
            // IPv6 entries are dropped here: the redirect rule is an iptables rule.
            channelResolvers = mapOf("wlan1" to listOf("192.168.124.1"), "rmnet_data3" to listOf("::1", "10.0.0.1"))
        )
        assertEquals(listOf("192.168.124.1"), resolvers[10530])
        assertEquals(listOf("10.0.0.1"), resolvers[10301])

        // A channel without a known resolver, or the feature being off, redirects nothing.
        assertTrue(RouteRuleBuilder.resolveUidResolvers(mapOf("wlan9" to listOf(10530)), mapOf("wlan1" to listOf("1.1.1.1"))).isEmpty())
        assertTrue(RouteRuleBuilder.resolveUidResolvers(mapOf("wlan1" to listOf(10530)), emptyMap()).isEmpty())

        // Excluded UIDs (active VPN owners) are skipped from DNS DNAT while keeping other UIDs.
        val filtered = RouteRuleBuilder.resolveUidResolvers(
            channelToUidsMap = mapOf("rmnet_data3" to listOf(10251, 10365)),
            channelResolvers = mapOf("rmnet_data3" to listOf("202.96.128.86")),
            excludedUids = setOf(10251)
        )
        assertFalse(filtered.containsKey(10251))
        assertEquals(listOf("202.96.128.86"), filtered[10365])
    }

    @Test
    fun testFullSyncScriptExcludesVpnOwnerFromDnsDnatAndPreservesEgressWithFwmark() {
        val script = RouteRuleBuilder.buildFullSyncScript(
            channelToUidsMap = mapOf(
                "rmnet_data3" to listOf(10251, 10365),
                "tun0" to listOf(10364)
            ),
            channelResolvers = mapOf(
                "rmnet_data3" to listOf("202.96.128.86"),
                "tun0" to listOf("198.18.0.2")
            ),
            vpnInterfaces = setOf("tun0"),
            dnsExcludedUids = setOf(10251)
        )

        // VPN owner (10251) still gets its pref 14500 policy route, but NOT DNS DNAT or DNS fwmark.
        assertTrue(script.contains("/system/bin/ip rule add uidrange 10251-10251 lookup rmnet_data3 pref 14500;"))
        assertFalse(script.contains("--uid-owner 10251"))

        // Non-excluded UIDs get fwmark in mangle OUTPUT, matching pref 12800 ip rule, DNAT, and SNAT MASQUERADE.
        assertEquals(12800, RouteRuleBuilder.DNS_MARK_PREF)
        assertTrue(RouteRuleBuilder.DNS_MARK_PREF in 12501..12999)
        assertTrue(script.contains("rule del pref ${RouteRuleBuilder.DNS_MARK_PREF}"))
        assertTrue(script.contains("rule del pref ${RouteRuleBuilder.LEGACY_DNS_MARK_PREF}"))
        assertTrue(script.contains("-t mangle -A ${RouteRuleBuilder.DNS_MANGLE_CHAIN} -m owner --uid-owner 10365 -p udp --dport 53 -j MARK --set-xmark 0x01000000/${RouteRuleBuilder.DNS_FWMARK_MASK};"))
        assertTrue(script.contains("/system/bin/ip rule add fwmark 0x01000000/${RouteRuleBuilder.DNS_FWMARK_MASK} lookup rmnet_data3 pref ${RouteRuleBuilder.DNS_MARK_PREF};"))
        assertTrue(script.contains("-t mangle -A ${RouteRuleBuilder.DNS_MANGLE_CHAIN} -m owner --uid-owner 10364 -p udp --dport 53 -j MARK --set-xmark 0x02000000/${RouteRuleBuilder.DNS_FWMARK_MASK};"))
        assertTrue(script.contains("/system/bin/ip rule add fwmark 0x02000000/${RouteRuleBuilder.DNS_FWMARK_MASK} lookup tun0 pref ${RouteRuleBuilder.DNS_MARK_PREF};"))
        assertTrue(script.contains("-t nat -A ${RouteRuleBuilder.DNS_SNAT_CHAIN} -m mark ! --mark 0x0/${RouteRuleBuilder.DNS_FWMARK_MASK} -j MASQUERADE;"))
        assertTrue(script.contains("-t nat -A ${RouteRuleBuilder.DNS_NAT_CHAIN} -m owner --uid-owner 10364 -p udp --dport 53 -j DNAT --to-destination 198.18.0.2:53;"))

        // Empty sync cleans up mangle/SNAT jumps as well.
        val empty = RouteRuleBuilder.buildDnsRedirectCommands(emptyMap()).joinToString("\n")
        assertTrue(empty.contains("-t mangle -D OUTPUT -j ${RouteRuleBuilder.DNS_MANGLE_CHAIN}"))
        assertTrue(empty.contains("-t nat -D POSTROUTING -j ${RouteRuleBuilder.DNS_SNAT_CHAIN}"))
    }

    @Test
    fun testBootRestoreScriptTightensPermissionsAndSelfCleansOnUninstall() {
        val script = RouteRuleBuilder.buildBootRestoreScript(":", listOf("wlan0"))
        assertTrue(script.contains("chmod 700 /data/adb/multiroute"))
        assertTrue(script.contains("chmod 600 \"${RouteRuleBuilder.BOOT_LOG_PATH}\""))
        assertTrue(script.contains("cleanup_if_uninstalled()"))
        assertTrue(script.contains("/system/bin/pm path android"))
        assertTrue(script.contains("/system/bin/pm path io.github.linoleic.multiroute"))
        assertTrue(script.contains("rm -f /data/adb/service.d/00-multiroute-restore.sh"))
        // Must invoke cleanup_if_uninstalled before, inside, and after the readiness wait loop
        val invocations = script.lineSequence().count { it.trim() == "cleanup_if_uninstalled" }
        assertEquals(3, invocations)
    }

    @Test
    fun testSlaGuardCommandsAndOrdering() {
        val activeCmds = RouteRuleBuilder.buildSlaGuardCommands(setOf("tun0", "bad;iface", "tun0")).joinToString(" ")
        assertTrue(activeCmds.contains("while /system/bin/iptables -t mangle -D OUTPUT -j ${RouteRuleBuilder.SLA_GUARD_MANGLE_CHAIN} 2>/dev/null; do :; done;"))
        assertTrue(activeCmds.contains("-t mangle -A ${RouteRuleBuilder.SLA_GUARD_MANGLE_CHAIN} -o tun0 -j ACCEPT;"))
        assertTrue(activeCmds.contains("${RouteRuleBuilder.QCOM_SLM_WRAPPER_CHAIN}"))
        assertTrue(activeCmds.contains("-t mangle -I OUTPUT \"\$_mr_slm\" -j ${RouteRuleBuilder.SLA_GUARD_MANGLE_CHAIN};"))
        assertFalse(activeCmds.contains("bad;iface"))

        val emptyCmds = RouteRuleBuilder.buildSlaGuardCommands(emptySet()).joinToString(" ")
        assertTrue(emptyCmds.contains("-t mangle -D OUTPUT -j ${RouteRuleBuilder.SLA_GUARD_MANGLE_CHAIN}"))
        assertTrue(emptyCmds.contains("-t mangle -F ${RouteRuleBuilder.SLA_GUARD_MANGLE_CHAIN}"))
        assertTrue(emptyCmds.contains("-t mangle -X ${RouteRuleBuilder.SLA_GUARD_MANGLE_CHAIN}"))
        assertFalse(emptyCmds.contains("-I OUTPUT"))

        val defaultModeScript = RouteRuleBuilder.buildFullSyncScript(emptyMap(), vpnInterfaces = setOf("tun0"))
        assertTrue(defaultModeScript.contains("-t mangle -A ${RouteRuleBuilder.SLA_GUARD_MANGLE_CHAIN} -o tun0 -j ACCEPT;"))

        val dnsCmds = RouteRuleBuilder.buildDnsRedirectCommands(
            uidResolvers = mapOf(10365 to listOf("202.96.128.86")),
            uidInterfaces = mapOf(10365 to "rmnet_data4")
        ).joinToString(" ")
        assertTrue(dnsCmds.contains("-t mangle -I OUTPUT 1 -j ${RouteRuleBuilder.DNS_MANGLE_CHAIN};"))
    }

    @Test
    fun testParseSlaGuardStatus() {
        assertEquals(
            RouteRuleBuilder.SlaGuardStatus(qcomSlaPresent = false, guardProtected = false),
            RouteRuleBuilder.parseSlaGuardStatus(listOf("-P OUTPUT ACCEPT", "-A OUTPUT -j qcom_NWMGR"))
        )
        assertEquals(
            RouteRuleBuilder.SlaGuardStatus(qcomSlaPresent = true, guardProtected = false),
            RouteRuleBuilder.parseSlaGuardStatus(listOf("-P OUTPUT ACCEPT", "-A OUTPUT -j qcom_SLM_wapper"))
        )
        assertEquals(
            RouteRuleBuilder.SlaGuardStatus(qcomSlaPresent = true, guardProtected = true),
            RouteRuleBuilder.parseSlaGuardStatus(
                listOf("-P OUTPUT ACCEPT", "-A OUTPUT -j MULTIROUTE_SLA_GUARD", "-A OUTPUT -j qcom_SLM_wapper")
            )
        )
        assertEquals(
            RouteRuleBuilder.SlaGuardStatus(qcomSlaPresent = true, guardProtected = false),
            RouteRuleBuilder.parseSlaGuardStatus(
                listOf("-P OUTPUT ACCEPT", "-A OUTPUT -j qcom_SLM_wapper", "-A OUTPUT -j MULTIROUTE_SLA_GUARD")
            )
        )
    }

    @Test
    fun testVpnCidrPassthroughCommandsAndFullSyncCleanup() {
        val targets = listOf(
            VpnIntranetPassthroughPolicy.VpnPassthroughTarget(
                interfaceName = "tun2",
                ownerPackage = "com.tailscale.ipn",
                ownerUid = 10569,
                prefixes = listOf("100.67.4.106/32", "fd7a:115c:a1e0::/48", "fe80::/64")
            )
        )
        val cmds = RouteRuleBuilder.buildVpnCidrPassthroughCommands(targets).joinToString("\n")
        assertTrue(cmds.contains("/system/bin/ip rule add iif lo uidrange 0-10568 to 100.67.4.106/32 lookup tun2 pref 12900;"))
        assertTrue(cmds.contains("/system/bin/ip rule add iif lo uidrange 10570-${VpnIntranetPassthroughPolicy.MAX_UID_RANGE} to 100.67.4.106/32 lookup tun2 pref 12900;"))
        assertTrue(cmds.contains("/system/bin/ip -6 rule add iif lo uidrange 0-10568 to fd7a:115c:a1e0::/48 lookup tun2 pref 12900;"))
        assertFalse(cmds.contains("fe80::/64"))

        val script = RouteRuleBuilder.buildFullSyncScript(
            channelToUidsMap = emptyMap(),
            vpnInterfaces = setOf("tun0", "tun2"),
            vpnCidrTargets = targets
        )
        assertTrue(script.contains("rule del pref 12900"))
        assertTrue(script.contains("ip -6 rule del pref 12900"))
        assertTrue(script.contains("to 100.67.4.106/32 lookup tun2 pref 12900;"))
    }

    @Test
    fun testIpv6DisableCommandsAndParsing() {
        val supported = Ipv6KernelCapabilities(probed = true, ip6Rule = true)
        val cmds = RouteRuleBuilder.buildIpv6DisableCommands(
            listOf(10500, 10200, 10500, 1000, 99910309),
            capabilities = supported
        )
        assertEquals(
            listOf(
                "/system/bin/ip -6 rule add unreachable uidrange 10200-10200 pref 12850;",
                "/system/bin/ip -6 rule add unreachable uidrange 10500-10500 pref 12850;",
                "/system/bin/ip -6 rule add unreachable uidrange 99910309-99910309 pref 12850;"
            ),
            cmds
        )

        val unsupported = Ipv6KernelCapabilities(probed = true, ip6Rule = false)
        assertTrue(RouteRuleBuilder.buildIpv6DisableCommands(listOf(10500), capabilities = unsupported).isEmpty())

        val parsed = RouteRuleBuilder.parseKernelIpv6DisabledUids(
            listOf(
                "12850:\tfrom all uidrange 10305-10305 unreachable",
                "12850:\tfrom all uidrange 99910309-99910309 unreachable",
                "12850:\tfrom all uidrange 1000-1000 unreachable",
                "14500:\tfrom all uidrange 10500-10500 unreachable"
            )
        )
        assertEquals(setOf(10305, 99910309), parsed)
    }

    @Test
    fun testIpv6DnsThreeTierFallback() {
        val channelMap = mapOf("wlan0" to listOf(10305, 10306), "rmnet_data0" to listOf(10307))
        val resolvers = mapOf(
            "wlan0" to listOf("192.168.1.1", "3a77:2c88:73a5::1"),
            // IPv6-only channel has no IPv4 resolver -> must NOT be rejected in L2/L3
            "rmnet_data0" to listOf("240e:4c:4008::1")
        )

        // Tier L1: ip6tables -t nat + mangle + ip6 rule
        val l1Caps = Ipv6KernelCapabilities(
            probed = true,
            ip6Rule = true,
            ip6tablesFilter = true,
            ip6tablesMangle = true,
            ip6tablesNat = true
        )
        val l1Script = RouteRuleBuilder.buildFullSyncScript(
            channelToUidsMap = channelMap,
            channelResolvers = resolvers,
            ipv6DisabledUids = setOf(10306),
            ipv6Capabilities = l1Caps
        )
        assertTrue(l1Script.contains("-6 rule add unreachable uidrange 10306-10306 pref 12850;"))
        assertTrue(l1Script.contains("-t nat -A ${RouteRuleBuilder.DNS6_NAT_CHAIN} -m owner --uid-owner 10305 ! -d ::1/128 -p udp --dport 53 -j DNAT --to-destination [3a77:2c88:73a5::1]:53;"))
        assertTrue(l1Script.contains("-t mangle -A ${RouteRuleBuilder.DNS6_MANGLE_CHAIN} -m owner --uid-owner 10305 ! -d ::1/128 -p udp --dport 53 -j MARK"))
        assertTrue(l1Script.contains("-6 rule add fwmark 0x02000000/${RouteRuleBuilder.DNS_FWMARK_MASK} lookup wlan0 pref ${RouteRuleBuilder.DNS_MARK_PREF};"))
        assertTrue(l1Script.contains("-t nat -A ${RouteRuleBuilder.DNS6_SNAT_CHAIN} -m mark ! --mark 0x0/${RouteRuleBuilder.DNS_FWMARK_MASK} -j MASQUERADE;"))
        assertFalse(l1Script.contains("-t filter -A ${RouteRuleBuilder.DNS6_FILTER_CHAIN}"))

        // Tier L2 (tablet kernel): no ip6tables -t nat, filter REJECT for IPv4-capable channels only
        val l2Caps = Ipv6KernelCapabilities(
            probed = true,
            ip6Rule = true,
            ip6RuleDport = false,
            ip6tablesFilter = true,
            ip6tablesMangle = true,
            ip6tablesNat = false
        )
        val l2Script = RouteRuleBuilder.buildFullSyncScript(
            channelToUidsMap = channelMap,
            channelResolvers = resolvers,
            ipv6DisabledUids = setOf(10306),
            ipv6Capabilities = l2Caps
        )
        assertFalse(l2Script.contains("ip6tables -t nat"))
        assertTrue(l2Script.contains("-t filter -A ${RouteRuleBuilder.DNS6_FILTER_CHAIN} -m owner --uid-owner 10305 ! -d ::1/128 -p udp --dport 53 -j REJECT --reject-with icmp6-port-unreachable;"))
        assertTrue(l2Script.contains("-t filter -A ${RouteRuleBuilder.DNS6_FILTER_CHAIN} -m owner --uid-owner 10305 ! -d ::1/128 -p tcp --dport 53 -j REJECT --reject-with tcp-reset;"))
        // 10306 already has IPv6 disabled globally via pref 12850; 10307 has IPv6-only channel -> neither gets REJECT
        assertFalse(l2Script.contains("${RouteRuleBuilder.DNS6_FILTER_CHAIN} -m owner --uid-owner 10306"))
        assertFalse(l2Script.contains("${RouteRuleBuilder.DNS6_FILTER_CHAIN} -m owner --uid-owner 10307"))

        // Tier L3: no ip6tables at all, ip -6 rule dport unreachable
        val l3Caps = Ipv6KernelCapabilities(
            probed = true,
            ip6Rule = true,
            ip6RuleDport = true,
            ip6tablesFilter = false,
            ip6tablesMangle = false,
            ip6tablesNat = false
        )
        val l3Script = RouteRuleBuilder.buildFullSyncScript(
            channelToUidsMap = channelMap,
            channelResolvers = resolvers,
            ipv6Capabilities = l3Caps
        )
        assertFalse(l3Script.contains("/system/bin/ip6tables"))
        assertTrue(l3Script.contains("/system/bin/ip -6 rule add uidrange 10305-10305 ipproto udp dport 53 unreachable pref 12810;"))
        assertTrue(l3Script.contains("/system/bin/ip -6 rule add uidrange 10305-10305 ipproto tcp dport 53 unreachable pref 12810;"))

        // Unavailable: neither filter nor dport -> no ip6tables or 12810 commands
        val unavailableCaps = Ipv6KernelCapabilities(probed = true, ip6Rule = true)
        val unavailableScript = RouteRuleBuilder.buildFullSyncScript(
            channelToUidsMap = channelMap,
            channelResolvers = resolvers,
            ipv6Capabilities = unavailableCaps
        )
        assertFalse(unavailableScript.contains("/system/bin/ip6tables"))
        assertFalse(unavailableScript.contains("dport 53 unreachable pref 12810"))
    }

    @Test
    fun testBootRestoreScriptWithChannelIndependentRulesOnly() {
        val apply = "/system/bin/ip -6 rule add unreachable uidrange 10305-10305 pref 12850;"
        val script = RouteRuleBuilder.buildBootRestoreScript(apply, emptyList())
        assertTrue(script.contains("applying channel-independent rules"))
        assertTrue(script.contains(apply))
        assertFalse(script.contains("for _f in"))
        assertFalse(script.contains("@@"))
    }

    @Test
    fun testOfflineBlockAndStrictFailClosedRules() {
        val script = RouteRuleBuilder.buildFullSyncScript(
            channelToUidsMap = mapOf("rmnet_data0" to listOf(10400)),
            connectedPrefixes = mapOf("rmnet_data0" to listOf("10.0.0.0/24")),
            offlineBlockedUids = setOf(10401),
            strictFailClosedUids = setOf(10400)
        )
        assertTrue(script.contains("/system/bin/ip rule add uidrange 10400-10400 lookup rmnet_data0 pref 14500;"))
        assertTrue(script.contains("/system/bin/ip rule add unreachable uidrange 10400-10400 pref 14500;"))
        assertTrue(script.contains("/system/bin/ip -6 rule add unreachable uidrange 10400-10400 pref 14500;"))
        assertTrue(script.contains("/system/bin/ip rule add unreachable uidrange 10401-10401 pref 14500;"))
        assertTrue(script.contains("/system/bin/ip -6 rule add unreachable uidrange 10401-10401 pref 14500;"))
        assertFalse(script.contains("uidrange 10401-10401 lookup"))
        assertFalse(script.contains("uidrange 10401-10401 to 192.168.0.0/16"))

        val parsed = RouteRuleBuilder.parseKernelUidRules(
            listOf(
                "14500:\tfrom all uidrange 10400-10400 lookup rmnet_data0",
                "14500:\tfrom all uidrange 10400-10400 unreachable",
                "14500:\tfrom all uidrange 10401-10401 unreachable"
            ),
            includeUnreachable = true
        )
        assertEquals(mapOf(10400 to "rmnet_data0", 10401 to "unreachable"), parsed)
    }
}
