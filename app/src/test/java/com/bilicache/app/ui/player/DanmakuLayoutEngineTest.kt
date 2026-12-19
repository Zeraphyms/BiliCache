package com.bilicache.app.ui.player

import com.bilicache.app.data.cache.DanmakuConfig
import com.bilicache.app.data.cache.DanmakuDensity
import com.bilicache.app.data.model.DanmakuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuLayoutEngineTest {

    @Test
    fun `computeMetrics uses independent portrait area and top margin and scales duration with speed`() {
        val cfg = DanmakuConfig(
            areaPercent = 60,
            portraitAreaPercent = 30,
            topMarginPercent = 0,
            portraitTopMarginPercent = 10,
            speedMultiplier = 1.5f
        )

        val landscape = DanmakuLayoutEngine.computeMetrics(1920f, 1080f, isPortraitFull = false, config = cfg)
        val portrait = DanmakuLayoutEngine.computeMetrics(1080f, 2400f, isPortraitFull = true, config = cfg)

        assertEquals(0f, landscape.areaTopPx, 0.5f)
        assertEquals(240f, portrait.areaTopPx, 0.5f)
        assertEquals(5000L, landscape.scrollDurationMs)
        assertEquals(5000L, portrait.scrollDurationMs)
        assertTrue(landscape.textSizePx in 22f..60f)
        assertTrue(portrait.textSizePx in 22f..60f)
    }

    @Test
    fun `antiOverlap drops crowded simultaneous danmakus instead of wrapping onto occupied lane`() {
        val simultaneous = (0 until 8).map { i ->
            DanmakuItem(timeMs = 1000L, mode = 1, fontSize = 25, colorRgb = 0xFFFFFF, text = "测试弹幕$i")
        }

        val noOverlap = DanmakuLaneScheduler.schedule(
            items = simultaneous,
            maxScrollLanes = 3,
            maxFixedLanes = 2,
            config = DanmakuConfig(antiOverlap = true)
        )
        assertEquals(3, noOverlap.size)
        assertEquals(setOf(0, 1, 2), noOverlap.map { it.lane }.toSet())

        val allowOverlap = DanmakuLaneScheduler.schedule(
            items = simultaneous,
            maxScrollLanes = 3,
            maxFixedLanes = 2,
            config = DanmakuConfig(antiOverlap = false)
        )
        assertEquals(8, allowOverlap.size)
    }

    @Test
    fun `scheduler filters disabled types and offline blocked keywords accurately`() {
        val items = listOf(
            DanmakuItem(timeMs = 1000L, mode = 1, fontSize = 25, colorRgb = 0xFFFFFF, text = "正常滚动"),
            DanmakuItem(timeMs = 1200L, mode = 5, fontSize = 25, colorRgb = 0xFF0000, text = "顶部提示"),
            DanmakuItem(timeMs = 1400L, mode = 4, fontSize = 25, colorRgb = 0x00FF00, text = "底部字幕"),
            DanmakuItem(timeMs = 1600L, mode = 1, fontSize = 25, colorRgb = 0xFFFFFF, text = "前方剧透注意"),
            DanmakuItem(timeMs = 1800L, mode = 1, fontSize = 25, colorRgb = 0xFFFFFF, text = "第一打卡!")
        )
        val cfg = DanmakuConfig(
            allowScroll = true,
            allowTop = false,
            allowBottom = false,
            blockedKeywords = "剧透，打卡 第一"
        )
        val out = DanmakuLaneScheduler.schedule(items, maxScrollLanes = 5, maxFixedLanes = 3, config = cfg)
        assertEquals(1, out.size)
        assertEquals("正常滚动", out.first().item.text)
    }

    @Test
    fun `density presets control line spacing and visible cap`() {
        assertTrue(DanmakuDensity.SPARSE.lineSpacing > DanmakuDensity.NORMAL.lineSpacing)
        assertTrue(DanmakuDensity.NORMAL.lineSpacing > DanmakuDensity.DENSE.lineSpacing)
        assertTrue(DanmakuDensity.DENSE.maxVisible > DanmakuDensity.NORMAL.maxVisible)
        assertTrue(DanmakuDensity.NORMAL.maxVisible > DanmakuDensity.SPARSE.maxVisible)
    }
}
