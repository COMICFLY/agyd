package io.github.comicfly.agyd.ui.glass

import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * Three-tier automatic glass rendering degradation levels.
 *
 * - HIGH (API 33+): Full AGSL glass and selective foreground Backdrop refraction
 *   (strictly limited to bottom input capsule / floating approval bar; never stacked with miuix-blur).
 * - MEDIUM (API 31–32): System RenderEffect blur + translucent specular border.
 * - LOW (Power-save or manual override): Solid translucent surface + hairline border, zero real-time blur.
 */
enum class GlassTier {
    HIGH,
    MEDIUM,
    LOW
}

enum class GlassTierOverride {
    AUTO,
    HIGH,
    MEDIUM,
    LOW
}

data class GlassRenderPolicy(
    val effectiveTier: GlassTier,
    val topBarProgressiveBlur: Boolean,
    val glassRefractionEnabled: Boolean
) {
    /** Only foreground capsules (input bar, approval bar) may use live Backdrop lens refraction. */
    val useBackdropRefraction: Boolean
        get() = effectiveTier == GlassTier.HIGH && glassRefractionEnabled

    /** Top bar progressive blur is toggled independently and never stacked with Backdrop refraction. */
    val useTopBarBlur: Boolean
        get() = effectiveTier != GlassTier.LOW && topBarProgressiveBlur

    /** Window-level `blurBehindRadius` used exclusively by the cross-app OverlayCapsuleService. */
    val useOverlayBlurBehind: Boolean
        get() = effectiveTier != GlassTier.LOW
}

object GlassTierResolver {

    /**
     * Pure JVM-testable degradation resolver.
     * Power-save auto-degradation always forces LOW when enabled.
     */
    fun resolve(
        sdkInt: Int,
        isPowerSaveMode: Boolean,
        powerSaveDegradeEnabled: Boolean,
        override: GlassTierOverride
    ): GlassTier {
        if (isPowerSaveMode && powerSaveDegradeEnabled) {
            return GlassTier.LOW
        }
        return when (override) {
            GlassTierOverride.LOW -> GlassTier.LOW
            GlassTierOverride.MEDIUM -> GlassTier.MEDIUM
            GlassTierOverride.HIGH -> if (sdkInt >= 33) GlassTier.HIGH else GlassTier.MEDIUM
            GlassTierOverride.AUTO -> when {
                sdkInt >= 33 -> GlassTier.HIGH
                sdkInt >= 31 -> GlassTier.MEDIUM
                else -> GlassTier.LOW
            }
        }
    }

    fun resolveForContext(
        context: Context,
        powerSaveDegradeEnabled: Boolean,
        override: GlassTierOverride,
        topBarProgressiveBlur: Boolean,
        glassRefractionEnabled: Boolean
    ): GlassRenderPolicy {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isPowerSave = pm?.isPowerSaveMode == true
        val tier = resolve(
            sdkInt = Build.VERSION.SDK_INT,
            isPowerSaveMode = isPowerSave,
            powerSaveDegradeEnabled = powerSaveDegradeEnabled,
            override = override
        )
        return GlassRenderPolicy(
            effectiveTier = tier,
            topBarProgressiveBlur = topBarProgressiveBlur,
            glassRefractionEnabled = glassRefractionEnabled
        )
    }
}
