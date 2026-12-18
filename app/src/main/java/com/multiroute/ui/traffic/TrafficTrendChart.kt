package com.multiroute.ui.traffic

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.data.TrafficTrendPoint
import com.multiroute.util.ChannelTrafficTracker
import com.multiroute.util.TrafficPoint
import com.multiroute.util.TrafficRateFormatter

internal fun selectTrendAxisIndices(count: Int): List<Int> {
    if (count <= 0) return emptyList()
    if (count == 1) return listOf(0)
    if (count <= 7) return (0 until count).toList()
    if (count == 12) return listOf(0, 3, 6, 9, 11)
    return listOf(0, count / 4, count / 2, (count * 3) / 4, count - 1).distinct()
}


internal fun computeStaggeredBarProgress(globalProgress: Float, index: Int, count: Int): Float {
    if (count <= 1) return globalProgress.coerceIn(0f, 1f)
    val staggerBudget = 0.35f
    val barSpan = 1f - staggerBudget
    val start = (index.toFloat() / (count - 1).toFloat()) * staggerBudget
    return ((globalProgress - start) / barSpan).coerceIn(0f, 1f)
}


@Composable
internal fun InteractiveTrendBarChart(
    points: List<TrafficTrendPoint>,
    selectedIdx: Int? = null,
    onSelectIdx: ((Int?) -> Unit)? = null,
    showInlineHeaderReadout: Boolean = true,
    chartHeight: Dp = 124.dp
) {
    if (points.isEmpty()) return

    val (rxColor, txColor) = rememberTrafficSemanticColors()
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val guideColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f)
    val selectedBgColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    val maxTotal = points.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1L) ?: 1L
    val haptic = LocalHapticFeedback.current

    var internalSelectedIdx by remember(points) { mutableStateOf<Int?>(null) }
    val activeIdx = if (onSelectIdx != null) selectedIdx else internalSelectedIdx
    val setActiveIdx: (Int?) -> Unit = onSelectIdx ?: { internalSelectedIdx = it }
    val currentActiveIdx by rememberUpdatedState(activeIdx)
    val currentSetActiveIdx by rememberUpdatedState(setActiveIdx)

    val pointsSignature = remember(points) { points.map { "${it.key}:${it.totalBytes}" } }
    val growProgress = remember { Animatable(0f) }
    LaunchedEffect(pointsSignature) {
        growProgress.snapTo(0f)
        growProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
        )
    }

    var lastKnownSlot by remember(points) { mutableFloatStateOf(0f) }
    LaunchedEffect(activeIdx) {
        if (activeIdx != null) {
            lastKnownSlot = activeIdx.toFloat()
        }
    }
    val animatedCursorSlot by animateFloatAsState(
        targetValue = activeIdx?.toFloat() ?: lastKnownSlot,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
        label = "chart_cursor_slot"
    )
    val cursorAlpha by animateFloatAsState(
        targetValue = if (activeIdx != null) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "chart_cursor_alpha"
    )
    val nonSelectedAlpha by animateFloatAsState(
        targetValue = if (activeIdx != null) 0.35f else 1f,
        animationSpec = tween(durationMillis = 180),
        label = "chart_dim_alpha"
    )

    val yAxisWidth = 58.dp
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }
    val barPath = remember { Path() }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showInlineHeaderReadout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChartLegendDot(color = rxColor, label = stringResource(R.string.traffic_download_short))
                    ChartLegendDot(color = txColor, label = stringResource(R.string.traffic_upload_short))
                }
                val selectedPoint = activeIdx?.let { points.getOrNull(it) }
                Text(
                    text = if (selectedPoint != null) {
                        "${selectedPoint.label} · ↓ ${TrafficRateFormatter.formatTotalBytes(selectedPoint.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(selectedPoint.txBytes)}"
                    } else {
                        stringResource(R.string.traffic_tap_bar_hint)
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (selectedPoint != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(chartHeight)
                    .pointerInput(points) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startPos = down.position
                            var mode = 0 // 0 = undecided, 1 = scrubbing, -1 = verticalScroll
                            var dragged = false

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (!dragged) {
                                        val slotW = size.width.toFloat() / points.size.toFloat()
                                        val idx = (change.position.x / slotW).toInt().coerceIn(0, points.lastIndex)
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentSetActiveIdx(if (currentActiveIdx == idx) null else idx)
                                    }
                                    break
                                }

                                val dx = change.position.x - startPos.x
                                val dy = change.position.y - startPos.y
                                if (mode == 0) {
                                    if (kotlin.math.abs(dx) > 6f && kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                                        mode = 1
                                        dragged = true
                                    } else if (kotlin.math.abs(dy) > 12f && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                                        mode = -1
                                        break
                                    }
                                }

                                if (mode == 1) {
                                    change.consume()
                                    val slotW = size.width.toFloat() / points.size.toFloat()
                                    val idx = (change.position.x / slotW).toInt().coerceIn(0, points.lastIndex)
                                    if (idx != currentActiveIdx) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentSetActiveIdx(idx)
                                    }
                                }
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val topPad = 6.dp.toPx()
                    val plotH = (h - topPad).coerceAtLeast(1f)

                    // 3 horizontal dashed reference gridlines (100%, 50%, 0%)
                    listOf(topPad, topPad + plotH * 0.5f, h - 0.5f).forEach { y ->
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = dashEffect
                        )
                    }

                    val slotW = w / points.size.toFloat()
                    val barW = (slotW * 0.56f).coerceIn(3.5.dp.toPx(), 11.dp.toPx())
                    val topCorner = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx())
                    val bottomCorner = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                    val globalProg = growProgress.value

                    if (cursorAlpha > 0.01f) {
                        val cursorSlotLeft = animatedCursorSlot * slotW
                        val cursorCenterX = cursorSlotLeft + slotW * 0.5f
                        drawRect(
                            color = selectedBgColor.copy(alpha = selectedBgColor.alpha * cursorAlpha),
                            topLeft = Offset(cursorSlotLeft, topPad),
                            size = Size(slotW, plotH)
                        )
                        drawLine(
                            color = guideColor.copy(alpha = guideColor.alpha * cursorAlpha),
                            start = Offset(cursorCenterX, topPad),
                            end = Offset(cursorCenterX, h),
                            strokeWidth = 1.3.dp.toPx()
                        )
                    }

                    points.forEachIndexed { idx, pt ->
                        if (pt.totalBytes <= 0L) return@forEachIndexed
                        val barProg = FastOutSlowInEasing.transform(
                            computeStaggeredBarProgress(globalProg, idx, points.size)
                        )
                        if (barProg <= 0.01f) return@forEachIndexed

                        val slotLeft = idx * slotW
                        val centerX = slotLeft + slotW * 0.5f
                        val barLeft = centerX - barW * 0.5f
                        val isSelected = activeIdx == idx
                        val alpha = if (isSelected) 1f else nonSelectedAlpha

                        val totalRatio = (pt.totalBytes.toFloat() / maxTotal.toFloat()).coerceIn(0.03f, 1f)
                        val totalH = plotH * totalRatio * barProg
                        val rxRatio = pt.rxBytes.toFloat() / pt.totalBytes.toFloat()
                        val rxH = totalH * rxRatio
                        val txH = (totalH - rxH).coerceAtLeast(0f)

                        barPath.reset()
                        barPath.addRoundRect(
                            RoundRect(
                                left = barLeft,
                                top = h - totalH,
                                right = barLeft + barW,
                                bottom = h,
                                topLeftCornerRadius = topCorner,
                                topRightCornerRadius = topCorner,
                                bottomLeftCornerRadius = bottomCorner,
                                bottomRightCornerRadius = bottomCorner
                            )
                        )
                        clipPath(barPath) {
                            if (rxH > 0f) {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            rxColor.copy(alpha = alpha),
                                            rxColor.copy(alpha = alpha * 0.68f)
                                        ),
                                        startY = h - rxH,
                                        endY = h
                                    ),
                                    topLeft = Offset(barLeft, h - rxH),
                                    size = Size(barW, rxH)
                                )
                            }
                            if (txH > 0f) {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            txColor.copy(alpha = alpha),
                                            txColor.copy(alpha = alpha * 0.78f)
                                        ),
                                        startY = h - totalH,
                                        endY = h - rxH
                                    ),
                                    topLeft = Offset(barLeft, h - totalH),
                                    size = Size(barW, txH)
                                )
                            }
                        }

                        if (isSelected && cursorAlpha > 0.01f) {
                            drawCircle(
                                color = rxColor.copy(alpha = cursorAlpha),
                                radius = 2.8.dp.toPx(),
                                center = Offset(centerX, (h - totalH - 4.dp.toPx()).coerceAtLeast(3.dp.toPx()))
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .width(yAxisWidth)
                    .height(chartHeight)
                    .padding(start = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = TrafficRateFormatter.formatTotalBytes(maxTotal),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = TrafficRateFormatter.formatTotalBytes(maxTotal / 2L),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = "0",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        val axisIndices = remember(points) { selectTrendAxisIndices(points.size) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = yAxisWidth),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            axisIndices.forEach { idx ->
                val isSelected = activeIdx == idx
                Text(
                    text = points[idx].label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontFeatureSettings = "tnum",
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}


@Composable
internal fun LiveSpeedAreaChart(
    history: List<TrafficPoint>,
    rxColor: Color,
    txColor: Color,
    height: Dp = 128.dp,
    showXAxis: Boolean = true,
    isPaused: Boolean = false
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }
    val rawMax = history.maxOfOrNull { maxOf(it.rxBytesPerSec, it.txBytesPerSec) } ?: 0L
    val scaleMax = rawMax.coerceAtLeast(32L * 1024L)
    val animatedScaleMax by animateFloatAsState(
        targetValue = scaleMax.toFloat(),
        animationSpec = tween(360, easing = FastOutSlowInEasing),
        label = "live_chart_scale"
    )
    val pulseFactor = if (!isPaused && history.isNotEmpty()) {
        val inf = rememberInfiniteTransition(label = "live_chart_dot_pulse")
        val f by inf.animateFloat(
            initialValue = 1.6f,
            targetValue = 2.4f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "live_chart_dot_scale"
        )
        f
    } else {
        1.7f
    }
    val yAxisWidth = 64.dp

    val rxLinePath = remember { Path() }
    val rxFillPath = remember { Path() }
    val txLinePath = remember { Path() }
    val txFillPath = remember { Path() }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(height)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val topPad = 6.dp.toPx()
                    val plotH = (h - topPad).coerceAtLeast(1f)

                    listOf(topPad, topPad + plotH * 0.5f, h - 0.5f).forEach { y ->
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = dashEffect
                        )
                    }

                    if (history.isEmpty()) return@Canvas

                    val slots = ChannelTrafficTracker.DEFAULT_HISTORY_POINTS.coerceAtLeast(2)
                    val stepX = w / (slots - 1).toFloat()
                    val startSlot = (slots - history.size).coerceAtLeast(0)

                    val denom = animatedScaleMax.coerceAtLeast(1f)
                    val rxPts = ArrayList<Offset>(history.size)
                    val txPts = ArrayList<Offset>(history.size)
                    for (i in history.indices) {
                        val x = (startSlot + i) * stepX
                        val pt = history[i]
                        val rxRatio = (pt.rxBytesPerSec.toFloat() / denom).coerceIn(0f, 1f)
                        val txRatio = (pt.txBytesPerSec.toFloat() / denom).coerceIn(0f, 1f)
                        rxPts.add(Offset(x, h - rxRatio * plotH))
                        txPts.add(Offset(x, h - txRatio * plotH))
                    }

                    if (rxPts.size >= 2) {
                        populateSmoothPath(rxLinePath, rxPts)
                        rxFillPath.reset()
                        rxFillPath.addPath(rxLinePath)
                        rxFillPath.lineTo(rxPts.last().x, h)
                        rxFillPath.lineTo(rxPts.first().x, h)
                        rxFillPath.close()

                        drawPath(
                            path = rxFillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(rxColor.copy(alpha = 0.30f), rxColor.copy(alpha = 0.02f)),
                                startY = topPad,
                                endY = h
                            )
                        )

                        populateSmoothPath(txLinePath, txPts)
                        txFillPath.reset()
                        txFillPath.addPath(txLinePath)
                        txFillPath.lineTo(txPts.last().x, h)
                        txFillPath.lineTo(txPts.first().x, h)
                        txFillPath.close()

                        drawPath(
                            path = txFillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(txColor.copy(alpha = 0.22f), txColor.copy(alpha = 0.02f)),
                                startY = topPad,
                                endY = h
                            )
                        )

                        drawPath(
                            path = txLinePath,
                            color = txColor,
                            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        drawPath(
                            path = rxLinePath,
                            color = rxColor,
                            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }

                    val dotRadius = 3.2.dp.toPx()
                    drawCircle(color = txColor.copy(alpha = 0.25f), radius = dotRadius * 1.7f, center = txPts.last())
                    drawCircle(color = txColor, radius = dotRadius * 0.85f, center = txPts.last())
                    drawCircle(color = rxColor.copy(alpha = 0.25f), radius = dotRadius * pulseFactor, center = rxPts.last())
                    drawCircle(color = rxColor, radius = dotRadius, center = rxPts.last())
                }
            }

            Column(
                modifier = Modifier
                    .width(yAxisWidth)
                    .height(height)
                    .padding(start = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = TrafficRateFormatter.formatSpeed(scaleMax),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = TrafficRateFormatter.formatSpeed(scaleMax / 2L),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = "0",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        if (showXAxis) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = yAxisWidth),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_axis_60s),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.outline
                )
                Text(
                    text = stringResource(R.string.traffic_live_axis_30s),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.outline
                )
                Text(
                    text = stringResource(R.string.traffic_live_axis_now),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}


private fun populateSmoothPath(path: Path, points: List<Offset>) {
    path.reset()
    if (points.isEmpty()) return
    path.moveTo(points[0].x, points[0].y)
    if (points.size == 1) return
    if (points.size == 2) {
        path.lineTo(points[1].x, points[1].y)
        return
    }
    for (i in 0 until points.size - 1) {
        val current = points[i]
        val next = points[i + 1]
        val midX = (current.x + next.x) * 0.5f
        val midY = (current.y + next.y) * 0.5f
        path.quadraticTo(current.x, current.y, midX, midY)
    }
    val last = points.last()
    path.lineTo(last.x, last.y)
}
