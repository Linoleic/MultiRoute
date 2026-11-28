package com.multiroute.tile

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Coordinates Quick Settings tile state refreshes and in-process UI notifications.
 * Calls to [TileService.requestListeningState] are wrapped in [runCatching] so JVM unit tests
 * invoking sync/controller paths do not fail when Android framework stubs are absent.
 */
object TileRefreshHelper {
    private val _routingStateVersion = MutableStateFlow(0L)
    val routingStateVersion: StateFlow<Long> = _routingStateVersion.asStateFlow()

    fun notifyRoutingStateChanged(context: Context) {
        _routingStateVersion.update { it + 1L }
        requestRoutingTileUpdate(context)
    }

    fun requestRoutingTileUpdate(context: Context) {
        runCatching {
            val app = context.applicationContext ?: context
            TileService.requestListeningState(
                app,
                ComponentName(app, RoutingToggleTileService::class.java)
            )
        }
    }

    fun requestWirelessAdbTileUpdate(context: Context) {
        runCatching {
            val app = context.applicationContext ?: context
            TileService.requestListeningState(
                app,
                ComponentName(app, WirelessAdbTileService::class.java)
            )
        }
    }

    fun requestAllTilesUpdate(context: Context) {
        requestRoutingTileUpdate(context)
        requestWirelessAdbTileUpdate(context)
    }
}
