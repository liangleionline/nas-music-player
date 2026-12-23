package com.lianglei.nasmusic.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.GravityCompat
import androidx.customview.widget.ViewDragHelper
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import com.lianglei.nasmusic.R
import coil.compose.AsyncImage
import com.lianglei.nasmusic.data.MusicSource
import com.lianglei.nasmusic.data.Song
import com.lianglei.nasmusic.data.SourceManager
import com.lianglei.nasmusic.player.PlayerManager
import com.lianglei.nasmusic.player.PlayMode
import com.lianglei.nasmusic.ui.screens.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

data class DrawerEntry(val labelRes: Int, val icon: ImageVector, val tint: Color, val route: String)

/**
 * 系统状态栏的真实高度（px），取系统资源 `android:dimen/status_bar_height`。
 *
 * v1.5.83：首页的 ComposeView 嵌在 DrawerLayout 里（见 [HomeRoot]），这棵树实测拿到的
 * `WindowInsets.statusBars` 是 0 —— CenterAlignedTopAppBar 按默认 inset 排版就等于零留白，
 * 汉堡 / 标题 / 放大镜会压到状态栏的时间、电量上。拿不到 inset 时用这个系统值兜底。
 */
private fun systemStatusBarPx(context: Context): Int {
    val res = context.resources
    val id = res.getIdentifier("status_bar_height", "dimen", "android")
    return if (id > 0) runCatching { res.getDimensionPixelSize(id) }.getOrDefault(0) else 0
}

/** 主入口（Salt Player 同款：歌曲/专辑/艺术家/文件夹/歌单 在左侧抽屉） */
private val mainEntries = listOf(
    DrawerEntry(R.string.songs, Icons.Filled.MusicNote, Color(0xFF3CB371), "songs"),
    DrawerEntry(R.string.albums, Icons.Filled.Album, Color(0xFFE74C3C), "albums"),
    DrawerEntry(R.string.artists, Icons.Filled.Mic, Color(0xFFF1C40F), "artists"),
    DrawerEntry(R.string.folders, Icons.Filled.Folder, Color(0xFF7E57C2), "folders"),
    DrawerEntry(R.string.playlists, Icons.Filled.QueueMusic, Color(0xFF1E88E5), "playlists"),
)

/** 抽屉系统项（含 NAS 一级入口） */
private val systemEntries = listOf(
    DrawerEntry(R.string.library_title, Icons.Filled.Cloud, Color(0xFFFF7A1A), "library"),
    DrawerEntry(R.string.scan_music, Icons.Filled.FolderSpecial, Color(0xFF5C6BC0), "scan"),
    DrawerEntry(R.string.stats, Icons.Filled.QueryStats, Color(0xFFE74C3C), "stats"),
    DrawerEntry(R.string.settings, Icons.Filled.Settings, Color(0xFF4CAF50), "settings"),
    DrawerEntry(R.string.about, Icons.Filled.Info, Color(0xFF1E88E5), "about"),
)

private val DRAWER_WIDTH = 200.dp

/** v1.5.57：平板横屏常驻侧栏宽度（比抽屉宽一点，图标 + 文字更舒展）
 *  v1.5.70：morph 容器在平板上的播放条要跳过这块侧栏，所以放开给播放层读 */
internal val PAD_SIDEBAR_WIDTH = 236.dp

/**
 * v1.5.57：是否走大屏双栏（平板 + 横屏）。
 *
 * 判据用 smallestScreenWidthDp >= 600（Android 判定平板的标准 sw600dp，手机横屏不会命中），
 * 再要求当前横向，保证平板竖屏仍沿用手机单栏 + 抽屉的布局。
 * v1.5.58：播放页也复用它（平板横屏 → 左封面 + 右歌词/控制），所以从 private 放开为 internal。
 */
@Composable
internal fun isWideLayout(): Boolean {
    val cfg = LocalConfiguration.current
    return cfg.smallestScreenWidthDp >= 600 && cfg.screenWidthDp > cfg.screenHeightDp
}

/** 迷你播放条高度：v1.5.18 起播放条固定在 HomeRoot 顶层，Scaffold 只留同高占位 */
private val MINI_PLAYER_HEIGHT = 56.dp

/**
 * 主入口（v1.4.15 重构：改用 Google 官方 DrawerLayout）。
 *
 * 背景：v1.4.1~v1.4.14 自绘 Compose 抽屉（Animatable + translationX + 快照位图），
 * 真机上连续出现 卡顿 → 崩溃 → 白屏 → 抖动重影。根因都是“自绘多层合成”的对齐问题。
 * v1.4.15 放弃自绘，改用 AndroidX DrawerLayout（View 系统级组件）：
 *   - 单层 View 平移，系统级合成，天然无重影/白屏，跟手流畅；
 *   - setDrawerEdgeSize(全屏宽) → 全屏任意位置右滑开抽屉（保留用户要求的手势范围）；
 *   - 抽屉面板上左滑关闭（DrawerLayout 原生跟手）；
 *   - 内容/抽屉仍用 ComposeView 承载，UI 层代码全部保留。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeRoot() {
    val nav = rememberNavController()
    val context = LocalContext.current
    val drawerWidthPx = with(LocalDensity.current) { DRAWER_WIDTH.toPx() }

    // v1.5.17：全局更新弹窗（冷启动自动检查 / 设置页手动检查都会走到这里）
    UpdatePromptHost(context)

    val searchTriggerState = remember { mutableStateOf(false) }
    val drawerOpenState = remember { mutableStateOf(false) }
    var drawerLayoutRef by remember { mutableStateOf<DrawerLayout?>(null) }
    var lastBackPress by remember { mutableStateOf(0L) }

    val drawerOpen by drawerOpenState

    val currentSource by SourceManager.current.collectAsStateWithLifecycle()
    val songs by SourceManager.songs.collectAsStateWithLifecycle()
    val playlists by SourceManager.playlists.collectAsStateWithLifecycle()

    LaunchedEffect(currentSource) {
        when (currentSource) {
            MusicSource.LOCAL -> SourceManager.refreshLocal(context)
            MusicSource.FEINIU -> SourceManager.refreshFeiniu()
        }
    }
    LaunchedEffect(songs.size) {
        // v1.5.8：恢复交给 PlayerManager 自己做幂等 + 重试（它还会在 controller 绑定、曲库变化时补一次），
        // UI 这边只负责"曲库一到就通知一声"，不再用 queue.isEmpty() 做一次性门槛。
        if (songs.isNotEmpty()) PlayerManager.restoreState(songs)
    }

    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.hierarchy?.firstOrNull()?.route
    val rootRoutes = setOf("songs", "albums", "artists", "folders", "playlists")

    BackHandler(enabled = drawerOpen) { drawerLayoutRef?.closeDrawer(GravityCompat.START) }
    BackHandler(enabled = currentRoute in rootRoutes) {
        val now = System.currentTimeMillis()
        if (now - lastBackPress < 2000) {
            (context as? android.app.Activity)?.finish()
        } else {
            lastBackPress = now
            android.widget.Toast.makeText(context, context.getString(R.string.exit_prompt), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // v1.5.57：大屏平板横屏改用常驻侧栏（不再有抽屉推拉）；手机与平板竖屏仍走原抽屉。
    val isWide = isWideLayout()

    // v1.6.4：列表行右侧「⋮」打开的那首歌。非空 = 歌曲信息面板正开着。
    // 面板本体（TrackInfoSheet）只认一个 Song，跟"当前在放哪首"无关，所以任何一行都能直接开。
    var infoSong by remember { mutableStateOf<Song?>(null) }
    val openInfo: (Song) -> Unit = remember { { s: Song -> infoSong = s } }

    // v1.6.4：面板是深色底 + 一层黑遮罩，它/评论页盖着时状态栏图标得是白的；
    // 关掉后按当前主题还原（评论页退出时统一刷白，从浅色首页点进去再退出来会白字看不见）。
    // 播放页 / 队列页亮着的时候不碰——那两处各自管（MorphPlayerHost 的 pageRevealed）。
    val themeMode by com.lianglei.nasmusic.data.ThemePrefs.mode.collectAsStateWithLifecycle()
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val darkTheme = com.lianglei.nasmusic.data.ThemePrefs.resolveDark(themeMode, systemDark)
    LaunchedEffect(infoSong, PlayerPage.showComments, darkTheme) {
        val overlay = infoSong != null || PlayerPage.showComments
        val playerPageUp = PlayerPage.progress > 0.02f || PlayerPage.showQueue
        if (!overlay && playerPageUp) return@LaunchedEffect
        val w = (context as? android.app.Activity)?.window ?: return@LaunchedEffect
        androidx.core.view.WindowInsetsControllerCompat(w, w.decorView)
            .isAppearanceLightStatusBars = if (overlay) false else !darkTheme
    }

    if (isWide) {
        Box(Modifier.fillMaxSize()) {
            HomeContent(
                nav = nav,
                searchTriggerState = searchTriggerState,
                drawerOpenState = drawerOpenState,
                onOpenDrawer = {},
                onCloseDrawer = {},
                isWide = true,
                onMore = openInfo
            )
            // v1.5.70：平板横屏也换成同一个控件（morph），播放页不再是另一个浮层
            // v1.5.80：把 nav 传进去——播放页「更多」面板里的艺术家 / 专辑要跳详情页
            MorphPlayerHost(nav = nav)
            // v1.6.4：列表「⋮」开的歌曲信息面板——比播放条/评论页更靠上层
            ListSongInfoSheet(song = infoSong, nav = nav, onDismiss = { infoSong = null })
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
    AndroidView(
        factory = { ctx ->
            // v1.5.14 推动式：右侧内容容器，抽屉滑动时按同一比例右移
            val contentView = ComposeView(ctx).apply {
                // 底色跟随所选主题（跟随系统 / 白天 / 夜间），避免 Compose 首帧绘制前透出窗口默认白
                val systemNight = (ctx.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                val night = com.lianglei.nasmusic.data.ThemePrefs.resolveDark(
                    com.lianglei.nasmusic.data.ThemePrefs.mode.value, systemNight
                )
                setBackgroundColor(if (night) 0xFF000000.toInt() else 0xFFF2F3F5.toInt())
                setContent {
                    HomeContent(
                        nav = nav,
                        searchTriggerState = searchTriggerState,
                        drawerOpenState = drawerOpenState,
                        onOpenDrawer = { drawerLayoutRef?.openDrawer(GravityCompat.START) },
                        onCloseDrawer = { drawerLayoutRef?.closeDrawer(GravityCompat.START) },
                        isWide = false,
                        // v1.6.6：这里漏传 onMore，手机上「⋮」拿到的是 null → 点击被禁用，
                        // 表现就是"点了没反应"（平板横屏那条分支当时传了，所以只有手机坏）
                        onMore = openInfo
                    )
                }
            }
            SwipeDrawerLayout(ctx).apply {
                // 推动式抽屉：无遮罩，内容被抽屉推开
                setScrimColor(android.graphics.Color.TRANSPARENT)
                addDrawerListener(object : DrawerLayout.DrawerListener {
                    override fun onDrawerStateChanged(state: Int) {}
                    // 抽屉露出多少，右侧内容就同步右移多少（1:1，位移量 = 抽屉宽度）
                    override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                        contentView.translationX = drawerWidthPx * slideOffset
                    }
                    override fun onDrawerOpened(drawerView: View) {
                        drawerOpenState.value = true
                        contentView.translationX = drawerWidthPx
                    }
                    override fun onDrawerClosed(drawerView: View) {
                        drawerOpenState.value = false
                        contentView.translationX = 0f
                    }
                })

                // 右侧主内容（Compose）
                addView(
                    contentView,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )

                // 左侧抽屉面板（Compose，被推开露出）
                addView(
                    ComposeView(ctx).apply {
                        setContent {
                            DrawerPanel(
                                nav = nav,
                                onCloseDrawer = { closeDrawer(GravityCompat.START) }
                            )
                        }
                    },
                    DrawerLayout.LayoutParams(drawerWidthPx.toInt(), ViewGroup.LayoutParams.MATCH_PARENT)
                        .apply { gravity = Gravity.START }
                )
            }
        },
        update = { drawerLayoutRef = it },
        modifier = Modifier.fillMaxSize()
    )

    // v1.5.18 固定播放条：迷你播放条画在抽屉层之上（页面被推开时它不跟着走），
    // 全局只有这一份，抽屉开合/页面切换都影响不到它的位置。
    // v1.5.66（分支 feature/morph-player）：播放条与播放页是同一个控件——
    // 底边钉在屏幕底部的一个容器，高度随拖动长大，封面/标题在里面同比例长大；
    // 原来「播放条 + 独立播放页浮层」的两份实现在这个分支上不再参与手机布局。
    MorphPlayerHost(nav = nav)
    // v1.6.4：列表「⋮」开的歌曲信息面板——比播放条/评论页更靠上层
    ListSongInfoSheet(song = infoSong, nav = nav, onDismiss = { infoSong = null })
    }
}

/** 迷你播放条（手机 / 平板共用）：抽状态 + 打开播放页 / 队列页。 */
@Composable
private fun HomeMiniPlayer(context: Context, modifier: Modifier = Modifier) {
    val queue by PlayerManager.queue.collectAsStateWithLifecycle()
    val currentIndex by PlayerManager.currentIndex.collectAsStateWithLifecycle()
    val isPlaying by PlayerManager.isPlaying.collectAsStateWithLifecycle()
    val buffering by PlayerManager.buffering.collectAsStateWithLifecycle()
    // 拖动换算进度要用屏高：录屏里页面顶边 = (1-p)·屏高，跟手比例就是 1:1
    val screenHeightPx = with(LocalDensity.current) {
        LocalConfiguration.current.screenHeightDp.dp.toPx()
    }
    MiniPlayer(
        song = queue.getOrNull(currentIndex),
        isPlaying = isPlaying,
        buffering = buffering,
        onClick = { PlayerPage.openFromTap() },
        onQueue = { PlayerPage.openFromTap(showQueuePage = true) },
        onTouchDown = { PlayerPage.prewarm() },
        onOpenDragStart = { PlayerPage.dragBegin(screenHeightPx) },
        onOpenDrag = { dy -> PlayerPage.dragBy(dy) },
        onOpenDragEnd = { vy -> PlayerPage.dragEnd(vy) },
        modifier = modifier
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeContent(
    nav: NavHostController,
    searchTriggerState: MutableState<Boolean>,
    drawerOpenState: MutableState<Boolean>,
    onOpenDrawer: () -> Unit,
    onCloseDrawer: () -> Unit,
    isWide: Boolean = false,
    /** v1.6.4：列表行右侧「⋮」的落点——由 HomeRoot 把这首歌塞进歌曲信息面板 */
    onMore: ((Song) -> Unit)? = null
) {
    val context = LocalContext.current
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.hierarchy?.firstOrNull()?.route
    val drawerOpen by drawerOpenState
    val searchTrigger by searchTriggerState

    // v1.5.83：顶栏自己补状态栏留白（不依赖顶栏内部的默认 inset）。
    // 能读到窗口 inset 就用 inset（平板/竖屏/横屏都跟系统一致）；读不到（本页实测为 0）
    // 就退回系统状态栏高度，保证汉堡 / 标题 / 放大镜始终落在状态栏下方。
    val density = LocalDensity.current
    val statusInsetPx = WindowInsets.statusBars.getTop(density)
    val fallbackStatusBarPx = remember(context) { systemStatusBarPx(context) }
    val topClearance = with(density) {
        val px = if (statusInsetPx > 0) statusInsetPx else fallbackStatusBarPx
        // 两道兜底都取不到时（极少数定制 ROM 没有 status_bar_height 资源）按 24dp 走：
        // 宁可多留一点，也不能让三个控件再压回状态栏上
        if (px > 0) px.toDp() else 24.dp
    }

    val currentSource by SourceManager.current.collectAsStateWithLifecycle()
    val songs by SourceManager.songs.collectAsStateWithLifecycle()
    val loading by SourceManager.loading.collectAsStateWithLifecycle()
    val playlists by SourceManager.playlists.collectAsStateWithLifecycle()
    val playlistsLoading by SourceManager.playlistsLoading.collectAsStateWithLifecycle()

    // 打开播放页（v1.5.63）：同窗口浮层 + 自绘动画，点按是纯平移软着陆，拖动跟手
    fun openPlayer(showQueue: Boolean = false) {
        PlayerPage.openFromTap(showQueuePage = showQueue)
    }

    val isDetail = currentRoute?.startsWith("artist/") == true ||
            currentRoute?.startsWith("album/") == true ||
            currentRoute?.startsWith("folder/") == true ||
            currentRoute?.startsWith("fbrowse/") == true ||
            currentRoute?.startsWith("playlist/") == true

    val title = when {
        currentRoute == "songs" -> stringResource(R.string.songs)
        currentRoute == "albums" -> stringResource(R.string.albums)
        currentRoute == "artists" -> stringResource(R.string.artists)
        currentRoute == "folders" -> stringResource(R.string.folders)
        currentRoute == "playlists" -> stringResource(R.string.playlists)
        currentRoute == "scan" -> stringResource(R.string.media_source)
        currentRoute?.startsWith("folder/") == true -> backStack?.arguments?.getString("name") ?: ""
        currentRoute?.startsWith("fbrowse/") == true -> {
            (backStack?.arguments?.getString("path") ?: "").trim('/').split('/').filter { it.isNotEmpty() }.lastOrNull() ?: stringResource(R.string.folder)
        }
        currentRoute?.startsWith("artist/") == true -> backStack?.arguments?.getString("name") ?: ""
        currentRoute?.startsWith("album/") == true -> {
            val albumId = backStack?.arguments?.getString("albumId")?.toLongOrNull() ?: 0L
            songs.find { it.albumId == albumId }?.album ?: ""
        }
        currentRoute?.startsWith("playlist/") == true -> {
            val guid = backStack?.arguments?.getString("guid")
            playlists.find { it.guid == guid }?.name ?: stringResource(R.string.default_playlist)
        }
        else -> "NAS Music"
    }

    // v1.5.57：平板横屏 = 左侧常驻导航栏 + 右侧内容（不再推拉抽屉）；手机/平板竖屏仍是单栏 + 抽屉。
    Row(Modifier.fillMaxSize()) {
        if (isWide) {
            PadSidebar(nav = nav, currentRoute = currentRoute)
            // 侧栏与内容区之间的 1dp 细线（深色主题下两者都接近纯黑，靠它区分层级）
            Box(
                Modifier.width(1.dp).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            )
        }
        // 右侧内容区：手机/竖屏时 weight(1f) 即整屏宽（行为与改造前一致），平板横屏时=屏宽-侧栏宽
        Box(Modifier.weight(1f).fillMaxHeight()) {
        Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // 顶栏始终显示：播放页/队列页是 Scaffold 之上的全屏浮层（见文件末尾），天然覆盖顶栏，
            // 不再用条件隐藏——否则点歌瞬间顶栏先消失、列表上跳
            CenterAlignedTopAppBar(
                // v1.5.83：状态栏留白统一由上面这层 padding 负责，顶栏内部 inset 归零，
                // 免得两处各补一次（本页 inset 读出来是 0 时也不至于完全没有留白）
                modifier = Modifier.padding(top = topClearance),
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text(title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 18.sp) },
                navigationIcon = {
                    // 平板横屏侧栏常驻：不再需要菜单按钮，只有详情页保留返回箭头
                    if (isWide) {
                        if (isDetail) {
                            IconButton(onClick = { nav.popBackStack() }) {
                                Icon(Icons.Filled.ArrowBack, null)
                            }
                        }
                    } else {
                        IconButton(onClick = {
                            if (isDetail) nav.popBackStack()
                            else if (drawerOpen) onCloseDrawer()
                            else onOpenDrawer()
                        }) {
                            Icon(
                                if (isDetail) Icons.Filled.ArrowBack
                                else if (drawerOpen) Icons.Filled.Close
                                else Icons.Filled.Menu,
                                null
                            )
                        }
                    }
                },
                actions = {
                    when {
                        currentRoute == "songs" ->
                            IconButton(onClick = { searchTriggerState.value = !searchTriggerState.value }) {
                                Icon(Icons.Filled.Search, null)
                            }
                        currentRoute == "albums" || currentRoute == "artists" || currentRoute?.startsWith("artist/") == true ->
                            Icon(Icons.Filled.ViewList, null)
                        else -> {}
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        },
        bottomBar = {
            // v1.5.18：真正的播放条移到 HomeRoot 顶层（固定不随抽屉推动），
            // 这里只留同高的占位，保证列表底部内边距（innerPadding）与之前完全一致，
            // 歌曲列表最后一行不会被播放条盖住。
            Spacer(Modifier.height(MINI_PLAYER_HEIGHT))
        }
    ) { pad ->
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().padding(pad)) {
                NavHost(
                    nav,
                    startDestination = "songs",
                    // 推拉门式 1:1 同步转场：新页面从右全宽滑入、旧页面以同速向左全宽退出，
                    // 同一时刻两页各占半屏、无重叠；clipToBounds 保证退出页面在 Content 边界被
                    // 裁剪，不会滑到左侧抽屉图层之上
                    modifier = Modifier.clipToBounds(),
                    enterTransition = { slideInHorizontally(initialOffsetX = { it }, animationSpec = tween(300)) },
                    exitTransition = { slideOutHorizontally(targetOffsetX = { -it }, animationSpec = tween(300)) },
                    popEnterTransition = { slideInHorizontally(initialOffsetX = { -it }, animationSpec = tween(300)) },
                    popExitTransition = { slideOutHorizontally(targetOffsetX = { it }, animationSpec = tween(300)) }
                ) {
                    composable("songs") {
                        SongListScreen(
                            songs, loading, searchTrigger,
                            onPlay = { list, idx -> PlayerManager.playQueue(list, idx); openPlayer() },
                            onShuffle = { list -> PlayerManager.shufflePlay(list); openPlayer() },
                            onMore = onMore
                        )
                    }
                    composable("albums") { AlbumGridScreen(songs, onOpenAlbum = { albumId -> nav.navigate("album/$albumId") }) }
                    composable("artists") { ArtistListScreen(songs, onOpenArtist = { name -> if (name.isNotBlank()) nav.navigate("artist/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")) }) }
                    composable("folders") {
                        if (currentSource == MusicSource.FEINIU) {
                            FolderBrowserScreen(
                                songs = songs,
                                currentPath = "",
                                onOpenFolder = { path -> if (path.isNotBlank()) nav.navigate("fbrowse/" + java.net.URLEncoder.encode(path, "UTF-8").replace("+", "%20")) },
                                onPlay = { list, idx -> PlayerManager.playQueue(list, idx); openPlayer() },
                                onMore = onMore
                            )
                        } else {
                            FolderListScreen(songs, onOpenFolder = { name -> if (name.isNotBlank()) nav.navigate("folder/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")) })
                        }
                    }
                    composable("playlists") { PlaylistScreen(playlists = playlists, loading = playlistsLoading, onOpenPlaylist = { guid -> nav.navigate("playlist/$guid") }) }
                    composable("scan") { ScanSourceScreen() }
                    composable("library") { NasLibraryScreen(onBack = { nav.popBackStack() }, onOpenFeiniuLogin = { nav.navigate("fn-login") }) }
                    composable("fn-login") { FeiniuLoginScreen(onBack = { nav.popBackStack() }, onSuccess = { nav.popBackStack("library", false) }) }
                    composable("stats") { StatsScreen(songs, onBack = { nav.popBackStack() }, onPlay = { list, idx -> PlayerManager.playQueue(list, idx); openPlayer() }) }
                    composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
                    composable("about") { AboutScreen() }
                    composable("artist/{name}") { backStackEntry ->
                        val name = backStackEntry.arguments?.getString("name") ?: ""
                        ArtistDetailScreen(name, songs, onPlay = { list, idx -> PlayerManager.playQueue(list, idx); openPlayer() }, onOpenAlbum = { albumId -> nav.navigate("album/$albumId") }, onMore = onMore)
                    }
                    composable("album/{albumId}") { backStackEntry ->
                        val albumId = backStackEntry.arguments?.getString("albumId")?.toLongOrNull() ?: 0L
                        AlbumDetailScreen(albumId, songs, onPlay = { list, idx -> PlayerManager.playQueue(list, idx); openPlayer() }, onOpenArtist = { name -> if (name.isNotBlank()) nav.navigate("artist/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")) })
                    }
                    composable("folder/{name}") { backStackEntry ->
                        val name = backStackEntry.arguments?.getString("name") ?: ""
                        FolderDetailScreen(name, songs, { list, idx -> PlayerManager.playQueue(list, idx); openPlayer() }, onMore = onMore)
                    }
                    composable("fbrowse/{path}") { backStackEntry ->
                        val path = backStackEntry.arguments?.getString("path") ?: ""
                        FolderBrowserScreen(
                            songs = songs,
                            currentPath = path,
                            onOpenFolder = { p -> if (p.isNotBlank()) nav.navigate("fbrowse/" + java.net.URLEncoder.encode(p, "UTF-8").replace("+", "%20")) },
                            onPlay = { list, idx -> PlayerManager.playQueue(list, idx); openPlayer() },
                            onMore = onMore
                        )
                    }
                    composable("playlist/{guid}") { backStackEntry ->
                        val guid = backStackEntry.arguments?.getString("guid") ?: ""
                        var playlistSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
                        // v1.5.11：歌单曲目要联网拉，拉取期间不要一上来就显示空列表
                        var playlistLoading by remember { mutableStateOf(currentSource == MusicSource.FEINIU) }
                        LaunchedEffect(guid, currentSource) {
                            if (currentSource == MusicSource.FEINIU) {
                                playlistSongs = SourceManager.fetchPlaylistTracks(guid)
                                playlistLoading = false
                            } else {
                                playlistSongs = songs
                                playlistLoading = false
                            }
                        }
                        val plName = playlists.find { it.guid == guid }?.name ?: stringResource(R.string.default_playlist)
                        if (playlistLoading && playlistSongs.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        } else {
                            PlaylistDetailScreen(plName, playlistSongs, { idx -> PlayerManager.playQueue(playlistSongs, idx); openPlayer() }, onMore = onMore)
                        }
                    }
                }
            }
        }
    }
        // 平板横屏：播放条由 MorphPlayerHost 画（它自己会把播放条避让到侧栏右侧），
        // 这里不再另画一份，否则底部会出现两条
        }
    }

    // NAS 断线自动重连耗尽后的询问弹窗（v1.4.58）：
    // 已自动重试 5 次仍失败 → 用户选择"继续重试"或"切回本地"
    val retryPrompt by PlayerManager.retryPrompt.collectAsStateWithLifecycle()
    if (retryPrompt) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = Color(0xFF23242A),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            confirmButton = {
                TextButton(onClick = { PlayerManager.retryNow() }) {
                    Text(stringResource(R.string.retry_btn), color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { PlayerManager.switchToLocalAfterFailure() }) {
                    Text(stringResource(R.string.switch_local_btn), color = Color.White.copy(alpha = 0.7f))
                }
            },
            title = { Text(stringResource(R.string.playback_failed_title)) },
            text = {
                Text(stringResource(R.string.playback_failed_msg), fontSize = 14.sp)
            }
        )
    }
}

@Composable
private fun DrawerPanel(
    nav: NavHostController,
    onCloseDrawer: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentSource by SourceManager.current.collectAsStateWithLifecycle()
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.hierarchy?.firstOrNull()?.route

    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp) {
        Column(
            // v1.5.19：抽屉内容可纵向滚动（小屏/大字号下条目不会挤不下），
            // 纵向手势由 Compose 消费，横向仍交给 DrawerLayout 关闭，两者互不抢
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(28.dp))
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("NAS Music", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            // NAS 状态卡：当前音源 + 一键切换/进入（贴合内容宽度，右侧不留大块空白）
            Card(
                Modifier.wrapContentWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (currentSource == MusicSource.FEINIU) Icons.Filled.CloudDone else Icons.Filled.Cloud,
                            null, tint = Color(0xFFFF7A1A), modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (currentSource == MusicSource.FEINIU)
                                stringResource(R.string.source_prefix, stringResource(R.string.source_feiniu))
                            else
                                stringResource(R.string.source_prefix, stringResource(R.string.source_local)),
                            fontWeight = FontWeight.SemiBold, fontSize = 14.sp
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                if (currentSource == MusicSource.FEINIU) {
                                    SourceManager.switchTo(MusicSource.LOCAL)
                                } else {
                                    onCloseDrawer()
                                    if ("library" != currentRoute) nav.navigate("library") { launchSingleTop = true }
                                }
                            }
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.SwapHoriz, null, tint = Color(0xFFFF7A1A), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (currentSource == MusicSource.FEINIU)
                                stringResource(R.string.switch_local_music)
                            else
                                stringResource(R.string.open_nas_library),
                            color = Color(0xFFFF7A1A), fontSize = 13.sp
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.drawer_media_lib), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, bottom = 4.dp))
            DrawerGroup(mainEntries, currentRoute) { route ->
                onCloseDrawer()
                // 已在目标页则不再导航（避免 NavHost 转场动画覆盖产生重影）
                if (route != currentRoute) {
                    nav.navigate(route) {
                        launchSingleTop = true
                        popUpTo(0) { inclusive = true }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.drawer_system), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, bottom = 4.dp))
            DrawerGroup(systemEntries, currentRoute) { route ->
                onCloseDrawer()
                if (route != currentRoute) {
                    nav.navigate(route) { launchSingleTop = true }
                }
            }
            // 抽屉底部让出固定在底部的播放条高度，滚到最底也能看到最后一项
            Spacer(Modifier.height(MINI_PLAYER_HEIGHT))
        }
    }
}

@Composable
private fun DrawerGroup(entries: List<DrawerEntry>, selectedRoute: String? = null, onClick: (String) -> Unit) {
    entries.forEach { e ->
        val selected = e.route == selectedRoute
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 1.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.13f) else Color.Transparent)
                .clickable { onClick(e.route) }
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // v1.6.7-ui1：抽屉图标收敛成灰，选中项才亮橙（淡雅打底、一点骚气）
            Icon(
                e.icon, null,
                tint = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(20.dp))
            Text(
                stringResource(e.labelRes),
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        }
    }
}

/**
 * v1.5.57：平板横屏常驻侧栏。
 *
 * 与抽屉的区别：始终可见、不用拉；当前页高亮，点一下直接切，不用先开再点再关。
 * 结构与抽屉一致（音源卡 + 媒体库 + 系统），侧栏通高，底部不铺播放条。
 */
@Composable
private fun PadSidebar(nav: NavHostController, currentRoute: String?) {
    val scope = rememberCoroutineScope()
    val currentSource by SourceManager.current.collectAsStateWithLifecycle()

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.width(PAD_SIDEBAR_WIDTH).fillMaxHeight()
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(26.dp))
            Text(
                "NAS Music",
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Spacer(Modifier.height(14.dp))
            // 音源卡：当前音源 + 一键切换 / 进 NAS 库
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (currentSource == MusicSource.FEINIU) Icons.Filled.CloudDone else Icons.Filled.Cloud,
                            null, tint = Color(0xFFFF7A1A), modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (currentSource == MusicSource.FEINIU)
                                stringResource(R.string.source_prefix, stringResource(R.string.source_feiniu))
                            else
                                stringResource(R.string.source_prefix, stringResource(R.string.source_local)),
                            fontWeight = FontWeight.SemiBold, fontSize = 14.sp
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                if (currentSource == MusicSource.FEINIU) {
                                    SourceManager.switchTo(MusicSource.LOCAL)
                                } else if (currentRoute != "library") {
                                    nav.navigate("library") { launchSingleTop = true }
                                }
                            }
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.SwapHoriz, null, tint = Color(0xFFFF7A1A), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (currentSource == MusicSource.FEINIU)
                                stringResource(R.string.switch_local_music)
                            else
                                stringResource(R.string.open_nas_library),
                            color = Color(0xFFFF7A1A), fontSize = 13.sp
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                stringResource(R.string.drawer_media_lib),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, bottom = 6.dp)
            )
            DrawerGroup(mainEntries, currentRoute) { route ->
                if (route != currentRoute) {
                    nav.navigate(route) {
                        launchSingleTop = true
                        popUpTo(0) { inclusive = true }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                stringResource(R.string.drawer_system),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, bottom = 6.dp)
            )
            DrawerGroup(systemEntries, currentRoute) { route ->
                if (route != currentRoute) {
                    nav.navigate(route) { launchSingleTop = true }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** v1.5.60：播放条滑动切歌的触感参数（按视频里的 Salt Player 逐帧量出来的量级） */
private const val MINI_SWIPE_COMMIT_FRACTION = 0.26f // 拖过文本区宽度的 26% 就切歌
private const val MINI_SWIPE_FLING_VELOCITY = 1100f  // 快速甩动（px/s）也直接切歌
private const val MINI_SWIPE_EXIT_MS = 120           // 旧文字滑出（手指离开时还没滑干净的话补完）
private const val MINI_SWIPE_ENTER_MS = 260          // 新文字从同侧滑入
private const val MINI_SWIPE_ENTER_FRACTION = 0.16f  // 新文字入场起点：先被裁掉一小截再拉正
private const val MINI_SWIPE_HINT_LEAD = 1.55f       // 「下一首 / 上一首」提示相对手指的移动倍速
private const val MINI_SWIPE_HINT_START = 0.55f      // 提示的起始位置（正好在文本区右侧/左侧外）
private const val MINI_SWIPE_EDGE_LIMIT = 0.18f      // 队列到头时，反方向最多只能拉这么多
private const val MINI_SWIPE_COVER_FADE_MS = 220     // 封面交叉溶解时长

/**
 * 迷你播放条（手机 / 平板共用）。
 *
 * v1.5.60：左右滑动切歌，手感对齐 Salt Player 的录屏：
 *  - 起手后标题/歌手整块按 1:1 跟手横移，被文本区裁掉，像被"推出"播放条；
 *  - 「下一首 / 上一首」提示从滑动方向的另一侧滑进来，拖到阈值时正好停在中间；
 *  - 松手过阈值（或甩得够快）→ 旧文字补齐滑出 → 切歌 → 新文字从同侧滑入拉正；
 *   不足阈值 → 带弹簧回弹，内容退回原位；
 *  - 换歌瞬间封面原地交叉溶解（不位移、不缩放），和录屏里一致；
 *  - 队列到头时该方向有阻尼，拉不动，也不会误触发切歌。
 *
 * 实现上位移全部写在 graphicsLayer 里（绘制阶段读状态），拖动过程只重绘、不重组，
 * 保证 60/120Hz 下跟着手指走，不会因为每次移动都重组掉帧。
 */
@Composable
private fun MiniPlayer(
    song: Song?,
    isPlaying: Boolean,
    buffering: Boolean,
    onClick: () -> Unit,
    onQueue: () -> Unit,
    onTouchDown: () -> Unit = {},
    onOpenDragStart: () -> Unit = {},
    onOpenDrag: (Float) -> Unit = {},
    onOpenDragEnd: (Float) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val playMode by PlayerManager.playMode.collectAsStateWithLifecycle()
    val queue by PlayerManager.queue.collectAsStateWithLifecycle()
    val currentIndex by PlayerManager.currentIndex.collectAsStateWithLifecycle()
    val tracker = remember { VelocityTracker() }

    // 在队列两头做阻尼：顺序播放时第一首不能再往前、最后一首不能再往后
    val canNext = queue.isNotEmpty() && currentIndex >= 0 &&
            (playMode != PlayMode.SEQUENTIAL || currentIndex < queue.lastIndex)
    val canPrev = queue.isNotEmpty() &&
            (playMode != PlayMode.SEQUENTIAL || currentIndex > 0)

    var dragPx by remember { mutableFloatStateOf(0f) }
    var slotW by remember { mutableFloatStateOf(0f) }
    var swapJob by remember { mutableStateOf<Job?>(null) }
    // 「下一首 / 上一首」提示只在手在屏上（含补齐滑出的那一下）时显示，
    // 入场阶段不能再亮起来，否则新标题滑入时会闪一下提示。
    var hintOn by remember { mutableStateOf(false) }

    fun width() = slotW.coerceAtLeast(1f)

    /** 当前歌曲指纹：切歌是否真的发生了，用它判断，避免把旧标题又滑回来 */
    fun currentKeyNow(): String {
        val q = PlayerManager.queue.value
        val s = q.getOrNull(PlayerManager.currentIndex.value) ?: return ""
        return "${s.id}|${s.title}|${s.artist}"
    }

    fun animateDragTo(target: Float, spec: AnimationSpec<Float>) {
        swapJob?.cancel()
        swapJob = scope.launch {
            animate(dragPx, target, animationSpec = spec) { value, _ -> dragPx = value }
            hintOn = false
        }
    }

    fun settleBack() {
        animateDragTo(0f, spring(dampingRatio = 0.74f, stiffness = 620f, visibilityThreshold = 0.4f))
    }

    /** dir = -1 切下一首（手指左滑），+1 切上一首（手指右滑） */
    fun commit(dir: Int) {
        swapJob?.cancel()
        swapJob = scope.launch {
            val w = width()
            // 1) 先把旧文字彻底推出文本区（手指停下时往往只滑到一半）
            animate(dragPx, dir * w, animationSpec = tween(MINI_SWIPE_EXIT_MS, easing = LinearOutSlowInEasing)) { v, _ ->
                dragPx = v
            }
            hintOn = false
            // 2) 切歌：音频立刻走，视觉等新歌信息到位
            val oldKey = currentKeyNow()
            val switched = if (dir < 0) PlayerManager.nextTrack() else PlayerManager.prevTrack()
            if (!switched) {
                // 队列到头（并发情况下的兜底）：原样滑回来
                animate(dragPx, 0f, animationSpec = tween(MINI_SWIPE_ENTER_MS, easing = FastOutSlowInEasing)) { v, _ ->
                    dragPx = v
                }
                return@launch
            }
            // 3) 等新歌的标题/歌手到位（最多 1.2s），期间文本区保持空白，不会闪回旧内容
            withTimeoutOrNull(1200) {
                while (currentKeyNow() == oldKey) delay(16)
            }
            // 4) 从同侧滑入：新文字先被裁掉一小截，再弹簧拉正
            dragPx = dir * w * MINI_SWIPE_ENTER_FRACTION
            animate(dragPx, 0f, animationSpec = tween(MINI_SWIPE_ENTER_MS, easing = FastOutSlowInEasing)) { v, _ ->
                dragPx = v
            }
        }
    }

    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().height(MINI_PLAYER_HEIGHT)
                // v1.5.63：按下就先把播放页组合出来（进度 0，看不见），
                // 之后无论点开还是往上拖，都不会卡在"首帧还没画出来"上
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        awaitFirstDown(requireUnconsumed = false)
                        onTouchDown()
                    }
                }
                // v1.5.63：按住往上拖 → 播放页跟着手指长出来（Salt Player 同款手势）
                .pointerInput(Unit) {
                    val openTracker = VelocityTracker()
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            openTracker.resetTracking()
                            openTracker.addPosition(0, offset)
                            onOpenDragStart()
                        },
                        onVerticalDrag = { change, dy ->
                            change.consume()
                            openTracker.addPosition(change.uptimeMillis, change.position)
                            onOpenDrag(dy)
                        },
                        onDragEnd = {
                            val vy = runCatching { openTracker.calculateVelocity().y }.getOrDefault(0f)
                            onOpenDragEnd(vy)
                        },
                        onDragCancel = { onOpenDragEnd(0f) }
                    )
                }
                .pointerInput(canNext, canPrev) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            swapJob?.cancel()
                            swapJob = null
                            tracker.resetTracking()
                            hintOn = true
                        },
                        onHorizontalDrag = { change, delta ->
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val w = width()
                            var next = dragPx + delta
                            // 该方向不能切歌 → 阻尼到很小一段，松手必回弹
                            if (next < 0f && !canNext) next = next.coerceAtLeast(-w * MINI_SWIPE_EDGE_LIMIT)
                            if (next > 0f && !canPrev) next = next.coerceAtMost(w * MINI_SWIPE_EDGE_LIMIT)
                            dragPx = next.coerceIn(-w * 1.2f, w * 1.2f)
                        },
                        onDragEnd = {
                            val w = width()
                            val vx = runCatching { tracker.calculateVelocity().x }.getOrDefault(0f)
                            val passed = w * MINI_SWIPE_COMMIT_FRACTION
                            val flung = abs(vx) >= MINI_SWIPE_FLING_VELOCITY && abs(dragPx) > w * 0.04f
                            when {
                                dragPx < 0f && canNext && (dragPx <= -passed || (flung && vx < 0f)) -> commit(-1)
                                dragPx > 0f && canPrev && (dragPx >= passed || (flung && vx > 0f)) -> commit(1)
                                else -> settleBack()
                            }
                        },
                        onDragCancel = { settleBack() }
                    )
                }
                .padding(horizontal = 12.dp)
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MiniPlayerCover(song = song)
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier.weight(1f).fillMaxHeight().clipToBounds()
                    .onSizeChanged { slotW = it.width.toFloat() }
            ) {
                Column(
                    Modifier.fillMaxWidth().align(Alignment.CenterStart)
                        .graphicsLayer { translationX = dragPx }
                ) {
                    Text(
                        song?.title ?: stringResource(R.string.not_playing),
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontSize = 14.sp
                    )
                    Text(
                        song?.artist ?: "—",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontSize = 12.sp
                    )
                }
                // 方向提示：和手指同向移动，但走得更快，拖到切歌阈值时正好停在文本区中间。
                // 两个 Text 常驻，只改 alpha —— 拖动过程中不触发重组。
                Text(
                    stringResource(R.string.mini_swipe_next),
                    fontSize = 13.sp, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterStart).graphicsLayer {
                        val d = dragPx
                        val w = if (slotW <= 0f) 1f else slotW
                        translationX = MINI_SWIPE_HINT_LEAD * d + w * MINI_SWIPE_HINT_START
                        alpha = if (hintOn && d < 0f) (abs(d) / (w * 0.12f)).coerceIn(0f, 1f) else 0f
                    }
                )
                Text(
                    stringResource(R.string.mini_swipe_prev),
                    fontSize = 13.sp, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterStart).graphicsLayer {
                        val d = dragPx
                        val w = if (slotW <= 0f) 1f else slotW
                        translationX = MINI_SWIPE_HINT_LEAD * d - w * MINI_SWIPE_HINT_START
                        alpha = if (hintOn && d > 0f) (abs(d) / (w * 0.12f)).coerceIn(0f, 1f) else 0f
                    }
                )
            }
            if (buffering) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                IconButton(onClick = { PlayerManager.togglePlayPause() }) {
                    Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        null, modifier = Modifier.size(28.dp))
                }
            }
            IconButton(onClick = onQueue) { Icon(Icons.Filled.QueueMusic, null) }
        }
    }
}

/**
 * 播放条封面：换歌时原地交叉溶解（旧图压在底下，新图 0 → 1 淡入），
 * 和录屏里一样不位移、不缩放，避免低分辨率封面被拉变形。
 */
@Composable
private fun MiniPlayerCover(song: Song?) {
    val key = song?.let { "${it.id}|${it.coverId}|${it.albumId}" } ?: ""
    var shownKey by remember { mutableStateOf(key) }
    var shown by remember { mutableStateOf(song) }
    var previous by remember { mutableStateOf<Song?>(null) }
    val fade = remember { Animatable(1f) }

    LaunchedEffect(key) {
        if (key == shownKey) {
            if (shown == null && song != null) shown = song
            return@LaunchedEffect
        }
        if (key.isEmpty()) {
            previous = null
            shown = null
            shownKey = ""
            return@LaunchedEffect
        }
        previous = shown
        shown = song
        shownKey = key
        fade.snapTo(0f)
        fade.animateTo(1f, tween(MINI_SWIPE_COVER_FADE_MS))
        previous = null
    }

    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(6.dp))
            // v1.5.65：把封面矩形报给播放页浮层——拖动展开时内容层的缩放支点就落在这个小封面中心，
            // 于是播放页是从这个小图标"长"出来的同一个控件，而不是另做的一页盖上来
            .onGloballyPositioned { PlayerPage.barCoverRect = it.boundsInRoot() }
    ) {
        previous?.let { MiniPlayerCoverImage(it) }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }) {
            MiniPlayerCoverImage(shown)
        }
    }
}

@Composable
private fun MiniPlayerCoverImage(song: Song?) {
    AsyncImage(
        model = song?.let {
            if (it.coverId.isNotEmpty()) com.lianglei.nasmusic.data.FnApi.coverUrl(it.coverId)
            else "content://media/external/audio/albumart/${it.albumId}"
        },
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize()
    )
}

/**
 * 全屏跟手手势 DrawerLayout（v1.5.13）：
 *
 * 1. **跟手拉出**：DrawerLayout 内部用 ViewDragHelper 做拖动，但它的"边缘触发区"默认只有
 *    左缘 20dp。把该拖动器的边缘宽度补成整屏宽后，屏幕任意位置起手的右滑都会被它接管，
 *    抽屉跟着手指实时平移（推动式，内容同步被推开），不再"抬手后补一段系统动画"。
 * 2. **1/3 松手判定**：原生判定是 50%（外加速度阈值）。这里在抬手时读一次抽屉当前的
 *    露出比例：≥ 1/3 就确保展开，< 1/3 就确保弹回，覆盖原生结论（同一帧内改判，
 *    位置连续，不会看到反向跳）。
 * 3. **关闭手势保留**：抽屉打开后，面板外的左滑仍然直接关闭（原有操作习惯不变）。
 */
class SwipeDrawerLayout @JvmOverloads constructor(
    context: Context
) : DrawerLayout(context) {
    private var touchStartX = 0f
    private var touchStartY = 0f
    private val slop: Float get() = 24f * resources.displayMetrics.density

    /** 本次手势起手时抽屉是否已展开 */
    private var openedAtDown = false
    /** 本次手势是否应完全让给右侧页面（抽屉已展开且起手在页面区域） */
    private var gestureGoesToContent = false
    /** 本次手势起手点是否在"抽屉已展开时的右侧页面区域" */
    private var pageAreaAtDown = false
    /** 是否正在手动驱动"页面区域左滑关闭"的跟手位移 */
    private var manualDrag = false
    /** 手动拖动过程中抽屉露出的比例（1 = 完全展开，0 = 完全收起） */
    private var manualFrac = 1f

    init {
        // 开合状态一变就重算"边缘触发区"：收起=0（原生不抓边缘，开抽屉走手动判定），
        // 展开=只有抽屉宽度（右侧页面上的手势一律不归抽屉，避免上下滚动时把抽屉/页面带偏）
        addDrawerListener(object : DrawerListener {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) = applyEdgeSize()
            override fun onDrawerOpened(drawerView: View) = applyEdgeSize()
            override fun onDrawerClosed(drawerView: View) = applyEdgeSize()
            override fun onDrawerStateChanged(newState: Int) = applyEdgeSize()
        })
    }

    /** DrawerLayout 私有的左侧拖动器（ViewDragHelper）。取不到时全部退回原生行为。 */
    private val leftDragger: ViewDragHelper?
        get() = runCatching {
            val f = DrawerLayout::class.java.getDeclaredField("mLeftDragger")
            f.isAccessible = true
            f.get(this) as? ViewDragHelper
        }.getOrNull()

    /**
     * 边缘触发宽度：抽屉展开时缩回抽屉自身宽度（只有抽屉面板内的左滑才算关闭手势）；
     * 抽屉收起时**关闭原生边缘捕获**——开抽屉的手势改由 [dispatchTouchEvent] 里的手动
     * 判定接管（横向为主、位移超过 slop 才算）。
     *
     * v1.5.28 修复：之前收起态把边缘宽度补成整屏宽，ViewDragHelper 会把列表里每一次摁住
     * 都当成边缘起手，手指轻微右漂就把抽屉抓走拉开（表现为摁住一条列表项，整屏被推到
     * 最右、抽屉一直拉到边缘）。
     */
    private fun applyEdgeSize() {
        val w = width
        if (w <= 0) return
        val drawerW = leftDrawer()?.width ?: 0
        val edge = if (isDrawerOpen(GravityCompat.START) && drawerW > 0) drawerW else 0
        runCatching { leftDragger?.setEdgeSize(edge) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        applyEdgeSize()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        applyEdgeSize()
    }

    /**
     * 抽屉展开后，右侧主页面上的手势完全不交给抽屉：不拦截，让 Compose 列表正常上下滚动。
     * 画面上不会再有"页面被带得右移一下又瞬移回来"的抖动。
     */
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                openedAtDown = isDrawerOpen(GravityCompat.START)
                val drawerW = leftDrawer()?.width ?: 0
                gestureGoesToContent = openedAtDown && ev.x > drawerW
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val blocked = gestureGoesToContent
                gestureGoesToContent = false
                if (blocked) return false
            }
        }
        if (gestureGoesToContent) return false
        return super.onInterceptTouchEvent(ev)
    }

    /** 左侧抽屉当前露出的比例：0 = 完全收起，1 = 完全展开。 */
    private fun drawerFraction(): Float {
        val d = leftDrawer() ?: return 0f
        val w = d.width
        if (w <= 0) return 0f
        val left = d.left + d.translationX
        return ((left + w) / w).coerceIn(0f, 1f)
    }

    private fun leftDrawer(): View? {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val lp = child.layoutParams as? DrawerLayout.LayoutParams ?: continue
            if ((lp.gravity and Gravity.LEFT) == Gravity.LEFT) return child
        }
        return null
    }

    private fun draggingNow(): Boolean =
        runCatching { leftDragger?.viewDragState == ViewDragHelper.STATE_DRAGGING }.getOrDefault(false)

    /** DrawerLayout 里那个"非抽屉"的普通内容子 View（右侧主页面容器） */
    private fun contentView(): View? {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val lp = child.layoutParams as? DrawerLayout.LayoutParams ?: continue
            if (lp.gravity == Gravity.NO_GRAVITY) return child
        }
        return null
    }

    /**
     * 跟手位移：抽屉按 1:1 往左退出屏幕，右侧页面同步往右挪同样距离。
     * frac = 1 表示抽屉完全展开（抽屉视觉 left = 0，页面 translationX = 抽屉宽度）。
     *
     * 注意：DrawerLayout 收起时把左侧抽屉的布局 left 放在 -w（onScreen=0），展开时才是 0
     * （onScreen=1），原生拖动靠 offsetLeftAndRight 改 left。这里只改 translationX，
     * 必须按「目标视觉位置 - 当前布局 left」计算，不能直接写 -w*(1-frac)：
     * 收起态 base left 已是 -w，直接写会双重偏移，抽屉全程停在屏外，松手结算才被
     * openDrawer 归位——表现为拖动时抽屉一片空白、松手才显示内容。
     */
    private fun applyManualFraction(frac: Float) {
        val d = leftDrawer() ?: return
        val w = d.width.toFloat()
        if (w <= 0f) return
        manualFrac = frac.coerceIn(0f, 1f)
        val targetLeft = -w * (1f - manualFrac)
        d.translationX = targetLeft - d.left
        contentView()?.translationX = w * manualFrac
    }

    /** 松手结算：打开拖过 1/3 就展开，关闭拖过 2/3 才收起；位移量都从当前值连续过渡，不跳变。 */
    private fun settleManualDrag() {
        val start = manualFrac
        val target = if (openedAtDown) {
            if (start > 2f / 3f) 1f else 0f
        } else {
            if (start >= 1f / 3f) 1f else 0f
        }
        ValueAnimator.ofFloat(start, target).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { applyManualFraction(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    manualDrag = false
                    val d = leftDrawer() ?: return
                    val w = d.width.toFloat()
                    if (target >= 1f) {
                        // 回到完全展开：先同步 DrawerLayout 内部开合状态，再把位移归位，
                        // 否则抽屉看着是开的、内部仍记为收起，后续点按页面不会正常收起
                        if (!isDrawerOpen(GravityCompat.START)) openDrawer(GravityCompat.START, false)
                        d.translationX = 0f
                        contentView()?.translationX = w
                    } else {
                        // 立即切到原生"关闭"状态（不播动画）：先让 DrawerLayout 把自己的
                        // 偏移挪到 -w，下一帧再清掉我们加的 translationX，避免闪一下抽屉
                        closeDrawer(GravityCompat.START, false)
                        contentView()?.translationX = 0f
                        post { leftDrawer()?.translationX = 0f }
                    }
                }
            })
            start()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            touchStartX = ev.x
            touchStartY = ev.y
            manualDrag = false
            // 抽屉展开、且手指落在抽屉面板右侧的页面区域：纵向手势给页面滚动，
            // 横向左滑则由本类接管，跟手把抽屉往回推
            pageAreaAtDown = isDrawerOpen(GravityCompat.START) &&
                ev.x > (leftDrawer()?.width ?: 0)
            return super.dispatchTouchEvent(ev)
        }

        if (ev.actionMasked == MotionEvent.ACTION_CANCEL && manualDrag) {
            settleManualDrag()
            return true
        }

        if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
            if (!manualDrag &&
                getDrawerLockMode(GravityCompat.START) == DrawerLayout.LOCK_MODE_UNLOCKED
            ) {
                val dx = ev.x - touchStartX
                val dy = ev.y - touchStartY
                val horizontal = kotlin.math.abs(dx) > slop &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f
                // 展开态：起于页面区域的左滑 → 跟手关闭；收起态：页面区域的右滑 → 跟手打开。
                // 纵向滚动、摁住不动（位移没超过 slop）都不接管，手势留给列表。
                val wantClose = pageAreaAtDown && dx < -slop
                val wantOpen = !openedAtDown && dx > slop
                if (horizontal && (wantClose || wantOpen)) {
                    manualDrag = true
                    // 收起态经过 closeDrawer(false) 结算后抽屉被置为 INVISIBLE，
                    // 手动拉开时必须先恢复 VISIBLE，否则拖动过程中抽屉仍不绘制（松手才出现）
                    if (wantOpen) leftDrawer()?.visibility = View.VISIBLE
                    // 先给页面一个 CANCEL，让列表停住，避免它和抽屉位移抢手势
                    val cancel = MotionEvent.obtain(ev)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                }
            }
            if (manualDrag) {
                val w = (leftDrawer()?.width ?: 0).toFloat()
                if (w > 0f) {
                    // 关闭：frac = 1 + dx/w（dx 为负）；打开：frac = dx/w
                    val frac = if (openedAtDown) 1f + (ev.x - touchStartX) / w
                              else (ev.x - touchStartX) / w
                    applyManualFraction(frac)
                }
                return true
            }
            return super.dispatchTouchEvent(ev)
        }

        if (ev.actionMasked != MotionEvent.ACTION_UP) {
            return super.dispatchTouchEvent(ev)
        }

        if (manualDrag) {
            settleManualDrag()
            return true
        }

        // 抬手前先记下"抽屉被拖到了哪里"。super 会按原生规则开始结算动画，
        // 我们在下一帧按 1/3 结论纠正，位置连续所以看不出反向。
        // 只有"从关到开"的手势才套用 1/3 规则；抽屉本来就是展开的（用户在拖关闭），
        // 交给原生判定（拖过半 / 有甩动速度就关），否则会把手势强行拉回展开。
        val frac = drawerFraction()
        val dragged = draggingNow() || (frac > 0f && frac < 1f)
        val wantOpen = frac >= 1f / 3f
        val closingFromOpen = openedAtDown
        val result = super.dispatchTouchEvent(ev)

        if (closingFromOpen) {
            // 抽屉本来就是展开的：拖动关闭已交原生结算，页面纵向滚动也已完全放行。
            // 这里只兜底"位移不足 slop 的轻扫"（跟手拖动没被触发时也能关掉抽屉）。
            if (pageAreaAtDown) {
                val dx = ev.x - touchStartX
                val dy = ev.y - touchStartY
                if (dx < -slop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f &&
                    getDrawerLockMode(GravityCompat.START) == DrawerLayout.LOCK_MODE_UNLOCKED
                ) closeDrawer(GravityCompat.START)
            }
            return result
        }

        if (dragged) {
            post {
                if (wantOpen) {
                    if (!isDrawerOpen(GravityCompat.START) &&
                        getDrawerLockMode(GravityCompat.START) == DrawerLayout.LOCK_MODE_UNLOCKED
                    ) openDrawer(GravityCompat.START)
                } else {
                    if (isDrawerOpen(GravityCompat.START)) closeDrawer(GravityCompat.START)
                }
            }
        } else {
            // 没进入拖动：保留"抽屉已打开时左滑直接关闭"的原有交互
            val dx = ev.x - touchStartX
            val dy = ev.y - touchStartY
            if (isDrawerOpen(GravityCompat.START) &&
                getDrawerLockMode(GravityCompat.START) == DrawerLayout.LOCK_MODE_UNLOCKED &&
                dx < -slop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f
            ) closeDrawer(GravityCompat.START)
        }
        return result
    }
}
