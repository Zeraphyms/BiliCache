package com.bilicache.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.bilicache.app.data.api.BiliApiClient
import com.bilicache.app.data.api.BiliCookieStore
import com.bilicache.app.data.cache.CacheEngine
import com.bilicache.app.data.cache.MediaCacheManager
import com.bilicache.app.data.cache.SettingsStore
import com.bilicache.app.data.db.BiliDatabase
import com.bilicache.app.service.CacheForegroundService
import com.bilicache.app.util.CrashLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    val cookieStore = BiliCookieStore(application)
    val settingsStore = SettingsStore(application)
    val database = BiliDatabase.getInstance(application)

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 16
            }
        )
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val coilHttpClient: OkHttpClient = httpClient.newBuilder()
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("User-Agent", BiliApiClient.USER_AGENT)
                .header("Referer", BiliApiClient.REFERER)
                .build()
            chain.proceed(req)
        }
        .build()

    val apiClient = BiliApiClient(
        httpClient = httpClient,
        cookieProvider = { cookieStore.getCookieHeader() },
        cookieUpdater = { k, v -> cookieStore.put(k, v) },
        onClearDeviceFingerprint = { cookieStore.clearDeviceFingerprintCookies() }
    )

    val mediaCacheManager = MediaCacheManager(
        context = application,
        httpClient = httpClient,
        mediaAssetDao = database.mediaAssetDao(),
        videoDao = database.videoDao(),
        commentDao = database.commentDao()
    )

    val cacheEngine = CacheEngine(
        api = apiClient,
        db = database,
        mediaCache = mediaCacheManager,
        httpClient = httpClient,
        onStartForeground = { CacheForegroundService.start(application) }
    )

    val backupManager = com.bilicache.app.data.cache.BackupArchiveManager(
        db = database,
        mediaCache = mediaCacheManager
    )

    val mp4ExportManager = com.bilicache.app.data.cache.Mp4ExportManager(application)
    val audioTranscoder = com.bilicache.app.data.cache.AudioTranscoder()
}

class BiliCacheApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        container = AppContainer(this)
        appScope.launch {
            container.mediaCacheManager.preloadIndex()
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient(container.coilHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_img_cache"))
                    .maxSizeBytes(128L * 1024L * 1024L)
                    .build()
            }
            .allowHardware(true)
            .allowRgb565(true)
            .components {
                // Use GifDecoder instead of Android native ImageDecoderDecoder to prevent native decode crashes
                add(GifDecoder.Factory())
            }
            .crossfade(false)
            .build()
    }
}
