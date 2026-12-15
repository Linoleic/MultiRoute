package com.multiroute.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.model.ChannelEgressDetail
import com.multiroute.model.EgressStackResult

@Composable
internal fun EgressDetailView(
    detail: ChannelEgressDetail,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    secondaryColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    showCopyButton: Boolean = true
) {
    val context = LocalContext.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            detail.ipv4?.let { v4 ->
                EgressStackRow(
                    badge = stringResource(R.string.egress_stack_v4),
                    stack = v4,
                    primaryColor = contentColor,
                    secondaryColor = secondaryColor
                )
            }
            detail.ipv6?.let { v6 ->
                EgressStackRow(
                    badge = stringResource(R.string.egress_stack_v6),
                    stack = v6,
                    primaryColor = contentColor,
                    secondaryColor = secondaryColor
                )
            }
            if (detail.hasLocalIpv6 && detail.ipv6 == null && detail.ipv4 != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StackBadgePill(
                        label = stringResource(R.string.egress_stack_v6),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        textColor = MaterialTheme.colorScheme.outline
                    )
                    Text(
                        text = stringResource(R.string.egress_ipv6_unreachable),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
        if (showCopyButton && !detail.isAllFailed && !detail.isHotspotInfo) {
            IconButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("MultiRoute Egress", detail.formatCopyText()))
                    Toast.makeText(context, context.getString(R.string.egress_copied), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_symbol_content_copy),
                    contentDescription = stringResource(R.string.egress_copy_cd),
                    modifier = Modifier.size(15.dp),
                    tint = secondaryColor
                )
            }
        }
    }
}

@Composable
private fun EgressStackRow(
    badge: String,
    stack: EgressStackResult,
    primaryColor: Color,
    secondaryColor: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StackBadgePill(
                label = badge,
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                textColor = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                text = stack.ip,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                ),
                color = primaryColor,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${stack.latencyMs} ms",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.Medium
                ),
                color = secondaryColor
            )
        }
        val metaParts = buildList {
            val geo = stack.geoAndAsnSummary()
            if (geo.isNotEmpty()) add(geo)
            if (stack.serverName.isNotEmpty()) {
                if (stack.usedFallback) {
                    add(stringResource(R.string.egress_fallback_badge, stack.serverName))
                } else {
                    add(stack.serverName)
                }
            }
        }
        if (metaParts.isNotEmpty()) {
            Text(
                text = metaParts.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = secondaryColor,
                modifier = Modifier.padding(start = 28.dp)
            )
        }
    }
}

@Composable
private fun StackBadgePill(
    label: String,
    containerColor: Color,
    textColor: Color
) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = containerColor
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = textColor,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}
