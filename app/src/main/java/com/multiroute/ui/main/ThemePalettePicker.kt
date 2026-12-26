package com.multiroute.ui.main

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.theme.ColorButtonPalette
import com.multiroute.theme.ThemeColorSpec
import com.multiroute.theme.ThemePaletteStyle
import com.multiroute.theme.computeColorButtonPalette
import com.multiroute.theme.keyColorOptions
import com.multiroute.theme.resolveEffectiveSeedArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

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
    val defaultSeedArgb = remember(context, isDark) {
        resolveEffectiveSeedArgb(context, isDark, keyColor = 0)
    }
    var swatches by remember { mutableStateOf<Map<Int, ColorButtonPalette>>(emptyMap()) }

    LaunchedEffect(defaultSeedArgb, isDark, isAmoled, paletteStyle, colorSpec, dynamicSupported) {
        swatches = withContext(Dispatchers.Default) {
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
    }

    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (dynamicSupported) {
            item(key = 0) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ColorSwatchButton(
                        palette = swatches[0],
                        isSelected = selectedKeyColor == 0,
                        onClick = { onSelectKeyColor(0) }
                    )
                    Text(
                        text = stringResource(R.string.settings_theme_dynamic_short),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selectedKeyColor == 0) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
        items(keyColorOptions, key = { it }) { seedArgb ->
            ColorSwatchButton(
                palette = swatches[seedArgb],
                isSelected = selectedKeyColor == seedArgb,
                onClick = { onSelectKeyColor(seedArgb) }
            )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThemeModeSelectorRow(
    selectedMode: String,
    onSelectMode: (String) -> Unit,
) {
    val options = listOf(
        "system" to R.string.settings_theme_mode_system_short,
        "light" to R.string.settings_theme_light,
        "dark" to R.string.settings_theme_dark,
        "amoled" to R.string.settings_theme_amoled,
    )
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (mode, labelRes) ->
            SegmentedButton(
                selected = selectedMode == mode,
                onClick = { onSelectMode(mode) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = {
                    Text(
                        text = stringResource(labelRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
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
