package com.muyun.yunyin.android.ui

import kotlinx.coroutines.flow.first

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.muyun.yunyin.android.BuildConfig
import com.muyun.yunyin.android.api.AuthState
import com.muyun.yunyin.android.data.Announcement
import com.muyun.yunyin.android.data.UpdateInfo
import com.muyun.yunyin.android.data.UpdateRepository
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.ui.components.MiniPlayer
import com.muyun.yunyin.android.ui.components.SongActionSheetHost
import com.muyun.yunyin.android.ui.detail.AlbumDetailScreen
import com.muyun.yunyin.android.ui.detail.ArtistScreen
import com.muyun.yunyin.android.ui.detail.PlaylistDetailScreen
import com.muyun.yunyin.android.ui.detail.PlaylistsSquareScreen
import com.muyun.yunyin.android.ui.detail.TopDetailScreen
import com.muyun.yunyin.android.ui.detail.ToplistSquareScreen
import com.muyun.yunyin.android.ui.home.HomeScreen
import com.muyun.yunyin.android.ui.lan.ChatScreen
import com.muyun.yunyin.android.ui.lan.LanQueueScreen
import com.muyun.yunyin.android.ui.lan.RemoteScreen
import com.muyun.yunyin.android.ui.lan.LanScreen
import com.muyun.yunyin.android.ui.login.LoginScreen
import com.muyun.yunyin.android.ui.lyric.LyricScreen
import com.muyun.yunyin.android.ui.mv.MvDetailScreen
import com.muyun.yunyin.android.ui.mv.MvPlayerScreen
import com.muyun.yunyin.android.ui.player.NowPlayingScreen
import com.muyun.yunyin.android.ui.profile.LibraryListScreen
import com.muyun.yunyin.android.ui.profile.ProfileScreen
import com.muyun.yunyin.android.ui.queue.QueueSheet
import com.muyun.yunyin.android.ui.announcement.AnnouncementDialog
import com.muyun.yunyin.android.ui.update.UpdateAvailableDialog
import com.muyun.yunyin.android.ui.search.SearchScreen
import com.muyun.yunyin.android.ui.feedback.FeedbackScreen
import com.muyun.yunyin.android.ui.settings.SettingsScreen
import com.muyun.yunyin.android.ui.tvlogin.TvLoginScreen
import com.muyun.yunyin.android.ui.theme.YunYinTheme

private object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val PLAYLISTS = "playlists"
    const val TOPLIST = "toplist"
    const val PROFILE = "profile"
    const val SETTINGS = "settings"
    const val LAN = "lan"
    const val LAN_QUEUE = "lan/queue"
    const val REMOTE = "lan/remote"
    const val LAN_CHAT = "lan/chat"
    const val TV_LOGIN = "tvlogin"
    const val FEEDBACK = "feedback"
    const val FAVORITES = "favorites"
    const val HISTORY = "history"
    const val PLAYER = "player"
    const val LYRIC = "lyric"
    const val PLAYLIST_DETAIL = "playlist/{id}"
    const val ALBUM_DETAIL = "album/{mid}"
    const val ARTIST_DETAIL = "artist/{mid}"
    const val TOP_DETAIL = "top/{id}"
    const val MV_DETAIL = "mv/{vid}"
    const val MV_PLAYER = "mv/{vid}/play"

    fun playlist(id: Long) = "playlist/$id"
    fun album(mid: String) = "album/$mid"
    fun artist(mid: String) = "artist/$mid"
    fun top(id: Int) = "top/$id"
    fun mv(vid: String) = "mv/$vid"
    fun mvPlay(vid: String) = "mv/$vid/play"
}

private data class TabItem(
    val route: String,
    val label: String,
    val icon: ImageVector
)

private val tabs = listOf(
    TabItem(Routes.HOME, "首页", Icons.Rounded.Home),
    TabItem(Routes.SEARCH, "搜索", Icons.Rounded.Search),
    TabItem(Routes.PLAYLISTS, "歌单", Icons.Rounded.LibraryMusic),
    TabItem(Routes.TOPLIST, "排行", Icons.Rounded.Leaderboard),
    TabItem(Routes.PROFILE, "我的", Icons.Rounded.Person)
)

/**
 * 应用根：主题 + 登录门禁 + 主界面。
 *
 * 门禁逻辑（对应「启动时先 /api/auth/me 判断是否已登录」）：
 *  - DataStore 尚未读取完成 → 启动页
 *  - 设置了 API Token（可选覆盖） → 直接进主界面
 *  - 有 qr_session 会话 → 进主界面
 *  - 否则 → 登录页
 */
@Composable
fun AppRoot() {
    val settings by ServiceLocator.settings.state.collectAsState()
    val loaded by ServiceLocator.settings.loaded.collectAsState()
    val auth by ServiceLocator.auth.state.collectAsState()
    val darkTheme = if (settings.followSystemTheme) isSystemInDarkTheme() else settings.darkTheme

    YunYinTheme(darkTheme = darkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            var bootstrapped by remember { mutableStateOf(false) }

            // 启动鉴权：有 Token 先校验（仅 401 才刷新），没 Token 用会话换 Token
            LaunchedEffect(loaded) {
                if (loaded && !bootstrapped) {
                    ServiceLocator.auth.bootstrap()
                    bootstrapped = true
                }
            }

            when {
                !loaded -> SplashScreen()

                !bootstrapped || auth is AuthState.Unknown -> SplashScreen()

                auth is AuthState.LoggedIn -> MainShell()

                else -> LoginScreen()
            }
        }
    }
}

/** 启动页：只在读取设置/校验会话的极短时间内出现。 */
@Composable
private fun SplashScreen() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(listOf(Color(0xFF22C55E), Color(0xFF0EA5E9)))
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "沄",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.Black,
                    fontWeight = FontWeight.Black
                )
            }
            Spacer(Modifier.height(22.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/**
 * 主界面：底部 Tab + 迷你播放条 + 路由。
 * 结构对应桌面端 AppLayout.vue：左侧菜单 → 底部 Tab，底部播放条 → MiniPlayer。
 */
@Composable
private fun MainShell() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBars = currentRoute in tabs.map { it.route }
    var queueVisible by remember { mutableStateOf(false) }
    var startupUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var startupAnnouncement by remember { mutableStateOf<Announcement?>(null) }

    // 启动公告：等 DataStore 加载完成后拉取，避免把已关闭的公告再弹一次
    LaunchedEffect(Unit) {
        runCatching { ServiceLocator.settings.loaded.first { it } }
        ServiceLocator.misc.announcement().onSuccess { info ->
            if (info.enabled && info.updatedAt != ServiceLocator.settings.current.announcementSeen) {
                startupAnnouncement = info
            }
        }
    }

    // 启动时静默检查更新（设置里可关闭），只有发现新版才弹窗
    LaunchedEffect(Unit) {
        if (ServiceLocator.settings.current.autoCheckUpdate) {
            UpdateRepository.checkForUpdate(BuildConfig.VERSION_NAME, ServiceLocator.settings.current.updateSource)
                .onSuccess { if (it.hasUpdate) startupUpdate = it }
        }
    }

    fun openPlayer() {
        if (currentRoute != Routes.PLAYER) {
            navController.navigate(Routes.PLAYER) { launchSingleTop = true }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(visible = showBars) {
                Column {
                    MiniPlayer(onOpenPlayer = { openPlayer() })
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        tabs.forEach { tab ->
                            NavigationBarItem(
                                selected = currentRoute == tab.route,
                                onClick = {
                                    if (currentRoute != tab.route) {
                                        navController.navigate(tab.route) {
                                            popUpTo(Routes.HOME) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            NavHost(
                navController = navController,
                startDestination = Routes.HOME
            ) {
                composable(Routes.HOME) {
                    HomeScreen(
                        onOpenPlaylist = { navController.navigate(Routes.playlist(it)) },
                        onOpenAlbum = { navController.navigate(Routes.album(it)) },
                        onOpenTop = { navController.navigate(Routes.top(it)) },
                        onOpenSearch = { navController.navigate(Routes.SEARCH) },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                        onOpenPlayer = { openPlayer() }
                    )
                }

                composable(Routes.SEARCH) {
                    SearchScreen(
                        onOpenArtist = { navController.navigate(Routes.artist(it)) },
                        onOpenAlbum = { navController.navigate(Routes.album(it)) },
                        onOpenPlaylist = { navController.navigate(Routes.playlist(it)) },
                        onOpenPlayer = { openPlayer() },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                        onOpenMv = { navController.navigate(Routes.mv(it)) },
                        onOpenQueue = { navController.navigate(Routes.LAN_QUEUE) }
                    )
                }

                composable(Routes.PLAYLISTS) {
                    PlaylistsSquareScreen(
                        onOpenPlaylist = { navController.navigate(Routes.playlist(it)) }
                    )
                }

                composable(Routes.TOPLIST) {
                    ToplistSquareScreen(
                        onOpenTop = { navController.navigate(Routes.top(it)) }
                    )
                }

                composable(Routes.PROFILE) {
                    ProfileScreen(
                        onOpenFavorites = { navController.navigate(Routes.FAVORITES) },
                        onOpenHistory = { navController.navigate(Routes.HISTORY) },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                        onOpenLan = { navController.navigate(Routes.LAN) },
                        onOpenRemote = { navController.navigate(Routes.REMOTE) },
                        onOpenTvLogin = { navController.navigate(Routes.TV_LOGIN) },
                        onOpenFeedback = { navController.navigate(Routes.FEEDBACK) }
                    )
                }

                composable(
                    route = Routes.PLAYLIST_DETAIL,
                    arguments = listOf(navArgument("id") { type = NavType.LongType })
                ) { entry ->
                    PlaylistDetailScreen(
                        playlistId = entry.arguments?.getLong("id") ?: 0L,
                        onBack = { navController.popBackStack() },
                        onOpenPlayer = { openPlayer() }
                    )
                }

                composable(
                    route = Routes.ALBUM_DETAIL,
                    arguments = listOf(navArgument("mid") { type = NavType.StringType })
                ) { entry ->
                    AlbumDetailScreen(
                        albumMid = entry.arguments?.getString("mid").orEmpty(),
                        onBack = { navController.popBackStack() },
                        onOpenPlayer = { openPlayer() },
                        onOpenArtist = { navController.navigate(Routes.artist(it)) }
                    )
                }

                composable(
                    route = Routes.ARTIST_DETAIL,
                    arguments = listOf(navArgument("mid") { type = NavType.StringType })
                ) { entry ->
                    ArtistScreen(
                        artistMid = entry.arguments?.getString("mid").orEmpty(),
                        onBack = { navController.popBackStack() },
                        onOpenPlayer = { openPlayer() },
                        onOpenAlbum = { navController.navigate(Routes.album(it)) }
                    )
                }

                composable(
                    route = Routes.TOP_DETAIL,
                    arguments = listOf(navArgument("id") { type = NavType.IntType })
                ) { entry ->
                    TopDetailScreen(
                        topId = entry.arguments?.getInt("id") ?: 0,
                        onBack = { navController.popBackStack() },
                        onOpenPlayer = { openPlayer() }
                    )
                }

                composable(
                    route = Routes.MV_DETAIL,
                    arguments = listOf(navArgument("vid") { type = NavType.StringType })
                ) { entry ->
                    MvDetailScreen(
                        vid = entry.arguments?.getString("vid").orEmpty(),
                        onBack = { navController.popBackStack() },
                        onPlay = { navController.navigate(Routes.mvPlay(it)) }
                    )
                }

                composable(
                    route = Routes.MV_PLAYER,
                    arguments = listOf(navArgument("vid") { type = NavType.StringType })
                ) { entry ->
                    MvPlayerScreen(
                        vid = entry.arguments?.getString("vid").orEmpty(),
                        onBack = { navController.popBackStack() }
                    )
                }

                composable(Routes.FEEDBACK) {
                    FeedbackScreen(onBack = { navController.popBackStack() })
                }

                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        onBack = { navController.popBackStack() },
                        onOpenLan = { navController.navigate(Routes.LAN) },
                        onOpenFeedback = { navController.navigate(Routes.FEEDBACK) }
                    )
                }

                composable(Routes.LAN) {
                    LanScreen(
                        onBack = { navController.popBackStack() },
                        lanRepository = ServiceLocator.lan,
                        onOpenQueue = { navController.navigate(Routes.LAN_QUEUE) },
                        onOpenRemote = { navController.navigate(Routes.REMOTE) },
                        onOpenChat = { navController.navigate(Routes.LAN_CHAT) }
                    )
                }

                composable(Routes.LAN_CHAT) {
                    ChatScreen(onBack = { navController.popBackStack() })
                }

                composable(Routes.TV_LOGIN) {
                    TvLoginScreen(onBack = { navController.popBackStack() })
                }

                composable(Routes.REMOTE) {
                    RemoteScreen(
                        onBack = { navController.popBackStack() },
                        onOpenQueue = { navController.navigate(Routes.LAN_QUEUE) }
                    )
                }

                composable(Routes.LAN_QUEUE) {
                    LanQueueScreen(onBack = { navController.popBackStack() })
                }

                composable(Routes.FAVORITES) {
                    val favorites by ServiceLocator.musicStore.favorites.collectAsState()
                    LibraryListScreen(
                        title = "我的收藏",
                        emptyText = "还没有收藏的歌曲\n在播放页点小心心即可收藏",
                        songs = favorites,
                        showRemove = true,
                        onRemove = { ServiceLocator.musicStore.removeFavorite(it.mid) },
                        onBack = { navController.popBackStack() },
                        onOpenPlayer = { openPlayer() }
                    )
                }

                composable(Routes.HISTORY) {
                    val history by ServiceLocator.musicStore.history.collectAsState()
                    LibraryListScreen(
                        title = "播放历史",
                        emptyText = "还没有播放记录",
                        songs = history,
                        onBack = { navController.popBackStack() },
                        onOpenPlayer = { openPlayer() }
                    )
                }

                composable(Routes.PLAYER) {
                    NowPlayingScreen(
                        onBack = { navController.popBackStack() },
                        onOpenLyric = {
                            navController.navigate(Routes.LYRIC) { launchSingleTop = true }
                        },
                        onOpenQueue = { queueVisible = true }
                    )
                }

                composable(Routes.LYRIC) {
                    LyricScreen(onBack = { navController.popBackStack() })
                }
            }
        }
    }

    if (queueVisible) {
        QueueSheet(onDismiss = { queueVisible = false })
    }

    startupAnnouncement?.let { info ->
        AnnouncementDialog(info = info, onDismiss = {
            ServiceLocator.settings.setAnnouncementSeen(info.updatedAt)
            startupAnnouncement = null
        })
    }

    startupUpdate?.let { info ->
        UpdateAvailableDialog(info = info, onDismiss = { startupUpdate = null })
    }

    // 全局歌曲操作菜单（长按任意歌曲 / 点「更多」）
    SongActionSheetHost(
        onOpenArtist = { navController.navigate(Routes.artist(it)) },
        onOpenAlbum = { navController.navigate(Routes.album(it)) },
        onOpenLan = { navController.navigate(Routes.LAN) }
    )
}
