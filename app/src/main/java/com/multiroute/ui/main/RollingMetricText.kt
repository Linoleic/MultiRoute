package com.multiroute.ui.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

private const val MAX_INT_SLOTS = 4
private const val MAX_FRAC_SLOTS = 2

internal data class MetricParts(
    val intPart: String,
    val hasDecimal: Boolean,
    val fracPart: String,
    val unitPart: String
)

/**
 * Splits a formatted metric string (e.g. `"12.4 KB/s"`, `"1.25 GB"`, `"--"`)
 * into its leading numeric token (`"12.4"`) and trailing unit suffix (`" KB/s"`).
 */
internal fun splitMetricNumberAndUnit(formattedText: String): Pair<String, String> {
    if (formattedText.isEmpty()) return "" to ""
    var splitIdx = 0
    while (splitIdx < formattedText.length) {
        val ch = formattedText[splitIdx]
        if (ch.isDigit() || ch == '.') {
            splitIdx++
        } else {
            break
        }
    }
    if (splitIdx == 0) return "" to formattedText
    return formattedText.substring(0, splitIdx) to formattedText.substring(splitIdx)
}

/**
 * Splits a formatted metric string into pure-digit integer part, decimal separator flag,
 * pure-digit fractional part, and unit suffix so digit slots stay strictly equal-width (`tnum`).
 */
internal fun splitMetricParts(formattedText: String): MetricParts {
    val (numberPart, unitPart) = splitMetricNumberAndUnit(formattedText)
    if (numberPart.isEmpty()) {
        return MetricParts(intPart = "", hasDecimal = false, fracPart = "", unitPart = unitPart)
    }
    val dotIdx = numberPart.indexOf('.')
    return if (dotIdx < 0) {
        MetricParts(intPart = numberPart, hasDecimal = false, fracPart = "", unitPart = unitPart)
    } else {
        MetricParts(
            intPart = numberPart.substring(0, dotIdx),
            hasDecimal = true,
            fracPart = numberPart.substring(dotIdx + 1).filter { it.isDigit() },
            unitPart = unitPart
        )
    }
}

/**
 * SwiftUI-style fixed-slot per-digit vertical rolling counter:
 * - Integer and fractional digits live in separate pure-digit (`0`–`9`) slot pools with `tnum`,
 *   so every digit slot has constant width and never jumps when a decimal point appears.
 * - The decimal point occupies its own [AnimatedVisibility] slot that expands/shrinks horizontally
 *   without vertical rolling.
 * - Unit suffixes crossfade only on unit boundary transitions (`B/s` <-> `KB/s` <-> `MB/s`).
 */
@Composable
internal fun RollingMetricText(
    formattedText: String,
    rawValue: Long,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    prefix: String = ""
) {
    var prevRaw by remember { mutableLongStateOf(rawValue) }
    val rising = rawValue >= prevRaw
    SideEffect {
        prevRaw = rawValue
    }

    val tabularStyle = remember(style) { style.copy(fontFeatureSettings = "tnum") }
    val (numberPart, _) = remember(formattedText) {
        splitMetricNumberAndUnit(formattedText)
    }
    val parts = remember(formattedText) {
        splitMetricParts(formattedText)
    }
    val tooWide = parts.intPart.length > MAX_INT_SLOTS ||
        parts.fracPart.length > MAX_FRAC_SLOTS ||
        numberPart.count { it == '.' } > 1

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (prefix.isNotEmpty()) {
            Text(
                text = prefix,
                style = tabularStyle,
                color = color,
                maxLines = 1,
                softWrap = false
            )
        }
        if (tooWide) {
            Text(
                text = numberPart,
                style = tabularStyle,
                color = color,
                maxLines = 1,
                softWrap = false
            )
        } else {
            val intOffset = MAX_INT_SLOTS - parts.intPart.length
            for (slotIdx in 0 until MAX_INT_SLOTS) {
                key("int_$slotIdx") {
                    val charIdx = slotIdx - intOffset
                    val ch: Char? = if (charIdx in parts.intPart.indices) parts.intPart[charIdx] else null
                    RollingDigitSlot(
                        ch = ch,
                        rising = rising,
                        expandFrom = Alignment.End,
                        tabularStyle = tabularStyle,
                        color = color,
                        label = "rolling_int_$slotIdx"
                    )
                }
            }

            AnimatedVisibility(
                visible = parts.hasDecimal,
                enter = expandHorizontally(
                    animationSpec = tween(200, easing = FastOutSlowInEasing),
                    expandFrom = Alignment.Start
                ) + fadeIn(tween(160)),
                exit = shrinkHorizontally(
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    shrinkTowards = Alignment.Start
                ) + fadeOut(tween(120))
            ) {
                Text(
                    text = ".",
                    style = tabularStyle,
                    color = color,
                    maxLines = 1,
                    softWrap = false
                )
            }

            for (slotIdx in 0 until MAX_FRAC_SLOTS) {
                key("frac_$slotIdx") {
                    val ch: Char? = if (slotIdx in parts.fracPart.indices) parts.fracPart[slotIdx] else null
                    RollingDigitSlot(
                        ch = ch,
                        rising = rising,
                        expandFrom = Alignment.Start,
                        tabularStyle = tabularStyle,
                        color = color,
                        label = "rolling_frac_$slotIdx"
                    )
                }
            }
        }
        if (parts.unitPart.isNotEmpty()) {
            AnimatedContent(
                targetState = parts.unitPart,
                modifier = Modifier.animateContentSize(tween(200, easing = FastOutSlowInEasing)),
                transitionSpec = {
                    fadeIn(tween(170)).togetherWith(fadeOut(tween(120))).using(null)
                },
                contentAlignment = Alignment.CenterStart,
                label = "rolling_unit"
            ) { unit ->
                Text(
                    text = unit,
                    style = tabularStyle,
                    color = color,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun RollingDigitSlot(
    ch: Char?,
    rising: Boolean,
    expandFrom: Alignment.Horizontal,
    tabularStyle: TextStyle,
    color: Color,
    label: String
) {
    var lastChar by remember { mutableStateOf(ch ?: '0') }
    if (ch != null) lastChar = ch

    AnimatedVisibility(
        visible = ch != null,
        enter = expandHorizontally(
            animationSpec = tween(220, easing = FastOutSlowInEasing),
            expandFrom = expandFrom
        ) + fadeIn(tween(170)),
        exit = shrinkHorizontally(
            animationSpec = tween(190, easing = FastOutSlowInEasing),
            shrinkTowards = expandFrom
        ) + fadeOut(tween(130))
    ) {
        AnimatedContent(
            targetState = lastChar to rising,
            contentKey = { it.first },
            modifier = Modifier.clipToBounds(),
            contentAlignment = Alignment.Center,
            transitionSpec = {
                val up = targetState.second
                val enter = slideInVertically(
                    tween(200, easing = FastOutSlowInEasing)
                ) { h -> if (up) (h * 0.7f).toInt() else -(h * 0.7f).toInt() } +
                    fadeIn(tween(160))
                val exit = slideOutVertically(
                    tween(180, easing = FastOutSlowInEasing)
                ) { h -> if (up) -(h * 0.7f).toInt() else (h * 0.7f).toInt() } +
                    fadeOut(tween(130))
                enter.togetherWith(exit).using(null)
            },
            label = label
        ) { (digitChar, _) ->
            Text(
                text = digitChar.toString(),
                style = tabularStyle,
                color = color,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
