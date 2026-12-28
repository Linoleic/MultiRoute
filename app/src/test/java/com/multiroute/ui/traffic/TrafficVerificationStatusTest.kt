package com.multiroute.ui.traffic

import com.multiroute.R
import com.multiroute.util.AppEgressVerificationState
import org.junit.Assert.assertEquals
import org.junit.Test

class TrafficVerificationStatusTest {
    @Test
    fun unknownVerificationUsesUnverifiedLabel() {
        assertEquals(
            R.string.app_traffic_status_unknown,
            appTrafficVerificationLabelRes(AppEgressVerificationState.UNKNOWN)
        )
    }

    @Test
    fun eachVerificationStateHasItsOwnLabel() {
        assertEquals(R.string.app_traffic_status_verified, appTrafficVerificationLabelRes(AppEgressVerificationState.VERIFIED))
        assertEquals(R.string.app_traffic_status_mixed, appTrafficVerificationLabelRes(AppEgressVerificationState.MIXED))
        assertEquals(R.string.app_traffic_status_mismatch, appTrafficVerificationLabelRes(AppEgressVerificationState.MISMATCH))
        assertEquals(R.string.app_traffic_status_no_traffic, appTrafficVerificationLabelRes(AppEgressVerificationState.NO_TRAFFIC))
    }
}
