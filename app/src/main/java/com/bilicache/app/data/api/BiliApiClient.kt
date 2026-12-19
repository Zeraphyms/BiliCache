package com.bilicache.app.data.api

import com.bilicache.app.data.model.BiliUserInfo
import com.bilicache.app.data.model.CommentEmote
import com.bilicache.app.data.model.CommentMainPage
import com.bilicache.app.data.model.CommentPicture
import com.bilicache.app.data.model.PlayStreamInfo
import com.bilicache.app.data.model.QrCodeSession
import com.bilicache.app.data.model.QrPollResult
import com.bilicache.app.data.model.QrPollState
import com.bilicache.app.data.model.RemoteComment
import com.bilicache.app.data.model.RemoteVideoInfo
import com.bilicache.app.data.model.RemoteVideoPage
import com.bilicache.app.data.model.SearchVideoItem
import com.bilicache.app.data.model.SubReplyPage
import com.bilicache.app.data.model.VideoQualityOption
import com.bilicache.app.util.DanmakuParser
import com.bilicache.app.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class BiliApiException(val code: Int, message: String) : IOException(message)

class BiliApiClient(
    private val httpClient: OkHttpClient,
    private val cookieProvider: () -> String,
    private val cookieUpdater: (String, String) -> Unit,
    private val onClearDeviceFingerprint: (() -> Unit)? = null,
    private val apiBaseUrl: String = "https://api.bilibili.com",
    private val passportBaseUrl: String = "https://passport.bilibili.com",
    private val commentBaseUrl: String = "https://comment.bilibili.com",
    private val webBaseUrl: String = "https://www.bilibili.com",
    private val autoFpRefreshCooldownMs: Long = 60_000L
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val wbiMutex = Mutex()
    private val warmupMutex = Mutex()

    /** Derived API client with strict 20s overall callTimeout so no JSON call can ever hang indefinitely. */
    private val apiHttpClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var preferWbiSubReplies: Boolean = false

    @Volatile
    private var cachedImgKey: String = ""

    @Volatile
    private var cachedSubKey: String = ""

    @Volatile
    private var cachedWbiTimeMs: Long = 0L

    @Volatile
    private var warmedUp: Boolean = false

    @Volatile
    private var lastAutoFpRefreshMs: Long = 0L

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
        const val SEC_CH_UA = "\"Chromium\";v=\"134\", \"Not:A-Brand\";v=\"24\", \"Google Chrome\";v=\"134\""
        const val REFERER = "https://www.bilibili.com/"
    }

    private fun buildRequest(
        url: String,
        referer: String = REFERER,
        isDocument: Boolean = false
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("sec-ch-ua", SEC_CH_UA)
            .header("sec-ch-ua-mobile", "?0")
            .header("sec-ch-ua-platform", "\"Windows\"")
        if (isDocument) {
            builder
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Sec-Fetch-Dest", "document")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Site", "none")
        } else {
            builder
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", referer)
                .header("Origin", "https://www.bilibili.com")
                .header("Sec-Fetch-Dest", "empty")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Site", "same-site")
        }
        val cookie = cookieProvider()
        if (cookie.isNotBlank()) {
            builder.header("Cookie", cookie)
        }
        return builder.build()
    }

    fun invalidateSessionWarmup() {
        warmedUp = false
        cachedImgKey = ""
        cachedSubKey = ""
        cachedWbiTimeMs = 0L
        preferWbiSubReplies = false
    }

    /**
     * Clears device fingerprint cookies (keeping login SESSDATA intact), resets WBI cache,
     * and fetches a fresh buvid3/buvid4/b_nut session pair from Bilibili.
     */
    suspend fun resetDeviceFingerprint(): Boolean = withContext(Dispatchers.IO) {
        onClearDeviceFingerprint?.invoke()
        invalidateSessionWarmup()
        ensureSessionWarmup(forceRefresh = true)
    }

    private fun build412Message(url: String, afterRefresh: Boolean = false): String {
        val endpoint = endpointLabel(url)
        return if (afterRefresh) {
            "触发 B 站风控校验 (412，接口：$endpoint)：已刷新设备指纹仍被拦截，通常是当前出口 IP 临时受限，请切换流量/Wi-Fi 或关闭代理并稍候再试"
        } else {
            "触发 B 站风控校验 (412，接口：$endpoint)：通常是当前出口 IP 或设备指纹临时受限，请切换网络或重置设备指纹后重试"
        }
    }

    private fun endpointLabel(url: String): String {
        val rawPath = url.substringAfter("://", url).substringAfter("/", "").substringBefore("?")
        val path = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
        return when {
            path.contains("/x/web-interface/wbi/view") -> "视频信息"
            path.contains("/x/player/wbi/playurl") -> "播放地址"
            path.contains("/x/web-interface/wbi/search") -> "搜索"
            path.contains("/x/v2/reply/wbi/main") -> "主评论区"
            path.contains("/x/v2/reply/reply") -> "楼中楼回复"
            path.contains("/x/web-interface/nav") -> "账号与WBI密钥"
            path.contains("/x/frontend/finger/spi") -> "设备指纹"
            rawPath.isNotBlank() -> path
            else -> "未知接口"
        }
    }

    private fun saveSetCookies(headers: List<String>): Map<String, String> {
        val captured = LinkedHashMap<String, String>()
        for (h in headers) {
            val pair = h.substringBefore(';').trim()
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = pair.substring(0, idx).trim()
                val v = pair.substring(idx + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    captured[k] = v
                    cookieUpdater(k, v)
                }
            }
        }
        return captured
    }

    suspend fun ensureSessionWarmup(forceRefresh: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        warmupMutex.withLock {
            val currentCookies = cookieProvider()
            if (!forceRefresh && (warmedUp || (currentCookies.contains("buvid3=") && currentCookies.contains("buvid4=")))) {
                warmedUp = true
                return@withLock true
            }
            var gotFreshFingerprint = false
            runCatching {
                val req = buildRequest("$webBaseUrl/", isDocument = true)
                apiHttpClient.newCall(req).execute().use { resp ->
                    val captured = saveSetCookies(resp.headers("Set-Cookie"))
                    if (captured.containsKey("buvid3") || captured.containsKey("buvid4")) {
                        gotFreshFingerprint = true
                    }
                }
            }
            runCatching {
                val spi = executeJsonOnce("$apiBaseUrl/x/frontend/finger/spi", REFERER, captureCookies = true)
                val data = spi.obj("data")
                val b3 = data.str("b_3")
                val b4 = data.str("b_4")
                if (b3.isNotBlank()) {
                    cookieUpdater("buvid3", b3)
                    gotFreshFingerprint = true
                }
                if (b4.isNotBlank()) {
                    cookieUpdater("buvid4", b4)
                    gotFreshFingerprint = true
                }
            }
            if (!cookieProvider().contains("b_nut=")) {
                cookieUpdater("b_nut", (System.currentTimeMillis() / 1000L).toString())
            }
            warmedUp = true
            gotFreshFingerprint
        }
    }

    private suspend fun executeJson(
        url: String,
        referer: String = REFERER,
        captureCookies: Boolean = false,
        allowFingerprintRetry: Boolean = true
    ): JsonObject {
        return try {
            executeJsonOnce(url, referer, captureCookies)
        } catch (e: BiliApiException) {
            if (e.code != 412 || !allowFingerprintRetry || onClearDeviceFingerprint == null) {
                throw e
            }
            val shouldRefresh = warmupMutex.withLock {
                val now = System.currentTimeMillis()
                if (now - lastAutoFpRefreshMs >= autoFpRefreshCooldownMs) {
                    lastAutoFpRefreshMs = now
                    true
                } else {
                    false
                }
            }
            if (!shouldRefresh) {
                throw BiliApiException(412, build412Message(url, afterRefresh = true))
            }
            resetDeviceFingerprint()
            try {
                executeJsonOnce(url, referer, captureCookies)
            } catch (retryEx: BiliApiException) {
                if (retryEx.code == 412) {
                    throw BiliApiException(412, build412Message(url, afterRefresh = true))
                }
                throw retryEx
            }
        }
    }

    private suspend fun executeJsonOnce(
        url: String,
        referer: String = REFERER,
        captureCookies: Boolean = false
    ): JsonObject = withContext(Dispatchers.IO) {
        val req = buildRequest(url, referer)
        val call = apiHttpClient.newCall(req)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            if (captureCookies) {
                                saveSetCookies(resp.headers("Set-Cookie"))
                            }
                            if (resp.code == 412) {
                                throw BiliApiException(412, build412Message(url, afterRefresh = false))
                            }
                            if (resp.code == 429) {
                                throw BiliApiException(429, "请求过于频繁 (429)，正在自动限速重试")
                            }
                            val body = resp.body?.string().orEmpty()
                            val trimmed = body.trimStart()
                            if (!resp.isSuccessful && (trimmed.isBlank() || !trimmed.startsWith("{"))) {
                                throw BiliApiException(resp.code, "HTTP 请求失败: ${resp.code}")
                            }
                            if (trimmed.isBlank() || !trimmed.startsWith("{")) {
                                throw BiliApiException(-502, "接口返回非 JSON 响应 (HTTP ${resp.code})")
                            }
                            val parsed = runCatching {
                                json.parseToJsonElement(trimmed).jsonObject
                            }.getOrElse {
                                throw BiliApiException(-502, "接口响应解析异常 (HTTP ${resp.code})")
                            }
                            if (cont.isActive) cont.resume(parsed)
                        }
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    }
                }
            })
        }
    }

    private suspend fun ensureWbiKeys(forceRefresh: Boolean = false): Pair<String, String> {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedImgKey.isNotBlank() && cachedSubKey.isNotBlank() &&
            now - cachedWbiTimeMs < 30 * 60 * 1000L
        ) {
            return cachedImgKey to cachedSubKey
        }
        return wbiMutex.withLock {
            val now2 = System.currentTimeMillis()
            if (!forceRefresh && cachedImgKey.isNotBlank() && cachedSubKey.isNotBlank() &&
                now2 - cachedWbiTimeMs < 30 * 60 * 1000L
            ) {
                return@withLock cachedImgKey to cachedSubKey
            }
            val root = executeJson("$apiBaseUrl/x/web-interface/nav")
            val wbiImg = root.obj("data").obj("wbi_img")
            val imgUrl = wbiImg.str("img_url")
            val subUrl = wbiImg.str("sub_url")
            if (imgUrl.isBlank() || subUrl.isBlank()) {
                throw BiliApiException(-1, "获取 WBI 签名密钥失败")
            }
            cachedImgKey = WbiSigner.extractKey(imgUrl)
            cachedSubKey = WbiSigner.extractKey(subUrl)
            cachedWbiTimeMs = now2
            cachedImgKey to cachedSubKey
        }
    }

    private suspend fun buildWbiUrl(path: String, params: Map<String, String>): String {
        val (imgKey, subKey) = ensureWbiKeys()
        val signed = WbiSigner.signParams(params, imgKey, subKey)
        val urlBuilder = "$apiBaseUrl$path".toHttpUrl().newBuilder()
        for ((k, v) in signed) {
            urlBuilder.addQueryParameter(k, v)
        }
        return urlBuilder.build().toString()
    }

    suspend fun getNavUserInfo(): BiliUserInfo {
        val root = executeJson("$apiBaseUrl/x/web-interface/nav")
        val data = root.obj("data")
        val wbiImg = data.obj("wbi_img")
        val imgUrl = wbiImg.str("img_url")
        val subUrl = wbiImg.str("sub_url")
        if (imgUrl.isNotBlank() && subUrl.isNotBlank()) {
            cachedImgKey = WbiSigner.extractKey(imgUrl)
            cachedSubKey = WbiSigner.extractKey(subUrl)
            cachedWbiTimeMs = System.currentTimeMillis()
        }
        val isLogin = data.bool("isLogin")
        if (!isLogin) return BiliUserInfo(isLogin = false)
        return BiliUserInfo(
            isLogin = true,
            mid = data.long("mid"),
            uname = data.str("uname"),
            faceUrl = FormatUtils.normalizeHttps(data.str("face")),
            level = data.obj("level_info").int("current_level"),
            vipType = data.int("vipType"),
            vipLabel = data.obj("vip_label").str("text")
        )
    }

    suspend fun generateQrCode(): QrCodeSession {
        val root = executeJson("$passportBaseUrl/x/passport-login/web/qrcode/generate")
        val code = root.int("code")
        if (code != 0) {
            throw BiliApiException(code, root.str("message").ifBlank { "生成登录二维码失败" })
        }
        val data = root.obj("data")
        return QrCodeSession(
            url = data.str("url"),
            qrcodeKey = data.str("qrcode_key")
        )
    }

    suspend fun pollQrCode(qrcodeKey: String): QrPollResult = withContext(Dispatchers.IO) {
        val url = "$passportBaseUrl/x/passport-login/web/qrcode/poll?qrcode_key=$qrcodeKey"
        val req = buildRequest(url)
        httpClient.newCall(req).execute().use { resp ->
            val setCookies = saveSetCookies(resp.headers("Set-Cookie"))
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val data = root.obj("data")
            val pollCode = data.int("code")
            val msg = data.str("message")
            val state = when (pollCode) {
                0 -> {
                    // Also parse query parameters from cross-domain redirect url if Set-Cookie missed any
                    val redirectUrl = data.str("url")
                    val extraCookies = LinkedHashMap(setCookies)
                    if (redirectUrl.contains('?')) {
                        redirectUrl.substringAfter('?').split('&').forEach { kv ->
                            val idx = kv.indexOf('=')
                            if (idx > 0) {
                                val k = kv.substring(0, idx)
                                val v = kv.substring(idx + 1)
                                if (k in setOf("SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5")) {
                                    extraCookies[k] = v
                                    cookieUpdater(k, v)
                                }
                            }
                        }
                    }
                    return@withContext QrPollResult(QrPollState.SUCCESS, "登录成功", extraCookies)
                }
                86101 -> QrPollState.WAITING_SCAN
                86090 -> QrPollState.SCANNED_UNCONFIRMED
                86038 -> QrPollState.EXPIRED
                else -> QrPollState.ERROR
            }
            QrPollResult(state, msg.ifBlank { "状态码 $pollCode" })
        }
    }

    suspend fun resolveShortUrl(shortUrl: String): String = withContext(Dispatchers.IO) {
        val noRedirectClient = httpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val req = Request.Builder()
            .url(shortUrl)
            .header("User-Agent", USER_AGENT)
            .build()
        noRedirectClient.newCall(req).execute().use { resp ->
            resp.header("Location") ?: shortUrl
        }
    }

    suspend fun getVideoInfo(bvid: String? = null, aid: Long? = null): RemoteVideoInfo {
        ensureSessionWarmup()
        val params = LinkedHashMap<String, String>()
        if (!bvid.isNullOrBlank()) params["bvid"] = bvid
        else if (aid != null && aid > 0L) params["aid"] = aid.toString()
        else throw IllegalArgumentException("必须提供 bvid 或 aid")

        val url = buildWbiUrl("/x/web-interface/wbi/view", params)
        val root = executeJson(url)
        val code = root.int("code")
        if (code != 0) {
            throw BiliApiException(code, root.str("message").ifBlank { "获取视频信息失败 ($code)" })
        }
        val d = root.obj("data")
        val owner = d.obj("owner")
        val stat = d.obj("stat")
        val pages = d.arr("pages").mapNotNull { el ->
            val p = el as? JsonObject ?: return@mapNotNull null
            RemoteVideoPage(
                cid = p.long("cid"),
                page = p.int("page"),
                partTitle = p.str("part").ifBlank { "P${p.int("page")}" },
                durationSec = p.int("duration")
            )
        }
        return RemoteVideoInfo(
            bvid = d.str("bvid"),
            aid = d.long("aid"),
            cid = d.long("cid"),
            title = d.str("title"),
            desc = d.str("desc"),
            coverUrl = FormatUtils.normalizeHttps(d.str("pic")),
            durationSec = d.int("duration"),
            pubdate = d.long("pubdate"),
            ownerMid = owner.long("mid"),
            ownerName = owner.str("name"),
            ownerFaceUrl = FormatUtils.normalizeHttps(owner.str("face")),
            viewCount = stat.long("view"),
            danmakuCount = stat.long("danmaku"),
            replyCount = stat.long("reply"),
            likeCount = stat.long("like"),
            coinCount = stat.long("coin"),
            favCount = stat.long("favorite"),
            shareCount = stat.long("share"),
            pages = pages
        )
    }

    suspend fun getPlayUrl(bvid: String, cid: Long, preferredQuality: Int = 80): PlayStreamInfo {
        ensureSessionWarmup()
        val params = mapOf(
            "bvid" to bvid,
            "cid" to cid.toString(),
            "qn" to preferredQuality.toString(),
            "fnval" to "4048",
            "fnver" to "0",
            "fourk" to "1"
        )
        val url = buildWbiUrl("/x/player/wbi/playurl", params)
        val root = executeJson(url, referer = "https://www.bilibili.com/video/$bvid")
        val code = root.int("code")
        if (code != 0) {
            throw BiliApiException(code, root.str("message").ifBlank { "获取视频流地址失败 ($code)" })
        }
        val d = root.obj("data")
        val supportFormats = d.arr("support_formats").mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            VideoQualityOption(
                quality = o.int("quality"),
                description = o.str("new_description").ifBlank { o.str("display_desc") },
                displayDesc = o.str("display_desc").ifBlank { o.str("new_description") }
            )
        }

        val dash = d.objOrNull("dash")
        if (dash != null) {
            val videos = dash.arr("video").mapNotNull { it as? JsonObject }
            val audios = dash.arr("audio").mapNotNull { it as? JsonObject }

            // Pick best video stream at or below preferredQuality, prioritizing AVC (codecid=7) for universal ExoPlayer compatibility
            val chosenVideo = pickBestDashVideo(videos, preferredQuality)
            val chosenAudio = audios.maxByOrNull { it.long("bandwidth") }

            if (chosenVideo != null) {
                val qId = chosenVideo.int("id")
                val qDesc = supportFormats.firstOrNull { it.quality == qId }?.description ?: "${qId}P"
                val vUrl = FormatUtils.normalizeHttps(chosenVideo.str("baseUrl").ifBlank { chosenVideo.str("base_url") })
                val vBackups = chosenVideo.strArray("backupUrl", "backup_url").map { FormatUtils.normalizeHttps(it) }
                val aUrl = chosenAudio?.let { FormatUtils.normalizeHttps(it.str("baseUrl").ifBlank { it.str("base_url") }) }
                val aBackups = chosenAudio?.strArray("backupUrl", "backup_url")?.map { FormatUtils.normalizeHttps(it) }.orEmpty()
                return PlayStreamInfo(
                    quality = qId,
                    qualityDesc = qDesc,
                    videoUrl = vUrl,
                    videoBackupUrls = vBackups,
                    audioUrl = aUrl,
                    audioBackupUrls = aBackups,
                    isDash = true,
                    supportFormats = supportFormats
                )
            }
        }

        // Fallback to durl MP4/FLV
        val durlFirst = d.arr("durl").firstOrNull() as? JsonObject
            ?: throw BiliApiException(-2, "未找到可用的视频播放流")
        val actualQn = d.int("quality")
        val qDesc = supportFormats.firstOrNull { it.quality == actualQn }?.description ?: "标清"
        return PlayStreamInfo(
            quality = actualQn,
            qualityDesc = qDesc,
            videoUrl = FormatUtils.normalizeHttps(durlFirst.str("url")),
            videoBackupUrls = durlFirst.strArray("backup_url").map { FormatUtils.normalizeHttps(it) },
            audioUrl = null,
            isDash = false,
            supportFormats = supportFormats
        )
    }

    private fun pickBestDashVideo(videos: List<JsonObject>, preferredQuality: Int): JsonObject? {
        if (videos.isEmpty()) return null
        val exact = videos.filter { it.int("id") == preferredQuality }
        val pool = if (exact.isNotEmpty()) {
            exact
        } else {
            val lowerOrEqual = videos.filter { it.int("id") <= preferredQuality }
            val bestId = if (lowerOrEqual.isNotEmpty()) {
                lowerOrEqual.maxOf { it.int("id") }
            } else {
                videos.minOf { it.int("id") }
            }
            videos.filter { it.int("id") == bestId }
        }
        // Prefer AVC (7) > HEVC (12) > AV1 (13)
        return pool.firstOrNull { it.int("codecid") == 7 }
            ?: pool.firstOrNull { it.int("codecid") == 12 }
            ?: pool.first()
    }

    suspend fun searchVideos(keyword: String, page: Int = 1): List<SearchVideoItem> {
        ensureSessionWarmup()
        val params = mapOf(
            "search_type" to "video",
            "keyword" to keyword,
            "page" to page.toString()
        )
        val url = buildWbiUrl("/x/web-interface/wbi/search/type", params)
        val root = executeJson(url)
        val code = root.int("code")
        if (code != 0) {
            throw BiliApiException(code, root.str("message").ifBlank { "搜索失败 ($code)" })
        }
        return root.obj("data").arr("result").mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val bvid = o.str("bvid")
            if (bvid.isBlank()) return@mapNotNull null
            SearchVideoItem(
                bvid = bvid,
                aid = o.long("aid"),
                title = FormatUtils.stripHtmlTags(o.str("title")),
                author = o.str("author"),
                coverUrl = FormatUtils.normalizeHttps(o.str("pic")),
                playCount = o.long("play"),
                danmakuCount = o.long("video_review"),
                durationText = o.str("duration"),
                pubdate = o.long("pubdate")
            )
        }
    }

    suspend fun fetchMainComments(
        oid: Long,
        mode: Int = 3,
        nextOffset: String = "",
        bvid: String = ""
    ): CommentMainPage {
        ensureSessionWarmup()
        val paginationJson = if (nextOffset.isBlank()) {
            "{\"offset\":\"\"}"
        } else {
            val escaped = nextOffset.replace("\\", "\\\\").replace("\"", "\\\"")
            "{\"offset\":\"$escaped\"}"
        }
        val params = mapOf(
            "oid" to oid.toString(),
            "type" to "1",
            "mode" to mode.toString(),
            "plat" to "1",
            "seek_rpid" to "",
            "web_location" to "1315875",
            "pagination_str" to paginationJson
        )
        val url = buildWbiUrl("/x/v2/reply/wbi/main", params)
        val root = executeJson(url)
        val code = root.int("code")
        if (code != 0) {
            throw BiliApiException(code, root.str("message").ifBlank { "获取评论区失败 ($code)" })
        }
        val data = root.obj("data")
        val upMid = data.obj("upper").long("mid")
        val cursor = data.obj("cursor")
        val allCount = cursor.int("all_count")
        val isEnd = cursor.bool("is_end")
        val next = cursor.obj("pagination_reply").str("next_offset")

        val topReplies = mutableListOf<RemoteComment>()
        data.objOrNull("top")?.objOrNull("upper")?.let { upperTop ->
            parseCommentObj(upperTop, upMid, forceTop = true)?.let { topReplies.add(it) }
        }
        data.arr("top_replies").forEach { el ->
            (el as? JsonObject)?.let { o ->
                parseCommentObj(o, upMid, forceTop = true)?.let { c ->
                    if (topReplies.none { it.rpid == c.rpid }) topReplies.add(c)
                }
            }
        }

        val replies = data.arr("replies").mapNotNull { el ->
            (el as? JsonObject)?.let { parseCommentObj(it, upMid, forceTop = false) }
        }

        return CommentMainPage(
            allCount = allCount,
            isEnd = isEnd || next.isBlank(),
            nextOffset = next,
            topReplies = topReplies,
            replies = replies
        )
    }

    suspend fun fetchSubReplies(
        oid: Long,
        rootRpid: Long,
        page: Int,
        pageSize: Int = 20,
        upMid: Long = 0L,
        bvid: String = ""
    ): SubReplyPage {
        ensureSessionWarmup()
        val videoReferer = if (bvid.isNotBlank()) "https://www.bilibili.com/video/$bvid/" else REFERER

        suspend fun executePlain(): JsonObject {
            val url = "$apiBaseUrl/x/v2/reply/reply?oid=$oid&type=1&root=$rootRpid&pn=$page&ps=$pageSize"
            return executeJson(url, referer = REFERER)
        }

        suspend fun executeWbiSigned(): JsonObject {
            val params = mapOf(
                "oid" to oid.toString(),
                "type" to "1",
                "root" to rootRpid.toString(),
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
                "web_location" to "333.788"
            )
            val url = buildWbiUrl("/x/v2/reply/reply", params)
            return executeJson(url, referer = videoReferer)
        }

        val root = if (preferWbiSubReplies) {
            try {
                val r = executeWbiSigned()
                if (r.int("code") == -352 || r.int("code") == -403) {
                    preferWbiSubReplies = false
                    executePlain()
                } else r
            } catch (e: BiliApiException) {
                if (e.code == 412 || e.code == -352 || e.code == -403) {
                    preferWbiSubReplies = false
                    executePlain()
                } else throw e
            }
        } else {
            try {
                val r = executePlain()
                val c = r.int("code")
                if (c == -352 || c == -403) {
                    val wbiResp = runCatching { executeWbiSigned() }.getOrNull()
                    if (wbiResp != null && wbiResp.int("code") == 0) {
                        preferWbiSubReplies = true
                        wbiResp
                    } else r
                } else r
            } catch (e: BiliApiException) {
                if (e.code == 412 || e.code == -352 || e.code == -403) {
                    val wbiResp = runCatching { executeWbiSigned() }.getOrNull()
                    if (wbiResp != null && wbiResp.int("code") == 0) {
                        preferWbiSubReplies = true
                        wbiResp
                    } else throw e
                } else throw e
            }
        }

        val code = root.int("code")
        if (code != 0) {
            throw BiliApiException(code, root.str("message").ifBlank { "获取楼中楼失败 ($code)" })
        }
        val data = root.obj("data")
        val actualUpMid = data.obj("upper").long("mid").takeIf { it > 0L } ?: upMid
        val pageObj = data.obj("page")
        val replies = data.arr("replies").mapNotNull { el ->
            (el as? JsonObject)?.let { parseCommentObj(it, actualUpMid, forceTop = false) }
        }
        val rawNum = pageObj.int("num")
        val rawSize = pageObj.int("size")
        val rawCount = pageObj.int("count")
        val isSentinel = rawNum == 0 && rawSize == 0 && rawCount == 0 && replies.isEmpty()
        return SubReplyPage(
            totalCount = rawCount,
            pageNum = rawNum.takeIf { it > 0 } ?: page,
            pageSize = rawSize.takeIf { it > 0 } ?: pageSize,
            replies = replies,
            isEmptySentinel = isSentinel
        )
    }

    suspend fun fetchDanmakuXml(cid: Long): String = withContext(Dispatchers.IO) {
        val req = buildRequest("$commentBaseUrl/$cid.xml")
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw BiliApiException(resp.code, "获取弹幕失败: ${resp.code}")
            }
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            DanmakuParser.decodeBytes(bytes)
        }
    }

    private fun parseCommentObj(obj: JsonObject, upMid: Long, forceTop: Boolean): RemoteComment? {
        val rpid = obj.long("rpid")
        if (rpid <= 0L) return null
        val member = obj.obj("member")
        val content = obj.obj("content")
        val replyControl = obj.obj("reply_control")
        val upAction = obj.obj("up_action")
        val mid = member.long("mid")

        val vipObj = member.obj("vip")
        val fansDetail = member.objOrNull("fans_detail")

        val emotes = mutableListOf<CommentEmote>()
        content.objOrNull("emote")?.values?.forEach { el ->
            val e = el as? JsonObject ?: return@forEach
            val text = e.str("text")
            val url = FormatUtils.normalizeHttps(e.str("url"))
            val gifUrl = FormatUtils.normalizeHttps(e.str("gif_url"))
            val size = e.obj("meta").int("size").takeIf { it > 0 } ?: e.int("size").takeIf { it > 0 } ?: 1
            if (text.isNotBlank() && (url.isNotBlank() || gifUrl.isNotBlank())) {
                emotes.add(CommentEmote(text = text, url = url, gifUrl = gifUrl, size = size))
            }
        }

        val pictures = content.arr("pictures").mapNotNull { el ->
            val p = el as? JsonObject ?: return@mapNotNull null
            val src = FormatUtils.normalizeHttps(p.str("img_src"))
            if (src.isBlank()) null else CommentPicture(
                url = src,
                width = p.int("img_width"),
                height = p.int("img_height")
            )
        }

        val previewSubs = obj.arr("replies").mapNotNull { el ->
            (el as? JsonObject)?.let { parseCommentObj(it, upMid, forceTop = false) }
        }

        return RemoteComment(
            rpid = rpid,
            oid = obj.long("oid"),
            rootRpid = obj.long("root"),
            parentRpid = obj.long("parent"),
            mid = mid,
            uname = member.str("uname"),
            sex = member.str("sex"),
            avatarUrl = FormatUtils.normalizeHttps(member.str("avatar")),
            pendantUrl = FormatUtils.normalizeHttps(member.obj("pendant").str("image")),
            level = member.obj("level_info").int("current_level"),
            isSeniorMember = member.int("is_senior_member") == 1,
            vipType = vipObj.int("vipType"),
            vipLabelText = vipObj.obj("label").str("text"),
            fanMedalName = fansDetail?.str("medal_name").orEmpty(),
            fanMedalLevel = fansDetail?.int("level") ?: 0,
            fanMedalColor = fansDetail?.int("medal_color") ?: 0,
            isUpOwner = upMid > 0L && mid == upMid,
            isTop = forceTop || replyControl.bool("is_up_top"),
            isUpLiked = upAction.bool("like"),
            isUpReplied = upAction.bool("reply") || replyControl.bool("up_reply"),
            likeCount = obj.int("like"),
            ctime = obj.long("ctime"),
            location = replyControl.str("location"),
            message = content.str("message"),
            emotes = emotes,
            pictures = pictures,
            rcount = obj.int("rcount"),
            previewSubReplies = previewSubs
        )
    }
}

// Safe JSON helper extensions so null/missing/unexpected types never throw
private fun JsonObject.objOrNull(key: String): JsonObject? {
    val el = this[key] ?: return null
    return el as? JsonObject
}

private fun JsonObject.obj(key: String): JsonObject = objOrNull(key) ?: JsonObject(emptyMap())

private fun JsonObject.arr(key: String): JsonArray {
    val el = this[key] ?: return JsonArray(emptyList())
    return el as? JsonArray ?: JsonArray(emptyList())
}

private fun JsonObject.str(key: String): String {
    val el = this[key] ?: return ""
    if (el is JsonNull) return ""
    return (el as? JsonPrimitive)?.content ?: ""
}

private fun JsonObject.int(key: String): Int {
    val el = this[key] ?: return 0
    if (el is JsonNull) return 0
    val p = el as? JsonPrimitive ?: return 0
    return p.intOrNull ?: p.content.toIntOrNull() ?: 0
}

private fun JsonObject.long(key: String): Long {
    val el = this[key] ?: return 0L
    if (el is JsonNull) return 0L
    val p = el as? JsonPrimitive ?: return 0L
    return p.longOrNull ?: p.content.toLongOrNull() ?: 0L
}

private fun JsonObject.bool(key: String): Boolean {
    val el = this[key] ?: return false
    if (el is JsonNull) return false
    val p = el as? JsonPrimitive ?: return false
    return p.booleanOrNull ?: (p.content == "true" || p.content == "1")
}

private fun JsonObject.strArray(vararg keys: String): List<String> {
    for (k in keys) {
        val arr = arr(k)
        if (arr.isNotEmpty()) {
            return arr.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { s -> s.isNotBlank() } }
        }
    }
    return emptyList()
}
