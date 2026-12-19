package com.bilicache.app.ui.player

import com.bilicache.app.data.cache.PlaybackEndBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortraitModeHelperTest {

    @Test
    fun `isPortraitAspect detects vertical videos accurately and rejects invalid sizes`() {
        assertTrue(PortraitModeHelper.isPortraitAspect(1080, 1920))
        assertTrue(PortraitModeHelper.isPortraitAspect(720, 1280))
        assertFalse(PortraitModeHelper.isPortraitAspect(1920, 1080))
        assertFalse(PortraitModeHelper.isPortraitAspect(1080, 1080))
        assertFalse(PortraitModeHelper.isPortraitAspect(0, 1920))
        assertFalse(PortraitModeHelper.isPortraitAspect(1080, 0))
    }

    @Test
    fun `initialModeForVideo auto-enters PORTRAIT_FULL only when enabled and video is vertical`() {
        assertEquals(
            PlayerViewMode.PORTRAIT_FULL,
            PortraitModeHelper.initialModeForVideo(1080, 1920, autoVerticalEnabled = true)
        )
        assertEquals(
            PlayerViewMode.STANDARD,
            PortraitModeHelper.initialModeForVideo(1080, 1920, autoVerticalEnabled = false)
        )
        assertEquals(
            PlayerViewMode.STANDARD,
            PortraitModeHelper.initialModeForVideo(1920, 1080, autoVerticalEnabled = true)
        )
    }

    @Test
    fun `resolveNeighborBvid navigates cleanly within cached video list bounds`() {
        val list = listOf("BV1a", "BV1b", "BV1c")
        assertNull(PortraitModeHelper.resolveNeighborBvid(list, "BV1a", -1))
        assertEquals("BV1b", PortraitModeHelper.resolveNeighborBvid(list, "BV1a", +1))
        assertEquals("BV1a", PortraitModeHelper.resolveNeighborBvid(list, "BV1b", -1))
        assertEquals("BV1c", PortraitModeHelper.resolveNeighborBvid(list, "BV1b", +1))
        assertNull(PortraitModeHelper.resolveNeighborBvid(list, "BV1c", +1))
        assertNull(PortraitModeHelper.resolveNeighborBvid(listOf("BV1a"), "BV1a", +1))
        assertNull(PortraitModeHelper.resolveNeighborBvid(list, "BV_missing", +1))
    }

    @Test
    fun `formatSeekDeltaHud shows formatted timestamps and signed delta seconds`() {
        assertEquals(
            "01:30 / 05:00  (+15s)",
            PortraitModeHelper.formatSeekDeltaHud(targetMs = 90_000L, startMs = 75_000L, durationMs = 300_000L)
        )
        assertEquals(
            "00:45 / 05:00  (-10s)",
            PortraitModeHelper.formatSeekDeltaHud(targetMs = 45_000L, startMs = 55_000L, durationMs = 300_000L)
        )
        assertEquals(
            "05:00 / 05:00",
            PortraitModeHelper.formatSeekDeltaHud(targetMs = 320_000L, startMs = 300_000L, durationMs = 300_000L)
        )
    }

    @Test
    fun `shouldRestoreSavedPosition ignores positions near start or within last 3 seconds`() {
        assertFalse(PortraitModeHelper.shouldRestoreSavedPosition(savedPosMs = 2_000L, durationSec = 60))
        assertTrue(PortraitModeHelper.shouldRestoreSavedPosition(savedPosMs = 15_000L, durationSec = 60))
        assertFalse(PortraitModeHelper.shouldRestoreSavedPosition(savedPosMs = 58_000L, durationSec = 60))
        assertFalse(PortraitModeHelper.shouldRestoreSavedPosition(savedPosMs = 60_000L, durationSec = 60))
        // When metadata duration is unknown (0), still restore valid mid-video offsets
        assertTrue(PortraitModeHelper.shouldRestoreSavedPosition(savedPosMs = 12_000L, durationSec = 0))
    }

    @Test
    fun `resolveOnEndedAction maps loop, auto-next with bounds, and pause behaviors accurately`() {
        assertEquals(
            OnEndedAction.LOOP_CURRENT,
            PortraitModeHelper.resolveOnEndedAction(PlaybackEndBehavior.LOOP, hasNextVideo = true)
        )
        assertEquals(
            OnEndedAction.LOOP_CURRENT,
            PortraitModeHelper.resolveOnEndedAction(PlaybackEndBehavior.LOOP, hasNextVideo = false)
        )
        assertEquals(
            OnEndedAction.PLAY_NEXT,
            PortraitModeHelper.resolveOnEndedAction(PlaybackEndBehavior.AUTO_NEXT, hasNextVideo = true)
        )
        assertEquals(
            OnEndedAction.PAUSE_AT_END,
            PortraitModeHelper.resolveOnEndedAction(PlaybackEndBehavior.AUTO_NEXT, hasNextVideo = false)
        )
        assertEquals(
            OnEndedAction.PAUSE_AT_END,
            PortraitModeHelper.resolveOnEndedAction(PlaybackEndBehavior.PAUSE, hasNextVideo = true)
        )
    }
}
