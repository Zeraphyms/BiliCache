package com.bilicache.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTransformHelperTest {

    @Test
    fun `normalizeAngleDeg wraps values cleanly into minus-180 to 180`() {
        assertEquals(0f, VideoTransformHelper.normalizeAngleDeg(360f), 0.01f)
        assertEquals(0f, VideoTransformHelper.normalizeAngleDeg(-360f), 0.01f)
        assertEquals(90f, VideoTransformHelper.normalizeAngleDeg(450f), 0.01f)
        assertEquals(-90f, VideoTransformHelper.normalizeAngleDeg(270f), 0.01f)
        assertEquals(180f, VideoTransformHelper.normalizeAngleDeg(-180f), 0.01f)
        assertEquals(-170f, VideoTransformHelper.normalizeAngleDeg(190f), 0.01f)
    }

    @Test
    fun `snapCardinalAngleDeg magnetically snaps near right angles and releases beyond threshold`() {
        assertEquals(0f to true, VideoTransformHelper.snapCardinalAngleDeg(4f))
        assertEquals(90f to true, VideoTransformHelper.snapCardinalAngleDeg(85.5f))
        assertEquals(-90f to true, VideoTransformHelper.snapCardinalAngleDeg(-94f))
        assertEquals(180f to true, VideoTransformHelper.snapCardinalAngleDeg(-176f))

        val (freeAngle, snapped) = VideoTransformHelper.snapCardinalAngleDeg(22f)
        assertFalse(snapped)
        assertEquals(22f, freeAngle, 0.01f)
    }

    @Test
    fun `applyDelta clamps scale, lets continuous rotation break past cardinals, and clamps pan`() {
        val zoomed = VideoTransformHelper.applyDelta(
            current = VideoTransformState(),
            zoomChange = 10f,
            panChangeX = 5000f,
            panChangeY = -5000f,
            rotationChangeDeg = 0f,
            containerWidthPx = 1000f,
            containerHeightPx = 1000f
        )
        assertEquals(VideoTransformHelper.MAX_SCALE, zoomed.scale, 0.001f)
        assertEquals(1950f, zoomed.offsetX, 0.5f)
        assertEquals(-1950f, zoomed.offsetY, 0.5f)

        val shrunk = VideoTransformHelper.applyDelta(
            current = VideoTransformState(),
            zoomChange = 0.1f,
            panChangeX = 300f,
            panChangeY = 300f,
            rotationChangeDeg = 0f,
            containerWidthPx = 1000f,
            containerHeightPx = 1000f
        )
        assertEquals(VideoTransformHelper.MIN_SCALE, shrunk.scale, 0.001f)
        assertEquals(0f, shrunk.offsetX, 0.01f)
        assertEquals(0f, shrunk.offsetY, 0.01f)

        // Small twists break past 0° smoothly instead of sticking permanently
        var rot = VideoTransformState()
        repeat(4) {
            rot = VideoTransformHelper.applyDelta(rot, 1f, 0f, 0f, 3f, 1000f, 1000f)
        }
        assertEquals(12f, rot.rawRotationDeg, 0.01f)
        assertEquals(12f, rot.effectiveRotationDeg, 0.01f)
    }

    @Test
    fun `isModified and formatHud reflect zoom and rotation accurately`() {
        assertFalse(VideoTransformState().isModified)

        val scaledOnly = VideoTransformState(scale = 1.5f)
        assertTrue(scaledOnly.isModified)
        assertEquals("150%", VideoTransformHelper.formatHud(scaledOnly))

        val rotatedOnly = VideoTransformState(scale = 1f, rawRotationDeg = 88f)
        assertTrue(rotatedOnly.isModified)
        assertEquals("旋转 90°", VideoTransformHelper.formatHud(rotatedOnly))

        val both = VideoTransformState(scale = 2.0f, rawRotationDeg = -92f)
        assertEquals("200% · -90°", VideoTransformHelper.formatHud(both))
    }
}
