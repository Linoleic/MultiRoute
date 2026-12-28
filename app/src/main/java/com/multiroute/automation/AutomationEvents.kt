package com.multiroute.automation

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Each subscriber reloads current state, so only one pending refresh per area is needed. */
internal class AutomationSignal {
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val changes = events.asSharedFlow()

    fun notifyChanged(changed: Boolean = true) {
        if (changed) events.tryEmit(Unit)
    }
}

internal object AutomationEvents {
    val audit = AutomationSignal()
    val rules = AutomationSignal()
    val scenarios = AutomationSignal()
    val hotspot = AutomationSignal()
    val wirelessAdb = AutomationSignal()
}
