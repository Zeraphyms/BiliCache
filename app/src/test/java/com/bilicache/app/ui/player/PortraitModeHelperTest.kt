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

    @Test
    fun `mergeSessionPlaylistOrder freezes swipe queue order even when Room reorders by updatedAt`() {
        val initial = PortraitModeHelper.mergeSessionPlaylistOrder(emptyList(), listOf("A", "B", "C"))
        assertEquals(listOf("A", "B", "C"), initial)

        // Simulate Room re-emitting [B, A, C] after saving B's position during swipe
        val afterReorder = PortraitModeHelper.mergeSessionPlaylistOrder(initial, listOf("B", "A", "C"))
        assertEquals(listOf("A", "B", "C"), afterReorder)

        // Deleted video removed, newly cached video D appended without shuffling existing order
        val afterDeleteAndAdd = PortraitModeHelper.mergeSessionPlaylistOrder(afterReorder, listOf("D", "C", "A"))
        assertEquals(listOf("A", "C", "D"), afterDeleteAndAdd)
    }

    @Test
    fun `classifyPortraitDrag uses cumulative displacement and wider 70 percent swipe zone`() {
        // Still under touch slop -> undecided
        assertEquals(
            0,
            PortraitModeHelper.classifyPortraitDrag(totalDx = 2f, totalDy = 4f, touchSlopPx = 12f, startXFrac = 0.5f, canSwipeLibrary = true)
        )
        // Cumulative slow 120Hz vertical drag (many small frames summing past slop) -> swipe video (4), NOT frozen!
        assertEquals(
            4,
            PortraitModeHelper.classifyPortraitDrag(totalDx = 3f, totalDy = -18f, touchSlopPx = 12f, startXFrac = 0.78f, canSwipeLibrary = true)
        )
        // Outer 15% left -> brightness (2), outer 15% right -> volume (3)
        assertEquals(
            2,
            PortraitModeHelper.classifyPortraitDrag(totalDx = 0f, totalDy = -24f, touchSlopPx = 12f, startXFrac = 0.10f, canSwipeLibrary = true)
        )
        assertEquals(
            3,
            PortraitModeHelper.classifyPortraitDrag(totalDx = 0f, totalDy = -24f, touchSlopPx = 12f, startXFrac = 0.90f, canSwipeLibrary = true)
        )
        // Single video fallback splits 50/50 between brightness and volume
        assertEquals(
            3,
            PortraitModeHelper.classifyPortraitDrag(totalDx = 0f, totalDy = -24f, touchSlopPx = 12f, startXFrac = 0.65f, canSwipeLibrary = false)
        )
        // Clearly horizontal drag -> seek (1)
        assertEquals(
            1,
            PortraitModeHelper.classifyPortraitDrag(totalDx = 30f, totalDy = -6f, touchSlopPx = 12f, startXFrac = 0.5f, canSwipeLibrary = true)
        )
    }

    @Test
    fun `classifyDoubleTapZone keeps blue-line outer zones for seeking and center for controls`() {
        assertEquals(PortraitDoubleTapZone.LEFT, PortraitModeHelper.classifyDoubleTapZone(0f))
        assertEquals(PortraitDoubleTapZone.LEFT, PortraitModeHelper.classifyDoubleTapZone(0.149f))
        assertEquals(PortraitDoubleTapZone.CENTER, PortraitModeHelper.classifyDoubleTapZone(0.15f))
        assertEquals(PortraitDoubleTapZone.CENTER, PortraitModeHelper.classifyDoubleTapZone(0.5f))
        assertEquals(PortraitDoubleTapZone.CENTER, PortraitModeHelper.classifyDoubleTapZone(0.85f))
        assertEquals(PortraitDoubleTapZone.RIGHT, PortraitModeHelper.classifyDoubleTapZone(0.851f))
        assertEquals(PortraitDoubleTapZone.RIGHT, PortraitModeHelper.classifyDoubleTapZone(1f))
    }

    @Test
    fun `long press speed is enabled only in the existing outer side zones`() {
        assertTrue(PortraitModeHelper.isLongPressSpeedZone(0f))
        assertTrue(PortraitModeHelper.isLongPressSpeedZone(0.149f))
        assertFalse(PortraitModeHelper.isLongPressSpeedZone(0.15f))
        assertFalse(PortraitModeHelper.isLongPressSpeedZone(0.5f))
        assertFalse(PortraitModeHelper.isLongPressSpeedZone(0.85f))
        assertTrue(PortraitModeHelper.isLongPressSpeedZone(0.851f))
        assertTrue(PortraitModeHelper.isLongPressSpeedZone(0.2f, sideBoundaryFraction = 0.28f))
        assertFalse(PortraitModeHelper.isLongPressSpeedZone(0.5f, sideBoundaryFraction = 0.28f))
    }

    @Test
    fun `center video swipe classification uses a lower touch slop`() {
        assertEquals(
            4,
            PortraitModeHelper.classifyPortraitDrag(
                totalDx = 0f,
                totalDy = 9f,
                touchSlopPx = 12f,
                startXFrac = 0.5f,
                canSwipeLibrary = true
            )
        )
    }

    @Test
    fun `resolveVerticalSwipeStep supports both distance threshold and quick short flicks`() {
        // Long drag UP -> next (+1)
        assertEquals(
            +1,
            PortraitModeHelper.resolveVerticalSwipeStep(
                totalDragY = -200f,
                durationMs = 450L,
                swipeThresholdPx = 168f,
                minFlickDistancePx = 78f,
                minFlickVelocityPxPerSec = 1260f
            )
        )
        // Short FAST flick DOWN -> prev (-1)
        assertEquals(
            -1,
            PortraitModeHelper.resolveVerticalSwipeStep(
                totalDragY = 100f,
                durationMs = 70L,
                swipeThresholdPx = 168f,
                minFlickDistancePx = 78f,
                minFlickVelocityPxPerSec = 1260f
            )
        )
        // Short SLOW drag -> cancel (0)
        assertEquals(
            0,
            PortraitModeHelper.resolveVerticalSwipeStep(
                totalDragY = -100f,
                durationMs = 400L,
                swipeThresholdPx = 168f,
                minFlickDistancePx = 78f,
                minFlickVelocityPxPerSec = 1260f
            )
        )

        // The player uses this fast short-flick path when the drag distance
        // is below the normal commit distance.
        assertEquals(
            +1,
            PortraitModeHelper.resolveVerticalSwipeStep(
                totalDragY = -60f,
                durationMs = 70L,
                swipeThresholdPx = 180f,
                minFlickDistancePx = 56f,
                minFlickVelocityPxPerSec = 800f
            )
        )
    }
}
