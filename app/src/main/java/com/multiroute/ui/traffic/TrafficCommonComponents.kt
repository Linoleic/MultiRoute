package com.multiroute.ui.traffic

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.ui.main.RollingMetricText
import com.multiroute.util.AppEgressVerificationState
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.StaticUidAttribution
import com.multiroute.util.TrafficRateFormatter

internal fun Modifier.consumeHorizontalNestedScroll(): Modifier = nestedScroll(
    object : NestedScrollConnection {
        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource
        ): Offset = Offset(x = available.x, y = 0f)

        override suspend fun onPostFling(
            consumed: Velocity,
            available: Velocity
        ): Velocity = Velocity(x = available.x, y = 0f)
    }
)


@Composable
internal fun TrafficStatMetricBox(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}


@Composable
internal fun CompactFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 11.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}


@Composable
internal fun rememberTrafficSemanticColors(): Pair<Color, Color> {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (isDark) {
        Color(0xFF60A5FA) to Color(0xFFFB923C)
    } else {
        Color(0xFF2563EB) to Color(0xFFEA580C)
    }
}


@Composable
internal fun ChartLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}


@Composable
internal fun VerificationStatusPill(state: AppEgressVerificationState) {
    val (textRes, dotColor, bgColor) = when (state) {
        AppEgressVerificationState.VERIFIED -> Triple(
            R.string.app_traffic_status_verified,
            Color(0xFF2E7D32),
            Color(0xFF2E7D32).copy(alpha = 0.14f)
        )
        AppEgressVerificationState.MIXED -> Triple(
            R.string.app_traffic_status_mixed,
            Color(0xFFB26A00),
            Color(0xFFB26A00).copy(alpha = 0.14f)
        )
        AppEgressVerificationState.MISMATCH -> Triple(
            R.string.app_traffic_status_mismatch,
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        )
        AppEgressVerificationState.NO_TRAFFIC -> Triple(
            R.string.app_traffic_status_no_traffic,
            MaterialTheme.colorScheme.outline,
            MaterialTheme.colorScheme.surfaceContainerHighest
        )
    }
    Surface(shape = RoundedCornerShape(6.dp), color = bgColor) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(modifier = Modifier.size(7.dp).background(dotColor, CircleShape))
            Text(
                text = stringResource(textRes),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = dotColor
            )
        }
    }
}


@Composable
internal fun SystemUidBadge(uid: Int) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Text(
            text = "UID $uid",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}


@Composable
internal fun StaticUidAttributionCard(attribution: StaticUidAttribution) {
    val sysInfo = attribution.systemInfo
    val isSingleFixed = (sysInfo?.isMultiProcessShared == false &&
        (sysInfo.fixedProcessName != null || attribution.totalPackageCount == 1)) ||
        (sysInfo == null && attribution.totalPackageCount == 1)
    val isShared = sysInfo?.isMultiProcessShared == true || attribution.totalPackageCount > 1

    var expandAllPackages by remember(attribution.uid) { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .padding(14.dp)
                .animateContentSize(
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.traffic_uid_attr_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                if (isSingleFixed || isShared) {
                    val badgeColor = if (isSingleFixed) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = badgeColor.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = stringResource(
                                if (isSingleFixed) R.string.traffic_uid_attr_badge_fixed
                                else R.string.traffic_uid_attr_badge_shared
                            ),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (sysInfo?.fixedProcessName != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                ) {
                    Text(
                        text = stringResource(R.string.traffic_uid_attr_fixed_process, sysInfo.fixedProcessName),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            if (sysInfo != null) {
                Text(
                    text = stringResource(sysInfo.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (attribution.totalPackageCount > 0) {
                val internetPkgs = attribution.internetPackages
                val headerText = if (internetPkgs.size == attribution.totalPackageCount) {
                    stringResource(R.string.traffic_uid_attr_packages_all, attribution.totalPackageCount)
                } else {
                    stringResource(
                        R.string.traffic_uid_attr_packages_internet,
                        internetPkgs.size,
                        attribution.totalPackageCount
                    )
                }
                Text(
                    text = headerText,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (internetPkgs.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_uid_attr_packages_no_internet, attribution.totalPackageCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    val displayed = if (expandAllPackages) internetPkgs else internetPkgs.take(6)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        displayed.forEach { pkg ->
                            val line = if (!pkg.appLabel.isNullOrBlank() && pkg.appLabel != pkg.packageName) {
                                "${pkg.appLabel} (${pkg.packageName})"
                            } else {
                                pkg.packageName
                            }
                            Text(
                                text = "• $line",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (internetPkgs.size > 6) {
                        Text(
                            text = if (expandAllPackages) {
                                stringResource(R.string.traffic_uid_attr_collapse)
                            } else {
                                stringResource(R.string.traffic_uid_attr_expand_all, internetPkgs.size)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { expandAllPackages = !expandAllPackages }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
            }

            Text(
                text = stringResource(
                    if (isSingleFixed) R.string.traffic_uid_attr_note_fixed
                    else R.string.traffic_uid_attr_note_shared
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
internal fun LiveDualSpeedColumn(
    stats: ChannelTrafficStats?,
    rxColor: Color,
    txColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.heightIn(min = 34.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        if (stats != null && stats.hasSpeedSample) {
            Column(horizontalAlignment = Alignment.End) {
                RollingMetricText(
                    formattedText = TrafficRateFormatter.formatSpeed(stats.rxBytesPerSec),
                    rawValue = stats.rxBytesPerSec,
                    prefix = "↓ ",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = rxColor
                )
                RollingMetricText(
                    formattedText = TrafficRateFormatter.formatSpeed(stats.txBytesPerSec),
                    rawValue = stats.txBytesPerSec,
                    prefix = "↑ ",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = txColor
                )
            }
        } else {
            Text(
                text = "--",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}


internal fun groupedCardShape(isFirst: Boolean, isLast: Boolean): RoundedCornerShape {
    val r = 16.dp
    return RoundedCornerShape(
        topStart = if (isFirst) r else 0.dp,
        topEnd = if (isFirst) r else 0.dp,
        bottomStart = if (isLast) r else 0.dp,
        bottomEnd = if (isLast) r else 0.dp
    )
}


@Composable
internal fun LivePauseIconButton(
    isPaused: Boolean,
    onClick: () -> Unit,
    size: Dp = 30.dp
) {
    val bgColor by animateColorAsState(
        targetValue = if (isPaused) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(200),
        label = "live_pause_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isPaused) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(200),
        label = "live_pause_fg"
    )
    Surface(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = bgColor
    ) {
        Box(contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = isPaused,
                transitionSpec = {
                    (fadeIn(tween(160)) + scaleIn(initialScale = 0.8f, animationSpec = tween(160)))
                        .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.8f, animationSpec = tween(120)))
                },
                label = "live_pause_icon"
            ) { paused ->
                Icon(
                    painter = painterResource(
                        if (paused) R.drawable.ic_symbol_play_arrow else R.drawable.ic_symbol_pause
                    ),
                    contentDescription = stringResource(
                        if (paused) R.string.traffic_live_resume_action
                        else R.string.traffic_live_pause_action
                    ),
                    modifier = Modifier.size(size * 0.56f),
                    tint = contentColor
                )
            }
        }
    }
}

