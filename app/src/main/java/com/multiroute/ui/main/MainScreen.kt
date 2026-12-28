package com.multiroute.ui.main

import com.multiroute.ui.traffic.TrafficStatsActionsMenu
import com.multiroute.ui.traffic.TrafficStatsTab
import android.content.ClipData
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.*
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.Image
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.multiroute.R
import com.multiroute.data.RouteConfigProvider
import com.multiroute.data.RuleTarget
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.NetworkChannel
import com.multiroute.theme.AppMotion
import com.multiroute.theme.BottomBarStyle
import com.multiroute.theme.LocalFloatingBottomBarInset
import com.multiroute.theme.RoutingDimensions
import com.multiroute.theme.ThemeSettings
import com.multiroute.util.ProxyGatewayFormat
import com.multiroute.util.RouteRuleBuilder
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

@StringRes
internal fun mainTopBarTitleRes(selectedTab: Int, isSelectionMode: Boolean): Int =
    if (isSelectionMode) com.multiroute.R.string.ui_batch_title
    else when (selectedTab) {
        0 -> com.multiroute.R.string.tab_routing
        1 -> com.multiroute.R.string.tab_channels
        2 -> com.multiroute.R.string.stats_top_bar_title
        3 -> com.multiroute.R.string.tab_tools
        else -> com.multiroute.R.string.tab_settings
    }

internal fun shouldUseCompactScenarioIcon(maxWidthDp: Float, fontScale: Float): Boolean =
    maxWidthDp < 340f || (maxWidthDp < 400f && fontScale >= 1.3f)

internal fun scenarioButtonMaxWidthDp(maxWidthDp: Float): Float = when {
    maxWidthDp < 400f -> 124f
    maxWidthDp < 480f -> 148f
    else -> 180f
}

internal fun shouldRefreshTransparentProxyOnResume(selectedTab: Int): Boolean =
    selectedTab == 1 || selectedTab == 3

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MainScreen(
    onItemClick: (androidx.navigation3.runtime.NavKey) -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: MainScreenViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshInstalledApps()
        if (shouldRefreshTransparentProxyOnResume(viewModel.selectedTab.value)) {
            viewModel.refreshTransparentProxyDiagnostics()
        }
    }
    var showDiagnostics by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showChannelTests by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val importContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(uiState.configAppearanceImported) {
        if (uiState.configAppearanceImported) {
            viewModel.consumeConfigAppearanceImport()
            com.multiroute.theme.ThemeSettings.load(importContext)
            com.multiroute.util.AppLocaleHelper.applyLanguage(
                importContext,
                RouteConfigProvider.getLanguage(importContext)
            )
            (importContext as? android.app.Activity)?.recreate()
        }
    }

    LaunchedEffect(uiState.snackBarMessage, uiState.scenarioOverridesId) {
        if (uiState.scenarioOverridesId == null) {
            uiState.snackBarMessage?.let {
                snackbarHostState.showSnackbar(it)
                viewModel.dismissSnackBar()
            }
        }
    }

    // 拦截返回键以退出多选模式
    BackHandler(enabled = uiState.isSelectionMode) {
        viewModel.exitSelectionMode()
    }

    val tabStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val pagerState = rememberPagerState(initialPage = viewModel.selectedTab.value.coerceIn(0, 4)) { 5 }
    var inToolDetail by remember { mutableStateOf(false) }
    var showThemeSettings by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var themeOverlayPeeking by remember { mutableStateOf(false) }
    var isWideContent by remember { mutableStateOf(false) }
    var selectedToolName by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var vpnForUpstreamPicker by remember { mutableStateOf<NetworkChannel?>(null) }
    var showHotspotUpstreamPicker by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var backupSourceChannel by remember { mutableStateOf<NetworkChannel?>(null) }
    val tabScrollSpec = AppMotion.pagerNavigation
    var contentReady by remember { mutableStateOf(false) }
    var useDirectTabJump by remember { mutableStateOf(false) }

    LaunchedEffect(showThemeSettings, isWideContent, themeOverlayPeeking) {
        ThemeSettings.isThemeOverlayCovering = showThemeSettings && !isWideContent && !themeOverlayPeeking
    }
    DisposableEffect(Unit) {
        onDispose { ThemeSettings.isThemeOverlayCovering = false }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        contentReady = true
    }

    MainPagerTabSync(
        selectedTabFlow = viewModel.selectedTab,
        pagerState = pagerState,
        tabScrollSpec = tabScrollSpec,
        useDirectTabJump = { useDirectTabJump },
        onSwipedToTab = viewModel::setSelectedTab,
        onTabSettled = viewModel::onTabSettled
    )

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val useCompactTopBar = maxWidth < 420.dp || maxHeight < 500.dp
        val fontScale = LocalDensity.current.fontScale
        val useScenarioIcon = shouldUseCompactScenarioIcon(maxWidth.value, fontScale)
        val scenarioButtonMaxWidth = scenarioButtonMaxWidthDp(maxWidth.value).dp
        val compactScenarioPill = maxWidth < 400.dp
        val navigation = when {
            maxWidth >= 840.dp && maxHeight >= 480.dp -> DestinationLayout.StandardRail
            maxWidth >= 600.dp && maxWidth > maxHeight -> DestinationLayout.CompactRail
            else -> DestinationLayout.BottomBar
        }
        SideEffect { useDirectTabJump = navigation == DestinationLayout.StandardRail }
        val bottomBarStyle = ThemeSettings.bottomBarStyle
        val bottomBarSwipeEnabled = ThemeSettings.bottomBarSwipe && !uiState.isSelectionMode
        val isFloatingBottomBar = navigation == DestinationLayout.BottomBar && bottomBarStyle.isFloating
        val pagePositionProvider: () -> Float = {
            (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 4f)
        }
        Scaffold(
            modifier = modifier.fillMaxSize(),
            topBar = {
                val topBarContainer by animateColorAsState(
                    targetValue = if (uiState.isSelectionMode) MaterialTheme.colorScheme.surfaceContainer
                    else MaterialTheme.colorScheme.surface,
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                    label = "topBarContainer"
                )
                TopAppBar(
                    expandedHeight = if (useCompactTopBar) 52.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
                    title = {
                        MainTopBarTitle(
                            selectedTabFlow = viewModel.selectedTab,
                            isSelectionMode = uiState.isSelectionMode,
                            selectedCount = uiState.selectedRuleKeys.size
                        )
                    },
                    actions = {
                        AnimatedContent(
                            targetState = uiState.isSelectionMode,
                            transitionSpec = { AppMotion.content() },
                            label = "topBarActions"
                        ) { selectionMode ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (selectionMode) {
                                    IconButton(onClick = { viewModel.exitSelectionMode() }) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_symbol_close),
                                            contentDescription = stringResource(com.multiroute.R.string.cd_exit_multi)
                                        )
                                    }
                                } else {
                                    val activeName = uiState.activeScenarioName
                                    val extraScenarioCount = if (!uiState.routingPaused && activeName != null) {
                                        (uiState.activeScenarioIds.size - 1).coerceAtLeast(0)
                                    } else 0
                                    val actionLabel = when {
                                        uiState.routingPaused -> stringResource(R.string.routing_paused_chip)
                                        activeName != null -> activeName
                                        uiState.scenarioMode == com.multiroute.util.ScenarioEngine.SelectionMode.DISABLED ->
                                            stringResource(R.string.scenario_mode_disabled_chip)
                                        else -> stringResource(R.string.scenario_default)
                                    }
                                    val actionDescription = if (!uiState.routingPaused && activeName != null) {
                                        val namesSummary = if (uiState.activeScenarioNames.isNotEmpty()) {
                                            uiState.activeScenarioNames.asReversed().joinToString(" · ")
                                        } else {
                                            activeName
                                        }
                                        stringResource(R.string.scenario_current, namesSummary)
                                    } else {
                                        actionLabel
                                    }
                                    val onScenarioAction: () -> Unit = {
                                        viewModel.openScenarioSheet()
                                    }
                                    val isHighlighted = !uiState.routingPaused && activeName != null
                                    val scenarioContainer = when {
                                        uiState.routingPaused -> MaterialTheme.colorScheme.errorContainer
                                        isHighlighted -> MaterialTheme.colorScheme.secondaryContainer
                                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                                    }
                                    val scenarioColor = when {
                                        uiState.routingPaused -> MaterialTheme.colorScheme.onErrorContainer
                                        isHighlighted -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    if (useScenarioIcon) {
                                        TooltipBox(
                                            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
                                            tooltip = { PlainTooltip { Text(actionDescription) } },
                                            state = rememberTooltipState()
                                        ) {
                                            FilledTonalIconButton(
                                                onClick = onScenarioAction,
                                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                                    containerColor = scenarioContainer,
                                                    contentColor = scenarioColor
                                                )
                                            ) {
                                                Icon(
                                                    painterResource(R.drawable.ic_symbol_layers),
                                                    contentDescription = actionDescription
                                                )
                                            }
                                        }
                                    } else {
                                        FilledTonalButton(
                                            onClick = onScenarioAction,
                                            modifier = Modifier.widthIn(max = scenarioButtonMaxWidth),
                                            shapes = ButtonDefaults.shapes(),
                                            contentPadding = PaddingValues(
                                                horizontal = if (compactScenarioPill) 10.dp else 12.dp,
                                                vertical = 6.dp
                                            ),
                                            colors = ButtonDefaults.filledTonalButtonColors(
                                                containerColor = scenarioContainer,
                                                contentColor = scenarioColor
                                            )
                                        ) {
                                            Icon(
                                                painterResource(R.drawable.ic_symbol_layers),
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(if (compactScenarioPill) 4.dp else 6.dp))
                                            Text(
                                                text = actionLabel,
                                                modifier = Modifier.weight(1f, fill = false),
                                                style = if (compactScenarioPill) {
                                                    MaterialTheme.typography.labelMedium
                                                } else {
                                                    MaterialTheme.typography.labelLarge
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (extraScenarioCount > 0) {
                                                Spacer(Modifier.width(4.dp))
                                                Text(
                                                    text = "+$extraScenarioCount",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                    }
                                    ModuleStatusButton(uiState) {
                                        showDiagnostics = true
                                        viewModel.refreshEnvironment()
                                        viewModel.refreshTransparentProxyDiagnostics(force = true)
                                    }
                                    MainTabActionSlot(
                                        selectedTabFlow = viewModel.selectedTab,
                                        uiState = uiState,
                                        viewModel = viewModel,
                                        onOpenChannelTests = { showChannelTests = true }
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = topBarContainer
                    )
                )
            },
            bottomBar = {
                if (navigation == DestinationLayout.BottomBar && !isFloatingBottomBar) {
                    MainDestinationsHost(
                        selectedTabFlow = viewModel.selectedTab,
                        onSelect = viewModel::setSelectedTab,
                        layout = navigation,
                        bottomBarStyle = bottomBarStyle,
                        swipeEnabled = bottomBarSwipeEnabled,
                        pagePosition = pagePositionProvider
                    )
                }
            },
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.padding(
                        bottom = if (isFloatingBottomBar) floatingBottomBarBaseHeight(bottomBarStyle) else 0.dp
                    )
                )
            }
        ) { innerPadding ->
            val layoutDirection = LocalLayoutDirection.current
            val navBarBottom = innerPadding.calculateBottomPadding()
            val floatingClearance = if (isFloatingBottomBar) {
                floatingBottomBarBaseHeight(bottomBarStyle) + navBarBottom
            } else 0.dp
            Box(Modifier.fillMaxSize()) {
                val contentPaddingModifier = if (isFloatingBottomBar) {
                    Modifier.padding(
                        top = innerPadding.calculateTopPadding(),
                        start = innerPadding.calculateStartPadding(layoutDirection),
                        end = innerPadding.calculateEndPadding(layoutDirection)
                    )
                } else {
                    Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)
                }
                CompositionLocalProvider(LocalFloatingBottomBarInset provides floatingClearance) {
                    Row(Modifier.fillMaxSize().then(contentPaddingModifier)) {
                        if (navigation != DestinationLayout.BottomBar) {
                            MainDestinationsHost(
                                selectedTabFlow = viewModel.selectedTab,
                                onSelect = viewModel::setSelectedTab,
                                layout = navigation,
                                bottomBarStyle = bottomBarStyle,
                                swipeEnabled = bottomBarSwipeEnabled,
                                pagePosition = pagePositionProvider
                            )
                        }
                BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    val wideContent = maxWidth >= RoutingDimensions.dualPaneMinWidth
                    SideEffect { isWideContent = wideContent }
                    val isToolsScrollLocked by remember(pagerState) {
                        derivedStateOf { pagerState.settledPage == 3 && inToolDetail }
                    }
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        key = { it },
                        beyondViewportPageCount = if (contentReady) 4 else 0,
                        overscrollEffect = null,
                        userScrollEnabled = !uiState.isSelectionMode && !isToolsScrollLocked,
                        flingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            snapAnimationSpec = tabScrollSpec
                        )
                    ) { tab ->
                        Box(Modifier.fillMaxSize().graphicsLayer()) {
                            tabStates.SaveableStateProvider(tab) {
                                when (tab) {
                                    0 -> AppRulesTab(
                                        uiState = uiState,
                                        viewModel = viewModel
                                    )
                                    1 -> {
                                        val isChannelsActive by remember(pagerState) {
                                            derivedStateOf { pagerState.settledPage == 1 }
                                        }
                                        ChannelsTab(
                                            uiState = uiState,
                                            viewModel = viewModel,
                                            showChannelTests = showChannelTests,
                                            onShowChannelTestsChange = { showChannelTests = it },
                                            onOpenProxyGateway = {
                                                selectedToolName = PreferencePage.PROXY_UPSTREAM.name
                                                viewModel.setSelectedTab(3)
                                            },
                                            onOpenVpnManagement = {
                                                selectedToolName = PreferencePage.VPN_MANAGEMENT.name
                                                viewModel.openToolsTabWithReturn(returnTab = 1)
                                            },
                                            isActiveTab = isChannelsActive
                                        )
                                    }
                                    2 -> {
                                        val isTrafficActive by remember(pagerState) {
                                            derivedStateOf { pagerState.settledPage == 2 }
                                        }
                                        TrafficStatsTab(
                                            uiState = uiState,
                                            viewModel = viewModel,
                                            isActiveTab = isTrafficActive
                                        )
                                    }
                                    3 -> {
                                        val isToolsActive by remember(pagerState) {
                                            derivedStateOf { pagerState.settledPage == 3 }
                                        }
                                        ToolsTab(
                                            uiState = uiState,
                                            viewModel = viewModel,
                                            onNavigate = onItemClick,
                                            onDetailOpenChanged = { inToolDetail = it },
                                            controlledSelection = selectedToolName,
                                            onControlledSelectionChange = { selectedToolName = it },
                                            isActiveTab = isToolsActive
                                        )
                                    }
                                    4 -> SettingsTab(
                                        uiState = uiState,
                                        viewModel = viewModel,
                                        onNavigate = onItemClick,
                                        onOpenThemeSettings = {
                                            ThemeSettings.isThemeOverlayCovering = !isWideContent
                                            showThemeSettings = true
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // 选择通道的模态底部抽屉 (ModalBottomSheet - 热点下行通道不参与应用分流)
                    if (uiState.selectedAppForSheet != null) {
                        val app = uiState.selectedAppForSheet!!
                        val proxy by viewModel.proxyUpstream.state.collectAsStateWithLifecycle()
                        val appTrafficMap by viewModel.appTrafficStats.collectAsState()
                        val effectiveTargets = remember(uiState.routing.baseApps, uiState.channels, uiState.scenario) {
                            resolveEffectiveAppTargets(uiState.routing.baseApps, uiState.channels, uiState.scenario).targetsByRuleKey
                        }
                        val effectiveTarget = effectiveTargets[app.ruleKey] ?: app.targetChannelId
                        val canObserveTraffic = effectiveTarget != CHANNEL_DEFAULT &&
                            !uiState.routingPaused &&
                            uiState.isRootGranted &&
                            RouteRuleBuilder.isValidUid(app.uid)
                        LaunchedEffect(app.uid, effectiveTarget, canObserveTraffic) {
                            if (canObserveTraffic) {
                                viewModel.observeAppTrafficStats()
                            }
                        }
                        val showGateway = RouteRuleBuilder.isValidUid(app.uid)
                        val canConfigureGateway = showGateway && uiState.channels.none { it.isVpn && it.vpnOwnerUid == app.uid }
                        fun openGatewayPreview() {
                            val vpn = uiState.supportedAndroidVpn
                            val preferredFormat = vpn?.takeIf { it.id == app.targetChannelId || it.interfaceName == app.targetChannelId }
                                ?.let { ProxyGatewayFormat.MIHOMO_ANDROID_VPN }
                            viewModel.closeAppSheet()
                            viewModel.proxyUpstream.requestGatewayPreview(RuleTarget(app.ruleKey, app.uid), preferredFormat)
                            selectedToolName = PreferencePage.PROXY_UPSTREAM.name
                            viewModel.setSelectedTab(3)
                        }
                        ChannelSelectBottomSheet(
                            app = app,
                            channels = uiState.channels.filter { !it.isHotspot },
                            isForbidden = { viewModel.isVpnSelfLoop(it, app) },
                            mayBypassTransparentProxy = uiState::mayBypassTransparentProxy,
                            physicalVpnBypassWarning = uiState::physicalVpnBypassWarning,
                            gatewayChannels = if (canConfigureGateway) uiState.channels.filter {
                                it.proxyUpstreamKey() != null
                            } else emptyList(),
                            gatewayMappings = proxy.gatewayMappings,
                            gatewayTarget = proxy.gatewayAppTargets[app.ruleKey].takeIf { showGateway },
                            gatewayBusy = proxy.gatewayBusy,
                            gatewayEnabled = canConfigureGateway,
                            gatewayNotice = uiState.proxyGatewayAvailabilityNotice(
                                hasSavedMappings = proxy.gatewayMappings.isNotEmpty()
                            ),
                            availableOutbounds = proxy.availableOutbounds,
                            compatibleVpn = uiState.supportedAndroidVpn,
                            trafficSnapshot = if (canObserveTraffic) appTrafficMap[app.uid] else null,
                            onRefreshTraffic = if (canObserveTraffic) viewModel::refreshAppTrafficStats else null,
                            onResetTraffic = if (canObserveTraffic) viewModel::resetAppTrafficStats else null,
                            ipv6Disabled = app.ipv6Disabled,
                            ipv6ControlEnabled = uiState.diagnosticInfo?.ipv6Capabilities?.let { !it.probed || it.canDisableIpv6PerApp } ?: true,
                            onToggleIpv6Disabled = if (RouteRuleBuilder.isValidUid(app.uid)) {
                                { viewModel.toggleAppIpv6Disabled(app) }
                            } else null,
                            onSelectGateway = { target, outboundTag, onSaved ->
                                viewModel.proxyUpstream.saveGatewayAppTarget(app.ruleKey, target, outboundTag) { saved ->
                                    onSaved(saved)
                                    scope.launch {
                                        val message = when {
                                            !saved -> R.string.proxy_gateway_app_save_failed
                                            target == null -> R.string.proxy_gateway_app_removed
                                            app.targetChannelId != CHANNEL_DEFAULT &&
                                                uiState.supportedAndroidVpn?.let {
                                                    it.id == app.targetChannelId || it.interfaceName == app.targetChannelId
                                                } != true -> R.string.proxy_gateway_app_draft_saved
                                            else -> R.string.proxy_gateway_app_saved_hint
                                        }
                                        val action = if (saved && target != null) importContext.getString(R.string.proxy_gateway_open_tool) else null
                                        val result = snackbarHostState.showSnackbar(
                                            importContext.getString(message),
                                            actionLabel = action,
                                            duration = if (action == null) SnackbarDuration.Short else SnackbarDuration.Long
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            openGatewayPreview()
                                        }
                                    }
                                }
                            },
                            onPreviewGateway = ::openGatewayPreview,
                            onSelectChannel = { channelId ->
                                viewModel.updateRouteChannel(app, channelId)
                            },
                            onDismiss = { viewModel.closeAppSheet() }
                        )
                    }

                    // 批量分配通道模态底部抽屉 (BatchChannelSelectBottomSheet - 热点下行通道不参与应用分流)
                    if (uiState.showBatchAssignSheet) {
                        val channels = uiState.channels.filter { !it.isHotspot }
                        BatchChannelSelectBottomSheet(
                            selectedCount = uiState.selectedRuleKeys.size,
                            internetBlockState = viewModel.batchInternetBlockState(uiState.selectedRuleKeys),
                            channels = channels,
                            blockedVpnCounts = viewModel.blockedBatchVpnCounts(channels, uiState.selectedRuleKeys),
                            mayBypassTransparentProxy = uiState::mayBypassTransparentProxy,
                            physicalVpnBypassWarning = uiState::physicalVpnBypassWarning,
                            onSelectChannel = { channelId ->
                                viewModel.batchAssignChannel(channelId)
                            },
                            onUnblockInternet = viewModel::batchUnblockInternet,
                            onDismiss = { viewModel.closeBatchAssignSheet() }
                        )
                    }

                    // 通道详细属性与诊断抽屉 (ChannelDetailBottomSheet)
                    val selectedChannel = uiState.selectedChannelForDetail
                        ?.let { selected ->
                            uiState.channels.firstOrNull { it.id == selected.id } ?: selected.takeUnless { it.isVpn }
                        }
                    if (selectedChannel != null) {
                        val channel = selectedChannel
                        val hotspotStatus by com.multiroute.wifi.DualWifiManager.status.collectAsState()
                        val hotspotState by viewModel.hotspotController.state.collectAsState()
                        val healthMap by viewModel.channelHealth.collectAsState()
                        val dnsMap by viewModel.channelDnsDiagnostics.collectAsState()
                        val routedApps = remember(channel.id, channel.interfaceName, uiState.routing.baseApps) {
                            uiState.routing.baseApps.filter { it.targetChannelId == channel.id || it.targetChannelId == channel.interfaceName }
                        }
                        val effectiveTestServer = uiState.testServerConfig.effectiveForChannel(channel.isVpn)
                        ChannelDetailBottomSheet(
                            channel = channel,
                            channels = uiState.channels,
                            scenario = uiState.scenario,
                            routedApps = routedApps,
                            testResult = uiState.testResults[channel.id],
                            isTestingSingle = uiState.isTestingSingleChannel || channel.id in uiState.testingChannelIds,
                            trafficFlow = viewModel.channelTraffic,
                            healthStatus = healthMap[channel.id],
                            isProbingHealth = uiState.isProbingHealth || channel.id in uiState.probingHealthChannelIds,
                            dnsDiagnostics = dnsMap[channel.id],
                            isProbingDns = channel.id in uiState.probingDnsChannelIds,
                            backupTarget = uiState.channelBackups[channel.id],
                            activeFailoverTarget = uiState.activeFailovers[channel.id]
                                ?: uiState.activeFailovers[channel.interfaceName],
                            testServerName = effectiveTestServer.displayName(androidx.compose.ui.platform.LocalContext.current),
                            testServerUrl = effectiveTestServer.activeUrl,
                            mayBypassTransparentProxy = uiState.mayBypassTransparentProxy(channel),
                            physicalVpnBypassWarning = uiState.physicalVpnBypassWarning(channel),
                            hotspotStatus = hotspotStatus,
                            hotspotState = hotspotState,
                            isMultiVpnEnabled = uiState.isMultiVpnEnabled,
                            multiVpnSecondaryPackages = uiState.multiVpnSecondaryPackages,
                            multiVpnCidrPassthroughPackages = uiState.multiVpnCidrPassthroughPackages,
                            multiVpnCidrHotspotPackages = uiState.multiVpnCidrHotspotPackages,
                            multiVpnCidrOverrides = uiState.multiVpnCidrOverrides,
                            onToggleVpnCidrPassthrough = { pkg, enabled ->
                                viewModel.setMultiVpnCidrPassthrough(pkg, enabled)
                            },
                            onToggleVpnCidrHotspot = { pkg, enabled ->
                                viewModel.setMultiVpnCidrHotspot(pkg, enabled)
                            },
                            onSaveVpnCidrOverride = { pkg, extra, exclude ->
                                viewModel.setMultiVpnCidrOverride(pkg, extra, exclude)
                            },
                            onChangeHotspotUpstream = if (channel.isHotspot) {
                                {
                                    viewModel.closeChannelDetail()
                                    showHotspotUpstreamPicker = true
                                }
                            } else null,
                            onOpenHotspotSettings = if (channel.isHotspot) {
                                {
                                    viewModel.closeChannelDetail()
                                    viewModel.openHotspotSettings()
                                }
                            } else null,
                            onChangeVpnUpstream = if (channel.isVpn) {
                                {
                                    viewModel.closeChannelDetail()
                                    vpnForUpstreamPicker = channel
                                }
                            } else null,
                            onOpenVpnSettings = if (channel.isVpn) {
                                {
                                    viewModel.closeChannelDetail()
                                    selectedToolName = PreferencePage.VPN_MANAGEMENT.name
                                    viewModel.openToolsTabWithReturn(returnTab = 1)
                                }
                            } else null,
                            onProbeHealth = if (!channel.isHotspot) {
                                { viewModel.probeSingleChannelHealth(channel) }
                            } else null,
                            onProbeDns = if (!channel.isHotspot) {
                                { viewModel.probeSingleChannelDns(channel) }
                            } else null,
                            onChangeBackupChannel = if (!channel.isHotspot) {
                                {
                                    viewModel.closeChannelDetail()
                                    backupSourceChannel = channel
                                }
                            } else null,
                            onTestChannel = { viewModel.testSingleChannel(channel) },
                            onDismiss = { viewModel.closeChannelDetail() }
                        )
                    }

                    backupSourceChannel?.let { source ->
                        ChannelBackupPickerSheet(
                            sourceChannel = source,
                            channels = uiState.channels,
                            backupMap = uiState.channelBackups,
                            onSelectBackup = { target ->
                                backupSourceChannel = null
                                viewModel.setChannelBackup(source.id, target)
                            },
                            onDismiss = { backupSourceChannel = null }
                        )
                    }

                    vpnForUpstreamPicker?.let { selected ->
                        val vpn = uiState.channels.firstOrNull {
                            it.id == selected.id && it.interfaceName == selected.interfaceName &&
                                it.isVpn && it.vpnOwnerUid == selected.vpnOwnerUid
                        }
                        if (vpn != null) {
                            val upstream = rememberVpnUpstream(vpn, uiState.channels, uiState.scenario)
                            val owner = upstream.ownerTarget
                            if (owner != null) {
                                VpnUpstreamPicker(
                                    upstream = upstream,
                                    channels = uiState.channels.filter { it.isVpnUpstream() },
                                    onSelectChannel = { target ->
                                        vpnForUpstreamPicker = null
                                        viewModel.updateVpnUpstream(vpn, owner, target)
                                    },
                                    onDismiss = { vpnForUpstreamPicker = null }
                                )
                            } else {
                                LaunchedEffect(selected) { vpnForUpstreamPicker = null }
                            }
                        } else {
                            LaunchedEffect(selected) { vpnForUpstreamPicker = null }
                        }
                    }

                    if (showHotspotUpstreamPicker) {
                        val hotspotStatus by com.multiroute.wifi.DualWifiManager.status.collectAsState()
                        val hotspotState by viewModel.hotspotController.state.collectAsState()
                        HotspotUpstreamPicker(
                            status = hotspotStatus,
                            channels = uiState.channels,
                            supportsCellularData = uiState.supportsCellularData,
                            vpnShareActiveIface = hotspotState.vpnShareActiveIface,
                            vpnKillSwitchActive = hotspotState.vpnKillSwitchActive,
                            vpnShareTarget = hotspotState.settings.vpnShareTarget,
                            onSelectTarget = { target ->
                                showHotspotUpstreamPicker = false
                                viewModel.selectHotspotPhysicalUpstream(target)
                            },
                            onSelectVpnTarget = { vpnIface ->
                                showHotspotUpstreamPicker = false
                                viewModel.selectHotspotVpnUpstream(vpnIface)
                            },
                            onOpenHotspotSettings = {
                                showHotspotUpstreamPicker = false
                                viewModel.openHotspotSettings()
                            },
                            onDismiss = { showHotspotUpstreamPicker = false }
                        )
                    }

                    if (showDiagnostics) ModuleDiagnosticsOverlay(
                        uiState = uiState, viewModel = viewModel, wide = wideContent,
                        onDismiss = { showDiagnostics = false },
                        onLogs = { showDiagnostics = false; viewModel.openLogsDialog() }
                    )

                    // 运行与诊断日志查看对话框
                    if (uiState.showLogsDialog) {
                        DiagnosticLogsDialog(
                            rawLogs = uiState.logsContent,
                            redactedLogs = uiState.redactedLogsContent,
                            isLoading = uiState.isLoadingLogs,
                            onRefresh = { viewModel.openLogsDialog() },
                            onCopy = { text ->
                                scope.launch {
                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("logs", text)))
                                }
                                viewModel.closeLogsDialog()
                            },
                            onDismiss = { viewModel.closeLogsDialog() }
                        )
                    }

                    // 公网出口测试服务器设置对话框
                    if (uiState.showTestServerDialog) {
                        TestServerConfigDialog(
                            currentConfig = uiState.testServerConfig,
                            initialTab = uiState.navigation.testServerDialogInitialTab,
                            currentProbeUrl = uiState.failoverProbeUrl,
                            captivePortalState = uiState.captivePortalState,
                            onSave = { presetId, customUrl, vpnPresetId, vpnCustomUrl, probeUrl ->
                                viewModel.updateTestServerConfig(presetId, customUrl, vpnPresetId, vpnCustomUrl)
                                viewModel.updateFailoverProbeUrl(probeUrl)
                            },
                            onDismiss = { viewModel.closeTestServerDialog() }
                        )
                    }

                    // 场景方案抽屉：手动应用 / 恢复自动 / 保存当前指派 / 删除
                    if (uiState.showScenarioSheet) {
                        ScenarioBottomSheet(
                            profiles = uiState.scenarioProfiles,
                            mode = uiState.scenarioMode,
                            manualIds = uiState.manualScenarioIds,
                            channels = uiState.channels,
                            onSetManual = viewModel::setScenarioManualMode,
                            onSetDisabled = viewModel::setScenarioDisabled,
                            activeIds = uiState.activeScenarioIds,
                            conflicts = uiState.scenarioConflicts,
                            onApplyManually = { viewModel.toggleScenarioManually(it) },
                            onClearManual = { viewModel.clearManualScenario() },
                            onSaveCurrent = { viewModel.openScenarioSaveDialog() },
                            onDelete = { viewModel.deleteScenario(it) },
                            onEditOverrides = { viewModel.openScenarioOverrides(it) },
                            onEditDetails = { viewModel.openScenarioDetails(it) },
                            onReorder = viewModel::reorderScenarios,
                            onSetEnabled = viewModel::setScenarioEnabled,
                            onDismiss = { viewModel.closeScenarioSheet() }
                        )
                    }
                    if (uiState.showScenarioSaveDialog) {
                        ScenarioSaveDialog(
                            currentSsids = uiState.channels
                                .mapNotNull { it.ssid?.takeIf { ssid -> ssid.isNotBlank() } }
                                .distinct(),
                            activeVpnPackages = uiState.channels
                                .filter { it.isVpn && !it.isHotspot }
                                .mapNotNull { it.vpnOwnerPackage?.takeIf(String::isNotBlank) }
                                .toSortedSet(),
                            onSave = { name, trigger, bypassBaseRules, vpnCondition, vpnFilterMode, vpnFilterPackages ->
                                viewModel.saveCurrentAssignmentsAsScenario(
                                    name, trigger, bypassBaseRules, vpnCondition, vpnFilterMode, vpnFilterPackages
                                )
                            },
                            onDismiss = { viewModel.closeScenarioSaveDialog() }
                        )
                    }
                    // 修改已有方案的名称与触发条件
                    if (uiState.showScenarioDetailsDialog) {
                        val edited = uiState.scenarioDetailsId?.let { id ->
                            uiState.scenarioProfiles.firstOrNull { it.id == id }
                        }
                        if (edited != null) {
                            ScenarioSaveDialog(
                                titleRes = com.multiroute.R.string.scenario_details_title,
                                initialName = edited.name,
                                initialTrigger = edited.trigger,
                                initialBypassBaseRules = edited.bypassBaseRules,
                                initialVpnCondition = edited.vpnCondition,
                                initialVpnFilterMode = edited.vpnFilterMode,
                                initialVpnFilterPackages = edited.vpnFilterPackages,
                                activeVpnPackages = uiState.channels
                                    .filter { it.isVpn && !it.isHotspot }
                                    .mapNotNull { it.vpnOwnerPackage?.takeIf(String::isNotBlank) }
                                    .toSortedSet(),
                                currentSsids = uiState.channels
                                    .mapNotNull { it.ssid?.takeIf { ssid -> ssid.isNotBlank() } }
                                    .distinct(),
                                onSave = { name, trigger, bypassBaseRules, vpnCondition, vpnFilterMode, vpnFilterPackages ->
                                    viewModel.saveScenarioDetails(
                                        edited.id, name, trigger, bypassBaseRules, vpnCondition, vpnFilterMode, vpnFilterPackages
                                    )
                                },
                                onDismiss = { viewModel.closeScenarioDetails() }
                            )
                        }
                    }
                }
                }
                }
                if (isFloatingBottomBar) {
                    MainDestinationsHost(
                        selectedTabFlow = viewModel.selectedTab,
                        onSelect = viewModel::setSelectedTab,
                        layout = navigation,
                        bottomBarStyle = bottomBarStyle,
                        swipeEnabled = bottomBarSwipeEnabled,
                        pagePosition = pagePositionProvider,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }
        val showToolOverlay = pagerState.currentPage == 3 && !isWideContent
        if (showToolOverlay || (selectedToolName != null && !isWideContent)) {
            ToolDetailOverlay(
                uiState = uiState,
                viewModel = viewModel,
                selectedToolName = if (pagerState.currentPage == 3) selectedToolName else null,
                onClose = {
                    selectedToolName = null
                    if (uiState.networkToolReturnTab != null) {
                        viewModel.returnFromNetworkTool()
                    }
                }
            )
        }
        ThemeSettingsOverlay(
            visible = showThemeSettings && !isWideContent,
            onClose = {
                ThemeSettings.isThemeOverlayCovering = false
                showThemeSettings = false
            },
            onBackPeekingChanged = { peeking ->
                themeOverlayPeeking = peeking
                ThemeSettings.isThemeOverlayCovering = showThemeSettings && !isWideContent && !peeking
            }
        )
        val editedScenarioProfile = uiState.scenarioOverridesId?.let { editId ->
            uiState.scenarioProfiles.firstOrNull { it.id == editId }
        }
        ScenarioOverridesOverlay(
            profile = editedScenarioProfile,
            allProfiles = uiState.scenarioProfiles,
            installedApps = uiState.routing.baseApps,
            channels = uiState.channels,
            snackBarMessage = uiState.snackBarMessage,
            isVpnSelfLoop = viewModel::isVpnSelfLoop,
            onSetOverrides = { id, keys, target -> viewModel.setScenarioOverrides(id, keys, target) },
            onRemoveOverrides = { id, keys -> viewModel.removeScenarioOverrides(id, keys) },
            onDismissSnackBar = viewModel::dismissSnackBar,
            onDismiss = { viewModel.closeScenarioOverrides() }
        )
    }
}

/**
 * Tab 2: 模块设置与维护（聚焦模块激活检测、网络运行设置与诊断日志）
 */
@Composable
fun SettingsTab(
    uiState: MainUiState,
    viewModel: MainScreenViewModel,
    onNavigate: (androidx.navigation3.runtime.NavKey) -> Unit = {},
    onOpenThemeSettings: () -> Unit = {}
) {
    SettingsToolsHub(
        uiState = uiState,
        viewModel = viewModel,
        tools = false,
        onOpenThemeSettings = onOpenThemeSettings
    )
}

@Composable
fun ToolsTab(
    uiState: MainUiState,
    viewModel: MainScreenViewModel,
    onNavigate: (androidx.navigation3.runtime.NavKey) -> Unit = {},
    onDetailOpenChanged: (Boolean) -> Unit = {},
    controlledSelection: String? = null,
    onControlledSelectionChange: ((String?) -> Unit)? = null,
    isActiveTab: Boolean = true
) {
    SettingsToolsHub(
        uiState = uiState,
        viewModel = viewModel,
        tools = true,
        onNavigate = onNavigate,
        onDetailOpenChanged = onDetailOpenChanged,
        controlledSelection = controlledSelection,
        onControlledSelectionChange = onControlledSelectionChange,
        isActiveTab = isActiveTab
    )
}

/**
 * 结构化的诊断信息显示项
 */
@Composable
fun DiagnosticItem(label: String, value: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
        )
    }
}

@DrawableRes
fun getTransportIcon(transportType: String): Int = when (transportType) {
    "WLAN" -> R.drawable.ic_symbol_wifi
    "hotspot" -> R.drawable.ic_symbol_wifi_tethering
    "cellular" -> R.drawable.ic_symbol_signal_cellular_alt
    "ethernet" -> R.drawable.ic_symbol_lan
    "vpn" -> R.drawable.ic_symbol_vpn_key
    else -> R.drawable.ic_symbol_public
}

@Composable
fun AppIcon(drawable: Drawable?, size: androidx.compose.ui.unit.Dp = 40.dp) {
    val bitmap = remember(drawable) {
        drawable?.runCatching { toBitmap(96, 96) }?.getOrNull()
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(8.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_symbol_android),
                contentDescription = null,
                modifier = Modifier.size(size * 0.6f),
                tint = MaterialTheme.colorScheme.outline
            )
        }
    }
}

/**
 * Animates directly to [target] over exact pixel distance with a critically-damped spring,
 * avoiding Compose's built-in mid-flight teleport when jumping across multiple pager pages.
 */
private suspend fun PagerState.springAnimateToPage(
    target: Int,
    animationSpec: SpringSpec<Float> = AppMotion.pagerNavigation
) {
    if (pageCount == 0) return
    val destination = target.coerceIn(0, pageCount - 1)
    scroll(MutatePriority.UserInput) {
        val pageSize = layoutInfo.pageSize + layoutInfo.pageSpacing
        if (pageSize > 0) {
            val distance = (destination - currentPage - currentPageOffsetFraction) * pageSize
            var previousValue = 0f
            animate(
                initialValue = 0f,
                targetValue = distance,
                animationSpec = animationSpec
            ) { currentValue, _ ->
                previousValue += scrollBy(currentValue - previousValue)
            }
        }
    }
    if (pageCount > 0 && (currentPage != destination || currentPageOffsetFraction != 0f)) {
        scrollToPage(destination)
    }
}

@Composable
private fun MainPagerTabSync(
    selectedTabFlow: StateFlow<Int>,
    pagerState: PagerState,
    tabScrollSpec: SpringSpec<Float>,
    useDirectTabJump: () -> Boolean,
    onSwipedToTab: (Int) -> Unit,
    onTabSettled: (Int) -> Unit
) {
    val selectedTab by selectedTabFlow.collectAsStateWithLifecycle()
    val latestSelectedTab by rememberUpdatedState(selectedTab)
    val latestDirectJump by rememberUpdatedState(useDirectTabJump)
    var programmaticTarget by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(selectedTab) {
        val target = selectedTab.coerceIn(0, 4)
        if (pagerState.currentPage != target) {
            programmaticTarget = target
            try {
                if (latestDirectJump()) {
                    pagerState.scrollToPage(target)
                } else {
                    pagerState.springAnimateToPage(
                        target = target,
                        animationSpec = tabScrollSpec
                    )
                }
            } finally {
                if (programmaticTarget == target) {
                    programmaticTarget = null
                }
            }
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow {
            if (programmaticTarget != null) null else pagerState.currentPage
        }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { page ->
                if (page != latestSelectedTab) {
                    onSwipedToTab(page)
                }
            }
    }

    LaunchedEffect(pagerState) {
        var firstEmission = true
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (firstEmission) {
                    firstEmission = false
                } else {
                    onTabSettled(page)
                }
            }
    }
}

@Composable
private fun MainTopBarTitle(
    selectedTabFlow: StateFlow<Int>,
    isSelectionMode: Boolean,
    selectedCount: Int
) {
    val selectedTab by selectedTabFlow.collectAsStateWithLifecycle()
    Column {
        val titleKey = if (isSelectionMode) -1 else selectedTab
        AnimatedContent(
            targetState = titleKey,
            transitionSpec = { AppMotion.content() using null },
            label = "topBarTitle"
        ) { key ->
            val isSelection = key == -1
            Text(
                text = stringResource(
                    mainTopBarTitleRes(
                        selectedTab = if (isSelection) 0 else key,
                        isSelectionMode = isSelection
                    )
                ),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                maxLines = if (isSelection) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        AnimatedVisibility(visible = isSelectionMode) {
            Text(
                text = stringResource(com.multiroute.R.string.ui_selected_apps_count, selectedCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun MainTabActionSlot(
    selectedTabFlow: StateFlow<Int>,
    uiState: MainUiState,
    viewModel: MainScreenViewModel,
    onOpenChannelTests: () -> Unit
) {
    val selectedTab by selectedTabFlow.collectAsStateWithLifecycle()
    var lastActionTab by remember { mutableIntStateOf(selectedTab.takeIf { it in 0..2 } ?: 0) }
    if (selectedTab in 0..2) lastActionTab = selectedTab
    val topActionEnterSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val topActionExitSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedVisibility(
        visible = selectedTab in 0..2,
        enter = expandHorizontally(
            animationSpec = AppMotion.size,
            expandFrom = Alignment.End
        ) + fadeIn(topActionEnterSpec),
        exit = shrinkHorizontally(
            animationSpec = AppMotion.size,
            shrinkTowards = Alignment.End
        ) + fadeOut(topActionExitSpec)
    ) {
        AnimatedContent(
            targetState = lastActionTab,
            transitionSpec = {
                (fadeIn(topActionEnterSpec) togetherWith fadeOut(topActionExitSpec))
                    .using(null)
            },
            contentAlignment = Alignment.Center,
            label = "topbar_tab_action"
        ) { tab ->
            when (tab) {
                0 -> RuleActionsMenu(uiState, viewModel)
                2 -> TrafficStatsActionsMenu(uiState, viewModel)
                else -> {
                    val testLabel = stringResource(
                        if (uiState.isTesting) R.string.ui_testing_channels else R.string.channel_egress_tests
                    )
                    TooltipBox(
                        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
                        tooltip = { PlainTooltip { Text(testLabel) } },
                        state = rememberTooltipState()
                    ) {
                        IconButton(onClick = onOpenChannelTests) {
                            if (uiState.isTesting) {
                                CircularWavyProgressIndicator(Modifier.size(20.dp))
                            } else {
                                Icon(
                                    painterResource(R.drawable.ic_symbol_travel_explore),
                                    contentDescription = testLabel
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MainDestinationsHost(
    selectedTabFlow: StateFlow<Int>,
    onSelect: (Int) -> Unit,
    layout: DestinationLayout,
    bottomBarStyle: BottomBarStyle,
    swipeEnabled: Boolean,
    pagePosition: () -> Float,
    modifier: Modifier = Modifier
) {
    val selectedTab by selectedTabFlow.collectAsStateWithLifecycle()
    MainDestinations(
        selected = selectedTab,
        onSelect = onSelect,
        layout = layout,
        bottomBarStyle = bottomBarStyle,
        swipeEnabled = swipeEnabled,
        pagePosition = pagePosition,
        modifier = modifier
    )
}
