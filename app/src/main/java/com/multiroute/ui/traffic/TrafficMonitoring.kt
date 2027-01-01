package com.multiroute.ui.traffic

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.multiroute.model.NetworkChannel
import com.multiroute.ui.main.MainScreenViewModel
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.ChannelTrafficTracker
import com.multiroute.util.TrafficPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
internal fun rememberTrafficMonitoring(
    viewModel: MainScreenViewModel,
    enabled: Boolean,
    hotspotIface: String?,
    channels: List<NetworkChannel>,
    stats: Map<String, ChannelTrafficStats>
): List<TrafficPoint> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val history = remember(viewModel) { mutableStateListOf<TrafficPoint>() }
    if (!enabled) return history

    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { viewModel.observeChannelTraffic() }
            launch { viewModel.observeLiveProcessTraffic() }
        }
    }
    // Opening a detail sheet must not restart the channel or process observers.
    if (hotspotIface != null) {
        LaunchedEffect(viewModel, lifecycle, hotspotIface) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    viewModel.hotspotController.refresh(includeConfig = false)
                    delay(2_000L)
                }
            }
        }
    }
    LaunchedEffect(stats, viewModel) {
        val sample = physicalSpeedSample(channels, stats) ?: return@LaunchedEffect
        if (history.size >= ChannelTrafficTracker.DEFAULT_HISTORY_POINTS) history.removeAt(0)
        history.add(sample)
    }
    return history
}

internal fun physicalSpeedSample(
    channels: List<NetworkChannel>,
    stats: Map<String, ChannelTrafficStats>
): TrafficPoint? {
    val seen = mutableSetOf<String>()
    var rx = 0L
    var tx = 0L
    for (channel in channels) {
        if (channel.isVpn || channel.isHotspot) continue
        val sample = stats[channel.interfaceName] ?: continue
        if (!sample.hasSpeedSample || !seen.add(channel.interfaceName)) continue
        rx += sample.rxBytesPerSec
        tx += sample.txBytesPerSec
    }
    return if (seen.isEmpty()) null else TrafficPoint(rx, tx)
}
