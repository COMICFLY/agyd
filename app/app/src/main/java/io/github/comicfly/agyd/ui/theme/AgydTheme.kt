package io.github.comicfly.agyd.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

val LocalAgydDarkTheme = compositionLocalOf { false }

object AgydColors {
    val StatusConnected = Color(0xFF16A34A)
    val StatusConnecting = Color(0xFFD97706)
    val StatusDisconnected = Color(0xFFDC2626)
    val RiskCritical = Color(0xFFDC2626)
    val RiskHigh = Color(0xFFD97706)
    val TapOverlayAccent = Color(0xFF38BDF8)
    val SwipeOverlayAccent = Color(0xFFF97316)

    // Refined readable palette accents
    val LightCanvas = Color(0xFFEEF2F6)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceContainer = Color(0xFFF8FAFC)
    val LightOutline = Color(0xFFCBD5E1)
    val LightPrimary = Color(0xFF2563EB)
    val LightInk = Color(0xFF0F172A)
    val LightInkSecondary = Color(0xFF475569)

    val DarkCanvas = Color(0xFF0D1117)
    val DarkSurface = Color(0xFF161B22)
    val DarkSurfaceContainer = Color(0xFF1F2631)
    val DarkOutline = Color(0xFF30363D)
    val DarkPrimary = Color(0xFF3B82F6)
    val DarkInk = Color(0xFFF0F6FC)
    val DarkInkSecondary = Color(0xFF94A3B8)
}

@Composable
fun AgydTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    val colors = if (darkTheme) {
        darkColorScheme().copy(
            primary = AgydColors.DarkPrimary,
            onPrimary = Color.White,
            background = AgydColors.DarkCanvas,
            onBackground = AgydColors.DarkInk,
            surface = AgydColors.DarkSurface,
            onSurface = AgydColors.DarkInk,
            surfaceContainer = AgydColors.DarkSurfaceContainer,
            onSurfaceVariantSummary = AgydColors.DarkInkSecondary,
            outline = AgydColors.DarkOutline
        )
    } else {
        lightColorScheme().copy(
            primary = AgydColors.LightPrimary,
            onPrimary = Color.White,
            background = AgydColors.LightCanvas,
            onBackground = AgydColors.LightInk,
            surface = AgydColors.LightSurface,
            onSurface = AgydColors.LightInk,
            surfaceContainer = AgydColors.LightSurfaceContainer,
            onSurfaceVariantSummary = AgydColors.LightInkSecondary,
            outline = AgydColors.LightOutline
        )
    }

    CompositionLocalProvider(LocalAgydDarkTheme provides darkTheme) {
        MiuixTheme(colors = colors, content = content)
    }
}
