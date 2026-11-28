package com.multiroute.tile

import android.content.Context
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.multiroute.R
import com.multiroute.adb.AdbActionResult
import com.multiroute.adb.WirelessAdbController
import com.multiroute.data.RouteConfigProvider
import com.multiroute.util.AppLocaleHelper
import com.multiroute.util.WirelessAdbInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Quick Settings tile for toggling Wireless ADB (preserving existing boot/Wi-Fi automation policies).
 */
class WirelessAdbTileService : TileService() {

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
        refreshJob?.cancel()
        refreshJob = serviceScope.launch {
            val info = withContext(Dispatchers.IO) { WirelessAdbInfo.read(appContext) }
            if (!isToggling.get()) {
                applyTile(present(info))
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
        if (isLocked) {
            unlockAndRun { performToggle() }
        } else {
            performToggle()
        }
    }

    private fun performToggle() {
        if (!isToggling.compareAndSet(false, true)) return
        refreshJob?.cancel()
        val appContext = applicationContext

        serviceScope.launch {
            try {
                val current = withContext(Dispatchers.IO) { WirelessAdbInfo.read(appContext) }
                val currentlyOn = current.enabled == true || current.listening == true
                val targetEnabled = !currentlyOn
                qsTile?.apply {
                    label = getString(R.string.tile_wireless_adb_label)
                    subtitle = getString(
                        if (targetEnabled) R.string.tile_adb_starting else R.string.tile_adb_stopping
                    )
                    state = if (targetEnabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    icon = Icon.createWithResource(this@WirelessAdbTileService, R.drawable.ic_symbol_terminal)
                    contentDescription = "$label, $subtitle"
                    updateTile()
                }

                val policy = WirelessAdbController.policy(appContext)
                val result = WirelessAdbController.setEnabled(
                    context = appContext,
                    enabled = targetEnabled,
                    mode = policy.mode,
                    customPort = policy.customPort,
                    disableAutomationOnOff = false
                )
                val updatedInfo = withContext(Dispatchers.IO) { WirelessAdbInfo.read(appContext) }
                when {
                    targetEnabled && result == AdbActionResult.NO_NETWORK -> applyTile(
                        WirelessAdbTilePresentation(
                            isActive = false,
                            subtitle = getString(R.string.tile_adb_no_wifi)
                        )
                    )
                    result == AdbActionResult.FAILED -> applyTile(
                        WirelessAdbTilePresentation(
                            isActive = updatedInfo.enabled == true || updatedInfo.listening == true,
                            subtitle = getString(R.string.tile_action_failed)
                        )
                    )
                    else -> applyTile(present(updatedInfo))
                }
            } finally {
                isToggling.set(false)
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun present(info: WirelessAdbInfo): WirelessAdbTilePresentation =
        formatWirelessAdbTilePresentation(
            info = info,
            offLabel = getString(R.string.tile_adb_off),
            startingLabel = getString(R.string.tile_adb_starting),
            listeningLabel = getString(R.string.tile_adb_listening)
        )

    private fun applyTile(presentation: WirelessAdbTilePresentation) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_wireless_adb_label)
        tile.subtitle = presentation.subtitle
        tile.state = if (presentation.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_symbol_terminal)
        tile.contentDescription = "${tile.label}, ${tile.subtitle}"
        tile.updateTile()
    }
}
