package com.bilicache.app.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class DanmakuParserTest {

    private val sampleXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <i>
          <d p="12.500,1,25,16777215,1700000000,0,abc,1">前方高能 &amp; 核能</d>
          <d p="3.200,5,25,16711680,1700000001,0,def,2">顶部红字</d>
          <d p="8.000,4,25,65280,1700000002,0,ghi,3">底部绿字 &lt;3</d>
        </i>
    """.trimIndent()

    @Test
    fun `parses plain xml and sorts by timeMs`() {
        val list = DanmakuParser.parseXml(sampleXml)
        assertEquals(3, list.size)
        assertEquals(3_200L, list[0].timeMs)
        assertEquals(5, list[0].mode)
        assertEquals(0xFF0000, list[0].colorRgb)
        assertEquals("顶部红字", list[0].text)

        assertEquals(8_000L, list[1].timeMs)
        assertEquals("底部绿字 <3", list[1].text)

        assertEquals(12_500L, list[2].timeMs)
        assertEquals("前方高能 & 核能", list[2].text)
    }

    @Test
    fun `decompresses raw deflate danmaku stream`() {
        val rawBytes = sampleXml.toByteArray(Charsets.UTF_8)
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        deflater.setInput(rawBytes)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        deflater.end()

        val decoded = DanmakuParser.decodeBytes(out.toByteArray())
        val list = DanmakuParser.parseXml(decoded)
        assertEquals(3, list.size)
    }

    @Test
    fun `lane scheduler assigns distinct non-overlapping lanes for simultaneous danmakus`() {
        val simultaneous = (0 until 5).map { idx ->
            com.bilicache.app.data.model.DanmakuItem(
                timeMs = 1_000L + idx * 50L,
                mode = 1,
                fontSize = 25,
                colorRgb = 0xFFFFFF,
                text = "弹幕测试 $idx"
            )
        }
        val scheduled = com.bilicache.app.ui.player.DanmakuLaneScheduler.schedule(simultaneous)
        assertEquals(5, scheduled.size)
        assertEquals(5, scheduled.map { it.lane }.toSet().size)
    }
}
