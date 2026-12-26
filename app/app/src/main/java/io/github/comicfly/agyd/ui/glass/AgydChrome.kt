package io.github.comicfly.agyd.ui.glass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.comicfly.agyd.ui.theme.AgydColors
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared floating circular Liquid Glass icon button used across Chat, Settings, and Onboarding.
 */
@Composable
fun AgydFloatingGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    statusDotColor: Color? = null,
    icon: @Composable () -> Unit
) {
    Box(modifier = modifier) {
        AgydForegroundGlassCapsule(
            modifier = Modifier.size(44.dp),
            shape = CircleShape
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .clickable(onClick = onClick),
                contentAlignment = Alignment.Center
            ) {
                icon()
            }
        }
        if (statusDotColor != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(statusDotColor)
                    .border(1.5.dp, MiuixTheme.colorScheme.surface, CircleShape)
            )
        }
    }
}

/**
 * Borderless floating Liquid Glass header bar (optional back button + floating glass title pill)
 * for secondary pages (Settings, Onboarding), matching ChatScreen's no-top-bar Liquid Glass aesthetic.
 */
@Composable
fun AgydFloatingGlassHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (onBack != null) {
            AgydFloatingGlassIconButton(onClick = onBack) {
                BackArrowGlyph(color = MiuixTheme.colorScheme.onSurface)
            }
        }

        AgydForegroundGlassCapsule(
            shape = RoundedCornerShape(22.dp),
            compact = true
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
            )
        }

        if (trailing != null) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                trailing()
            }
        }
    }
}

/**
 * Unified elevated card surface (20.dp rounded + subtle 0.75.dp hairline border) without heavy
 * offscreen shaders, compliant with AGENTS.md list-item performance rules.
 */
@Composable
fun AgydSurfaceCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(MiuixTheme.colorScheme.surface.copy(alpha = if (isDark) 0.90f else 0.94f))
            .border(
                width = 0.75.dp,
                color = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.50f else 0.55f),
                shape = shape
            ),
        content = content
    )
}

/**
 * Unified dialog container matching AgydSurfaceCard with generous 24.dp rounding and 20.dp padding.
 */
@Composable
fun AgydDialogCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    AgydSurfaceCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 24.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
fun AgydSectionLabel(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.padding(start = 6.dp, top = 6.dp, bottom = 2.dp)
    )
}

/**
 * Unified luminous primary pill button matching the Liquid Glass visual language.
 */
@Composable
fun AgydPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 44.dp
) {
    val isDark = LocalAgydDarkTheme.current
    val shape = RoundedCornerShape(16.dp)
    val topColor = if (isDark) Color(0xFF4F8FF7) else Color(0xFF3B82F6)
    val bottomColor = if (isDark) Color(0xFF2563EB) else Color(0xFF1D4ED8)
    val bgBrush = Brush.verticalGradient(
        listOf(
            topColor.copy(alpha = if (enabled) 1f else 0.42f),
            bottomColor.copy(alpha = if (enabled) 1f else 0.42f)
        )
    )
    val rimBrush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (enabled) 0.34f else 0.12f),
            Color.White.copy(alpha = 0.04f)
        )
    )

    Box(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(bgBrush)
            .border(width = 0.75.dp, brush = rimBrush, shape = shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(alpha = if (enabled) 1f else 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Unified frosted/tinted secondary capsule button (supports optional destructive red tint).
 */
@Composable
fun AgydSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    height: Dp = 44.dp
) {
    val isDark = LocalAgydDarkTheme.current
    val shape = RoundedCornerShape(16.dp)
    val bgColor = when {
        destructive -> AgydColors.RiskCritical.copy(alpha = if (isDark) 0.18f else 0.11f)
        isDark -> MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.80f)
        else -> MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f)
    }
    val borderBrush = if (destructive) {
        Brush.verticalGradient(
            listOf(
                AgydColors.RiskCritical.copy(alpha = 0.42f),
                AgydColors.RiskCritical.copy(alpha = 0.20f)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.85f),
                MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.45f else 0.55f)
            )
        )
    }
    val labelColor = when {
        destructive -> AgydColors.RiskCritical
        else -> MiuixTheme.colorScheme.onSurface
    }

    Box(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(bgColor.copy(alpha = if (enabled) bgColor.alpha else bgColor.alpha * 0.5f))
            .border(width = 0.75.dp, brush = borderBrush, shape = shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = labelColor.copy(alpha = if (enabled) 1f else 0.45f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Unified rounded hairline input field with focus-aware accent ring (replaces bulky Miuix TextField).
 */
@Composable
fun AgydInputField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 4,
    visualTransformation: VisualTransformation = VisualTransformation.None
) {
    val isDark = LocalAgydDarkTheme.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val fill = if (isDark) {
        MiuixTheme.colorScheme.surfaceContainer.copy(alpha = if (focused) 0.92f else 0.74f)
    } else {
        MiuixTheme.colorScheme.surfaceContainer.copy(alpha = if (focused) 1f else 0.86f)
    }
    val borderColor = if (focused) {
        MiuixTheme.colorScheme.primary
    } else {
        MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.50f else 0.60f)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (focused) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(fill)
                .border(width = if (focused) 1.25.dp else 0.75.dp, color = borderColor, shape = shape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty() && !placeholder.isNullOrBlank()) {
                Text(
                    text = placeholder,
                    fontSize = 14.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.65f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                maxLines = maxLines,
                visualTransformation = visualTransformation,
                textStyle = TextStyle(
                    color = MiuixTheme.colorScheme.onSurface,
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp
                ),
                cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
            )
        }
    }
}

@Composable
fun BackArrowGlyph(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = 2.1.dp.toPx()
        val cy = size.height / 2f
        val chevron = Path().apply {
            moveTo(size.width * 0.62f, size.height * 0.20f)
            lineTo(size.width * 0.28f, cy)
            lineTo(size.width * 0.62f, size.height * 0.80f)
        }
        drawPath(
            path = chevron,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
fun MenuIconGlyph(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = 2.dp.toPx()
        val y1 = size.height * 0.24f
        val y2 = size.height * 0.50f
        val y3 = size.height * 0.76f
        drawLine(color, Offset(size.width * 0.14f, y1), Offset(size.width * 0.86f, y1), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width * 0.14f, y2), Offset(size.width * 0.86f, y2), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width * 0.14f, y3), Offset(size.width * 0.68f, y3), stroke, StrokeCap.Round)
    }
}

@Composable
fun SettingsIconGlyph(color: Color) {
    Canvas(modifier = Modifier.size(19.dp)) {
        val stroke = 1.9.dp.toPx()
        val center = Offset(size.width / 2f, size.height / 2f)
        val innerR = size.minDimension * 0.16f
        val ringR = size.minDimension * 0.34f
        val toothOuterR = size.minDimension * 0.46f
        drawCircle(color = color, radius = innerR, center = center, style = Stroke(width = stroke))
        drawCircle(color = color, radius = ringR, center = center, style = Stroke(width = stroke))
        for (i in 0 until 8) {
            val angle = Math.toRadians(i * 45.0)
            val start = Offset(
                center.x + (ringR * cos(angle)).toFloat(),
                center.y + (ringR * sin(angle)).toFloat()
            )
            val end = Offset(
                center.x + (toothOuterR * cos(angle)).toFloat(),
                center.y + (toothOuterR * sin(angle)).toFloat()
            )
            drawLine(color, start, end, stroke, StrokeCap.Round)
        }
    }
}

@Composable
fun SendArrowGlyph(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = 2.2.dp.toPx()
        val cx = size.width / 2f
        drawLine(
            color = color,
            start = Offset(cx, size.height * 0.80f),
            end = Offset(cx, size.height * 0.22f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        val head = Path().apply {
            moveTo(size.width * 0.24f, size.height * 0.46f)
            lineTo(cx, size.height * 0.20f)
            lineTo(size.width * 0.76f, size.height * 0.46f)
        }
        drawPath(
            path = head,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
fun AttachIconGlyph(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = 2.dp.toPx()
        val cx = size.width / 2f
        val cy = size.height / 2f
        drawLine(
            color = color,
            start = Offset(cx, size.height * 0.20f),
            end = Offset(cx, size.height * 0.80f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(size.width * 0.20f, cy),
            end = Offset(size.width * 0.80f, cy),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun WorkspacePanelGlyph(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = 1.85.dp.toPx()
        val inset = stroke / 2f
        val w = size.width - stroke
        val h = size.height - stroke
        drawRoundRect(
            color = color,
            topLeft = Offset(inset, inset + h * 0.06f),
            size = Size(w, h * 0.88f),
            cornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx()),
            style = Stroke(width = stroke)
        )
        // Right split panel divider
        val divX = inset + w * 0.58f
        drawLine(
            color = color,
            start = Offset(divX, inset + h * 0.08f),
            end = Offset(divX, inset + h * 0.92f),
            strokeWidth = stroke
        )
        // Two short lines inside left area representing files / terminal
        drawLine(
            color = color,
            start = Offset(inset + w * 0.16f, size.height * 0.38f),
            end = Offset(inset + w * 0.44f, size.height * 0.38f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(inset + w * 0.16f, size.height * 0.62f),
            end = Offset(inset + w * 0.38f, size.height * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}

/**
 * Brand-accurate vector icon for model families:
 * - Claude: warm terracotta/coral radial starburst (#D97757)
 * - Gemini: curved 4-point sparkle with blue-violet gradient
 * - Orchestrator: multi-node constellation diamond
 */
@Composable
fun ModelBrandIcon(
    modelIdOrName: String,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier
) {
    val lower = modelIdOrName.lowercase()
    when {
        lower.contains("claude") || lower.contains("opus") || lower.contains("sonnet") || lower.contains("haiku") -> {
            // Claude starburst mark (#D97757)
            val coral = Color(0xFFD97757)
            Canvas(modifier = modifier.size(size)) {
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f
                val rLong = this.size.minDimension * 0.45f
                val rShort = this.size.minDimension * 0.31f
                val stroke = (this.size.minDimension * 0.12f).coerceAtLeast(1.4f)
                val rays = 10
                for (i in 0 until rays) {
                    val angle = Math.toRadians(i * (360.0 / rays) - 90.0)
                    val r = if (i % 2 == 0) rLong else rShort
                    val startX = cx + (this.size.minDimension * 0.08f * cos(angle)).toFloat()
                    val startY = cy + (this.size.minDimension * 0.08f * sin(angle)).toFloat()
                    val endX = cx + (r * cos(angle)).toFloat()
                    val endY = cy + (r * sin(angle)).toFloat()
                    drawLine(
                        color = coral,
                        start = Offset(startX, startY),
                        end = Offset(endX, endY),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
                drawCircle(
                    color = coral,
                    radius = this.size.minDimension * 0.11f,
                    center = Offset(cx, cy)
                )
            }
        }

        lower.contains("orchestrator") -> {
            val cyan = Color(0xFF06B6D4)
            val indigo = Color(0xFF6366F1)
            Canvas(modifier = modifier.size(size)) {
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f
                val r = this.size.minDimension * 0.36f
                val stroke = (this.size.minDimension * 0.10f).coerceAtLeast(1.2f)
                val pTop = Offset(cx, cy - r)
                val pLeft = Offset(cx - r * 0.88f, cy + r * 0.56f)
                val pRight = Offset(cx + r * 0.88f, cy + r * 0.56f)
                val brush = Brush.linearGradient(listOf(cyan, indigo))
                drawLine(brush, pTop, pLeft, stroke, StrokeCap.Round)
                drawLine(brush, pTop, pRight, stroke, StrokeCap.Round)
                drawLine(brush, pLeft, pRight, stroke, StrokeCap.Round)
                val nodeR = this.size.minDimension * 0.13f
                drawCircle(cyan, nodeR, pTop)
                drawCircle(indigo, nodeR, pLeft)
                drawCircle(indigo, nodeR, pRight)
            }
        }

        else -> {
            // Gemini 4-point curved sparkle
            val geminiBrush = Brush.linearGradient(
                listOf(Color(0xFF4285F4), Color(0xFF7C3AED), Color(0xFFEC4899))
            )
            Canvas(modifier = modifier.size(size)) {
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f
                val r = this.size.minDimension * 0.46f
                val path = Path().apply {
                    moveTo(cx, cy - r)
                    quadraticTo(cx, cy, cx + r, cy)
                    quadraticTo(cx, cy, cx, cy + r)
                    quadraticTo(cx, cy, cx - r, cy)
                    quadraticTo(cx, cy, cx, cy - r)
                    close()
                }
                drawPath(path = path, brush = geminiBrush)
            }
        }
    }
}
