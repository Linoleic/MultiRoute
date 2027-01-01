package com.multiroute.ui.main

import android.graphics.PathMeasure
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.multiroute.R
import com.multiroute.theme.AppMotion
import com.multiroute.util.ChannelHealthStatus
import com.multiroute.util.ChannelTrafficStats
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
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

internal data class TopologyPalette(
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

internal fun ChannelTrafficStats?.hasTraffic(): Boolean =
    this != null && hasSpeedSample && (rxBytesPerSec > 0L || txBytesPerSec > 0L)

private fun portFraction(edge: TopologyEdge, neighbors: List<TopologyEdge>): Float =
    0.2f + 0.6f * (neighbors.indexOf(edge) + 0.5f) / neighbors.size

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

private fun topologyHasActiveNetwork(topology: NetworkTopology): Boolean =
    topology.egresses.any { it is TopologyNode.Physical } ||
        topology.relays.any { it is TopologyNode.Vpn } ||
        topology.sources.any { it is TopologyNode.Hotspot }
