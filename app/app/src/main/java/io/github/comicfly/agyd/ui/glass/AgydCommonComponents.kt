package io.github.comicfly.agyd.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Unified compact segmented tab bar used across sidebar drawer tabs (活跃/归档)
 * and inspector/dialog panels (文件/Agent/终端). Avoids heavy blur/refraction
 * so it stays fast and legible on all glass tiers.
 */
@Composable
fun AgydSegmentedTabBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AgydRadius.row))
            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.56f))
            .border(
                0.75.dp,
                MiuixTheme.colorScheme.outline.copy(alpha = 0.32f),
                RoundedCornerShape(AgydRadius.row)
            )
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(AgydSpacing.xs)
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (active) MiuixTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else Color.Transparent
                    )
                    .clickable { onSelect(index) }
                    .padding(horizontal = AgydSpacing.xs, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = AgydTypeScale.label,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) MiuixTheme.colorScheme.primary
                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Compact monospace or semantic status/count badge chip.
 */
@Composable
fun AgydCountBadge(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.07f),
    contentColor: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.85f)
) {
    Text(
        text = text,
        fontSize = AgydTypeScale.micro,
        fontFamily = FontFamily.Monospace,
        color = contentColor,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(AgydRadius.badge))
            .background(containerColor)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
}

/**
 * Consistent subtle bordered empty-state container used in drawers, inspectors, and lists.
 */
@Composable
fun AgydEmptyStateCard(
    message: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AgydRadius.card))
            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.48f))
            .border(
                0.75.dp,
                MiuixTheme.colorScheme.outline.copy(alpha = 0.35f),
                RoundedCornerShape(AgydRadius.card)
            )
            .padding(14.dp)
    ) {
        Text(
            text = message,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
    }
}

/**
 * Standard dialog/sheet header with title, optional monospace/caption subtitle,
 * and optional trailing action slot.
 */
@Composable
fun AgydSectionDialogHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    monospaceSubtitle: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AgydSpacing.sm)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(AgydSpacing.xxs)
        ) {
            Text(
                text = title,
                fontSize = AgydTypeScale.title,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = AgydTypeScale.caption,
                    fontFamily = if (monospaceSubtitle) FontFamily.Monospace else FontFamily.Default,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing?.invoke()
    }
}
