package com.multiroute.ui.main

import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.data.RouteConfigProvider
import com.multiroute.theme.BottomBarStyle
import com.multiroute.theme.ColorButtonPalette
import com.multiroute.theme.LocalTargetColorSchemeState
import com.multiroute.theme.RoutingDimensions
import com.multiroute.theme.ThemeColorSpec
import com.multiroute.theme.ThemePaletteStyle
import com.multiroute.theme.ThemeSettings
import com.multiroute.theme.animatedThemeColorScheme
import com.multiroute.theme.computeColorButtonPalette
import com.multiroute.theme.keyColorOptions
import com.multiroute.theme.resolveEffectiveSeedArgb
import com.multiroute.ui.common.ExpressiveSegmentedRow
import com.multiroute.ui.common.SegmentedSwitchItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private suspend fun computeSwatchesForPolarity(
    defaultSeedArgb: Int,
    isDark: Boolean,
    isAmoled: Boolean,
    paletteStyle: ThemePaletteStyle,
    colorSpec: ThemeColorSpec,
    dynamicSupported: Boolean,
): Map<Int, ColorButtonPalette> = withContext(Dispatchers.Default) {
    coroutineScope {
        val seeds = buildList {
            if (dynamicSupported) add(0 to defaultSeedArgb)
            keyColorOptions.forEach { add(it to it) }
        }
        seeds.map { (key, seedArgb) ->
            async {
                key to computeColorButtonPalette(
                    seedArgb = seedArgb,
                    isDark = isDark,
                    isAmoled = isAmoled,
                    style = paletteStyle,
                    spec = colorSpec
                )
            }
        }.awaitAll().toMap()
    }
}

@Composable
internal fun ThemeColorSwatchRow(
    selectedKeyColor: Int,
    isDark: Boolean,
    isAmoled: Boolean,
    paletteStyle: ThemePaletteStyle,
    colorSpec: ThemeColorSpec,
    onSelectKeyColor: (Int) -> Unit,
) {
    val context = LocalContext.current
    val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val lightSeedArgb = remember(context) {
        resolveEffectiveSeedArgb(context, darkTheme = false, keyColor = 0)
    }
    val darkSeedArgb = remember(context) {
        resolveEffectiveSeedArgb(context, darkTheme = true, keyColor = 0)
    }
    var lightSwatches by remember { mutableStateOf<Map<Int, ColorButtonPalette>>(emptyMap()) }
    var darkSwatches by remember { mutableStateOf<Map<Int, ColorButtonPalette>>(emptyMap()) }

    LaunchedEffect(lightSeedArgb, paletteStyle, colorSpec, dynamicSupported) {
        lightSwatches = computeSwatchesForPolarity(
            defaultSeedArgb = lightSeedArgb,
            isDark = false,
            isAmoled = false,
            paletteStyle = paletteStyle,
            colorSpec = colorSpec,
            dynamicSupported = dynamicSupported
        )
    }
    LaunchedEffect(darkSeedArgb, isAmoled, paletteStyle, colorSpec, dynamicSupported) {
        darkSwatches = computeSwatchesForPolarity(
            defaultSeedArgb = darkSeedArgb,
            isDark = true,
            isAmoled = isAmoled,
            paletteStyle = paletteStyle,
            colorSpec = colorSpec,
            dynamicSupported = dynamicSupported
        )
    }
    val swatches = if (isDark) darkSwatches else lightSwatches

    LazyRow(
        modifier = Modifier.fillMaxWidth().height(68.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (dynamicSupported) {
            item(key = 0) {
                Box(
                    modifier = Modifier.height(68.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    ColorSwatchButton(
                        palette = swatches[0],
                        isSelected = selectedKeyColor == 0,
                        onClick = { onSelectKeyColor(0) }
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (selectedKeyColor == 0) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_theme_dynamic_short),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                            color = if (selectedKeyColor == 0) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        }
        items(keyColorOptions, key = { it }) { seedArgb ->
            Box(
                modifier = Modifier.height(68.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                ColorSwatchButton(
                    palette = swatches[seedArgb],
                    isSelected = selectedKeyColor == seedArgb,
                    onClick = { onSelectKeyColor(seedArgb) }
                )
            }
        }
    }
}

@Composable
private fun ColorSwatchButton(
    palette: ColorButtonPalette?,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val resolved = palette
    val containerColor = resolved?.surfaceContainer ?: MaterialTheme.colorScheme.surfaceContainerHigh
    val contentAlpha by animateFloatAsState(
        targetValue = if (resolved != null) 1f else 0f,
        label = "swatchAlpha"
    )
    val selectedProgress by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        label = "swatchSelect"
    )

    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(containerColor)
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val colors = resolved ?: return@Canvas
            if (contentAlpha <= 0f) return@Canvas

            val arcSize = 42.dp.toPx()
            val arcOffset = Offset((size.width - arcSize) / 2f, (size.height - arcSize) / 2f)
            val arcDim = Size(arcSize, arcSize)
            drawArc(
                color = colors.primaryContainer,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = arcOffset,
                size = arcDim,
                alpha = contentAlpha,
            )
            drawArc(
                color = colors.tertiaryContainer,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = arcOffset,
                size = arcDim,
                alpha = contentAlpha,
            )

            val progress = selectedProgress.coerceIn(0f, 1f)
            val outerScale = 1f + 0.08f * progress

            val unselectedAlpha = (1f - progress) * contentAlpha
            if (unselectedAlpha > 0f) {
                val scale = outerScale * (0.85f + 0.15f * (1f - progress))
                drawCircle(
                    color = colors.primary,
                    radius = 9.dp.toPx() * scale,
                    alpha = unselectedAlpha,
                )
            }

            val selectedAlpha = progress * contentAlpha
            if (selectedAlpha > 0f) {
                val scale = outerScale * (0.85f + 0.15f * progress)
                drawCircle(
                    color = colors.primary,
                    radius = 24.dp.toPx() * scale,
                    style = Stroke(width = 2.dp.toPx() * scale),
                    alpha = selectedAlpha,
                )
                drawCircle(
                    color = colors.primary,
                    radius = 11.dp.toPx() * scale,
                    alpha = selectedAlpha,
                )
            }
        }

        if (resolved != null && selectedProgress > 0.01f) {
            Icon(
                painter = painterResource(R.drawable.ic_symbol_check),
                contentDescription = null,
                tint = resolved.onPrimary,
                modifier = Modifier
                    .size(15.dp)
                    .graphicsLayer {
                        val p = selectedProgress.coerceIn(0f, 1f)
                        val s = (1f + 0.08f * p) * (0.85f + 0.15f * p)
                        scaleX = s
                        scaleY = s
                        alpha = p * contentAlpha
                    }
            )
        }
    }
}

@Composable
internal fun MiniThemeSwatchDot(
    size: Dp = 24.dp,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier = modifier.size(size)) {
        val diameter = this.size.minDimension
        val topLeft = Offset((this.size.width - diameter) / 2f, (this.size.height - diameter) / 2f)
        val arcSize = Size(diameter, diameter)
        drawArc(
            color = colors.primaryContainer,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = topLeft,
            size = arcSize
        )
        drawArc(
            color = colors.tertiaryContainer,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = topLeft,
            size = arcSize
        )
        drawCircle(
            color = colors.primary,
            radius = diameter * 0.22f
        )
    }
}

@Composable
internal fun ThemeModeSelectorRow(
    selectedMode: String,
    onSelectMode: (String) -> Unit,
) {
    val options = listOf(
        "system" to stringResource(R.string.settings_theme_mode_system_short),
        "light" to stringResource(R.string.settings_theme_light),
        "dark" to stringResource(R.string.settings_theme_dark),
    )
    ExpressiveSegmentedRow(
        options = options,
        selected = selectedMode,
        onSelect = onSelectMode,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ThemeSettingsContent() {
    val ctx = LocalContext.current
    val themeMode = ThemeSettings.mode
    val amoled = ThemeSettings.amoled
    val keyColor = ThemeSettings.keyColor
    val paletteStyle = ThemeSettings.paletteStyle
    val colorSpec = ThemeSettings.colorSpec
    val bottomBarStyle = ThemeSettings.bottomBarStyle
    val bottomBarSwipe = ThemeSettings.bottomBarSwipe
    var compactFloating by rememberSaveable {
        mutableStateOf(bottomBarStyle == BottomBarStyle.FLOATING_EXPANDING)
    }
    LaunchedEffect(bottomBarStyle) {
        if (bottomBarStyle.isFloating) {
            compactFloating = bottomBarStyle == BottomBarStyle.FLOATING_EXPANDING
        }
    }
    val isDark = when (themeMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val effectiveSpec = colorSpec.effectiveFor(paletteStyle)
    val spec2025Supported = paletteStyle.supportsSpec2025
    val predictiveBackSupported = isPredictiveBackSupported()
    val sizeSpring = remember {
        spring<IntSize>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            // No spacedBy on the outer Column so AnimatedVisibility smoothly grows from exact 0dp.
            Column(modifier = Modifier.padding(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.settings_theme_colors_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(
                                if (keyColor == 0 && isDynamicColorSupported()) R.string.settings_dynamic_color
                                else R.string.settings_theme_custom_swatch
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    ThemeColorSwatchRow(
                        selectedKeyColor = keyColor,
                        isDark = isDark,
                        isAmoled = amoled,
                        paletteStyle = paletteStyle,
                        colorSpec = colorSpec,
                        onSelectKeyColor = { nextArgb ->
                            RouteConfigProvider.setThemeKeyColor(ctx, nextArgb)
                            ThemeSettings.keyColor = nextArgb
                            ThemeSettings.dynamicColor = nextArgb == 0
                        }
                    )

                    ThemeModeSelectorRow(
                        selectedMode = themeMode,
                        onSelectMode = { mode ->
                            RouteConfigProvider.setThemeMode(ctx, mode)
                            ThemeSettings.mode = mode
                        }
                    )
                }

                AnimatedVisibility(
                    visible = isDark,
                    enter = expandVertically(sizeSpring, expandFrom = Alignment.Top) + fadeIn(tween(220)),
                    exit = shrinkVertically(sizeSpring, shrinkTowards = Alignment.Top) + fadeOut(tween(180))
                ) {
                    Column(
                        modifier = Modifier.padding(top = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val next = !amoled
                                    RouteConfigProvider.setThemeAmoled(ctx, next)
                                    ThemeSettings.amoled = next
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_theme_amoled_title),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.settings_theme_amoled_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = amoled,
                                onCheckedChange = { next ->
                                    RouteConfigProvider.setThemeAmoled(ctx, next)
                                    ThemeSettings.amoled = next
                                }
                            )
                        }
                    }
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.settings_bottom_bar_style),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    ExpressiveSegmentedRow(
                        options = listOf(
                            false to stringResource(R.string.settings_bottom_bar_standard),
                            true to stringResource(R.string.settings_bottom_bar_floating_capsule)
                        ),
                        selected = bottomBarStyle.isFloating,
                        onSelect = { floating ->
                            val next = when {
                                !floating -> BottomBarStyle.STANDARD
                                compactFloating -> BottomBarStyle.FLOATING_EXPANDING
                                else -> BottomBarStyle.FLOATING_CAPSULE
                            }
                            RouteConfigProvider.setThemeBottomBarStyle(ctx, next.wireName)
                            ThemeSettings.bottomBarStyle = next
                        }
                    )
                }

                AnimatedVisibility(
                    visible = bottomBarStyle.isFloating,
                    enter = expandVertically(sizeSpring, expandFrom = Alignment.Top) + fadeIn(tween(220)),
                    exit = shrinkVertically(sizeSpring, shrinkTowards = Alignment.Top) + fadeOut(tween(180))
                ) {
                    Column(
                        modifier = Modifier.padding(top = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val nextCompact = !compactFloating
                                    compactFloating = nextCompact
                                    val nextStyle = if (nextCompact) BottomBarStyle.FLOATING_EXPANDING else BottomBarStyle.FLOATING_CAPSULE
                                    RouteConfigProvider.setThemeBottomBarStyle(ctx, nextStyle.wireName)
                                    ThemeSettings.bottomBarStyle = nextStyle
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_bottom_bar_compact_title),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.settings_bottom_bar_compact_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = compactFloating,
                                onCheckedChange = { nextCompact ->
                                    compactFloating = nextCompact
                                    val nextStyle = if (nextCompact) BottomBarStyle.FLOATING_EXPANDING else BottomBarStyle.FLOATING_CAPSULE
                                    RouteConfigProvider.setThemeBottomBarStyle(ctx, nextStyle.wireName)
                                    ThemeSettings.bottomBarStyle = nextStyle
                                }
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.padding(top = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                val next = !bottomBarSwipe
                                RouteConfigProvider.setThemeBottomBarSwipeEnabled(ctx, next)
                                ThemeSettings.bottomBarSwipe = next
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.settings_bottom_bar_swipe_title),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.settings_bottom_bar_swipe_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = bottomBarSwipe,
                            onCheckedChange = { next ->
                                RouteConfigProvider.setThemeBottomBarSwipeEnabled(ctx, next)
                                ThemeSettings.bottomBarSwipe = next
                            }
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            PreferenceChoiceRow(
                title = stringResource(R.string.settings_palette_style),
                choices = ThemePaletteStyle.entries.map {
                    it.name to stringResource(paletteStyleLabelRes(it))
                },
                selected = paletteStyle.name,
                icon = R.drawable.ic_symbol_palette,
                index = 0,
                count = 3,
                segmented = true,
                onSelect = { styleName ->
                    val style = ThemePaletteStyle.fromName(styleName)
                    RouteConfigProvider.setThemePaletteStyle(ctx, style.name)
                    ThemeSettings.paletteStyle = style
                }
            )

            PreferenceChoiceRow(
                title = stringResource(R.string.settings_color_spec),
                summary = if (spec2025Supported) null else stringResource(R.string.settings_color_spec_fallback_hint),
                choices = listOf(
                    ThemeColorSpec.SPEC_2025.wireName to stringResource(R.string.settings_color_spec_2025),
                    ThemeColorSpec.SPEC_2021.wireName to stringResource(R.string.settings_color_spec_2021)
                ),
                selected = effectiveSpec.wireName,
                enabled = spec2025Supported,
                icon = R.drawable.ic_symbol_contrast,
                index = 1,
                count = 3,
                segmented = true,
                onSelect = { specName ->
                    val spec = ThemeColorSpec.fromName(specName)
                    RouteConfigProvider.setThemeColorSpec(ctx, spec.wireName)
                    ThemeSettings.colorSpec = spec
                }
            )

            SegmentedSwitchItem(
                title = stringResource(R.string.settings_predictive_back),
                summary = if (predictiveBackSupported) null else stringResource(R.string.settings_predictive_back_unsupported),
                checked = predictiveBackSupported && ThemeSettings.predictiveBack,
                enabled = predictiveBackSupported,
                icon = R.drawable.ic_symbol_swipe_right,
                index = 2,
                count = 3,
                onCheckedChange = {
                    RouteConfigProvider.setPredictiveBackEnabled(ctx, it)
                    ThemeSettings.predictiveBack = it
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ThemeSettingsOverlay(
    visible: Boolean,
    onClose: () -> Unit,
    onBackPeekingChanged: (Boolean) -> Unit = {}
) {
    val usePredictive = isPredictiveBackSupported() && ThemeSettings.predictiveBack
    val backProgress = remember { Animatable(0f) }
    var backEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    var exitedViaPredictiveSwipe by remember { mutableStateOf(false) }
    val backScope = rememberCoroutineScope()
    val settleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val isBackPeeking by remember { derivedStateOf { backProgress.value > 0f } }

    LaunchedEffect(isBackPeeking) {
        onBackPeekingChanged(isBackPeeking)
    }
    LaunchedEffect(visible) {
        if (visible) {
            exitedViaPredictiveSwipe = false
            if (backProgress.value != 0f) backProgress.snapTo(0f)
        } else {
            onBackPeekingChanged(false)
        }
    }
    LaunchedEffect(usePredictive) {
        if (!usePredictive && backProgress.value != 0f) backProgress.snapTo(0f)
    }

    BackHandler(enabled = visible && !usePredictive) {
        exitedViaPredictiveSwipe = false
        onClose()
    }
    PredictiveBackHandler(enabled = visible && usePredictive) { events ->
        try {
            events.collect { event ->
                backEdge = event.swipeEdge
                backProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            exitedViaPredictiveSwipe = true
            onClose()
        } catch (e: CancellationException) {
            backScope.launch { backProgress.animateTo(0f, animationSpec = settleSpec) }
            throw e
        }
    }

    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val defaultEffects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()

    AnimatedContent(
        targetState = visible,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val transform = if (targetState) {
                (slideInHorizontally(spatial) { it / 3 } + fadeIn(defaultEffects)) togetherWith ExitTransition.None
            } else if (exitedViaPredictiveSwipe) {
                EnterTransition.None togetherWith (
                    scaleOut(targetScale = 0.86f, animationSpec = settleSpec) +
                        slideOutHorizontally(spatial) { if (backEdge == BackEventCompat.EDGE_RIGHT) -it / 4 else it / 4 } +
                        fadeOut(defaultEffects)
                    )
            } else {
                EnterTransition.None togetherWith (
                    slideOutHorizontally(spatial) { it / 3 } + fadeOut(defaultEffects)
                    )
            }
            transform using null
        },
        label = "themeSettingsOverlay"
    ) { shown ->
        if (shown) {
            val overlayScheme = animatedThemeColorScheme(LocalTargetColorSchemeState.current.value)
            MaterialTheme(colorScheme = overlayScheme) {
                CompositionLocalProvider(LocalContentColor provides overlayScheme.onBackground) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = backProgress.value
                                if (p > 0f) {
                                    val scale = 1f - 0.12f * p
                                    scaleX = scale
                                    scaleY = scale
                                    val edgeDir = if (backEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                                    translationX = edgeDir * 24.dp.toPx() * p
                                    shape = RoundedCornerShape(28.dp * p)
                                    clip = true
                                    shadowElevation = (12.dp * p).toPx()
                                }
                            }
                            .background(MaterialTheme.colorScheme.background)
                            .statusBarsPadding()
                            .navigationBarsPadding(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Column(Modifier.widthIn(max = RoutingDimensions.contentMaxWidth).fillMaxSize()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = {
                                    exitedViaPredictiveSwipe = false
                                    onClose()
                                }) {
                                    Icon(
                                        painterResource(R.drawable.ic_symbol_arrow_back),
                                        contentDescription = stringResource(R.string.settings_back)
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.settings_theme_page_title),
                                    style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                item(key = "theme_settings") { ThemeSettingsContent() }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun paletteStyleLabelRes(style: ThemePaletteStyle): Int = when (style) {
    ThemePaletteStyle.TonalSpot -> R.string.settings_palette_tonal_spot
    ThemePaletteStyle.Neutral -> R.string.settings_palette_neutral
    ThemePaletteStyle.Vibrant -> R.string.settings_palette_vibrant
    ThemePaletteStyle.Expressive -> R.string.settings_palette_expressive
    ThemePaletteStyle.Rainbow -> R.string.settings_palette_rainbow
    ThemePaletteStyle.FruitSalad -> R.string.settings_palette_fruit_salad
    ThemePaletteStyle.Monochrome -> R.string.settings_palette_monochrome
    ThemePaletteStyle.Fidelity -> R.string.settings_palette_fidelity
    ThemePaletteStyle.Content -> R.string.settings_palette_content
}
