package com.multiroute.theme

import android.content.Context
import android.app.Activity
import android.os.Build
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.multiroute.data.RouteConfigProvider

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
    var dynamicColor by mutableStateOf(true)
    var predictiveBack by mutableStateOf(true)

    fun load(context: Context) {
        mode = RouteConfigProvider.getThemeMode(context)
        amoled = RouteConfigProvider.isThemeAmoled(context)
        keyColor = RouteConfigProvider.getThemeKeyColor(context)
        paletteStyle = ThemePaletteStyle.fromName(RouteConfigProvider.getThemePaletteStyle(context))
        colorSpec = ThemeColorSpec.fromName(RouteConfigProvider.getThemeColorSpec(context))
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
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    val seedArgb = resolveEffectiveSeedArgb(context, darkTheme, keyColor)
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
    MaterialExpressiveTheme(
        colorScheme = animatedScheme(targetScheme),
        motionScheme = MotionScheme.expressive(),
        shapes = ExpressiveShapes,
        typography = Typography,
        content = content,
    )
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun themeColor(value: Color): Color = animateColorAsState(
    targetValue = value,
    animationSpec = MotionScheme.expressive().defaultEffectsSpec(),
    label = "themeColor"
).value

@Composable
private fun animatedScheme(target: ColorScheme): ColorScheme = target.copy(
    primary = themeColor(target.primary),
    onPrimary = themeColor(target.onPrimary),
    primaryContainer = themeColor(target.primaryContainer),
    onPrimaryContainer = themeColor(target.onPrimaryContainer),
    inversePrimary = themeColor(target.inversePrimary),
    secondary = themeColor(target.secondary),
    onSecondary = themeColor(target.onSecondary),
    secondaryContainer = themeColor(target.secondaryContainer),
    onSecondaryContainer = themeColor(target.onSecondaryContainer),
    tertiary = themeColor(target.tertiary),
    onTertiary = themeColor(target.onTertiary),
    tertiaryContainer = themeColor(target.tertiaryContainer),
    onTertiaryContainer = themeColor(target.onTertiaryContainer),
    background = themeColor(target.background),
    onBackground = themeColor(target.onBackground),
    surface = themeColor(target.surface),
    onSurface = themeColor(target.onSurface),
    surfaceVariant = themeColor(target.surfaceVariant),
    onSurfaceVariant = themeColor(target.onSurfaceVariant),
    surfaceTint = themeColor(target.surfaceTint),
    inverseSurface = themeColor(target.inverseSurface),
    inverseOnSurface = themeColor(target.inverseOnSurface),
    error = themeColor(target.error),
    onError = themeColor(target.onError),
    errorContainer = themeColor(target.errorContainer),
    onErrorContainer = themeColor(target.onErrorContainer),
    outline = themeColor(target.outline),
    outlineVariant = themeColor(target.outlineVariant),
    scrim = themeColor(target.scrim),
    surfaceBright = themeColor(target.surfaceBright),
    surfaceDim = themeColor(target.surfaceDim),
    surfaceContainer = themeColor(target.surfaceContainer),
    surfaceContainerHigh = themeColor(target.surfaceContainerHigh),
    surfaceContainerHighest = themeColor(target.surfaceContainerHighest),
    surfaceContainerLow = themeColor(target.surfaceContainerLow),
    surfaceContainerLowest = themeColor(target.surfaceContainerLowest),
    primaryFixed = themeColor(target.primaryFixed),
    primaryFixedDim = themeColor(target.primaryFixedDim),
    onPrimaryFixed = themeColor(target.onPrimaryFixed),
    onPrimaryFixedVariant = themeColor(target.onPrimaryFixedVariant),
    secondaryFixed = themeColor(target.secondaryFixed),
    secondaryFixedDim = themeColor(target.secondaryFixedDim),
    onSecondaryFixed = themeColor(target.onSecondaryFixed),
    onSecondaryFixedVariant = themeColor(target.onSecondaryFixedVariant),
    tertiaryFixed = themeColor(target.tertiaryFixed),
    tertiaryFixedDim = themeColor(target.tertiaryFixedDim),
    onTertiaryFixed = themeColor(target.onTertiaryFixed),
    onTertiaryFixedVariant = themeColor(target.onTertiaryFixedVariant),
)
