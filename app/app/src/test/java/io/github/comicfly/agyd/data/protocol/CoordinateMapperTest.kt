package io.github.comicfly.agyd.data.protocol

import io.github.comicfly.agyd.data.runtime.RootRuntimeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinateMapperTest {

    @Test
    fun scaledToOriginalMaps486x1080BackTo1440x3200Accurately() {
        val (origX, origY) = CoordinateMapper.scaledToOriginal(
            scaledX = 243f,
            scaledY = 540f,
            scaledWidth = 486,
            scaledHeight = 1080,
            origWidth = 1440,
            origHeight = 3200
        )
        assertEquals(720, origX)
        assertEquals(1600, origY)
    }

    @Test
    fun originalToNormalizedAndBackToCanvasPreservesCenterPoint() {
        val norm = CoordinateMapper.originalToNormalized(
            origX = 720,
            origY = 1600,
            origWidth = 1440,
            origHeight = 3200
        )
        assertEquals(0.5f, norm.x, 0.001f)
        assertEquals(0.5f, norm.y, 0.001f)

        val canvas = CoordinateMapper.normalizedToCanvas(
            normX = norm.x,
            normY = norm.y,
            canvasWidth = 360f,
            canvasHeight = 800f
        )
        assertEquals(180f, canvas.x, 0.001f)
        assertEquals(400f, canvas.y, 0.001f)
    }

    @Test
    fun agyMinimumVersionCheckEnforces1_5_25() {
        assertTrue(RootRuntimeManager.isVersionAtLeast("1.5.25"))
        assertTrue(RootRuntimeManager.isVersionAtLeast("v1.5.26"))
        assertTrue(RootRuntimeManager.isVersionAtLeast("1.6.0"))
        assertTrue(RootRuntimeManager.isVersionAtLeast("2.0.0"))
        assertFalse(RootRuntimeManager.isVersionAtLeast("1.5.24"))
        assertFalse(RootRuntimeManager.isVersionAtLeast("1.4.99"))
        assertFalse(RootRuntimeManager.isVersionAtLeast(null))
    }
}
