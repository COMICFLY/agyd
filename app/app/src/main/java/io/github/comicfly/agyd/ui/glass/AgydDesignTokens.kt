package io.github.comicfly.agyd.ui.glass

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Three-layer design tokens for agyd's Liquid Glass + Miuix UI (Operate mode:
 * precision, scanability, consistent rhythm, and accessible touch targets).
 */
object AgydSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
}

object AgydRadius {
    val badge = 6.dp
    val chip = 8.dp
    val control = 10.dp
    val row = 12.dp
    val card = 14.dp
    val sheet = 18.dp
    val pill = 22.dp
}

object AgydTouchTarget {
    /** Minimum accessible tap target for primary/icon controls. */
    val min = 44.dp
    /** Compact tap target for dense secondary chips/badges. */
    val compact = 36.dp
}

object AgydTypeScale {
    val micro = 10.5.sp
    val caption = 11.5.sp
    val label = 12.sp
    val body = 13.5.sp
    val subtitle = 14.5.sp
    val title = 16.sp
}
