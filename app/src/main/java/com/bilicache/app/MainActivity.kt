package com.bilicache.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.bilicache.app.data.model.RemoteVideoInfo
import com.bilicache.app.data.model.VideoQualityOption
import com.bilicache.app.ui.components.CacheConfigBottomSheet
import com.bilicache.app.ui.discover.DiscoverScreen
import com.bilicache.app.ui.library.LibraryScreen
import com.bilicache.app.ui.player.PlayerScreen
import com.bilicache.app.ui.profile.ProfileScreen
import com.bilicache.app.ui.theme.BiliCacheTheme
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.util.BiliUrlParser
import com.bilicache.app.util.ParsedBiliInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val incomingSharedText = MutableStateFlow<String?>(null)

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional notification permission for background download progress */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        val container = (application as BiliCacheApp).container
        setContent {
            val settings by container.settingsStore.settings.collectAsState()
            BiliCacheTheme(themeMode = settings.themeMode) {
                BiliCacheRootApp(
                    container = container,
                    incomingSharedText = incomingSharedText,
                    onConsumeSharedText = { incomingSharedText.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                incomingSharedText.value = shared
            }
        }
    }
}

private object Routes {
    const val LIBRARY = "library"
    const val DISCOVER = "discover"
    const val PROFILE = "profile"
    const val PLAYER = "player/{bvid}"
    fun player(bvid: String) = "player/$bvid"
}

@Composable
private fun BiliCacheRootApp(
    container: AppContainer,
    incomingSharedText: MutableStateFlow<String?>,
    onConsumeSharedText: () -> Unit
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.settings.collectAsState()
    val isLoggedIn by container.cookieStore.isLoggedIn.collectAsState()
    val sharedText by incomingSharedText.collectAsState()

    var resolvingVideo by remember { mutableStateOf(false) }
    var pendingCacheVideo by remember { mutableStateOf<Pair<RemoteVideoInfo, List<VideoQualityOption>>?>(null) }

    fun resolveAndOpenCacheSheet(rawInput: String) {
        scope.launch {
            resolvingVideo = true
            runCatching {
                var parsed = BiliUrlParser.parse(rawInput)
                if (parsed is ParsedBiliInput.ShortUrl) {
                    val resolved = container.apiClient.resolveShortUrl(parsed.url)
                    parsed = BiliUrlParser.parse(resolved)
                }
                val info = when (val p = parsed) {
                    is ParsedBiliInput.Bvid -> container.apiClient.getVideoInfo(bvid = p.bvid)
                    is ParsedBiliInput.Avid -> container.apiClient.getVideoInfo(aid = p.aid)
                    else -> throw IllegalArgumentException("无法识别的 B 站视频链接或 BV 号")
                }
                val formats = runCatching {
                    container.apiClient.getPlayUrl(info.bvid, info.cid, settings.defaultQuality).supportFormats
                }.getOrDefault(emptyList())
                info to formats
            }.onSuccess { result ->
                pendingCacheVideo = result
            }.onFailure { e ->
                Toast.makeText(context, e.message ?: "解析视频失败", Toast.LENGTH_LONG).show()
            }
            resolvingVideo = false
        }
    }

    // Automatically handle shared links from official Bilibili app
    LaunchedEffect(sharedText) {
        val text = sharedText
        if (!text.isNullOrBlank()) {
            onConsumeSharedText()
            resolveAndOpenCacheSheet(text)
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute in setOf(Routes.LIBRARY, Routes.DISCOVER, Routes.PROFILE)

    fun switchTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp
                ) {
                    val items = listOf(
                        Triple(Routes.LIBRARY, "缓存库", Pair(Icons.Filled.DownloadDone, Icons.Outlined.DownloadDone)),
                        Triple(Routes.DISCOVER, "发现缓存", Pair(Icons.Filled.Explore, Icons.Outlined.Explore)),
                        Triple(Routes.PROFILE, "我的", Pair(Icons.Filled.Person, Icons.Outlined.Person))
                    )
                    items.forEach { (route, label, icons) ->
                        val selected = currentRoute == route
                        NavigationBarItem(
                            selected = selected,
                            onClick = { switchTab(route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) icons.first else icons.second,
                                    contentDescription = label
                                )
                            },
                            label = {
                                Text(
                                    label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = BiliPink,
                                selectedTextColor = BiliPink,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = if (showBottomBar) innerPadding.calculateBottomPadding() else 0.dp)
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.LIBRARY
            ) {
                composable(Routes.LIBRARY) {
                    LibraryScreen(
                        container = container,
                        onOpenPlayer = { bvid -> navController.navigate(Routes.player(bvid)) },
                        onGoDiscover = { switchTab(Routes.DISCOVER) },
                        onGoProfile = { switchTab(Routes.PROFILE) }
                    )
                }
                composable(Routes.DISCOVER) {
                    DiscoverScreen(
                        container = container,
                        onResolveAndCacheInput = { input -> resolveAndOpenCacheSheet(input) }
                    )
                }
                composable(Routes.PROFILE) {
                    ProfileScreen(container = container)
                }
                composable(
                    route = Routes.PLAYER,
                    arguments = listOf(navArgument("bvid") { type = NavType.StringType })
                ) { backStackEntry ->
                    val bvid = backStackEntry.arguments?.getString("bvid").orEmpty()
                    PlayerScreen(
                        bvid = bvid,
                        container = container,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }

    if (resolvingVideo) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            text = {
                Box(modifier = Modifier.padding(12.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BiliPink)
                }
            },
            title = { Text("正在解析视频与画质...", fontSize = 15.sp) }
        )
    }

    pendingCacheVideo?.let { (videoInfo, qualities) ->
        CacheConfigBottomSheet(
            videoInfo = videoInfo,
            availableQualities = qualities,
            defaultSettings = settings,
            isLoggedIn = isLoggedIn,
            onDismiss = { pendingCacheVideo = null },
            onNavigateToLogin = { switchTab(Routes.PROFILE) },
            onConfirmCache = { options ->
                pendingCacheVideo = null
                container.cacheEngine.enqueue(options)
                Toast.makeText(context, "已加入后台缓存队列：${videoInfo.title}", Toast.LENGTH_SHORT).show()
                switchTab(Routes.LIBRARY)
            }
        )
    }
}
