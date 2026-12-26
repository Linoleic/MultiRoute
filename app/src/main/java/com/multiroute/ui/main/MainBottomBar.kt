package com.multiroute.ui.main

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.theme.BottomBarStyle
import kotlinx.coroutines.launch

internal fun floatingBottomBarBaseHeight(style: BottomBarStyle): Dp = when (style) {
    BottomBarStyle.FLOATING_CAPSULE -> 84.dp
    BottomBarStyle.FLOATING_EXPANDING -> 78.dp
    BottomBarStyle.STANDARD -> 0.dp
}

internal fun resolveBottomBarDragIndex(x: Float, width: Float, count: Int): Int {
    if (count <= 1 || width <= 0f) return 0
    val slotWidth = width / count
    return (x / slotWidth).toInt().coerceIn(0, count - 1)
}

internal fun resolveBottomBarDragPosition(x: Float, width: Float, count: Int): Float {
    if (count <= 1 || width <= 0f) return 0f
    val slotWidth = width / count
    return (x / slotWidth - 0.5f).coerceIn(0f, (count - 1).toFloat())
}

@Composable
internal fun MainBottomBar(
    selected: Int,
    onSelect: (Int) -> Unit,
    style: BottomBarStyle,
    swipeEnabled: Boolean = true,
    pagePosition: () -> Float,
    modifier: Modifier = Modifier,
) {
    when (style) {
        BottomBarStyle.STANDARD -> StandardBottomBar(
            selected = selected,
            onSelect = onSelect,
            swipeEnabled = swipeEnabled,
            pagePosition = pagePosition,
            modifier = modifier
        )
        BottomBarStyle.FLOATING_CAPSULE -> FloatingCapsuleBottomBar(
            selected = selected,
            onSelect = onSelect,
            swipeEnabled = swipeEnabled,
            pagePosition = pagePosition,
            modifier = modifier
        )
        BottomBarStyle.FLOATING_EXPANDING -> FloatingExpandingBottomBar(
            selected = selected,
            onSelect = onSelect,
            swipeEnabled = swipeEnabled,
            modifier = modifier
        )
    }
}

@Composable
private fun StandardBottomBar(
    selected: Int,
    onSelect: (Int) -> Unit,
    swipeEnabled: Boolean,
    pagePosition: () -> Float,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val pillColor = MaterialTheme.colorScheme.secondaryContainer
    val count = mainDestinations.size
    val maxIndex = (mainDestinations.lastIndex).toFloat()
    val dragPosAnim = remember { Animatable(selected.toFloat()) }
    var useDragPosition by remember { mutableStateOf(false) }
    var dragPreviewTab by remember { mutableStateOf<Int?>(null) }
    val latestSelected by rememberUpdatedState(selected)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val scope = rememberCoroutineScope()
    val settleSpring = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    }

    LaunchedEffect(swipeEnabled) {
        if (!swipeEnabled) {
            dragPreviewTab = null
            useDragPosition = false
        }
    }

    val dragModifier = if (swipeEnabled) {
        Modifier.pointerInput(swipeEnabled) {
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    val width = size.width.toFloat()
                    val pos = resolveBottomBarDragPosition(offset.x, width, count)
                    val idx = resolveBottomBarDragIndex(offset.x, width, count)
                    useDragPosition = true
                    dragPreviewTab = idx
                    scope.launch { dragPosAnim.snapTo(pos) }
                    if (idx != latestSelected) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                onHorizontalDrag = { change, _ ->
                    change.consume()
                    val width = size.width.toFloat()
                    val pos = resolveBottomBarDragPosition(change.position.x, width, count)
                    val idx = resolveBottomBarDragIndex(change.position.x, width, count)
                    scope.launch { dragPosAnim.snapTo(pos) }
                    if (idx != dragPreviewTab) {
                        dragPreviewTab = idx
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                onDragEnd = {
                    val target = dragPreviewTab ?: latestSelected
                    dragPreviewTab = null
                    if (target != latestSelected) {
                        latestOnSelect(target)
                    }
                    scope.launch {
                        dragPosAnim.animateTo(target.toFloat(), animationSpec = settleSpring)
                        useDragPosition = false
                    }
                },
                onDragCancel = {
                    dragPreviewTab = null
                    scope.launch {
                        dragPosAnim.animateTo(latestSelected.toFloat(), animationSpec = settleSpring)
                        useDragPosition = false
                    }
                }
            )
        }
    } else Modifier

    val visualSelected = dragPreviewTab ?: selected

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .selectableGroup()
                    .then(dragModifier)
                    .drawBehind {
                        if (count == 0) return@drawBehind
                        val slotWidth = size.width / count
                        val pos = if (useDragPosition) dragPosAnim.value else pagePosition().coerceIn(0f, maxIndex)
                        val pillWidth = 56.dp.toPx().coerceAtMost(slotWidth - 8.dp.toPx())
                        val pillHeight = 30.dp.toPx()
                        val pillLeft = (pos + 0.5f) * slotWidth - pillWidth / 2f
                        val pillTop = 10.dp.toPx()
                        drawRoundRect(
                            color = pillColor,
                            topLeft = Offset(pillLeft, pillTop),
                            size = Size(pillWidth, pillHeight),
                            cornerRadius = CornerRadius(pillHeight / 2f, pillHeight / 2f)
                        )
                    }
            ) {
                mainDestinations.forEachIndexed { index, destination ->
                    val isSelected = visualSelected == index
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(180),
                        label = "stdBarContentColor"
                    )
                    val labelColor by animateColorAsState(
                        targetValue = if (isSelected) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(180),
                        label = "stdBarLabelColor"
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.06f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "stdBarIconScale"
                    )
                    val interactionSource = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .selectable(
                                selected = selected == index,
                                interactionSource = interactionSource,
                                indication = null,
                                role = Role.Tab,
                                onClick = {
                                    useDragPosition = false
                                    dragPreviewTab = null
                                    if (selected != index) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onSelect(index)
                                }
                            )
                            .padding(top = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier.height(30.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (isSelected) destination.selectedIcon else destination.icon
                                ),
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier
                                    .size(22.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    }
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = stringResource(destination.shortLabel),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = labelColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingCapsuleScrim() {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val scrimColor = MaterialTheme.colorScheme.background
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(navBarBottom + 54.dp)
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, scrimColor.copy(alpha = 0.78f))
                    )
                )
            }
    )
}

@Composable
private fun FloatingCapsuleBottomBar(
    selected: Int,
    onSelect: (Int) -> Unit,
    swipeEnabled: Boolean,
    pagePosition: () -> Float,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val pillColor = MaterialTheme.colorScheme.secondaryContainer
    val count = mainDestinations.size
    val maxIndex = (mainDestinations.lastIndex).toFloat()
    val dragPosAnim = remember { Animatable(selected.toFloat()) }
    var useDragPosition by remember { mutableStateOf(false) }
    var dragPreviewTab by remember { mutableStateOf<Int?>(null) }
    val latestSelected by rememberUpdatedState(selected)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val scope = rememberCoroutineScope()
    val settleSpring = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    }

    LaunchedEffect(swipeEnabled) {
        if (!swipeEnabled) {
            dragPreviewTab = null
            useDragPosition = false
        }
    }

    val dragModifier = if (swipeEnabled) {
        Modifier.pointerInput(swipeEnabled) {
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    val width = size.width.toFloat()
                    val pos = resolveBottomBarDragPosition(offset.x, width, count)
                    val idx = resolveBottomBarDragIndex(offset.x, width, count)
                    useDragPosition = true
                    dragPreviewTab = idx
                    scope.launch { dragPosAnim.snapTo(pos) }
                    if (idx != latestSelected) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                onHorizontalDrag = { change, _ ->
                    change.consume()
                    val width = size.width.toFloat()
                    val pos = resolveBottomBarDragPosition(change.position.x, width, count)
                    val idx = resolveBottomBarDragIndex(change.position.x, width, count)
                    scope.launch { dragPosAnim.snapTo(pos) }
                    if (idx != dragPreviewTab) {
                        dragPreviewTab = idx
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                onDragEnd = {
                    val target = dragPreviewTab ?: latestSelected
                    dragPreviewTab = null
                    if (target != latestSelected) {
                        latestOnSelect(target)
                    }
                    scope.launch {
                        dragPosAnim.animateTo(target.toFloat(), animationSpec = settleSpring)
                        useDragPosition = false
                    }
                },
                onDragCancel = {
                    dragPreviewTab = null
                    scope.launch {
                        dragPosAnim.animateTo(latestSelected.toFloat(), animationSpec = settleSpring)
                        useDragPosition = false
                    }
                }
            )
        }
    } else Modifier

    val visualSelected = dragPreviewTab ?: selected

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter
    ) {
        FloatingCapsuleScrim()
        Surface(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth(),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            shadowElevation = 6.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 6.dp)
                    .selectableGroup()
                    .then(dragModifier)
                    .drawBehind {
                        if (count == 0) return@drawBehind
                        val slotWidth = size.width / count
                        val pos = if (useDragPosition) dragPosAnim.value else pagePosition().coerceIn(0f, maxIndex)
                        val pillInsetY = 6.dp.toPx()
                        val pillHeight = size.height - pillInsetY * 2f
                        val pillWidth = (slotWidth - 4.dp.toPx()).coerceAtLeast(pillHeight)
                        val pillLeft = (pos + 0.5f) * slotWidth - pillWidth / 2f
                        drawRoundRect(
                            color = pillColor,
                            topLeft = Offset(pillLeft, pillInsetY),
                            size = Size(pillWidth, pillHeight),
                            cornerRadius = CornerRadius(pillHeight / 2f, pillHeight / 2f)
                        )
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                mainDestinations.forEachIndexed { index, destination ->
                    val isSelected = visualSelected == index
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(180),
                        label = "capsuleContentColor"
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.06f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "capsuleIconScale"
                    )
                    val interactionSource = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .selectable(
                                selected = selected == index,
                                interactionSource = interactionSource,
                                indication = null,
                                role = Role.Tab,
                                onClick = {
                                    useDragPosition = false
                                    dragPreviewTab = null
                                    if (selected != index) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onSelect(index)
                                }
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            painter = painterResource(
                                if (isSelected) destination.selectedIcon else destination.icon
                            ),
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier
                                .size(21.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                }
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(destination.shortLabel),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = contentColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingExpandingBottomBar(
    selected: Int,
    onSelect: (Int) -> Unit,
    swipeEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val count = mainDestinations.size
    var dragPreviewTab by remember { mutableStateOf<Int?>(null) }
    val latestSelected by rememberUpdatedState(selected)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val sizeSpring = remember {
        spring<androidx.compose.ui.unit.IntSize>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    }
    val paddingSpring = remember {
        spring<Dp>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    }

    LaunchedEffect(swipeEnabled) {
        if (!swipeEnabled) {
            dragPreviewTab = null
        }
    }

    val dragModifier = if (swipeEnabled) {
        Modifier.pointerInput(swipeEnabled) {
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    val idx = resolveBottomBarDragIndex(offset.x, size.width.toFloat(), count)
                    dragPreviewTab = idx
                    if (idx != latestSelected) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                onHorizontalDrag = { change, _ ->
                    change.consume()
                    val idx = resolveBottomBarDragIndex(change.position.x, size.width.toFloat(), count)
                    if (idx != dragPreviewTab) {
                        dragPreviewTab = idx
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                onDragEnd = {
                    val target = dragPreviewTab ?: latestSelected
                    dragPreviewTab = null
                    if (target != latestSelected) {
                        latestOnSelect(target)
                    }
                },
                onDragCancel = {
                    dragPreviewTab = null
                }
            )
        }
    } else Modifier

    val visualSelected = dragPreviewTab ?: selected

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter
    ) {
        FloatingCapsuleScrim()
        Surface(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            shadowElevation = 6.dp
        ) {
            Row(
                modifier = Modifier
                    .height(58.dp)
                    .padding(horizontal = 6.dp)
                    .selectableGroup()
                    .then(dragModifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                mainDestinations.forEachIndexed { index, destination ->
                    val isSelected = visualSelected == index
                    val containerColor by animateColorAsState(
                        targetValue = if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                        else Color.Transparent,
                        animationSpec = tween(180),
                        label = "expandingContainer"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(180),
                        label = "expandingContent"
                    )
                    val shortLabel = stringResource(destination.shortLabel)
                    val horizontalPadding by animateDpAsState(
                        targetValue = if (isSelected) 15.dp else 13.dp,
                        animationSpec = paddingSpring,
                        label = "expandingPadding"
                    )
                    val interactionSource = remember { MutableInteractionSource() }
                    Surface(
                        shape = CircleShape,
                        color = containerColor,
                        modifier = Modifier
                            .height(46.dp)
                            .clip(CircleShape)
                            .selectable(
                                selected = selected == index,
                                interactionSource = interactionSource,
                                indication = null,
                                role = Role.Tab,
                                onClick = {
                                    dragPreviewTab = null
                                    if (selected != index) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onSelect(index)
                                }
                            )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = horizontalPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (isSelected) destination.selectedIcon else destination.icon
                                ),
                                contentDescription = if (isSelected) null else shortLabel,
                                tint = contentColor,
                                modifier = Modifier.size(22.dp)
                            )
                            AnimatedVisibility(
                                visible = isSelected,
                                enter = expandHorizontally(animationSpec = sizeSpring, expandFrom = Alignment.Start) + fadeIn(tween(180)),
                                exit = shrinkHorizontally(animationSpec = sizeSpring, shrinkTowards = Alignment.Start) + fadeOut(tween(120))
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = shortLabel,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = contentColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
