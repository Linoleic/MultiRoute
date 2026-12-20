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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import kotlin.math.abs
import kotlin.math.sqrt

private val STEPPED_CHART_TIERS: LongArray = run {
    val kb = 1024L
    val mb = 1024L * kb
    val gb = 1024L * mb
    val tb = 1024L * gb
    longArrayOf(
        1L * kb, 2L * kb, 4L * kb, 8L * kb, 16L * kb, 32L * kb, 64L * kb, 100L * kb, 250L * kb, 500L * kb,
        1L * mb, 2L * mb, 5L * mb, 10L * mb, 20L * mb, 50L * mb, 100L * mb, 200L * mb, 500L * mb,
        1L * gb, 2L * gb, 5L * gb, 10L * gb, 20L * gb, 50L * gb, 100L * gb, 200L * gb, 500L * gb,
        1L * tb, 2L * tb, 5L * tb, 10L * tb
    )
}

internal fun selectSteppedChartScale(rawMaxBytes: Long, minFloorBytes: Long): Long {
    val target = maxOf(rawMaxBytes.coerceAtLeast(0L), minFloorBytes.coerceAtLeast(1L))
    for (tier in STEPPED_CHART_TIERS) {
        if (tier >= target) return tier
    }
    return target
}

internal fun formatChartScaleLabel(bytes: Long, isSpeed: Boolean): String {
    val raw = if (isSpeed) {
        TrafficRateFormatter.formatSpeed(bytes)
    } else {
        TrafficRateFormatter.formatTotalBytes(bytes)
    }
    return raw.replace(Regex("\\.0+(?=\\s)"), "")
}

internal fun computeMonotoneTangents(xs: FloatArray, ys: FloatArray): FloatArray {
    val n = minOf(xs.size, ys.size)
    val m = FloatArray(n)
    if (n < 2) return m
    val d = FloatArray(n - 1)
    for (i in 0 until n - 1) {
        val dx = xs[i + 1] - xs[i]
        d[i] = if (dx > 1e-6f) (ys[i + 1] - ys[i]) / dx else 0f
    }
    m[0] = d[0]
    m[n - 1] = d[n - 2]
    for (i in 1 until n - 1) {
        m[i] = if (d[i - 1] * d[i] > 0f) (d[i - 1] + d[i]) * 0.5f else 0f
    }
    for (i in 0 until n - 1) {
        if (abs(d[i]) < 1e-6f) {
            m[i] = 0f
            m[i + 1] = 0f
        } else {
            val a = m[i] / d[i]
            val b = m[i + 1] / d[i]
            val sq = a * a + b * b
            if (sq > 9f) {
                val tau = 3f / sqrt(sq)
                m[i] = tau * a * d[i]
                m[i + 1] = tau * b * d[i]
            }
        }
    }
    return m
}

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
    val rawMax = points.maxOfOrNull { it.totalBytes } ?: 0L
    val scaleMax = selectSteppedChartScale(rawMax, minFloorBytes = 1024L)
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

    val frameShape = remember { RoundedCornerShape(6.dp) }
    val frameBgColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.6f)
    val frameBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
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
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                text = formatChartScaleLabel(scaleMax, isSpeed = false),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                softWrap = false
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .clip(frameShape)
                .background(frameBgColor)
                .border(0.75.dp, frameBorderColor, frameShape)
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

                    // Subtle 50% horizontal dashed midline (top/bottom bounds come from frame)
                    val midY = topPad + plotH * 0.5f
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, midY),
                        end = Offset(w, midY),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = dashEffect
                    )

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

                        val totalRatio = (pt.totalBytes.toFloat() / scaleMax.toFloat()).coerceIn(0.03f, 1f)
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

        val axisIndices = remember(points) { selectTrendAxisIndices(points.size) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            axisIndices.forEach { idx ->
                val isSelected = activeIdx == idx
                Text(
                    text = points[idx].label.substringBefore('–'),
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
    isPaused: Boolean = false,
    animatePulse: Boolean = !isPaused,
    topLeftLabel: String? = null
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }
    val rawMax = history.maxOfOrNull { maxOf(it.rxBytesPerSec, it.txBytesPerSec) } ?: 0L
    val scaleMax = selectSteppedChartScale(rawMax, minFloorBytes = 32L * 1024L)
    val animatedScaleMax by animateFloatAsState(
        targetValue = scaleMax.toFloat(),
        animationSpec = tween(360, easing = FastOutSlowInEasing),
        label = "live_chart_scale"
    )
    val pulseFactorState = if (animatePulse && history.isNotEmpty()) {
        val inf = rememberInfiniteTransition(label = "live_chart_dot_pulse")
        inf.animateFloat(
            initialValue = 1.6f,
            targetValue = 2.4f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "live_chart_dot_scale"
        )
    } else {
        null
    }
    val frameShape = remember { RoundedCornerShape(6.dp) }
    val frameBgColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.6f)
    val frameBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    val rxLinePath = remember { Path() }
    val rxFillPath = remember { Path() }
    val txLinePath = remember { Path() }
    val txFillPath = remember { Path() }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!topLeftLabel.isNullOrBlank()) {
                Text(
                    text = topLeftLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
            } else {
                Spacer(Modifier.width(1.dp))
            }
            Text(
                text = formatChartScaleLabel(scaleMax, isSpeed = true),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                softWrap = false
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(frameShape)
                .background(frameBgColor)
                .border(0.75.dp, frameBorderColor, frameShape)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val topPad = 6.dp.toPx()
                val bottomPad = 1.dp.toPx()
                val rightPad = 5.dp.toPx()
                val plotW = (w - rightPad).coerceAtLeast(1f)
                val plotH = (h - topPad - bottomPad).coerceAtLeast(1f)

                val midY = topPad + plotH * 0.5f
                drawLine(
                    color = gridColor,
                    start = Offset(0f, midY),
                    end = Offset(w, midY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dashEffect
                )

                if (history.isEmpty()) return@Canvas

                val slots = ChannelTrafficTracker.DEFAULT_HISTORY_POINTS.coerceAtLeast(2)
                val stepX = plotW / (slots - 1).toFloat()
                val startSlot = (slots - history.size).coerceAtLeast(0)

                val denom = animatedScaleMax.coerceAtLeast(1f)
                val rxPts = ArrayList<Offset>(history.size)
                val txPts = ArrayList<Offset>(history.size)
                val baseY = h - bottomPad
                for (i in history.indices) {
                    val x = (startSlot + i) * stepX
                    val pt = history[i]
                    val rxRatio = (pt.rxBytesPerSec.toFloat() / denom).coerceIn(0f, 1f)
                    val txRatio = (pt.txBytesPerSec.toFloat() / denom).coerceIn(0f, 1f)
                    rxPts.add(Offset(x, baseY - rxRatio * plotH))
                    txPts.add(Offset(x, baseY - txRatio * plotH))
                }

                if (rxPts.size >= 2) {
                    populateSmoothPath(rxLinePath, rxPts)
                    rxFillPath.reset()
                    rxFillPath.addPath(rxLinePath)
                    rxFillPath.lineTo(rxPts.last().x, baseY)
                    rxFillPath.lineTo(rxPts.first().x, baseY)
                    rxFillPath.close()

                    drawPath(
                        path = rxFillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(rxColor.copy(alpha = 0.30f), rxColor.copy(alpha = 0.02f)),
                            startY = topPad,
                            endY = baseY
                        )
                    )

                    populateSmoothPath(txLinePath, txPts)
                    txFillPath.reset()
                    txFillPath.addPath(txLinePath)
                    txFillPath.lineTo(txPts.last().x, baseY)
                    txFillPath.lineTo(txPts.first().x, baseY)
                    txFillPath.close()

                    drawPath(
                        path = txFillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(txColor.copy(alpha = 0.22f), txColor.copy(alpha = 0.02f)),
                            startY = topPad,
                            endY = baseY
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

                val pulseFactor = pulseFactorState?.value ?: 1.7f
                val dotRadius = 3.2.dp.toPx()
                drawCircle(color = txColor.copy(alpha = 0.25f), radius = dotRadius * 1.7f, center = txPts.last())
                drawCircle(color = txColor, radius = dotRadius * 0.85f, center = txPts.last())
                drawCircle(color = rxColor.copy(alpha = 0.25f), radius = dotRadius * pulseFactor, center = rxPts.last())
                drawCircle(color = rxColor, radius = dotRadius, center = rxPts.last())
            }
        }

        if (showXAxis) {
            Row(
                modifier = Modifier.fillMaxWidth(),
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
    val xs = FloatArray(points.size) { points[it].x }
    val ys = FloatArray(points.size) { points[it].y }
    val tangents = computeMonotoneTangents(xs, ys)
    for (i in 0 until points.size - 1) {
        val p0 = points[i]
        val p1 = points[i + 1]
        val third = (p1.x - p0.x) / 3f
        val minY = minOf(p0.y, p1.y)
        val maxY = maxOf(p0.y, p1.y)
        val c1y = (p0.y + tangents[i] * third).coerceIn(minY, maxY)
        val c2y = (p1.y - tangents[i + 1] * third).coerceIn(minY, maxY)
        path.cubicTo(
            p0.x + third,
            c1y,
            p1.x - third,
            c2y,
            p1.x,
            p1.y
        )
    }
}
