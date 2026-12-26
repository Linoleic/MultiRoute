package com.multiroute.ui.main

import android.graphics.PathMeasure
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.multiroute.R
import com.multiroute.model.NetworkChannel
import com.multiroute.theme.AppMotion
import com.multiroute.util.ChannelHealthStatus
import com.multiroute.util.ChannelHealthTier
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.NetworkUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal enum class TopologyOrientation { VERTICAL, HORIZONTAL }

internal fun resolveDefaultTopologyOrientation(
    widthDp: Float,
    heightDp: Float,
    configurationOrientation: Int
): TopologyOrientation = when {
    widthDp > 0f && heightDp > 0f ->
        if (widthDp > heightDp) TopologyOrientation.VERTICAL else TopologyOrientation.HORIZONTAL
    configurationOrientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ->
        TopologyOrientation.VERTICAL
    else -> TopologyOrientation.HORIZONTAL
}

private data class TopologyPalette(
    val solid: Color,
    val cidr: Color,
    val warning: Color,
    val blocked: Color,
    val dashed: Color,
    val healthGood: Color,
    val healthFair: Color,
    val healthPoor: Color,
    val pillBg: Color,
    val onSurface: Color
) {
    fun edgeColor(style: TopologyEdgeStyle): Color = when (style) {
        TopologyEdgeStyle.SOLID -> solid
        TopologyEdgeStyle.CIDR_PASSTHROUGH -> cidr
        TopologyEdgeStyle.WARNING -> warning
        TopologyEdgeStyle.BLOCKED -> blocked
        TopologyEdgeStyle.DASHED -> dashed
    }
}

@Composable
private fun rememberTopologyPalette(): TopologyPalette {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    return remember(scheme, isDark) {
        TopologyPalette(
            solid = scheme.primary,
            cidr = if (isDark) Color(0xFF26C6DA) else Color(0xFF00838F),
            warning = if (isDark) Color(0xFFFFB74D) else Color(0xFFEF6C00),
            blocked = scheme.error,
            dashed = scheme.outline,
            healthGood = if (isDark) Color(0xFF66BB6A) else Color(0xFF2E7D32),
            healthFair = if (isDark) Color(0xFFFFB74D) else Color(0xFFEF6C00),
            healthPoor = if (isDark) Color(0xFFEF5350) else Color(0xFFC62828),
            pillBg = scheme.surfaceContainerHigh,
            onSurface = scheme.onSurface
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NetworkTopologyView(
    topology: NetworkTopology,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>,
    healthFlow: StateFlow<Map<String, ChannelHealthStatus>>,
    testResults: Map<String, String>,
    orientation: TopologyOrientation,
    onToggleOrientation: () -> Unit,
    onNodeClick: (TopologyNode) -> Unit,
    selectedNodeId: String?,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
    animateFlow: Boolean = true
) {
    val displayTopology = remember(topology) {
        orderTopologyLayersToMinimizeCrossings(topology)
    }
    if (!topologyHasActiveNetwork(displayTopology)) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.ui_no_active_network), style = MaterialTheme.typography.bodyMedium)
        }
        return
    }

    val layers = remember(displayTopology.sources, displayTopology.relays, displayTopology.egresses) {
        listOf(
            R.string.topology_sources to displayTopology.sources,
            R.string.topology_relays to displayTopology.relays,
            R.string.topology_egresses to displayTopology.egresses
        ).filter { it.second.isNotEmpty() }
    }
    val palette = rememberTopologyPalette()
    val verticalDirectPlan = remember(displayTopology) { planVerticalDirectEdges(displayTopology) }
    val presentEdgeStyles = remember(displayTopology.edges) {
        displayTopology.edges.mapTo(mutableSetOf()) { it.style }
            .ifEmpty { setOf(TopologyEdgeStyle.SOLID) }
    }
    val maxLayerSize = remember(layers) { layers.maxOfOrNull { it.second.size } ?: 0 }
    val colors = MaterialTheme.colorScheme

    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = TopologyCanvasMetrics.SIDE_PADDING_DP.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TopologyLegend(
                palette = palette,
                presentStyles = presentEdgeStyles,
                modifier = Modifier.weight(1f)
            )
            OrientationTogglePill(orientation = orientation, onClick = onToggleOrientation)
        }
        if (displayTopology.activeScenarioNames.isNotEmpty()) {
            FlowRow(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = TopologyCanvasMetrics.SIDE_PADDING_DP.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                for (name in displayTopology.activeScenarioNames) {
                    Surface(shape = RoundedCornerShape(50), color = colors.primaryContainer) {
                        Text(
                            stringResource(R.string.topology_active_scenario, name),
                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            AnimatedContent(
                targetState = orientation,
                modifier = Modifier.weight(1f),
                transitionSpec = { AppMotion.content() },
                label = "topologyOrientation"
            ) { activeOrientation ->
                val activeContentWidth = if (activeOrientation == TopologyOrientation.VERTICAL) {
                    TopologyCanvasMetrics.verticalMinWidthDp(
                        maxLayerSize,
                        verticalDirectPlan.leftCount,
                        verticalDirectPlan.rightCount
                    ).dp
                } else {
                    TopologyCanvasMetrics.minWidthDp(layers.size).dp
                }
                ZoomableTopology(
                    contentWidth = activeContentWidth,
                    orientation = activeOrientation,
                    hasSelection = selectedNodeId != null,
                    onClearSelection = onClearSelection,
                    modifier = Modifier.fillMaxSize()
                ) {
                    TopologyGraph(
                        topology = displayTopology,
                        layers = layers,
                        verticalDirectPlan = verticalDirectPlan,
                        orientation = activeOrientation,
                        palette = palette,
                        trafficFlow = trafficFlow,
                        healthFlow = healthFlow,
                        testResults = testResults,
                        selectedNodeId = selectedNodeId,
                        onNodeClick = onNodeClick,
                        animateFlow = animateFlow
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OrientationTogglePill(orientation: TopologyOrientation, onClick: () -> Unit) {
    val isVertical = orientation == TopologyOrientation.VERTICAL
    val inFx = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val inSpatial = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    Surface(
        onClick = onClick,
        modifier = Modifier.animateContentSize(AppMotion.size),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    ) {
        AnimatedContent(
            targetState = isVertical,
            transitionSpec = {
                (fadeIn(inFx) + scaleIn(initialScale = 0.88f, animationSpec = inSpatial)) togetherWith
                    (fadeOut(inFx) + scaleOut(targetScale = 0.88f, animationSpec = inSpatial))
            },
            label = "orientationPill"
        ) { vertical ->
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    painter = painterResource(
                        if (vertical) R.drawable.ic_symbol_view_agenda else R.drawable.ic_symbol_account_tree
                    ),
                    contentDescription = stringResource(R.string.topology_layout_switch_cd),
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = stringResource(
                        if (vertical) R.string.topology_layout_vertical else R.string.topology_layout_horizontal
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

private val topologyViewportSaver = listSaver<TopologyViewport?, Float>(
    save = { if (it == null) emptyList() else listOf(it.scale, it.offset.x, it.offset.y) },
    restore = { if (it.size == 3) TopologyViewport(it[0], Offset(it[1], it[2])) else null }
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ZoomableTopology(
    contentWidth: Dp,
    orientation: TopologyOrientation,
    hasSelection: Boolean,
    onClearSelection: () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit
) {
    val viewport = rememberSaveable(stateSaver = topologyViewportSaver) { mutableStateOf<TopologyViewport?>(null) }
    val scope = rememberCoroutineScope()
    val transitionProgress = remember { Animatable(1f) }
    var transitionPair by remember { mutableStateOf<Pair<TopologyViewport, TopologyViewport>?>(null) }
    var animJob by remember { mutableStateOf<Job?>(null) }
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()

    LaunchedEffect(orientation) {
        animJob?.cancel()
        transitionPair = null
        viewport.value = null
    }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var contentSize by remember { mutableStateOf(IntSize.Zero) }
    val clearSelection = rememberUpdatedState(onClearSelection)
    val hasSelectionState = rememberUpdatedState(hasSelection)
    val fabClearancePx = with(LocalDensity.current) { 72.dp.roundToPx() }
    val hasMeasured = viewportSize.width > 0 && viewportSize.height > 0 &&
        contentSize.width > 0 && contentSize.height > 0
    val fitViewport = TopologyViewport.fit(viewportSize, contentSize)
    val canZoomToActualSize = hasMeasured && fitViewport.scale < 0.999f
    val currentViewport = (viewport.value ?: fitViewport).constrained(
        viewportSize,
        contentSize,
        bottomInset = if (canZoomToActualSize || viewport.value != null) fabClearancePx else 0
    )
    val atFit = currentViewport.isCloseTo(fitViewport)
    val showViewportFab = hasMeasured && (canZoomToActualSize || !atFit)
    val bottomInset = if (showViewportFab) fabClearancePx else 0
    val activeBottomInset = rememberUpdatedState(bottomInset)

    fun visualCenterOffsetY(view: TopologyViewport, vpSize: IntSize, ctSize: IntSize, inset: Int): Float {
        if (vpSize.height <= 0 || ctSize.height <= 0) return 0f
        val extraY = (vpSize.height - inset - ctSize.height * view.scale).coerceAtLeast(0f)
        return extraY * 0.35f
    }

    val dotGridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    val baseGridSpacingPx = with(LocalDensity.current) { 22.dp.toPx() }
    val dotRadiusPx = with(LocalDensity.current) { 1.1.dp.toPx() }

    fun animateViewportTo(target: TopologyViewport?) {
        if (!hasMeasured) {
            viewport.value = target
            return
        }
        val activePair = transitionPair
        val start = if (activePair != null) {
            activePair.first.lerpTo(activePair.second, transitionProgress.value)
        } else {
            (viewport.value ?: fitViewport).constrained(viewportSize, contentSize, bottomInset)
        }
        val targetInset = if (canZoomToActualSize || target != null) fabClearancePx else 0
        val end = (target ?: fitViewport).constrained(viewportSize, contentSize, targetInset)
        animJob?.cancel()
        viewport.value = target
        transitionPair = start to end
        animJob = scope.launch {
            transitionProgress.snapTo(0f)
            transitionProgress.animateTo(1f, spatialSpec)
            transitionPair = null
        }
    }

    Box(modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
            val activePair = transitionPair
            val view = if (activePair != null) {
                val interp = activePair.first.lerpTo(activePair.second, transitionProgress.value)
                interp.copy(scale = interp.scale.coerceAtLeast(0.1f))
            } else {
                currentViewport
            }
            val visY = visualCenterOffsetY(view, viewportSize, contentSize, bottomInset)
            val step = (baseGridSpacingPx * view.scale).coerceAtLeast(10f)
            val startX = ((view.offset.x % step) + step) % step
            val startY = (((view.offset.y + visY) % step) + step) % step
            var x = startX
            while (x < size.width) {
                var y = startY
                while (y < size.height) {
                    drawCircle(
                        color = dotGridColor,
                        radius = dotRadiusPx,
                        center = Offset(x, y)
                    )
                    y += step
                }
                x += step
            }
        }
        Layout(
            content = { Box(Modifier.onSizeChanged { contentSize = it }) { content() } },
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .onSizeChanged { viewportSize = it }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        var zoom = 1f
                        var pan = Offset.Zero
                        var pastTouchSlop = false
                        val touchSlop = viewConfiguration.touchSlop
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val canceled = event.changes.any { it.isConsumed }
                            if (!canceled) {
                                val pressedCount = event.changes.count { it.pressed }
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()

                                val activePair = transitionPair
                                val currentView = if (activePair != null) {
                                    activePair.first.lerpTo(activePair.second, transitionProgress.value)
                                        .constrained(size, contentSize, activeBottomInset.value)
                                } else {
                                    (viewport.value ?: TopologyViewport.fit(size, contentSize))
                                        .constrained(size, contentSize, activeBottomInset.value)
                                }
                                val fitView = TopologyViewport.fit(size, contentSize)
                                val zoomedIn = !currentView.isCloseTo(fitView) || pressedCount >= 2

                                if (!pastTouchSlop && zoomedIn) {
                                    zoom *= zoomChange
                                    pan += panChange
                                    val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                    val zoomMotion = kotlin.math.abs(1f - zoom) * centroidSize
                                    val panMotion = pan.getDistance()
                                    if (zoomMotion > touchSlop || panMotion > touchSlop) {
                                        pastTouchSlop = true
                                    }
                                }

                                if (pastTouchSlop && zoomedIn) {
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    if (zoomChange != 1f || panChange != Offset.Zero) {
                                        if (activePair != null) {
                                            animJob?.cancel()
                                            transitionPair = null
                                        }
                                        val visY = visualCenterOffsetY(currentView, size, contentSize, activeBottomInset.value)
                                        val adjustedCentroid = Offset(centroid.x, centroid.y - visY)
                                        val candidate = currentView.transformed(
                                            adjustedCentroid,
                                            panChange,
                                            zoomChange,
                                            size,
                                            contentSize,
                                            bottomInset = activeBottomInset.value
                                        )
                                        viewport.value = if (candidate.isCloseTo(fitView)) null else candidate
                                    }
                                    event.changes.forEach {
                                        if (it.positionChanged()) it.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { if (hasSelectionState.value) clearSelection.value() },
                        onDoubleTap = { tapOffset ->
                            val current = (viewport.value ?: TopologyViewport.fit(size, contentSize))
                                .constrained(size, contentSize, activeBottomInset.value)
                            val visY = visualCenterOffsetY(current, size, contentSize, activeBottomInset.value)
                            animateViewportTo(
                                current.doubleTapTarget(
                                    tapOffset = Offset(tapOffset.x, tapOffset.y - visY),
                                    viewport = size,
                                    content = contentSize,
                                    bottomInset = activeBottomInset.value
                                )
                            )
                        }
                    )
                }
        ) { measurables, constraints ->
            val layoutSize = IntSize(constraints.maxWidth, constraints.maxHeight)
            val graphWidth = maxOf(layoutSize.width, contentWidth.roundToPx())
            val graph = measurables.single().measure(Constraints.fixedWidth(graphWidth))
            val graphSize = IntSize(graph.width, graph.height)
            layout(layoutSize.width, layoutSize.height) {
                graph.placeRelativeWithLayer(0, 0) {
                    val activePair = transitionPair
                    val view = if (activePair != null) {
                        val interp = activePair.first.lerpTo(activePair.second, transitionProgress.value)
                        interp.copy(scale = interp.scale.coerceAtLeast(0.1f))
                    } else {
                        val fit = TopologyViewport.fit(layoutSize, graphSize)
                        (viewport.value ?: fit).constrained(layoutSize, graphSize, bottomInset = bottomInset)
                    }
                    val visY = visualCenterOffsetY(view, layoutSize, graphSize, bottomInset)
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = view.scale
                    scaleY = view.scale
                    translationX = view.offset.x
                    translationY = view.offset.y + visY
                }
            }
        }
        AnimatedVisibility(
            visible = showViewportFab,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp),
            enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
                scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                scaleOut(MaterialTheme.motionScheme.fastSpatialSpec())
        ) {
            val switchToActualSize = atFit && canZoomToActualSize
            val fabInFx = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
            val fabInSpatial = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
            SmallFloatingActionButton(
                onClick = { animateViewportTo(if (switchToActualSize) TopologyViewport() else null) },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ) {
                AnimatedContent(
                    targetState = switchToActualSize,
                    transitionSpec = {
                        (fadeIn(fabInFx) + scaleIn(initialScale = 0.8f, animationSpec = fabInSpatial)) togetherWith
                            (fadeOut(fabInFx) + scaleOut(targetScale = 0.8f, animationSpec = fabInSpatial))
                    },
                    label = "viewportFabIcon"
                ) { actualSize ->
                    Icon(
                        painterResource(
                            if (actualSize) R.drawable.ic_symbol_zoom_in else R.drawable.ic_symbol_fit_screen
                        ),
                        stringResource(
                            if (actualSize) R.string.topology_actual_size else R.string.topology_reset_view
                        )
                    )
                }
            }
        }
    }
}

private data class EdgePillPlacement(
    val layoutResult: TextLayoutResult,
    val center: Offset,
    val borderColor: Color,
    val alpha: Float
)

private fun Path.addRoundedPolyline(points: List<TopoPoint>, cornerRadiusPx: Float) {
    if (points.isEmpty()) return
    moveTo(points.first().x, points.first().y)
    if (points.size == 1) return
    for (i in 1 until points.lastIndex) {
        val prev = points[i - 1]
        val curr = points[i]
        val next = points[i + 1]
        val dx1 = curr.x - prev.x
        val dy1 = curr.y - prev.y
        val dx2 = next.x - curr.x
        val dy2 = next.y - curr.y
        val len1 = hypot(dx1, dy1)
        val len2 = hypot(dx2, dy2)
        if (len1 < 0.5f || len2 < 0.5f) {
            lineTo(curr.x, curr.y)
            continue
        }
        val r = minOf(cornerRadiusPx, len1 * 0.45f, len2 * 0.45f)
        val p1x = curr.x - (dx1 / len1) * r
        val p1y = curr.y - (dy1 / len1) * r
        val p2x = curr.x + (dx2 / len2) * r
        val p2y = curr.y + (dy2 / len2) * r
        lineTo(p1x, p1y)
        quadraticTo(curr.x, curr.y, p2x, p2y)
    }
    lineTo(points.last().x, points.last().y)
}

private data class BuiltEdgeGeometry(val path: Path, val endPoint: Offset, val arrowAngle: Float)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TopologyGraph(
    topology: NetworkTopology,
    layers: List<Pair<Int, List<TopologyNode>>>,
    verticalDirectPlan: VerticalDirectRoutingPlan,
    orientation: TopologyOrientation,
    palette: TopologyPalette,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>,
    healthFlow: StateFlow<Map<String, ChannelHealthStatus>>,
    testResults: Map<String, String>,
    selectedNodeId: String?,
    onNodeClick: (TopologyNode) -> Unit,
    animateFlow: Boolean = true
) {
    val trace = remember(topology, selectedNodeId) { selectedNodeId?.let { traceConnectedGraph(topology, it) } }
    val outgoing = remember(topology.edges) { topology.edges.groupBy { it.from } }
    val incoming = remember(topology.edges) { topology.edges.groupBy { it.to } }
    val horizontalDirectLanes = remember(topology) {
        if (topology.relays.isEmpty()) emptyMap() else {
            val sourceIds = topology.sources.mapTo(mutableSetOf()) { it.id }
            val egressIds = topology.egresses.mapTo(mutableSetOf()) { it.id }
            topology.edges.filter { it.from in sourceIds && it.to in egressIds }
                .withIndex().associate { (index, edge) ->
                    edge to TopologyCanvasMetrics.laneOffsetDp(index)
                }
        }
    }
    val interfaceByNodeId = remember(topology.egresses, topology.relays) {
        buildMap {
            topology.egresses.filterIsInstance<TopologyNode.Physical>().forEach { put(it.id, it.channel.interfaceName) }
            topology.relays.filterIsInstance<TopologyNode.Vpn>().forEach { put(it.id, it.channel.interfaceName) }
        }
    }
    val trackedIfaces = remember(interfaceByNodeId) { interfaceByNodeId.values.toSet() }
    val edgeAlpha = buildMap {
        for (edge in topology.edges) {
            key(edge) {
                put(
                    edge,
                    animateFloatAsState(
                        targetValue = if (trace == null || edge in trace.second) 1f else 0.22f,
                        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                        label = "topologyEdgeAlpha"
                    )
                )
            }
        }
    }
    val edgeFocus = buildMap {
        for (edge in topology.edges) {
            key(edge) {
                put(
                    edge,
                    animateFloatAsState(
                        targetValue = if (trace != null && edge in trace.second) 1f else 0f,
                        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                        label = "topologyEdgeFocus"
                    )
                )
            }
        }
    }
    val anchors = remember { TopologyAnchors() }
    val rates by trafficFlow.collectAsStateWithLifecycle()
    val hasAnyTraffic = rates.any { (iface, stats) -> iface in trackedIfaces && stats.hasTraffic() }
    val pulsePhaseState = if (animateFlow && hasAnyTraffic) {
        val transition = rememberInfiniteTransition(label = "topologyFlow")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 1800, easing = LinearEasing)),
            label = "topologyFlowPhase"
        )
    } else {
        null
    }

    val edgeLabelStrings = buildMap {
        if (trace != null) {
            for (edge in trace.second) {
                put(edge, resolveEdgeLabel(edge))
            }
        }
    }
    var lastFocusedEdges by remember { mutableStateOf<Set<TopologyEdge>>(emptySet()) }
    var lastEdgeLabels by remember { mutableStateOf<Map<TopologyEdge, String>>(emptyMap()) }
    if (trace != null) {
        lastFocusedEdges = trace.second
        lastEdgeLabels = edgeLabelStrings
    }
    val pillProgress by animateFloatAsState(
        targetValue = if (trace != null) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "topologyPillProgress"
    )

    val textMeasurer = rememberTextMeasurer()
    val pathMeasure = remember { PathMeasure() }
    val measurePos = remember { FloatArray(2) }
    val measureTan = remember { FloatArray(2) }
    val pillTextStyle = MaterialTheme.typography.labelSmall.copy(
        fontWeight = FontWeight.Medium,
        fontSize = androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp)
    )

    val sidePadding = TopologyCanvasMetrics.SIDE_PADDING_DP.dp
    val colGap = TopologyCanvasMetrics.COLUMN_GAP_DP.dp
    val leftCorridorDp = if (orientation == TopologyOrientation.VERTICAL) {
        TopologyCanvasMetrics.verticalCorridorWidthDp(verticalDirectPlan.leftCount).dp
    } else {
        0.dp
    }
    val rightCorridorDp = if (orientation == TopologyOrientation.VERTICAL) {
        TopologyCanvasMetrics.verticalCorridorWidthDp(verticalDirectPlan.rightCount).dp
    } else {
        0.dp
    }

    Box(Modifier.fillMaxWidth().padding(horizontal = sidePadding, vertical = 4.dp)) {
        fun DrawScope.buildEdgeGeometry(edge: TopologyEdge): BuiltEdgeGeometry? {
            val from = anchors.bounds[edge.from] ?: return null
            val to = anchors.bounds[edge.to] ?: return null

            if (orientation == TopologyOrientation.HORIZONTAL) {
                val lane = horizontalDirectLanes[edge]
                val start = Offset(from.right, from.top + from.height * portFraction(edge, outgoing.getValue(edge.from)))
                val end = Offset(to.left, to.top + to.height * portFraction(edge, incoming.getValue(edge.to)))
                if (end.x <= start.x) return null
                val path = Path().apply {
                    moveTo(start.x, start.y)
                    if (lane != null) {
                        val turn = colGap.toPx() / 3f
                        val laneY = lane.dp.toPx()
                        cubicTo(start.x + turn, start.y, start.x + turn, laneY, start.x + 2 * turn, laneY)
                        lineTo(end.x - 2 * turn, laneY)
                        cubicTo(end.x - turn, laneY, end.x - turn, end.y, end.x, end.y)
                    } else {
                        val bend = (end.x - start.x) / 2f
                        cubicTo(start.x + bend, start.y, end.x - bend, end.y, end.x, end.y)
                    }
                }
                return BuiltEdgeGeometry(path, end, 0f)
            }

            val directPlan = verticalDirectPlan.plans[edge]
            if (directPlan != null) {
                val outPeers = outgoing.getValue(edge.from)
                    .filter { (verticalDirectPlan.plans[it]?.startPort ?: VerticalPortSide.BOTTOM) == directPlan.startPort }
                    .sortedBy { peer ->
                        when (directPlan.startPort) {
                            VerticalPortSide.LEFT, VerticalPortSide.RIGHT -> anchors.bounds[peer.to]?.center?.y ?: 0f
                            VerticalPortSide.BOTTOM, VerticalPortSide.TOP -> {
                                when (verticalDirectPlan.plans[peer]?.side) {
                                    VerticalCorridorSide.LEFT -> -1f
                                    VerticalCorridorSide.RIGHT -> size.width + 1f
                                    null -> anchors.bounds[peer.to]?.center?.x ?: 0f
                                }
                            }
                        }
                    }
                val inPeers = incoming.getValue(edge.to)
                    .filter { (verticalDirectPlan.plans[it]?.endPort ?: VerticalPortSide.TOP) == directPlan.endPort }
                    .sortedBy { peer ->
                        when (directPlan.endPort) {
                            VerticalPortSide.LEFT, VerticalPortSide.RIGHT -> anchors.bounds[peer.from]?.center?.y ?: 0f
                            VerticalPortSide.TOP, VerticalPortSide.BOTTOM -> {
                                when (verticalDirectPlan.plans[peer]?.side) {
                                    VerticalCorridorSide.LEFT -> -1f
                                    VerticalCorridorSide.RIGHT -> size.width + 1f
                                    null -> anchors.bounds[peer.from]?.center?.x ?: 0f
                                }
                            }
                        }
                    }
                val srcRowBottom = topology.sources.mapNotNull { anchors.bounds[it.id]?.bottom }.maxOrNull() ?: from.bottom
                val rlyRowBottom = topology.relays.mapNotNull { anchors.bounds[it.id]?.bottom }.maxOrNull() ?: srcRowBottom
                val spec = computeVerticalDirectPath(
                    plan = directPlan,
                    routing = verticalDirectPlan,
                    from = TopoRect(from.left, from.top, from.right, from.bottom),
                    to = TopoRect(to.left, to.top, to.right, to.bottom),
                    startFraction = portFraction(edge, outPeers),
                    endFraction = portFraction(edge, inPeers),
                    canvasWidth = size.width,
                    leftCorridorPx = leftCorridorDp.toPx(),
                    rightCorridorPx = rightCorridorDp.toPx(),
                    sourceRowBottom = srcRowBottom,
                    relayRowBottom = rlyRowBottom,
                    layerGapPx = TopologyCanvasMetrics.VERTICAL_LAYER_GAP_DP.dp.toPx(),
                    density = density
                )
                val path = Path().apply {
                    addRoundedPolyline(spec.waypoints, cornerRadiusPx = 10.dp.toPx())
                }
                val lastPt = spec.waypoints.last()
                return BuiltEdgeGeometry(path, Offset(lastPt.x, lastPt.y), spec.arrowAngleRad)
            }

            val outBottomPeers = outgoing.getValue(edge.from)
                .filter { (verticalDirectPlan.plans[it]?.startPort ?: VerticalPortSide.BOTTOM) == VerticalPortSide.BOTTOM }
                .sortedBy { peer ->
                    when (verticalDirectPlan.plans[peer]?.side) {
                        VerticalCorridorSide.LEFT -> -1f
                        VerticalCorridorSide.RIGHT -> size.width + 1f
                        null -> anchors.bounds[peer.to]?.center?.x ?: 0f
                    }
                }
            val inTopPeers = incoming.getValue(edge.to)
                .filter { (verticalDirectPlan.plans[it]?.endPort ?: VerticalPortSide.TOP) == VerticalPortSide.TOP }
                .sortedBy { peer ->
                    when (verticalDirectPlan.plans[peer]?.side) {
                        VerticalCorridorSide.LEFT -> -1f
                        VerticalCorridorSide.RIGHT -> size.width + 1f
                        null -> anchors.bounds[peer.from]?.center?.x ?: 0f
                    }
                }
            val start = Offset(from.left + from.width * portFraction(edge, outBottomPeers), from.bottom)
            val end = Offset(to.left + to.width * portFraction(edge, inTopPeers), to.top)
            if (end.y <= start.y) return null
            val midY = (start.y + end.y) / 2f
            val path = Path().apply {
                moveTo(start.x, start.y)
                cubicTo(start.x, midY, end.x, midY, end.x, end.y)
            }
            return BuiltEdgeGeometry(path, end, (Math.PI / 2.0).toFloat())
        }

        val drawEdges: DrawScope.() -> Unit = {
            for (edge in topology.edges) {
                val geom = buildEdgeGeometry(edge) ?: continue
                val alpha = edgeAlpha.getValue(edge).value
                val baseColor = palette.edgeColor(edge.style)
                val color = baseColor.copy(alpha = alpha)
                val flowEligible = edge.style == TopologyEdgeStyle.SOLID ||
                    edge.style == TopologyEdgeStyle.CIDR_PASSTHROUGH ||
                    edge.reason == TopologyEdgeReason.FAILOVER_ACTIVE
                val edgeActive = flowEligible && (
                    rates[interfaceByNodeId[edge.to]].hasTraffic() ||
                        rates[interfaceByNodeId[edge.from]].hasTraffic()
                    )
                val focusProgress = edgeFocus.getValue(edge).value.coerceIn(0f, 1f)
                val baseWidthDp = when {
                    edgeActive -> 2.5f
                    edge.style == TopologyEdgeStyle.WARNING -> 2.25f
                    else -> 1.8f
                }
                val lineWidth = (baseWidthDp + (2.6f - baseWidthDp).coerceAtLeast(0f) * focusProgress).dp
                val pathEffect = when (edge.style) {
                    TopologyEdgeStyle.DASHED -> PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                    TopologyEdgeStyle.BLOCKED -> PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                    TopologyEdgeStyle.CIDR_PASSTHROUGH -> PathEffect.dashPathEffect(
                        floatArrayOf(8.dp.toPx(), 4.dp.toPx(), 2.dp.toPx(), 4.dp.toPx())
                    )
                    else -> null
                }
                drawPath(
                    path = geom.path,
                    color = color,
                    style = Stroke(width = lineWidth.toPx(), cap = StrokeCap.Round, pathEffect = pathEffect)
                )
                drawArrowhead(
                    tip = geom.endPoint,
                    angleRad = geom.arrowAngle,
                    color = color,
                    lengthPx = 6.5.dp.toPx(),
                    halfWidthPx = 3.2.dp.toPx()
                )

                val pulsePhase = pulsePhaseState?.value
                if (edgeActive && pulsePhase != null) {
                    pathMeasure.setPath(geom.path.asAndroidPath(), false)
                    val len = pathMeasure.length
                    if (len > 4f) {
                        for (offsetPhase in floatArrayOf(pulsePhase, (pulsePhase + 0.5f) % 1f)) {
                            if (pathMeasure.getPosTan(len * offsetPhase, measurePos, measureTan)) {
                                val dot = Offset(measurePos[0], measurePos[1])
                                drawCircle(baseColor.copy(alpha = 0.25f * alpha), radius = 4.6.dp.toPx(), center = dot)
                                drawCircle(baseColor.copy(alpha = 0.96f * alpha), radius = 2.2.dp.toPx(), center = dot)
                            }
                        }
                    }
                }
            }
        }

        val drawEdgePills: DrawScope.() -> Unit = {
            val focusedEdges = if (trace != null) trace.second else lastFocusedEdges
            val labels = if (trace != null) edgeLabelStrings else lastEdgeLabels
            val pillAlpha = pillProgress.coerceIn(0f, 1f)
            val pillScale = (0.86f + 0.14f * pillProgress).coerceIn(0.86f, 1.06f)
            val pills = mutableListOf<EdgePillPlacement>()
            for (edge in focusedEdges) {
                val label = labels[edge] ?: continue
                if (label.isBlank()) continue
                val geom = buildEdgeGeometry(edge) ?: continue
                pathMeasure.setPath(geom.path.asAndroidPath(), false)
                val len = pathMeasure.length
                if (len > 4f && pathMeasure.getPosTan(len * 0.5f, measurePos, measureTan)) {
                    val alpha = edgeAlpha[edge]?.value ?: 1f
                    val baseColor = palette.edgeColor(edge.style)
                    val measured = textMeasurer.measure(label, style = pillTextStyle)
                    pills += EdgePillPlacement(
                        layoutResult = measured,
                        center = Offset(measurePos[0], measurePos[1]),
                        borderColor = baseColor.copy(alpha = 0.72f),
                        alpha = alpha * pillAlpha
                    )
                }
            }

            for (pill in pills) {
                val padX = 4.dp.toPx()
                val padY = 1.5.dp.toPx()
                val w = pill.layoutResult.size.width + padX * 2
                val h = pill.layoutResult.size.height + padY * 2
                val left = (pill.center.x - w / 2f).coerceIn(2.dp.toPx(), (size.width - w - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()))
                val top = (pill.center.y - h / 2f).coerceIn(2.dp.toPx(), (size.height - h - 2.dp.toPx()).coerceAtLeast(2.dp.toPx()))
                val cr = CornerRadius(h / 2f, h / 2f)
                val pivot = Offset(left + w / 2f, top + h / 2f)
                scale(scaleX = pillScale, scaleY = pillScale, pivot = pivot) {
                    drawRoundRect(
                        color = palette.pillBg.copy(alpha = 0.94f * pill.alpha),
                        topLeft = Offset(left, top),
                        size = Size(w, h),
                        cornerRadius = cr
                    )
                    drawRoundRect(
                        color = pill.borderColor.copy(alpha = pill.alpha),
                        topLeft = Offset(left, top),
                        size = Size(w, h),
                        cornerRadius = cr,
                        style = Stroke(width = 1.dp.toPx())
                    )
                    drawText(
                        textLayoutResult = pill.layoutResult,
                        color = palette.onSurface.copy(alpha = pill.alpha),
                        topLeft = Offset(left + padX, top + padY)
                    )
                }
            }
        }

        if (orientation == TopologyOrientation.HORIZONTAL) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(colGap)) {
                    for ((title, _) in layers) {
                        Text(
                            stringResource(title),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth()) {
                    Canvas(Modifier.matchParentSize().onGloballyPositioned(anchors::placeCanvas)) { drawEdges() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = TopologyCanvasMetrics.laneHeightDp(horizontalDirectLanes.size).dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(colGap)
                    ) {
                        for ((_, nodes) in layers) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (node in nodes) {
                                    NodeSlot(
                                        node = node,
                                        anchors = anchors,
                                        trace = trace,
                                        outgoing = outgoing,
                                        palette = palette,
                                        trafficFlow = trafficFlow,
                                        healthFlow = healthFlow,
                                        testResults = testResults,
                                        selectedNodeId = selectedNodeId,
                                        onNodeClick = onNodeClick,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                    if (pillProgress > 0.01f) {
                        Canvas(Modifier.matchParentSize()) { drawEdgePills() }
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxWidth()) {
                Canvas(Modifier.matchParentSize().onGloballyPositioned(anchors::placeCanvas)) { drawEdges() }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = leftCorridorDp, end = rightCorridorDp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(TopologyCanvasMetrics.VERTICAL_LAYER_GAP_DP.dp)
                ) {
                    for ((title, nodes) in layers) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(title),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                HorizontalDivider(
                                    modifier = Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Max),
                                horizontalArrangement = Arrangement.spacedBy(TopologyCanvasMetrics.VERTICAL_CARD_GAP_DP.dp)
                            ) {
                                for (node in nodes) {
                                    NodeSlot(
                                        node = node,
                                        anchors = anchors,
                                        trace = trace,
                                        outgoing = outgoing,
                                        palette = palette,
                                        trafficFlow = trafficFlow,
                                        healthFlow = healthFlow,
                                        testResults = testResults,
                                        selectedNodeId = selectedNodeId,
                                        onNodeClick = onNodeClick,
                                        modifier = Modifier.weight(1f).fillMaxHeight()
                                    )
                                }
                            }
                        }
                    }
                }
                if (pillProgress > 0.01f) {
                    Canvas(Modifier.matchParentSize()) { drawEdgePills() }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NodeSlot(
    node: TopologyNode,
    anchors: TopologyAnchors,
    trace: Pair<Set<String>, Set<TopologyEdge>>?,
    outgoing: Map<String, List<TopologyEdge>>,
    palette: TopologyPalette,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>,
    healthFlow: StateFlow<Map<String, ChannelHealthStatus>>,
    testResults: Map<String, String>,
    selectedNodeId: String?,
    onNodeClick: (TopologyNode) -> Unit,
    modifier: Modifier = Modifier
) {
    key(node.id) {
        DisposableEffect(anchors, node.id) { onDispose { anchors.removeNode(node.id) } }
        val alpha by animateFloatAsState(
            targetValue = if (trace == null || node.id in trace.first) 1f else 0.24f,
            animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
            label = "topologyNodeAlpha"
        )
        val scale by animateFloatAsState(
            targetValue = if (node.id == selectedNodeId) 1.02f else 1f,
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "topologyNodeScale"
        )
        val testResult = when (node) {
            is TopologyNode.Physical -> testResults[node.channel.id]
            is TopologyNode.Vpn -> testResults[node.channel.id]
            else -> null
        }
        TopologyNodeCard(
            node = node,
            reasons = outgoing[node.id].orEmpty().map { it.reason },
            palette = palette,
            trafficFlow = trafficFlow,
            healthFlow = healthFlow,
            testResult = testResult,
            selected = node.id == selectedNodeId,
            onClick = { onNodeClick(node) },
            modifier = modifier
                .alpha(alpha)
                .onGloballyPositioned { anchors.placeNode(node.id, it) }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
        )
    }
}

private fun DrawScope.drawArrowhead(
    tip: Offset,
    angleRad: Float,
    color: Color,
    lengthPx: Float,
    halfWidthPx: Float
) {
    val backX = tip.x - lengthPx * cos(angleRad)
    val backY = tip.y - lengthPx * sin(angleRad)
    val perpX = -halfWidthPx * sin(angleRad)
    val perpY = halfWidthPx * cos(angleRad)
    val arrow = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(backX + perpX, backY + perpY)
        lineTo(backX - perpX, backY - perpY)
        close()
    }
    drawPath(arrow, color = color)
}

@Composable
private fun resolveEdgeLabel(edge: TopologyEdge): String = when (edge.reason) {
    TopologyEdgeReason.SYSTEM_DEFAULT -> stringResource(R.string.topology_edge_default)
    TopologyEdgeReason.VPN_DEFAULT -> stringResource(R.string.topology_edge_vpn_default)
    TopologyEdgeReason.APP_RULE -> stringResource(R.string.topology_edge_app_rule)
    TopologyEdgeReason.CIDR_PASSTHROUGH -> stringResource(R.string.topology_edge_cidr, edge.badgeCount)
    TopologyEdgeReason.HOTSPOT_CIDR_PASSTHROUGH -> stringResource(R.string.topology_edge_hotspot_cidr, edge.badgeCount)
    TopologyEdgeReason.HOTSPOT_ACTIVE -> stringResource(R.string.topology_edge_hotspot_upstream)
    TopologyEdgeReason.HOTSPOT_CONFIGURED -> stringResource(R.string.topology_edge_configured)
    TopologyEdgeReason.VPN_REPORTED -> stringResource(R.string.topology_edge_vpn_upstream)
    TopologyEdgeReason.VPN_CONFIGURED -> stringResource(R.string.topology_edge_pending)
    TopologyEdgeReason.VPN_RECHECK -> stringResource(R.string.topology_edge_recheck)
    TopologyEdgeReason.FAILOVER_ACTIVE -> stringResource(R.string.topology_edge_failover)
    TopologyEdgeReason.POSSIBLE_BYPASS -> stringResource(R.string.topology_edge_bypass)
    TopologyEdgeReason.PROXY_SELECTED -> stringResource(R.string.topology_edge_proxy_outbound)
    TopologyEdgeReason.PROXY_DRAFT -> stringResource(R.string.topology_edge_draft)
    TopologyEdgeReason.OFFLINE -> stringResource(R.string.topology_edge_offline)
    TopologyEdgeReason.BLOCKED -> stringResource(R.string.topology_edge_blocked)
}

private class TopologyAnchors {
    private var canvas: LayoutCoordinates? = null
    private val nodes = mutableMapOf<String, LayoutCoordinates>()
    val bounds = mutableStateMapOf<String, Rect>()

    fun placeCanvas(coordinates: LayoutCoordinates) {
        canvas = coordinates
        nodes.forEach(::updateBounds)
    }

    fun placeNode(id: String, coordinates: LayoutCoordinates) {
        nodes[id] = coordinates
        updateBounds(id, coordinates)
    }

    fun removeNode(id: String) {
        nodes.remove(id)
        bounds.remove(id)
    }

    private fun updateBounds(id: String, node: LayoutCoordinates) {
        val target = canvas?.takeIf { it.isAttached } ?: return
        if (!node.isAttached) return
        val origin = target.localPositionOf(node, Offset.Zero)
        bounds[id] = Rect(origin.x, origin.y, origin.x + node.size.width, origin.y + node.size.height)
    }
}

private fun ChannelTrafficStats?.hasTraffic(): Boolean =
    this != null && hasSpeedSample && (rxBytesPerSec > 0L || txBytesPerSec > 0L)

private fun portFraction(edge: TopologyEdge, neighbors: List<TopologyEdge>): Float =
    0.2f + 0.6f * (neighbors.indexOf(edge) + 0.5f) / neighbors.size

@Composable
private fun TopologyNodeCard(
    node: TopologyNode,
    reasons: List<TopologyEdgeReason>,
    palette: TopologyPalette,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>,
    healthFlow: StateFlow<Map<String, ChannelHealthStatus>>,
    testResult: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val offline = node is TopologyNode.Offline
    val blocked = node is TopologyNode.Blocked
    val title = topologyCardTitle(node)
    val iface = when (node) {
        is TopologyNode.Physical -> node.channel.interfaceName
        is TopologyNode.Vpn -> node.channel.interfaceName
        else -> null
    }
    val active = if (iface == null) false else {
        val activeFlow = remember(iface, trafficFlow) {
            trafficFlow.map { it[iface].hasTraffic() }.distinctUntilChanged()
        }
        activeFlow.collectAsStateWithLifecycle(initialValue = trafficFlow.value[iface].hasTraffic()).value
    }
    val healthStatus = if (node is TopologyNode.Physical) {
        val chId = node.channel.id
        val chIface = node.channel.interfaceName
        val hFlow = remember(chId, chIface, healthFlow) {
            healthFlow.map { it[chId] ?: it[chIface] }.distinctUntilChanged()
        }
        hFlow.collectAsStateWithLifecycle(initialValue = healthFlow.value[chId] ?: healthFlow.value[chIface]).value
    } else {
        null
    }
    val warning = TopologyEdgeReason.VPN_RECHECK in reasons ||
        TopologyEdgeReason.POSSIBLE_BYPASS in reasons ||
        (node is TopologyNode.Physical && node.activeFailoverTarget != null) ||
        (node is TopologyNode.Vpn && node.cidrInfo.status == TopologyCidrStatus.GLOBAL_PAUSED)
    val container = when {
        blocked -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f)
        offline -> MaterialTheme.colorScheme.surfaceContainerLow
        warning -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.48f)
        node is TopologyNode.Physical && node.channel.isDefault -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.58f)
        node is TopologyNode.Vpn && node.channel.isDefault -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val border = when {
        selected && blocked -> MaterialTheme.colorScheme.error
        selected -> MaterialTheme.colorScheme.primary
        blocked -> MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
        active -> MaterialTheme.colorScheme.secondary
        offline -> MaterialTheme.colorScheme.outlineVariant
        warning -> palette.warning.copy(alpha = 0.78f)
        node is TopologyNode.Vpn && node.cidrInfo.status == TopologyCidrStatus.ACTIVE -> palette.cidr.copy(alpha = 0.72f)
        node is TopologyNode.Physical && node.channel.isDefault -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }

    val animatedContainer by animateColorAsState(
        targetValue = container,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "topologyCardContainer"
    )
    val animatedBorder by animateColorAsState(
        targetValue = border,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "topologyCardBorder"
    )
    val animatedBorderWidth by animateDpAsState(
        targetValue = if (selected || active) 2.dp else 1.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "topologyCardBorderWidth"
    )

    Surface(
        modifier = modifier
            .alpha(if (offline) 0.68f else 1f)
            .clip(MaterialTheme.shapes.large)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .then(if (offline) Modifier.drawWithContent {
                drawContent()
                drawRoundRect(
                    color = animatedBorder, cornerRadius = CornerRadius(16.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
                )
            } else Modifier),
        shape = MaterialTheme.shapes.large,
        color = animatedContainer,
        border = if (offline) null else BorderStroke(animatedBorderWidth, animatedBorder),
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(
                    painter = painterResource(nodeIcon(node)),
                    contentDescription = null,
                    tint = when {
                        blocked -> MaterialTheme.colorScheme.error
                        offline -> MaterialTheme.colorScheme.onSurfaceVariant
                        warning -> palette.warning
                        node is TopologyNode.Vpn && node.cidrInfo.status == TopologyCidrStatus.ACTIVE -> palette.cidr
                        else -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = if (node is TopologyNode.Physical || node is TopologyNode.Vpn) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                NodeHeaderTrail(node = node, healthStatus = healthStatus, palette = palette)
            }
            nodeSubtitle(node, title)?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (node is TopologyNode.Physical || node is TopologyNode.Vpn) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (node is TopologyNode.RoutedApps && node.previewAppNames.isNotEmpty()) {
                Text(
                    text = node.previewAppNames.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (node is TopologyNode.Vpn) {
                VpnCidrSummary(node.cidrInfo, palette)
            }
            if (warning && node !is TopologyNode.Physical) {
                val label = if (node is TopologyNode.Vpn) R.string.topology_vpn_recheck else R.string.topology_legend_warning
                if (node !is TopologyNode.Vpn || TopologyEdgeReason.VPN_RECHECK in reasons) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = palette.warning)
                }
            }
            if (node is TopologyNode.Vpn && TopologyEdgeReason.VPN_CONFIGURED in reasons) {
                Text(stringResource(R.string.topology_vpn_pending), style = MaterialTheme.typography.labelSmall)
            }
            if (node is TopologyNode.ProxyApps && node.unmappedCount > 0) {
                Text(stringResource(R.string.topology_proxy_unmapped_count, node.unmappedCount), style = MaterialTheme.typography.labelSmall)
            }
            when (node) {
                is TopologyNode.Physical -> ChannelMetrics(node.channel, trafficFlow, testResult)
                is TopologyNode.Vpn -> ChannelMetrics(node.channel, trafficFlow, testResult)
                else -> Unit
            }
        }
    }
}

@Composable
private fun NodeHeaderTrail(
    node: TopologyNode,
    healthStatus: ChannelHealthStatus?,
    palette: TopologyPalette
) {
    when (node) {
        is TopologyNode.Physical -> {
            if (healthStatus != null) {
                val dotColor = when (healthStatus.tier) {
                    ChannelHealthTier.GOOD -> palette.healthGood
                    ChannelHealthTier.FAIR -> palette.healthFair
                    ChannelHealthTier.POOR -> palette.healthPoor
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                    val rttText = if (healthStatus.lastSucceeded && healthStatus.latestRttMs != null) {
                        stringResource(R.string.topology_health_rtt, healthStatus.latestRttMs)
                    } else {
                        stringResource(R.string.topology_health_unreachable)
                    }
                    Text(
                        text = rttText,
                        style = MaterialTheme.typography.labelSmall,
                        color = dotColor,
                        maxLines = 1
                    )
                }
            }
            if (com.multiroute.util.ChannelFailoverResolver.isBlockOfflineTarget(node.activeFailoverTarget)) {
                TopologyBadge(
                    text = stringResource(R.string.topology_failover_blocked_badge),
                    containerColor = palette.healthPoor.copy(alpha = 0.16f),
                    contentColor = palette.healthPoor
                )
            } else if (node.activeFailoverTarget != null) {
                TopologyBadge(
                    text = stringResource(R.string.topology_failover_active_badge),
                    containerColor = palette.warning.copy(alpha = 0.16f),
                    contentColor = palette.warning
                )
            } else if (node.channel.isDefault) {
                TopologyBadge(
                    text = stringResource(R.string.topology_default_badge),
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    contentColor = MaterialTheme.colorScheme.primary
                )
            }
        }
        is TopologyNode.Vpn -> {
            when (node.slot) {
                TopologyVpnSlot.PRIMARY -> TopologyBadge(
                    text = stringResource(R.string.topology_vpn_slot_primary),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
                TopologyVpnSlot.SECONDARY -> TopologyBadge(
                    text = stringResource(R.string.topology_vpn_slot_secondary),
                    containerColor = palette.cidr.copy(alpha = 0.16f),
                    contentColor = palette.cidr
                )
                TopologyVpnSlot.SINGLE -> if (node.channel.isDefault) {
                    TopologyBadge(
                        text = stringResource(R.string.topology_default_badge),
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        contentColor = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        is TopologyNode.Hotspot -> {
            if (node.killSwitchActive) {
                TopologyBadge(
                    text = stringResource(R.string.topology_hotspot_kill_switch),
                    containerColor = palette.warning.copy(alpha = 0.16f),
                    contentColor = palette.warning
                )
            } else if (node.vpnShareActive) {
                TopologyBadge(
                    text = stringResource(R.string.topology_hotspot_vpn_share),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
        else -> Unit
    }
}

@Composable
private fun TopologyBadge(text: String, containerColor: Color, contentColor: Color) {
    Surface(shape = RoundedCornerShape(50), color = containerColor) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1
        )
    }
}

@Composable
private fun VpnCidrSummary(cidrInfo: TopologyCidrInfo, palette: TopologyPalette) {
    when (cidrInfo.status) {
        TopologyCidrStatus.ACTIVE -> {
            val label = if (cidrInfo.hotspotActive) {
                stringResource(R.string.topology_vpn_cidr_active_hotspot, cidrInfo.activePrefixCount)
            } else {
                stringResource(R.string.topology_vpn_cidr_active, cidrInfo.activePrefixCount)
            }
            val detail = buildString {
                append(label)
                if (cidrInfo.previewPrefixes.isNotEmpty()) {
                    append(" · ")
                    append(cidrInfo.previewPrefixes.joinToString(", "))
                }
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = palette.cidr,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (cidrInfo.conflictedCount > 0) {
                Text(
                    text = stringResource(R.string.topology_vpn_cidr_conflict_note, cidrInfo.conflictedCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
        TopologyCidrStatus.READY -> {
            Text(
                text = stringResource(R.string.topology_vpn_cidr_ready, cidrInfo.activePrefixCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TopologyCidrStatus.GLOBAL_PAUSED -> {
            Text(
                text = stringResource(R.string.topology_vpn_cidr_global_paused),
                style = MaterialTheme.typography.labelSmall,
                color = palette.warning,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TopologyCidrStatus.NONE -> Unit
    }
}

@Composable
private fun ChannelMetrics(
    channel: NetworkChannel,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>,
    testResult: String?
) {
    val address = channel.ipAddress
    if (address != null) {
        Text(
            text = address,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
    ChannelTrafficRateRow(channel.interfaceName, trafficFlow, dense = true)
    if (testResult != null) {
        val context = LocalContext.current
        val failed = NetworkUtils.isFailure(testResult)
        val info = testResult.startsWith(NetworkUtils.INFO_PREFIX)
        val label = NetworkUtils.egressResultLabel(context, testResult)
        val text = if (failed || info) {
            label
        } else {
            stringResource(R.string.topology_test_result, NetworkUtils.compactEgressWithLatencyFirst(label))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun topologyCardTitle(node: TopologyNode): String = when (node) {
    is TopologyNode.Vpn -> {
        compactVpnOwnerName(node.ownerName)
            ?: node.channel.vpnAppLabel?.takeIf(String::isNotBlank)
            ?: topologyNodeTitle(node)
    }
    else -> topologyNodeTitle(node)
}

@Composable
internal fun topologyNodeTitle(node: TopologyNode): String = when (node) {
    is TopologyNode.DefaultApps -> pluralStringResource(R.plurals.topology_default_apps_count, node.appCount, node.appCount)
    is TopologyNode.RoutedApps -> pluralStringResource(R.plurals.topology_routed_apps_count, node.appCount, node.appCount)
    is TopologyNode.Hotspot -> stringResource(R.string.topology_hotspot_downlink)
    is TopologyNode.Vpn -> stringResource(R.string.topology_vpn_iface_title, node.channel.interfaceName)
    is TopologyNode.ProxyGateway -> stringResource(R.string.topology_proxy_gateway)
    is TopologyNode.ProxyApps -> pluralStringResource(R.plurals.topology_proxy_apps_count, node.appCount, node.appCount)
    is TopologyNode.Physical -> topologyChannelTitle(node.channel)
    is TopologyNode.Offline -> NetworkUtils.savedTargetLabel(LocalContext.current, node.target)
    is TopologyNode.Blocked -> stringResource(R.string.topology_blocked_title)
}

@Composable
private fun nodeSubtitle(node: TopologyNode, title: String): String? = when (node) {
    is TopologyNode.DefaultApps -> when {
        node.defaultVpnLabel != null -> stringResource(R.string.topology_default_via_vpn, node.defaultVpnLabel)
        node.vpnCoverageUnknown -> stringResource(R.string.topology_vpn_coverage_unknown)
        else -> null
    }
    is TopologyNode.RoutedApps -> when {
        com.multiroute.model.PolicyTargets.isBlock(node.target) ->
            stringResource(R.string.policy_block_internet)
        com.multiroute.model.PolicyTargets.isWifiOnly(node.target) ->
            node.channel?.let { topologyChannelTitle(it) } ?: stringResource(R.string.policy_wifi_only_blocked_short)
        com.multiroute.model.PolicyTargets.isVpnOnly(node.target) ->
            node.channel?.let { topologyChannelTitle(it) } ?: stringResource(R.string.policy_vpn_only_blocked_short)
        else -> node.channel?.let {
            topologyChannelTitle(it)
        } ?: stringResource(R.string.ui_channel_offline_short, NetworkUtils.savedTargetLabel(LocalContext.current, node.target))
    }
    is TopologyNode.Hotspot -> node.iface ?: stringResource(R.string.topology_hotspot_channel_unavailable)
    is TopologyNode.Vpn -> buildList {
        val hasOwnerTitle = compactVpnOwnerName(node.ownerName) != null ||
            !node.channel.vpnAppLabel.isNullOrBlank()
        if (hasOwnerTitle) add(node.channel.interfaceName)
        node.channel.underlyingIface?.let { add(stringResource(R.string.topology_vpn_reported, it)) }
        if (node.supportsGateway && size < 2) add(stringResource(R.string.topology_vpn_gateway_supported))
    }.joinToString(" · ").ifEmpty { null }
    is TopologyNode.ProxyGateway -> if (node.detected) stringResource(R.string.topology_proxy_detected) else null
    is TopologyNode.ProxyApps -> stringResource(R.string.topology_proxy_draft_pending)
    is TopologyNode.Physical -> node.channel.interfaceName.takeUnless { it == title }
    is TopologyNode.Offline -> stringResource(R.string.topology_offline)
    is TopologyNode.Blocked -> stringResource(R.string.topology_blocked_subtitle, node.appCount)
}

@Composable
internal fun topologyChannelTitle(channel: NetworkChannel): String = when (channel.transportType) {
    "WLAN" -> channel.ssid?.takeIf(String::isNotBlank)
        ?: channel.shortName.takeIf(String::isNotBlank) ?: stringResource(R.string.topology_wifi_title)
    "cellular" -> compactCellularLabel(
        channel.cellularLabel,
        stringResource(R.string.cellular_default_suffix)
    ) ?: channel.shortName
    else -> if (channel.isVpn) {
        channel.vpnAppLabel?.takeIf(String::isNotBlank)?.let {
            stringResource(R.string.transport_vpn_named, it, channel.interfaceName)
        } ?: stringResource(R.string.topology_vpn_iface_title, channel.interfaceName)
    } else {
        channel.shortName
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopologyLegend(
    palette: TopologyPalette,
    presentStyles: Set<TopologyEdgeStyle>,
    modifier: Modifier = Modifier
) {
    var showAllMenu by remember { mutableStateOf(false) }
    val allEntries = listOf(
        Triple(TopologyEdgeStyle.SOLID, palette.solid, R.string.topology_legend_solid),
        Triple(TopologyEdgeStyle.CIDR_PASSTHROUGH, palette.cidr, R.string.topology_legend_cidr),
        Triple(TopologyEdgeStyle.WARNING, palette.warning, R.string.topology_legend_alert),
        Triple(TopologyEdgeStyle.BLOCKED, palette.blocked, R.string.topology_legend_blocked),
        Triple(TopologyEdgeStyle.DASHED, palette.dashed, R.string.topology_legend_dashed)
    )
    val visibleEntries = allEntries.filter { it.first in presentStyles }

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FlowRow(
                modifier = Modifier.weight(1f, fill = false),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                visibleEntries.forEach { (style, color, label) ->
                    LegendEntry(
                        color = color,
                        label = label,
                        dashed = style == TopologyEdgeStyle.DASHED || style == TopologyEdgeStyle.BLOCKED,
                        dotDash = style == TopologyEdgeStyle.CIDR_PASSTHROUGH
                    )
                }
            }
            Icon(
                painter = painterResource(R.drawable.ic_symbol_help_filled),
                contentDescription = stringResource(R.string.topology_legend_help_cd),
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .clickable { showAllMenu = true },
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DropdownMenu(
            expanded = showAllMenu,
            onDismissRequest = { showAllMenu = false }
        ) {
            allEntries.forEach { (style, color, label) ->
                DropdownMenuItem(
                    text = {
                        LegendEntry(
                            color = color,
                            label = label,
                            dashed = style == TopologyEdgeStyle.DASHED || style == TopologyEdgeStyle.BLOCKED,
                            dotDash = style == TopologyEdgeStyle.CIDR_PASSTHROUGH
                        )
                    },
                    onClick = { showAllMenu = false }
                )
            }
        }
    }
}

@Composable
private fun LegendEntry(color: Color, label: Int, dashed: Boolean, dotDash: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.width(16.dp).height(3.dp)) {
            val effect = when {
                dotDash -> PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 2.5.dp.toPx(), 1.8.dp.toPx(), 2.5.dp.toPx()))
                dashed -> PathEffect.dashPathEffect(floatArrayOf(3.5.dp.toPx(), 2.5.dp.toPx()))
                else -> null
            }
            drawLine(
                color,
                Offset(0f, center.y),
                Offset(size.width, center.y),
                strokeWidth = 2.dp.toPx(),
                pathEffect = effect
            )
        }
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

private fun nodeIcon(node: TopologyNode): Int = when (node) {
    is TopologyNode.DefaultApps, is TopologyNode.RoutedApps, is TopologyNode.ProxyApps -> R.drawable.ic_symbol_route
    is TopologyNode.Hotspot -> R.drawable.ic_symbol_wifi_tethering
    is TopologyNode.Vpn -> R.drawable.ic_symbol_vpn_key
    is TopologyNode.ProxyGateway -> R.drawable.ic_symbol_dns
    is TopologyNode.Physical -> transportIcon(node.channel)
    is TopologyNode.Offline -> R.drawable.ic_symbol_cloud_off
    is TopologyNode.Blocked -> R.drawable.ic_symbol_block
}

private fun transportIcon(channel: NetworkChannel): Int = when (channel.transportType.lowercase()) {
    "wlan" -> R.drawable.ic_symbol_wifi
    "cellular" -> R.drawable.ic_symbol_signal_cellular_alt
    "ethernet" -> R.drawable.ic_symbol_lan
    else -> R.drawable.ic_symbol_language
}

private fun topologyHasActiveNetwork(topology: NetworkTopology): Boolean =
    topology.egresses.any { it is TopologyNode.Physical } ||
        topology.relays.any { it is TopologyNode.Vpn } ||
        topology.sources.any { it is TopologyNode.Hotspot }
