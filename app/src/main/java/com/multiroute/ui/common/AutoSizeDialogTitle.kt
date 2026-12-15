package com.multiroute.ui.common

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/**
 * Dialog title text that automatically scales down within [[minFontSize], [maxFontSize]]
 * during layout to stay on a single line without wrapping awkwardly on narrow screens.
 */
@Composable
internal fun AutoSizeDialogTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    minFontSize: TextUnit = 14.sp,
    maxFontSize: TextUnit = style.fontSize.takeIf { it.isSpecified } ?: 24.sp,
    stepSize: TextUnit = 0.5.sp,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis
) {
    val resolvedColor = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } }
    val resolvedMax = if (maxFontSize.value < minFontSize.value) minFontSize else maxFontSize
    BasicText(
        text = text,
        modifier = modifier,
        style = style.copy(color = resolvedColor, lineHeight = TextUnit.Unspecified),
        maxLines = maxLines,
        softWrap = maxLines > 1,
        overflow = overflow,
        autoSize = TextAutoSize.StepBased(
            minFontSize = minFontSize,
            maxFontSize = resolvedMax,
            stepSize = stepSize
        )
    )
}
