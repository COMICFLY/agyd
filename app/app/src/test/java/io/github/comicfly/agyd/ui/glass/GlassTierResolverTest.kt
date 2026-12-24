package io.github.comicfly.agyd.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassTierResolverTest {

    @Test
    fun autoModeResolvesHighOnApi33PlusAndMediumOnApi31To32() {
        assertEquals(
            GlassTier.HIGH,
            GlassTierResolver.resolve(
                sdkInt = 36,
                isPowerSaveMode = false,
                powerSaveDegradeEnabled = true,
                override = GlassTierOverride.AUTO
            )
        )
        assertEquals(
            GlassTier.HIGH,
            GlassTierResolver.resolve(
                sdkInt = 33,
                isPowerSaveMode = false,
                powerSaveDegradeEnabled = true,
                override = GlassTierOverride.AUTO
            )
        )
        assertEquals(
            GlassTier.MEDIUM,
            GlassTierResolver.resolve(
                sdkInt = 32,
                isPowerSaveMode = false,
                powerSaveDegradeEnabled = true,
                override = GlassTierOverride.AUTO
            )
        )
        assertEquals(
            GlassTier.MEDIUM,
            GlassTierResolver.resolve(
                sdkInt = 31,
                isPowerSaveMode = false,
                powerSaveDegradeEnabled = true,
                override = GlassTierOverride.AUTO
            )
        )
    }

    @Test
    fun powerSaveModeForcesLowWhenAutoDegradeEnabled() {
        assertEquals(
            GlassTier.LOW,
            GlassTierResolver.resolve(
                sdkInt = 36,
                isPowerSaveMode = true,
                powerSaveDegradeEnabled = true,
                override = GlassTierOverride.HIGH
            )
        )
        assertEquals(
            GlassTier.HIGH,
            GlassTierResolver.resolve(
                sdkInt = 36,
                isPowerSaveMode = true,
                powerSaveDegradeEnabled = false,
                override = GlassTierOverride.AUTO
            )
        )
    }

    @Test
    fun manualHighCapsAtMediumOnApi31AndIndependentTogglesWork() {
        assertEquals(
            GlassTier.MEDIUM,
            GlassTierResolver.resolve(
                sdkInt = 31,
                isPowerSaveMode = false,
                powerSaveDegradeEnabled = true,
                override = GlassTierOverride.HIGH
            )
        )

        val highBlurOnly = GlassRenderPolicy(
            effectiveTier = GlassTier.HIGH,
            topBarProgressiveBlur = true,
            glassRefractionEnabled = false
        )
        assertTrue(highBlurOnly.useTopBarBlur)
        assertFalse(highBlurOnly.useBackdropRefraction)

        val lowPolicy = GlassRenderPolicy(
            effectiveTier = GlassTier.LOW,
            topBarProgressiveBlur = true,
            glassRefractionEnabled = true
        )
        assertFalse(lowPolicy.useTopBarBlur)
        assertFalse(lowPolicy.useBackdropRefraction)
        assertFalse(lowPolicy.useOverlayBlurBehind)
    }
}
