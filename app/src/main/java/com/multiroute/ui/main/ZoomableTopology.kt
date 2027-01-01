package com.multiroute.ui.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.multiroute.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val topologyViewportSaver = listSaver<TopologyViewport?, Float>(
    save = { if (it == null) emptyList() else listOf(it.scale, it.offset.x, it.offset.y) },
    restore = { if (it.size == 3) TopologyViewport(it[0], Offset(it[1], it[2])) else null }
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ZoomableTopology(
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
