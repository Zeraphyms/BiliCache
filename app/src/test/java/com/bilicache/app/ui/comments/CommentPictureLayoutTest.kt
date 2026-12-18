package com.bilicache.app.ui.comments

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentPictureLayoutTest {

    @Test
    fun `ultra tall long image stays strictly bounded and marks isLongImage`() {
        val box = computeSinglePictureBoxDp(widthPx = 800, heightPx = 6000)
        assertTrue(box.isLongImage)
        assertTrue(box.widthDp in 115f..200f)
        assertTrue(box.heightDp <= 210f)
    }

    @Test
    fun `ultra wide panorama stays strictly bounded`() {
        val box = computeSinglePictureBoxDp(widthPx = 5000, heightPx = 400)
        assertFalse(box.isLongImage)
        assertTrue(box.widthDp <= 200f)
        assertTrue(box.heightDp in 100f..200f)
    }

    @Test
    fun `missing dimensions fall back cleanly`() {
        val box = computeSinglePictureBoxDp(widthPx = 0, heightPx = 0)
        assertFalse(box.isLongImage)
        assertTrue(box.widthDp in 100f..200f)
        assertTrue(box.heightDp in 100f..210f)
    }
}
