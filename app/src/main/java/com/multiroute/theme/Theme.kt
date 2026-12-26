package com.multiroute.theme

import android.content.Context
import android.app.Activity
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.multiroute.data.RouteConfigProvider

internal val LocalTargetColorSchemeState = staticCompositionLocalOf<State<ColorScheme>> {
    mutableStateOf(lightColorScheme())
}

internal val LocalFloatingBottomBarInset = compositionLocalOf { 0.dp }

private val DarkColorScheme = darkColorScheme(primary = Purple80, secondary = PurpleGrey80, tertiary = Pink80)

private val LightColorScheme = lightColorScheme(primary = Purple40, secondary = PurpleGrey40, tertiary = Pink40)

private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Appearance settings as observable state, so switching the theme recomposes through the crossfade
 * below instead of restarting the activity. [load] is called once by the activity; the settings screen
 * writes both the preference and this state.
 */
object ThemeSettings {
    var mode by mutableStateOf("system")
    var amoled by mutableStateOf(false)
    var keyColor by mutableIntStateOf(0)
    var paletteStyle by mutableStateOf(ThemePaletteStyle.TonalSpot)
    var colorSpec by mutableStateOf(ThemeColorSpec.SPEC_2025)
    var bottomBarStyle by mutableStateOf(BottomBarStyle.STANDARD)
    var bottomBarSwipe by mutableStateOf(true)
    var dynamicColor by mutableStateOf(true)
    var predictiveBack by mutableStateOf(true)
    var isThemeOverlayCovering by mutableStateOf(false)

    fun load(context: Context) {
        mode = RouteConfigProvider.getThemeMode(context)
        amoled = RouteConfigProvider.isThemeAmoled(context)
        keyColor = RouteConfigProvider.getThemeKeyColor(context)
        paletteStyle = ThemePaletteStyle.fromName(RouteConfigProvider.getThemePaletteStyle(context))
        colorSpec = ThemeColorSpec.fromName(RouteConfigProvider.getThemeColorSpec(context))
        bottomBarStyle = BottomBarStyle.fromName(RouteConfigProvider.getThemeBottomBarStyle(context))
        bottomBarSwipe = RouteConfigProvider.isThemeBottomBarSwipeEnabled(context)
        dynamicColor = keyColor == 0
        predictiveBack = RouteConfigProvider.isPredictiveBackEnabled(context)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MultiRouteTheme(
    // The stored preference wins; "system" (the default) follows the device.
    darkTheme: Boolean = when (ThemeSettings.mode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    },
    isAmoled: Boolean = darkTheme && ThemeSettings.amoled,
    keyColor: Int = ThemeSettings.keyColor,
    paletteStyle: ThemePaletteStyle = ThemeSettings.paletteStyle,
    colorSpec: ThemeColorSpec = ThemeSettings.colorSpec,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(view, darkTheme) {
            val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    val seedArgb = remember(context, darkTheme, keyColor) {
        resolveEffectiveSeedArgb(context, darkTheme, keyColor)
    }
    val targetScheme = remember(seedArgb, darkTheme, isAmoled, paletteStyle, colorSpec) {
        buildColorScheme(
            seedArgb = seedArgb,
            isDark = darkTheme,
            isAmoled = isAmoled,
            style = paletteStyle,
            spec = colorSpec
        )
    }
    // Animate colors, not the application subtree: theme changes must preserve navigation and scroll state.
    val targetSchemeState = remember { mutableStateOf(targetScheme) }
    targetSchemeState.value = targetScheme

    val overlayCovering = ThemeSettings.isThemeOverlayCovering
    val frozenRootScheme = remember { mutableStateOf(targetScheme) }
    if (!overlayCovering) {
        frozenRootScheme.value = targetScheme
    }
    val rootColorScheme = if (overlayCovering) {
        frozenRootScheme.value
    } else {
        animatedThemeColorScheme(targetScheme)
    }

    CompositionLocalProvider(LocalTargetColorSchemeState provides targetSchemeState) {
        MaterialExpressiveTheme(
            colorScheme = rootColorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = ExpressiveShapes,
            typography = Typography,
            content = content,
        )
    }
}

internal fun resolveEffectiveSeedArgb(context: Context, darkTheme: Boolean, keyColor: Int): Int {
    if (keyColor != 0) return keyColor
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching {
            (if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).primary.toArgb()
        }.getOrDefault(DEFAULT_SEED_COLOR.toArgb())
    } else {
        DEFAULT_SEED_COLOR.toArgb()
    }
}

@Composable
private fun themeColor(value: Color, spec: AnimationSpec<Color>): Color = animateColorAsState(
    targetValue = value,
    animationSpec = spec,
    label = "themeColor"
).value

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun animatedThemeColorScheme(target: ColorScheme): ColorScheme {
    val spec = remember { MotionScheme.expressive().defaultEffectsSpec<Color>() }
    return target.copy(
        primary = themeColor(target.primary, spec),
        onPrimary = themeColor(target.onPrimary, spec),
        primaryContainer = themeColor(target.primaryContainer, spec),
        onPrimaryContainer = themeColor(target.onPrimaryContainer, spec),
        inversePrimary = themeColor(target.inversePrimary, spec),
        secondary = themeColor(target.secondary, spec),
        onSecondary = themeColor(target.onSecondary, spec),
        secondaryContainer = themeColor(target.secondaryContainer, spec),
        onSecondaryContainer = themeColor(target.onSecondaryContainer, spec),
        tertiary = themeColor(target.tertiary, spec),
        onTertiary = themeColor(target.onTertiary, spec),
        tertiaryContainer = themeColor(target.tertiaryContainer, spec),
        onTertiaryContainer = themeColor(target.onTertiaryContainer, spec),
        background = themeColor(target.background, spec),
        onBackground = themeColor(target.onBackground, spec),
        surface = themeColor(target.surface, spec),
        onSurface = themeColor(target.onSurface, spec),
        surfaceVariant = themeColor(target.surfaceVariant, spec),
        onSurfaceVariant = themeColor(target.onSurfaceVariant, spec),
        surfaceTint = themeColor(target.surfaceTint, spec),
        inverseSurface = themeColor(target.inverseSurface, spec),
        inverseOnSurface = themeColor(target.inverseOnSurface, spec),
        error = themeColor(target.error, spec),
        onError = themeColor(target.onError, spec),
        errorContainer = themeColor(target.errorContainer, spec),
        onErrorContainer = themeColor(target.onErrorContainer, spec),
        outline = themeColor(target.outline, spec),
        outlineVariant = themeColor(target.outlineVariant, spec),
        scrim = themeColor(target.scrim, spec),
        surfaceBright = themeColor(target.surfaceBright, spec),
        surfaceDim = themeColor(target.surfaceDim, spec),
        surfaceContainer = themeColor(target.surfaceContainer, spec),
        surfaceContainerHigh = themeColor(target.surfaceContainerHigh, spec),
        surfaceContainerHighest = themeColor(target.surfaceContainerHighest, spec),
        surfaceContainerLow = themeColor(target.surfaceContainerLow, spec),
        surfaceContainerLowest = themeColor(target.surfaceContainerLowest, spec),
        primaryFixed = themeColor(target.primaryFixed, spec),
        primaryFixedDim = themeColor(target.primaryFixedDim, spec),
        onPrimaryFixed = themeColor(target.onPrimaryFixed, spec),
        onPrimaryFixedVariant = themeColor(target.onPrimaryFixedVariant, spec),
        secondaryFixed = themeColor(target.secondaryFixed, spec),
        secondaryFixedDim = themeColor(target.secondaryFixedDim, spec),
        onSecondaryFixed = themeColor(target.onSecondaryFixed, spec),
        onSecondaryFixedVariant = themeColor(target.onSecondaryFixedVariant, spec),
        tertiaryFixed = themeColor(target.tertiaryFixed, spec),
        tertiaryFixedDim = themeColor(target.tertiaryFixedDim, spec),
        onTertiaryFixed = themeColor(target.onTertiaryFixed, spec),
        onTertiaryFixedVariant = themeColor(target.onTertiaryFixedVariant, spec),
    )
}
