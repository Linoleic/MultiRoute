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

private const val MAX_ROLLING_SLOTS = 6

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
 * SwiftUI-style fixed-slot per-digit vertical rolling counter:
 * - Numeric characters are right-aligned into a static [MAX_ROLLING_SLOTS] pool; added/removed
 *   leading slots expand/shrink horizontally so prefixes (`↓ `/`↑ `) glide smoothly instead of snapping.
 * - Within each active slot, only changed digits roll vertically inside a clipped box with `tnum` width.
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
    val (numberPart, unitPart) = remember(formattedText) {
        splitMetricNumberAndUnit(formattedText)
    }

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
        if (numberPart.length > MAX_ROLLING_SLOTS) {
            Text(
                text = numberPart,
                style = tabularStyle,
                color = color,
                maxLines = 1,
                softWrap = false
            )
        } else {
            val offset = MAX_ROLLING_SLOTS - numberPart.length
            for (slotIdx in 0 until MAX_ROLLING_SLOTS) {
                key(slotIdx) {
                    val charIdx = slotIdx - offset
                    val ch: Char? = if (charIdx in numberPart.indices) numberPart[charIdx] else null
                    var lastChar by remember { mutableStateOf(ch ?: '0') }
                    if (ch != null) lastChar = ch

                    AnimatedVisibility(
                        visible = ch != null,
                        enter = expandHorizontally(
                            animationSpec = tween(220, easing = FastOutSlowInEasing),
                            expandFrom = Alignment.End
                        ) + fadeIn(tween(170)),
                        exit = shrinkHorizontally(
                            animationSpec = tween(190, easing = FastOutSlowInEasing),
                            shrinkTowards = Alignment.End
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
                            label = "rolling_digit_$slotIdx"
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
            }
        }
        if (unitPart.isNotEmpty()) {
            AnimatedContent(
                targetState = unitPart,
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
