package com.multiroute.automation

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AutomationReceiverTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun orderedResultsReachTheCaller() {
        val enabled = AutomationConfigStore.isEnabled(context)
        try {
            if (!enabled) AutomationConfigStore.setEnabled(context, true)
            // Test the real receiver and final callback without exporting the token or any payload.
            val status = send("get_status", Activity.RESULT_OK, "ok")
            assertTrue(status.getJSONObject("data").has("routingPaused"))
            send("list_rules", Activity.RESULT_CANCELED, "invalid_rule_key", "invalid package")
            send("set_app_route", Activity.RESULT_CANCELED, "missing_param")
        } finally {
            if (!enabled) AutomationConfigStore.setEnabled(context, false)
        }
    }

    private fun send(command: String, expectedResult: Int, code: String, ruleKey: String? = null): JSONObject {
        val intent = Intent(context, AutomationReceiver::class.java)
            .setAction(AutomationProtocol.ACTION_AUTOMATION)
            .putExtra(AutomationProtocol.EXTRA_COMMAND, command)
            .putExtra(AutomationProtocol.EXTRA_TOKEN, AutomationConfigStore.getOrCreateToken(context))
        if (ruleKey != null) intent.putExtra(AutomationProtocol.KEY_RULE_KEY, ruleKey)
        val done = CountDownLatch(1)
        var receivedCode = Int.MIN_VALUE
        var payload: String? = null
        val callback = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                receivedCode = resultCode
                payload = resultData
                done.countDown()
            }
        }
        context.sendOrderedBroadcast(intent, null, callback, null, Int.MIN_VALUE, null, null)
        assertTrue("No final callback for $command", done.await(15, TimeUnit.SECONDS))
        assertEquals(command, expectedResult, receivedCode)
        val response = JSONObject(requireNotNull(payload) { "Missing result for $command" })
        assertEquals(command, code, response.getString("code"))
        assertEquals(command, expectedResult == Activity.RESULT_OK, response.getBoolean("ok"))
        return response
    }
}
