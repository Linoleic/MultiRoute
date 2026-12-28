package com.multiroute.automation

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class AutomationEventsTest {
    @Test fun auditAndConfigurationInvalidationsAreIndependent() = runBlocking {
        val signals = with(AutomationEvents) { listOf(audit, scenarios, rules, hotspot, wirelessAdb) }
        val seen = mutableListOf<AutomationSignal>()
        val jobs = signals.map { signal ->
            launch(start = CoroutineStart.UNDISPATCHED) { signal.changes.collect { seen.add(signal) } }
        }
        try {
            repeat(10) { AutomationEvents.audit.notifyChanged() }
            AutomationEvents.rules.notifyChanged(false)
            yield()
            assertEquals(listOf(AutomationEvents.audit), seen)
            for (area in signals.drop(1)) {
                seen.clear()
                area.notifyChanged()
                yield()
                assertEquals(listOf(area), seen)
            }
        } finally {
            jobs.forEach { it.cancelAndJoin() }
        }
    }
}
