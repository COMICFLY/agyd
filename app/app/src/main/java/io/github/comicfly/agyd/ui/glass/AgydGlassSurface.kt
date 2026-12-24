package io.github.comicfly.agyd.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Thin isolation layer over `Kyant0/AndroidLiquidGlass` (`backdrop`) and Miuix glass/blur surfaces.
 *
 * Hard constraints from AGENTS.md:
 * 1. NEVER stack two background blur layers in the same visual region.
 * 2. NEVER apply real-time refraction shaders to long list items or collapsible cards.
 * 3. Only foreground floating capsules (bottom input capsule, floating approval bar, corner buttons)
 *    opt into Backdrop.
 */
val LocalAgydBackdrop = compositionLocalOf<LayerBackdrop?> { null }
val LocalGlassPolicy = compositionLocalOf {
    GlassRenderPolicy(
        effectiveTier = GlassTier.LOW,
        topBarProgressiveBlur = false,
        glassRefractionEnabled = false
    )
}

@Composable
fun AgydBackdropHost(
    policy: GlassRenderPolicy,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(backdropModifier: Modifier) -> Unit
) {
    val needsBackdrop = policy.useBackdropRefraction || policy.useTopBarBlur
    val isDark = LocalAgydDarkTheme.current
    val canvasBg = MiuixTheme.colorScheme.background
    val backdrop = if (needsBackdrop) {
        rememberLayerBackdrop {
            drawRect(canvasBg)
            drawContent()
        }
    } else {
        null
    }

    // Subtle atmospheric canvas wash captured inside the backdrop layer so real-time glass
    // refraction has gentle tonal depth even before messages scroll underneath.
    val topGlow = if (isDark) Color(0xFF1D4ED8).copy(alpha = 0.14f) else Color(0xFF3B82F6).copy(alpha = 0.10f)
    val bottomGlow = if (isDark) Color(0xFF6366F1).copy(alpha = 0.12f) else Color(0xFF6366F1).copy(alpha = 0.08f)
    val canvasWashModifier = Modifier
        .background(canvasBg)
        .drawBehind {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(topGlow, Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.10f),
                    radius = size.minDimension * 0.95f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(bottomGlow, Color.Transparent),
                    center = Offset(size.width * 0.18f, size.height * 0.88f),
                    radius = size.minDimension * 0.90f
                )
            )
        }

    CompositionLocalProvider(
        LocalGlassPolicy provides policy,
        LocalAgydBackdrop provides backdrop
    ) {
        val bgModifier = if (backdrop != null) {
            Modifier
                .layerBackdrop(backdrop)
                .then(canvasWashModifier)
        } else {
            canvasWashModifier
        }
        Box(modifier = modifier.background(canvasBg)) {
            content(bgModifier)
        }
    }
}

/**
 * Foreground floating liquid-glass capsule (strictly for floating controls & bottom input capsule).
 *
 * - HIGH + refraction ON: Genuine `Kyant0/AndroidLiquidGlass` Backdrop (vibrancy + crisp low blur +
 *   3D lens refraction with depthEffect & chromaticAberration + native AGSL specular Highlight +
 *   native Shadow/InnerShadow + low-opacity surface tint via `onDrawSurface`).
 * - MEDIUM (API 31–32) or refraction OFF: clean frosted translucent surface with specular border.
 * - LOW (power-save / manual): solid translucent surface + crisp hairline border, zero offscreen blur.
 */
@Composable
fun AgydForegroundGlassCapsule(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(26.dp),
    accentTint: Color? = null,
    compact: Boolean = false,
    frostedPanel: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val policy = LocalGlassPolicy.current
    val backdrop = LocalAgydBackdrop.current
    val isDark = LocalAgydDarkTheme.current
    val surfaceColor = MiuixTheme.colorScheme.surface
    val outlineColor = MiuixTheme.colorScheme.outline

    val baseTint = accentTint ?: surfaceColor
    val topHighlight = if (isDark) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.85f)
    val bottomEdge = if (isDark) Color.White.copy(alpha = 0.06f) else outlineColor.copy(alpha = 0.45f)

    val glassModifier = when {
        policy.useBackdropRefraction && backdrop != null -> {
            // Keep surface tint genuinely translucent so backdrop refraction, vibrancy, and
            // specular rim highlights read as real optical glass rather than an opaque sticker.
            val surfaceTint = when {
                accentTint != null -> accentTint.copy(alpha = if (isDark) 0.22f else 0.16f)
                frostedPanel -> if (isDark) {
                    Color(0xFF141B26).copy(alpha = 0.48f)
                } else {
                    Color.White.copy(alpha = 0.42f)
                }
                isDark -> Color(0xFF1A2230).copy(alpha = 0.26f)
                else -> Color.White.copy(alpha = 0.20f)
            }
            val blurDp = when {
                frostedPanel -> 10.dp
                compact -> 1.5.dp
                else -> 2.5.dp
            }
            val lensHeightDp = when {
                frostedPanel -> 16.dp
                compact -> 7.dp
                else -> 14.dp
            }
            val lensAmountDp = when {
                frostedPanel -> 26.dp
                compact -> 16.dp
                else -> 28.dp
            }

            Modifier.drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    vibrancy()
                    blur(blurDp.toPx())
                    lens(
                        refractionHeight = lensHeightDp.toPx(),
                        refractionAmount = lensAmountDp.toPx(),
                        depthEffect = true,
                        chromaticAberration = !compact
                    )
                },
                highlight = {
                    if (isDark) {
                        Highlight(
                            width = 0.75.dp,
                            blurRadius = 1.dp,
                            alpha = 0.62f,
                            style = HighlightStyle.Default
                        )
                    } else {
                        Highlight.Default
                    }
                },
                shadow = {
                    Shadow(
                        radius = if (compact) 8.dp else 14.dp,
                        offset = DpOffset(0.dp, if (compact) 3.dp else 5.dp),
                        color = Color.Black.copy(alpha = if (isDark) 0.36f else 0.14f)
                    )
                },
                innerShadow = {
                    InnerShadow(
                        radius = if (compact) 4.dp else 7.dp,
                        offset = DpOffset(0.dp, 1.dp),
                        color = Color.White.copy(alpha = if (isDark) 0.14f else 0.42f)
                    )
                },
                onDrawSurface = {
                    drawRect(surfaceTint)
                }
            )
        }

        policy.effectiveTier == GlassTier.MEDIUM || policy.effectiveTier == GlassTier.HIGH -> {
            val fillAlpha = if (accentTint != null) 0.45f else if (isDark) 0.86f else 0.90f
            Modifier
                .shadow(
                    elevation = 6.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = 0.12f),
                    spotColor = Color.Black.copy(alpha = 0.12f)
                )
                .clip(shape)
                .background(baseTint.copy(alpha = fillAlpha), shape)
                .border(
                    width = 0.85.dp,
                    brush = Brush.verticalGradient(listOf(topHighlight, bottomEdge)),
                    shape = shape
                )
        }

        else -> {
            Modifier
                .clip(shape)
                .background(baseTint.copy(alpha = 0.97f), shape)
                .border(width = 0.75.dp, color = outlineColor.copy(alpha = 0.45f), shape = shape)
        }
    }

    Box(modifier = modifier.then(glassModifier), content = content)
}

/**
 * Top bar translucent/blurred surface controlled independently by `topBarProgressiveBlur`.
 * Uses a single blur pass (never stacked with lens refraction) and a crisp bottom hairline divider.
 */
@Composable
fun AgydTopBarGlassSurface(
    modifier: Modifier = Modifier,
    blurRadius: Dp = 18.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val policy = LocalGlassPolicy.current
    val backdrop = LocalAgydBackdrop.current
    val isDark = LocalAgydDarkTheme.current
    val bg = MiuixTheme.colorScheme.background
    val outline = MiuixTheme.colorScheme.outline

    val barModifier = if (policy.useTopBarBlur && backdrop != null) {
        Modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = { RectangleShape },
                effects = {
                    blur(blurRadius.toPx().coerceAtLeast(1f))
                },
                onDrawSurface = {
                    drawRect(bg.copy(alpha = if (isDark) 0.65f else 0.70f))
                }
            )
    } else {
        Modifier.background(bg.copy(alpha = 0.96f))
    }

    Box(modifier = modifier.then(barModifier)) {
        content()
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(0.5.dp)
                .background(outline.copy(alpha = if (isDark) 0.45f else 0.55f))
        )
    }
}
