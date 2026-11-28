package com.multiroute.tile

import android.content.Context
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.multiroute.R
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.ScenarioStore
import com.multiroute.model.ScenarioObservation
import com.multiroute.util.AppLocaleHelper
import com.multiroute.util.NetworkUtils
import com.multiroute.util.ScenarioEngine
import com.multiroute.util.SuHelper
import com.multiroute.util.shouldQueryRootWifiSsids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Quick Settings tile for pausing or resuming all policy routing rules while keeping saved rules intact.
 */
class RoutingToggleTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var refreshJob: Job? = null
    private val isToggling = AtomicBoolean(false)

    override fun attachBaseContext(newBase: Context) {
        val config = AppLocaleHelper.legacyOverrideConfiguration(
            newBase,
            RouteConfigProvider.getLanguage(newBase)
        )
        if (config != null) {
            super.attachBaseContext(newBase.createConfigurationContext(config))
        } else {
            super.attachBaseContext(newBase)
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        if (isToggling.get()) return
        val appContext = applicationContext
        val paused = ScenarioStore.isRoutingPaused(appContext)
        applyTile(
            formatRoutingTilePresentation(
                routingPaused = paused,
                activeScenarioNames = emptyList(),
                defaultLabel = getString(R.string.scenario_default),
                pausedLabel = getString(R.string.routing_paused_chip)
            )
        )
        refreshJob?.cancel()
        refreshJob = serviceScope.launch {
            val presentation = withContext(Dispatchers.IO) { computePresentation() }
            if (!isToggling.get()) {
                applyTile(presentation)
            }
        }
    }

    override fun onStopListening() {
        refreshJob?.cancel()
        refreshJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (!isToggling.compareAndSet(false, true)) return
        refreshJob?.cancel()

        val appContext = applicationContext
        val nextPaused = !ScenarioStore.isRoutingPaused(appContext)
        ScenarioStore.setRoutingPaused(appContext, nextPaused)
        qsTile?.apply {
            label = getString(R.string.tile_routing_label)
            subtitle = getString(R.string.tile_syncing)
            state = if (nextPaused) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            icon = Icon.createWithResource(this@RoutingToggleTileService, R.drawable.ic_symbol_route)
            contentDescription = "$label, $subtitle"
            updateTile()
        }
        TileRefreshHelper.notifyRoutingStateChanged(appContext)

        serviceScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SuHelper.syncAllRouteRules(appContext)
                }
                val presentation = withContext(Dispatchers.IO) { computePresentation() }
                applyTile(presentation)
            } finally {
                isToggling.set(false)
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun computePresentation(): RoutingTilePresentation {
        val appContext = applicationContext
        val paused = ScenarioStore.isRoutingPaused(appContext)
        val defaultLabel = getString(R.string.scenario_default)
        val pausedLabel = getString(R.string.routing_paused_chip)
        if (paused) {
            return formatRoutingTilePresentation(
                routingPaused = true,
                activeScenarioNames = emptyList(),
                defaultLabel = defaultLabel,
                pausedLabel = pausedLabel
            )
        }
        val profiles = ScenarioStore.load(appContext)
        val mode = ScenarioStore.getMode(appContext)
        val manualIds = ScenarioStore.getManualIds(appContext)
        val channels = runCatching { NetworkUtils.getActiveChannels(appContext) }.getOrDefault(emptyList())
        var observation = ScenarioObservation.fromChannels(channels)
        if (shouldQueryRootWifiSsids(profiles, observation)) {
            val fromRoot = runCatching { NetworkUtils.getConnectedWifiSsids().values.toList() }
                .getOrDefault(emptyList())
            observation = observation.copy(wifiSsids = fromRoot.filter { it.isNotBlank() }.distinct())
        }
        val selected = ScenarioEngine.selectProfiles(profiles, observation, mode, manualIds)
        return formatRoutingTilePresentation(
            routingPaused = false,
            activeScenarioNames = selected.map { it.name },
            defaultLabel = defaultLabel,
            pausedLabel = pausedLabel
        )
    }

    private fun applyTile(presentation: RoutingTilePresentation) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_routing_label)
        tile.subtitle = presentation.subtitle
        tile.state = if (presentation.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_symbol_route)
        tile.contentDescription = "${tile.label}, ${tile.subtitle}"
        tile.updateTile()
    }
}
