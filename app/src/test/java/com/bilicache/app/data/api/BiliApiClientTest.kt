package com.bilicache.app.data.api

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BiliApiClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: BiliApiClient

    private val navResponseBody = """
        {
          "code": 0,
          "data": {
            "isLogin": true,
            "uname": "Tester",
            "mid": 12345,
            "wbi_img": {
              "img_url": "https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png",
              "sub_url": "https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"
            }
          }
        }
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val baseUrl = server.url("/").toString().trimEnd('/')
        client = BiliApiClient(
            httpClient = OkHttpClient(),
            cookieProvider = { "SESSDATA=test_sess; buvid3=test_b3; buvid4=test_b4" },
            cookieUpdater = { _, _ -> },
            apiBaseUrl = baseUrl,
            passportBaseUrl = baseUrl,
            commentBaseUrl = baseUrl,
            webBaseUrl = baseUrl
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `fetchMainComments parses replies top reply emotes pictures and cursor`() = runTest {
        server.enqueue(MockResponse().setBody(navResponseBody))
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "code": 0,
                  "data": {
                    "cursor": {
                      "all_count": 420,
                      "is_end": false,
                      "pagination_reply": { "next_offset": "{\"type\":1}" }
                    },
                    "upper": { "mid": 999 },
                    "top": {
                      "upper": {
                        "rpid": 1001,
                        "oid": 888,
                        "root": 0,
                        "parent": 0,
                        "rcount": 2,
                        "like": 999,
                        "ctime": 1700000000,
                        "member": {
                          "mid": "999",
                          "uname": "UP主本人",
                          "avatar": "http://i0.hdslb.com/face.jpg",
                          "level_info": { "current_level": 6 },
                          "is_senior_member": 1,
                          "vip": { "vipType": 2, "label": { "text": "年度大会员" } },
                          "pendant": { "image": "https://i0.hdslb.com/pendant.png" },
                          "fans_detail": { "medal_name": "铁粉", "level": 18, "medal_color": 16478873 }
                        },
                        "content": {
                          "message": "置顶评论 00:30 [doge]",
                          "emote": {
                            "[doge]": { "text": "[doge]", "url": "https://i0.hdslb.com/doge.png", "size": 1 }
                          },
                          "pictures": [
                            { "img_src": "https://i0.hdslb.com/pic1.jpg", "img_width": 800, "img_height": 600 }
                          ]
                        },
                        "reply_control": { "location": "IP属地：上海", "is_up_top": true },
                        "up_action": { "like": true, "reply": false }
                      }
                    },
                    "replies": []
                  }
                }
                """.trimIndent()
            )
        )

        val page = client.fetchMainComments(oid = 888L, mode = 3, nextOffset = "")
        assertEquals(420, page.allCount)
        assertEquals("{\"type\":1}", page.nextOffset)
        assertEquals(1, page.topReplies.size)

        val top = page.topReplies.first()
        assertEquals(1001L, top.rpid)
        assertTrue(top.isTop)
        assertTrue(top.isUpOwner)
        assertTrue(top.isUpLiked)
        assertEquals("https://i0.hdslb.com/face.jpg", top.avatarUrl)
        assertEquals("IP属地：上海", top.location)
        assertEquals("铁粉", top.fanMedalName)
        assertEquals(1, top.emotes.size)
        assertEquals(1, top.pictures.size)
    }

    @Test
    fun `getPlayUrl prefers AVC dash video stream at requested quality`() = runTest {
        server.enqueue(MockResponse().setBody(navResponseBody))
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "code": 0,
                  "data": {
                    "support_formats": [
                      { "quality": 80, "new_description": "1080P 高清", "display_desc": "1080P" },
                      { "quality": 64, "new_description": "720P 高清", "display_desc": "720P" }
                    ],
                    "dash": {
                      "video": [
                        { "id": 80, "codecid": 12, "baseUrl": "https://cdn.example/hevc_1080.m4s" },
                        { "id": 80, "codecid": 7, "baseUrl": "https://cdn.example/avc_1080.m4s" }
                      ],
                      "audio": [
                        { "id": 30216, "bandwidth": 64000, "baseUrl": "https://cdn.example/audio_low.m4s" },
                        { "id": 30280, "bandwidth": 192000, "baseUrl": "https://cdn.example/audio_high.m4s" }
                      ]
                    }
                  }
                }
                """.trimIndent()
            )
        )

        val stream = client.getPlayUrl(bvid = "BV1GJ411x7h7", cid = 123L, preferredQuality = 80)
        assertTrue(stream.isDash)
        assertEquals(80, stream.quality)
        assertEquals("1080P 高清", stream.qualityDesc)
        assertEquals("https://cdn.example/avc_1080.m4s", stream.videoUrl)
        assertEquals("https://cdn.example/audio_high.m4s", stream.audioUrl)
    }

    @Test
    fun `fetchSubReplies parses nested replies and page count`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "code": 0,
                  "data": {
                    "upper": { "mid": 777 },
                    "page": { "num": 1, "size": 20, "count": 42 },
                    "replies": [
                      {
                        "rpid": 2001,
                        "oid": 888,
                        "root": 1001,
                        "parent": 1001,
                        "rcount": 0,
                        "like": 15,
                        "ctime": 1700001000,
                        "member": {
                          "mid": "777",
                          "uname": "热心网友",
                          "avatar": "https://i0.hdslb.com/u2.jpg",
                          "level_info": { "current_level": 5 },
                          "vip": { "vipType": 0 }
                        },
                        "content": { "message": "楼中楼回复测试" },
                        "reply_control": { "location": "IP属地：北京" },
                        "up_action": { "like": false }
                      }
                    ]
                  }
                }
                """.trimIndent()
            )
        )

        val page = client.fetchSubReplies(oid = 888L, rootRpid = 1001L, page = 1, bvid = "BV1GJ411x7h7")
        assertEquals(42, page.totalCount)
        assertEquals(1, page.replies.size)
        assertEquals(2001L, page.replies.first().rpid)
        assertTrue(page.replies.first().isUpOwner)
        assertTrue(!page.isEmptySentinel)

        val recorded = server.takeRequest()
        assertTrue("Primary sub-reply URL should stay clean without unsigned web_location", !recorded.path.orEmpty().contains("web_location"))
        assertEquals(BiliApiClient.REFERER, recorded.getHeader("Referer"))
    }

    @Test
    fun `fetchSubReplies automatically falls back to WBI-signed request when plain endpoint returns -352`() = runTest {
        // 1. Plain request hits -352 risk check
        server.enqueue(MockResponse().setBody("""{"code": -352, "message": "风控校验失败"}"""))
        // 2. WBI nav key fetch
        server.enqueue(MockResponse().setBody(navResponseBody))
        // 3. WBI-signed sub-reply request succeeds
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "code": 0,
                  "data": {
                    "upper": { "mid": 777 },
                    "page": { "num": 1, "size": 20, "count": 5 },
                    "replies": [
                      {
                        "rpid": 3001, "oid": 888, "root": 1001, "parent": 1001,
                        "rcount": 0, "like": 9, "ctime": 1700001000,
                        "member": { "mid": "12", "uname": "WBI成功用户", "avatar": "https://i0.hdslb.com/u.jpg", "level_info": { "current_level": 4 }, "vip": { "vipType": 0 } },
                        "content": { "message": "WBI回退成功" },
                        "reply_control": {}, "up_action": {}
                      }
                    ]
                  }
                }
                """.trimIndent()
            )
        )

        val page = client.fetchSubReplies(oid = 888L, rootRpid = 1001L, page = 1, bvid = "BV1GJ411x7h7")
        assertEquals(5, page.totalCount)
        assertEquals(1, page.replies.size)
        assertEquals("WBI回退成功", page.replies.first().message)

        val req1 = server.takeRequest()
        val reqNav = server.takeRequest()
        val reqWbi = server.takeRequest()
        assertTrue(req1.path.orEmpty().startsWith("/x/v2/reply/reply"))
        assertTrue(reqNav.path.orEmpty().startsWith("/x/web-interface/nav"))
        assertTrue(reqWbi.path.orEmpty().contains("w_rid="))
        assertTrue(reqWbi.path.orEmpty().contains("web_location=333.788"))
        assertEquals("https://www.bilibili.com/video/BV1GJ411x7h7/", reqWbi.getHeader("Referer"))
    }

    @Test
    fun `fetchSubReplies detects empty sentinel page when pagination is auth-limited`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "code": 0,
                  "data": {
                    "upper": { "mid": 0 },
                    "page": { "num": 0, "size": 0, "count": 0 },
                    "replies": null
                  }
                }
                """.trimIndent()
            )
        )

        val page = client.fetchSubReplies(oid = 888L, rootRpid = 1001L, page = 2)
        assertTrue(page.isEmptySentinel)
        assertTrue(page.replies.isEmpty())
    }

    @Test
    fun `executeJson maps HTTP 429 and HTML 502 errors to BiliApiException`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setBody("Too Many Requests"))
        val ex429 = runCatching {
            client.fetchSubReplies(oid = 888L, rootRpid = 1001L, page = 1)
        }.exceptionOrNull()
        assertTrue(ex429 is BiliApiException)
        assertEquals(429, (ex429 as BiliApiException).code)

        server.enqueue(MockResponse().setResponseCode(502).setBody("<html>Bad Gateway</html>"))
        val ex502 = runCatching {
            client.fetchSubReplies(oid = 888L, rootRpid = 1001L, page = 1)
        }.exceptionOrNull()
        assertTrue(ex502 is BiliApiException)
        assertEquals(502, (ex502 as BiliApiException).code)
    }

    @Test
    fun `modern browser headers are sent on API requests`() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "code": 0,
                  "data": { "upper": { "mid": 0 }, "page": { "num": 1, "size": 20, "count": 0 }, "replies": [] }
                }
                """.trimIndent()
            )
        )
        client.fetchSubReplies(oid = 888L, rootRpid = 1001L, page = 1)
        val req = server.takeRequest()
        assertTrue(req.getHeader("User-Agent").orEmpty().contains("Chrome/134.0.0.0"))
        assertTrue(req.getHeader("sec-ch-ua").orEmpty().contains("134"))
        assertEquals("cors", req.getHeader("Sec-Fetch-Mode"))
        assertEquals("same-site", req.getHeader("Sec-Fetch-Site"))
    }

    @Test
    fun `HTTP 412 refreshes device fingerprint once and recovers when retry succeeds`() = runTest {
        var clearedCount = 0
        val cookieMap = linkedMapOf("SESSDATA" to "sess_keep", "buvid3" to "stale_b3", "buvid4" to "stale_b4")
        val baseUrl = server.url("/").toString().trimEnd('/')
        val retryClient = BiliApiClient(
            httpClient = OkHttpClient(),
            cookieProvider = { cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" } },
            cookieUpdater = { k, v -> cookieMap[k] = v },
            onClearDeviceFingerprint = {
                clearedCount++
                cookieMap.remove("buvid3")
                cookieMap.remove("buvid4")
            },
            apiBaseUrl = baseUrl,
            passportBaseUrl = baseUrl,
            commentBaseUrl = baseUrl,
            webBaseUrl = baseUrl,
            autoFpRefreshCooldownMs = 0L
        )

        // 1. Initial sub-reply call returns 412
        server.enqueue(MockResponse().setResponseCode(412).setBody("Precondition Failed"))
        // 2. Homepage warmup returns Set-Cookie with b_nut
        server.enqueue(MockResponse().setBody("<html>ok</html>").addHeader("Set-Cookie", "b_nut=1700000000; Path=/"))
        // 3. SPI endpoint returns fresh buvid3/buvid4
        server.enqueue(MockResponse().setBody("""{"code":0,"data":{"b_3":"fresh_b3","b_4":"fresh_b4"}}"""))
        // 4. Retried sub-reply call succeeds
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "code": 0,
                  "data": { "upper": { "mid": 0 }, "page": { "num": 1, "size": 20, "count": 1 }, "replies": [] }
                }
                """.trimIndent()
            )
        )

        val page = retryClient.fetchSubReplies(oid = 888L, rootRpid = 1001L, page = 1)
        assertEquals(1, page.totalCount)
        assertEquals(1, clearedCount)
        assertEquals("sess_keep", cookieMap["SESSDATA"])
        assertEquals("fresh_b3", cookieMap["buvid3"])
        assertEquals("fresh_b4", cookieMap["buvid4"])
    }

    @Test
    fun `persistent HTTP 412 reports exact endpoint and IP guidance`() = runTest {
        val baseUrl = server.url("/").toString().trimEnd('/')
        val retryClient = BiliApiClient(
            httpClient = OkHttpClient(),
            cookieProvider = { "SESSDATA=s; buvid3=b3; buvid4=b4" },
            cookieUpdater = { _, _ -> },
            onClearDeviceFingerprint = {},
            apiBaseUrl = baseUrl,
            passportBaseUrl = baseUrl,
            commentBaseUrl = baseUrl,
            webBaseUrl = baseUrl,
            autoFpRefreshCooldownMs = 60_000L
        )
        // Initial 412 -> warmup home -> spi -> retry 412 -> wbi nav fallback 412
        repeat(5) {
            server.enqueue(MockResponse().setResponseCode(412).setBody("Blocked"))
        }

        val ex = runCatching {
            retryClient.fetchSubReplies(oid = 888L, rootRpid = 1001L, page = 1)
        }.exceptionOrNull()
        assertTrue(ex is BiliApiException)
        val biliEx = ex as BiliApiException
        assertEquals(412, biliEx.code)
        assertTrue("Message should name sub-reply endpoint: ${biliEx.message}", biliEx.message.orEmpty().contains("楼中楼回复"))
        assertTrue("Message should mention IP/network guidance: ${biliEx.message}", biliEx.message.orEmpty().contains("IP"))
    }
}
