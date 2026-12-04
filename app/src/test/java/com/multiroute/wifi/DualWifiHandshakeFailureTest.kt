package com.multiroute.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualWifiHandshakeFailureTest {
    @Test
    fun detectsWpaSupplicantAssocRejectOnSecondaryInterface() {
        val logs = listOf(
            "11-23 16:44:31.512 25308 25308 I wpa_supplicant: wlan1: CTRL-EVENT-ASSOC-REJECT bssid=40:31:3c:0e:52:f2 status_code=1"
        )
        assertEquals(
            SecondaryConnectionFailure.AP_REJECTED,
            parseSecondaryConnectionFailure(logs, targetBssid = "40:31:3C:0E:52:F2", primaryIface = "wlan0")
        )
    }

    @Test
    fun detectsApFullWhenAssocRejectStatusCodeIs17() {
        val logs = listOf(
            "11-23 16:44:31.512 25308 25308 I wpa_supplicant: wlan1: CTRL-EVENT-ASSOC-REJECT bssid=40:31:3c:0e:52:f2 status_code=17"
        )
        assertEquals(
            SecondaryConnectionFailure.AP_FULL,
            parseSecondaryConnectionFailure(logs, targetBssid = "40:31:3C:0E:52:F2", primaryIface = "wlan0")
        )
    }

    @Test
    fun detectsAndroid16WifiClientModeImplAssocRejectionOnWlan1() {
        val logs = listOf(
            "11-23 16:44:31.513  3525  5207 D WifiClientModeImpl[15149118:wlan1]: L2ConnectingState: Association rejection  ssid: \"merciful\" bssid: 40:31:3c:0e:52:f2 statusCode: 1 timedOut: false"
        )
        assertEquals(
            SecondaryConnectionFailure.AP_REJECTED,
            parseSecondaryConnectionFailure(logs, targetBssid = "40:31:3c:0e:52:f2", primaryIface = "wlan0")
        )
    }

    @Test
    fun detectsWrongPasswordVariantsOnSecondaryInterface() {
        val wrongKey = listOf(
            "11-23 16:44:31.500 25308 25308 I wpa_supplicant: wlan1: CTRL-EVENT-ASSOC-REJECT WRONG_KEY"
        )
        val fourWay = listOf(
            "11-23 16:44:31.500 25308 25308 I wpa_supplicant: wlan1: WPA: 4-Way Handshake failed - pre-shared key may be incorrect"
        )
        assertEquals(SecondaryConnectionFailure.WRONG_PASSWORD, parseSecondaryConnectionFailure(wrongKey))
        assertEquals(SecondaryConnectionFailure.WRONG_PASSWORD, parseSecondaryConnectionFailure(fourWay))
    }

    @Test
    fun detectsDhcpTimeoutFromIpConfigLostAndDhcpQuitAfterL2() {
        val eventLogs = listOf(
            "11-29 10:56:29.752 CMD_IP_CONFIGURATION_LOST lastRssi=-59 interfaceName=wlan1 interfaceRole=ROLE_CLIENT_SECONDARY_LONG_LIVED",
            "11-29 10:56:29.841 NETWORK_DISCONNECTION_EVENT local_gen=true reason=3:DEAUTH_LEAVING interfaceName=wlan1"
        )
        assertEquals(
            SecondaryConnectionFailure.DHCP_TIMEOUT,
            parseSecondaryConnectionFailure(eventLogs, primaryIface = "wlan0")
        )

        val dhcpQuitLogs = listOf(
            "11-29 11:13:53.244 D/DhcpClient( 5751): doQuit"
        )
        assertNull(
            parseSecondaryConnectionFailure(dhcpQuitLogs, primaryIface = "wlan0", sawSecondaryL2WithoutIp = false)
        )
        assertEquals(
            SecondaryConnectionFailure.DHCP_TIMEOUT,
            parseSecondaryConnectionFailure(dhcpQuitLogs, primaryIface = "wlan0", sawSecondaryL2WithoutIp = true)
        )
    }

    @Test
    fun detectsNetworkNotFoundAndHostDisconnect() {
        val notFound = listOf(
            "11-29 11:13:10.000 D/WifiClientModeImpl[wlan1]: CMD_START_CONNECT NETWORK_NOT_FOUND"
        )
        val peerDeauth = listOf(
            "11-29 11:13:20.000 I/WifiEvents: NETWORK_DISCONNECTION_EVENT local_gen=false reason=3 interfaceName=wlan1"
        )
        assertEquals(SecondaryConnectionFailure.NETWORK_NOT_FOUND, parseSecondaryConnectionFailure(notFound, primaryIface = "wlan0"))
        assertEquals(SecondaryConnectionFailure.HOST_DISCONNECTED, parseSecondaryConnectionFailure(peerDeauth, primaryIface = "wlan0"))
    }

    @Test
    fun ignoresPrimaryInterfaceAndMismatchedBssidFailures() {
        val primaryOnly = listOf(
            "11-23 16:44:31.512 25308 25308 I wpa_supplicant: wlan0: CTRL-EVENT-ASSOC-REJECT bssid=40:31:3c:0e:52:f2 status_code=1",
            "11-23 16:44:31.513  3525  5207 D WifiClientModeImpl[33439:wlan0]: L2ConnectingState: Association rejection  ssid: \"F5G\" bssid: 40:31:3c:0e:52:f2 statusCode: 1"
        )
        val wrongBssid = listOf(
            "11-23 16:44:31.512 25308 25308 I wpa_supplicant: wlan1: CTRL-EVENT-ASSOC-REJECT bssid=11:22:33:44:55:66 status_code=1"
        )
        assertNull(parseSecondaryConnectionFailure(primaryOnly, targetBssid = "40:31:3c:0e:52:f2", primaryIface = "wlan0"))
        assertNull(parseSecondaryConnectionFailure(wrongBssid, targetBssid = "40:31:3c:0e:52:f2", primaryIface = "wlan0"))
    }

    @Test
    fun filtersOutStaleLinesBeforeSinceTimestamp() {
        val staleAndFresh = listOf(
            "11-29 11:25:00.100 25308 25308 I wpa_supplicant: wlan1: CTRL-EVENT-ASSOC-REJECT WRONG_KEY",
            "11-29 11:26:10.500 5751 5751 D CMD_IP_CONFIGURATION_LOST interfaceName=wlan1"
        )
        assertEquals(
            SecondaryConnectionFailure.DHCP_TIMEOUT,
            parseSecondaryConnectionFailure(
                staleAndFresh,
                primaryIface = "wlan0",
                sinceTimestamp = "11-29 11:26:00.000"
            )
        )
    }

    @Test
    fun detectsSecondaryFailureOnWlan0WhenWlan1IsPrimary() {
        val logs = listOf(
            "11-23 16:44:31.512 25308 25308 I wpa_supplicant: wlan0: CTRL-EVENT-ASSOC-REJECT bssid=40:31:3c:0e:52:f2 status_code=17"
        )
        assertEquals(
            SecondaryConnectionFailure.AP_FULL,
            parseSecondaryConnectionFailure(logs, targetBssid = "40:31:3c:0e:52:f2", primaryIface = "wlan1")
        )
    }

    @Test
    fun autoReconnectPolicyStopsAfterThreeTransientFailuresOrOneNonRetryableFailure() {
        val retry1 = SecondaryAutoReconnectPolicy.recordFailure(0, SecondaryConnectionFailure.DHCP_TIMEOUT)
        assertEquals(1, retry1.newCount)
        assertFalse(retry1.shouldStop)

        val retry2 = SecondaryAutoReconnectPolicy.recordFailure(retry1.newCount, SecondaryConnectionFailure.DHCP_TIMEOUT)
        assertEquals(2, retry2.newCount)
        assertFalse(retry2.shouldStop)

        val retry3 = SecondaryAutoReconnectPolicy.recordFailure(retry2.newCount, SecondaryConnectionFailure.DHCP_TIMEOUT)
        assertEquals(3, retry3.newCount)
        assertTrue(retry3.shouldStop)

        val wrongPass = SecondaryAutoReconnectPolicy.recordFailure(0, SecondaryConnectionFailure.WRONG_PASSWORD)
        assertEquals(1, wrongPass.newCount)
        assertTrue(wrongPass.shouldStop)
    }
}
