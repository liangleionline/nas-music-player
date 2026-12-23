package com.lianglei.nasmusic.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.lianglei.nasmusic.R
import com.lianglei.nasmusic.data.FnApi
import com.lianglei.nasmusic.data.Song
import com.lianglei.nasmusic.player.PlayMode
import com.lianglei.nasmusic.player.PlayerManager
import com.lianglei.nasmusic.ui.screens.PlayerScreen
import com.lianglei.nasmusic.ui.screens.SmokeBackdrop
import com.lianglei.nasmusic.ui.screens.TrackInfoSheet
import com.lianglei.nasmusic.ui.screens.QueueScreen
import com.lianglei.nasmusic.ui.theme.NeoColors
import com.lianglei.nasmusic.ui.screens.CommentsScreen
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * v1.5.66（分支 feature/morph-player）：**播放条与播放页是同一个控件**。
 *
 * 以前是"两个东西 + 一段变换"：首页画一份播放条、播放页是另一个整屏浮层，再用 translationY /
 * scale 把它"变"成播放条的样子。曲线再准，看到的仍是两次布局、两个封面在交班。
 *
 * 这一版只留一个容器：
 *  - 容器底边钉在屏幕底部，高度 = lerp(56dp, 屏高, p)，p 由手指拖动或点按动画驱动；
 *  - 容器里只画**一张封面**和**一份标题**，几何全部由 p 插值：
 *    封面 40dp（播放条左侧那个小图）→ 页面里那块整宽方图；
 *    标题从"封面右边 14sp"长到"页面顶部 20sp"；
 *  - 播放页自己的排版一个字都没动（PlayerScreen 原样）：顶部标题行、中间封面/歌词、
 *    下面进度条三键与操作行。这里只是把它的封面和标题藏起来换成上面那两个跟手的节点，
 *    所以歌词还在右边、左滑封面才出来。
 */
internal object MorphSpec {
    val BarHeight = 56.dp
    val BarPad = 12.dp
    val BarCover = 40.dp
    val BarGap = 12.dp
    val BarCoverRadius = 6.dp
    /** 播放条右侧两个 48dp 按钮 */
    val BarButtons = 96.dp

    val PagePad = 24.dp
    val PageTopPad = 8.dp
    /** 播放页顶部标题行的最小高度 */
    val PageTitleRow = 52.dp
    /** 播放页里的 8dp 间距（标题行→封面区、封面区→底部控件、底部控件→底） */
    val PageRowGap = 8.dp
    val PageCoverRadius = 14.dp
    /** 顶部标题行右侧的投屏图标 + 12dp 间隔 */
    val PageTitleRight = 38.dp

    // ---------------- 平板横屏双栏播放页（PlayerWideContent 的原排版，只用来算 morph 的目标几何） ----------------
    /** 双栏"方形对"离屏幕边的留白（封面尺寸 = min(半屏宽, 可用高) - 2×该值） */
    val WidePagePad = 32.dp
    /** v1.5.71：封面与右侧内容块之间的间距 */
    val WideGap = 32.dp
    /** v1.5.71：封面上方给「⌄」留的空带——高度紧张时优先保证这条带子，不让「⌄」贴到封面上 */
    val WideArrowBand = 56.dp
    /** v1.5.71：方形对下面那一排按键的高度（左段 5 个功能键、右段三个走带键） */
    val WideRowH = 56.dp
    /** v1.5.71：方形对与下面那排按键之间的间距 */
    val WideRowGap = 12.dp
    /** 右栏标题块（标题 30sp + 4dp + 歌手 16sp）高度的兜底值；真值由 PlayerScreen 量出来回填 */
    val WideTitleBlockFallback = 58.dp
    val WideCoverRadius = 16.dp
    const val WideTitleSp = 30f
    const val WideArtistSp = 16f
    /** 播放页底部那排控件的高度估值（真实值由 PlayerScreen 量出来回填）
     *  v1.5.69：188dp → 205dp。按 720×1568 录屏量出来，页面态封面中心 y=652px 反解得这排约 205dp；
     *  旧估值小了 17dp，会让第一次拖动（还没量到真值）时封面终点偏高约 17dp。 */
    val PageBottomFallback = 284.dp

    const val BarTitleSp = 14f
    const val PageTitleSp = 19f
    const val BarArtistSp = 12f
    const val PageArtistSp = 13f
}

// 播放条横滑切歌的节奏：与 HomeRoot 里的 MiniPlayer 完全一致（v1.5.60 按录屏调的）
private const val SWIPE_COMMIT_FRACTION = 0.26f
private const val SWIPE_FLING_VELOCITY = 1100f
private const val SWIPE_EXIT_MS = 120
private const val SWIPE_ENTER_MS = 260
private const val SWIPE_ENTER_FRACTION = 0.16f
private const val SWIPE_HINT_LEAD = 1.55f
private const val SWIPE_HINT_START = 0.55f
private const val SWIPE_EDGE_LIMIT = 0.18f
private const val COVER_FADE_MS = 220

@Composable
internal fun MorphPlayerHost(nav: NavHostController? = null) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(scope) { PlayerPage.attach(scope) }
    // 歌词态收起播放页时封面/标题的左移量要归零，否则播放条上封面标题被移出屏幕外
    LaunchedEffect(PlayerPage.progress == 0f) {
        if (PlayerPage.progress == 0f) PlayerPage.coverSlidePx = 0f
    }

    // v1.5.73：冷启动空闲预热。播放页第一次组合（PlayerScreen 两千多行 + 歌词/调色板/
    // 烟雾背景的首帧）是冷开点歌时动效被吃掉的主因——之前只能在点击之后等它画完，
    // 等的那几百毫秒用户看到的就是"点了没反应，然后啪一下到位"。
    // 现在 App 打开约 1.5s 后（首页首帧和曲库恢复都过去了）趁空闲先把播放页
    // 在播放条高度下组合+画一帧并保留 30s：类加载、文本排版缓存、封面解码、
    // 歌词与调色板的首轮计算都提前做完，用户点第一首歌时只剩切歌本身的增量工作。
    // 进度始终为 0、背景 alpha 为 0，预热期间画面上什么都看不到。
    LaunchedEffect(Unit) {
        delay(1500)
        if (PlayerPage.progress == 0f && !PlayerPage.visible) {
            PlayerPage.prewarm(holdMs = 30_000L)
        }
    }

    val queue by PlayerManager.queue.collectAsStateWithLifecycle()
    val currentIndex by PlayerManager.currentIndex.collectAsStateWithLifecycle()
    val isPlaying by PlayerManager.isPlaying.collectAsStateWithLifecycle()
    val buffering by PlayerManager.buffering.collectAsStateWithLifecycle()
    val song = queue.getOrNull(currentIndex)
    val playMode by PlayerManager.playMode.collectAsStateWithLifecycle()

    val density = LocalDensity.current
    val cfg = LocalConfiguration.current
    // 分享弹窗等半透明 Activity 盖上来时可用高度会临时变小，封面落点跟着重算就会往上跳；
    // 屏幕尺寸按方向记最大值：弹窗盖上来时变小的值不采纳，真旋转时重新记。
    // 注意不能直接 remember 冻结首帧值——首帧 insets 可能还是 0，冻住就永久少一截、封面整体上移。
    val screenWNow = with(density) { cfg.screenWidthDp.dp.toPx() }
    val screenHNow = with(density) { cfg.screenHeightDp.dp.toPx() }
    val screenWState = remember(cfg.orientation) { mutableFloatStateOf(screenWNow) }
    val screenHState = remember(cfg.orientation) { mutableFloatStateOf(screenHNow) }
    SideEffect {
        if (screenWNow > screenWState.floatValue) screenWState.floatValue = screenWNow
        if (screenHNow > screenHState.floatValue) screenHState.floatValue = screenHNow
    }
    val screenW = screenWState.floatValue
    val screenH = screenHState.floatValue

    val barH = with(density) { MorphSpec.BarHeight.toPx() }
    val barPad = with(density) { MorphSpec.BarPad.toPx() }
    val barCover = with(density) { MorphSpec.BarCover.toPx() }
    val barGap = with(density) { MorphSpec.BarGap.toPx() }
    val barButtons = with(density) { MorphSpec.BarButtons.toPx() }
    val pagePad = with(density) { MorphSpec.PagePad.toPx() }
    val pageTopPad = with(density) { MorphSpec.PageTopPad.toPx() }
    val pageTitleRow = with(density) { MorphSpec.PageTitleRow.toPx() }
    val pageRowGap = with(density) { MorphSpec.PageRowGap.toPx() }
    val pageTitleRight = with(density) { MorphSpec.PageTitleRight.toPx() }
    val statusTopNow = WindowInsets.statusBars.getTop(density).toFloat()
    val navBottomNow = WindowInsets.navigationBars.getBottom(density).toFloat()
    val statusTopState = remember(cfg.orientation) { mutableFloatStateOf(statusTopNow) }
    val navBottomState = remember(cfg.orientation) { mutableFloatStateOf(navBottomNow) }
    SideEffect {
        if (statusTopNow > statusTopState.floatValue) statusTopState.floatValue = statusTopNow
        if (navBottomNow > navBottomState.floatValue) navBottomState.floatValue = navBottomNow
    }
    val statusTop = statusTopState.floatValue
    val navBottom = navBottomState.floatValue
    // v1.5.70：平板横屏走双栏播放页。播放条要让开左侧那块常驻侧栏（不然会盖住侧栏底部），
    // 封面 / 标题在页面态的落点也换成双栏里它们真正待的位置。
    val wide = isWideLayout()
    val barStart = if (wide) with(density) { PAD_SIDEBAR_WIDTH.toPx() } else 0f
    // 底部那排控件的真实高度：量到之前先用估值（只影响页面态封面的竖直位置，误差几 dp）
    val bottomBlock = if (PlayerPage.pageBottomBlockPx > 0f) PlayerPage.pageBottomBlockPx
    else with(density) { MorphSpec.PageBottomFallback.toPx() }
    // 只给横滑切歌的位移距离用（真正的排版宽度在各自的 layout 里按父约束算）
    val textSlotW = (screenW - barStart - (barPad + barCover + barGap) - barButtons - barPad)
        .coerceAtLeast(1f)

    // 播放页里封面所在那块区域的上下边界（屏幕坐标）：标题行下沿 → 底部控件上沿。
    // 封面在所有进度下都只在这条"屏幕坐标"的线上插值，跟容器长多高无关
    val pageCenterTop = statusTop + pageTopPad + pageTitleRow + pageRowGap
    val pageCenterBottom = (screenH - navBottom - pageRowGap - bottomBlock - pageRowGap)
        .coerceAtLeast(pageCenterTop + 1f)
    // v1.6.7-ui1：标题/歌手从顶部挪到封面下方（设计图版式），封面区域底部先留出
    // 标题块的高度，封面边长取"内容宽度"与"区域高-标题块"的较小者——
    // 矮屏上封面自动缩一点，标题和底部控件都不会被挤掉。
    val pageTitleBlock = with(density) { 52.dp.toPx() }
    val pageCoverBottom = (pageCenterBottom - pageTitleBlock).coerceAtLeast(pageCenterTop + 1f)
    // v1.6.7-ui3 按设计图量比例：封面边长 = 屏宽 70%（ui2 是 78%，把下面全挤到底部），
    // 托盘边宽 20dp，封面顶对齐在标题栏下方，标题/标签/进度依次往下排，不留大空档。
    val pageCoverTop = pageCenterTop + with(density) { 24.dp.toPx() }
    val pageSide = kotlin.math.min(screenW * 0.70f, pageCoverBottom - pageCoverTop)
        .coerceAtLeast(1f)
    val pageCy = pageCoverTop + pageSide / 2f
    val coverRadiusStart = with(density) { MorphSpec.BarCoverRadius.toPx() }
    val coverRadiusEnd = with(density) { MorphSpec.PageCoverRadius.toPx() }

    // ---- 目标落点：手机单栏 vs 平板双栏（平板那套按 PlayerWideContent 的排版算）----
    // v1.5.71：平板收成"方形对"——封面与右块边长相同、并排居中，封面尺寸公式不变。
    val widePad = with(density) { MorphSpec.WidePagePad.toPx() }
    val wideGap = with(density) { MorphSpec.WideGap.toPx() }
    val contentH = (screenH - statusTop - navBottom).coerceAtLeast(1f)
    val halfW = screenW / 2f
    // v1.5.71：方形对下面还有一排按键，算封面边长时要把这排的高度一起扣掉
    val wideRowH = with(density) { MorphSpec.WideRowH.toPx() }
    val wideRowGap = with(density) { MorphSpec.WideRowGap.toPx() }
    // 兜底几何（还没量到版面那一格时用）：按屏幕参数反推
    // 与 PlayerWideContent 同比例：封面图 = 屏高62%/屏宽38% 取小，托盘总宽=封面/0.711
    val wideSideCalc = kotlin.math.min(contentH * 0.62f, screenW * 0.38f).coerceAtLeast(1f)
    // 方形对整宽 = 2×边长 + 间距，整块水平居中 → 左缘 / 封面中心 / 右块起点都从它推
    val wideTrayWCalc = wideSideCalc / 0.711f
    val wideRightWCalc = (screenW - wideTrayWCalc * 0.84f - wideGap - widePad * 5f).coerceAtLeast(1f)
    val wideLeftCalc = ((screenW - (wideTrayWCalc * 0.84f + wideGap + wideRightWCalc)) / 2f +
        (wideTrayWCalc * 0.84f - wideSideCalc) / 2f).coerceAtLeast(0f)
    val wideBlockHCalc = wideSideCalc
    val wideTopCalc = statusTop + (contentH - wideBlockHCalc) / 2f

    // v1.5.71-pad6：优先用版面里那一格的实测矩形（PlayerWideContent 回填）。
    // 上面那套公式和版面各自按自己的口径算可用高度，两边会差出一条系统栏 ——
    // 差出来的那几十 dp 全落在右栏底边（时间那一行）上，数字就掉到封面底边下面去了。
    // 照着版面实测画，封面底边 / 右栏底边 / 标题顶边永远是同一条线。
    val wideMeasured = PlayerPage.wideCoverRect
    val wideCoverSide = wideMeasured?.width?.takeIf { it > 1f } ?: wideSideCalc
    val widePairLeft = wideMeasured?.let { it.left - PlayerPage.layerOrigin.x } ?: wideLeftCalc
    val widePairTop = wideMeasured?.let { it.top - PlayerPage.layerOrigin.y } ?: wideTopCalc
    val wideCoverCx = widePairLeft + wideCoverSide / 2f
    // 右上角那个竖排「更多」去掉了，标题占满右栏宽度
    val wideTitleW = wideRightWCalc

    val targetSide = if (wide) wideCoverSide else pageSide
    val targetCx = if (wide) wideCoverCx else screenW / 2f
    val targetCy = if (wide) widePairTop + wideCoverSide / 2f else pageCy
    val targetRadiusEnd = if (wide) with(density) { MorphSpec.WideCoverRadius.toPx() } else coverRadiusEnd
    val titleTargetX = if (wide) widePairLeft + wideCoverSide +
        (wideCoverSide / 0.711f * 0.84f - wideCoverSide) / 2f + wideGap else pagePad
    // 平板：标题从封面顶边开始（右块与封面同高、同顶）。
    // 手机 v1.6.7-ui1：标题落在封面下方 14dp 处，整宽排版（设计图版式）。
    val titleTargetTop = if (wide) widePairTop - (wideCoverSide / 0.711f * 0.84f - wideCoverSide) / 2f
    else pageCy + pageSide / 2f + with(density) { 44.dp.toPx() }
    val titleTargetW = if (wide) wideTitleW else (screenW - pagePad * 2f).coerceAtLeast(1f)
    // 平板：标题块（标题 + 歌手）在右栏里的实测高度，由 PlayerWideContent 量出来回填。
    // 文字块被"居中在 rowH 里"，所以 rowH 给成它自己的高度，顶边就正好落在 bandTop（= 封面顶边）上。
    // 之前在平板传 0，等于让它居中在一条没有高度的行里，标题会被抬到最后 build 里跑到了歌词下方。
    val titleTargetRowH = if (wide) {
        PlayerPage.wideTitleBlockPx.takeIf { it > 0f }
            ?: with(density) { MorphSpec.WideTitleBlockFallback.toPx() }
    } else with(density) { 62.dp.toPx() }
    val titleSpEnd = if (wide) MorphSpec.WideTitleSp else MorphSpec.PageTitleSp
    val artistSpEnd = if (wide) MorphSpec.WideArtistSp else MorphSpec.PageArtistSp

    LaunchedEffect(screenH) { if (screenH > 0f) PlayerPage.heightPx = screenH }

    // 这些阈值只在跨越时翻转一次，拖动过程不触发重组
    val pageOn by remember { derivedStateOf { PlayerPage.visible || PlayerPage.progress > 0.02f } }
    // v1.5.69：底部这排控件一开始就组合好。p≈0 时它被 Column 压成 0 高度、又全透明，
    // 看不见也吃不到触摸；如果等 progress>0.06 才组合，第一次组合正好落在往上拉的起始那几帧，
    // 掉的那一两帧就是用户看到的"起手一顿"。
    val controlsOn by remember { derivedStateOf { PlayerPage.progress > 0.9f } }
    val barButtonsOn by remember { derivedStateOf { PlayerPage.progress < 0.34f } }
    // 多艺术家（"A / B"）点选：先弹列表选人，再跳转；播放页与更多面板共用
    var artistChoices by remember { mutableStateOf<List<String>>(emptyList()) }
    val openArtist: (String) -> Unit = { name ->
        val parts = name.split(" / ").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size > 1) artistChoices = parts
        else nav?.let { PlayerPage.close(); openArtistPage(it, name) }
    }
    val blocking = PlayerPage.blocking

    // v1.5.72：歌曲信息面板不再让封面/标题淡出。
    // 以前（v1.5.71）封面和标题是播放页之后的兄弟节点，层级压在页面内容（含面板）之上，
    // 所以只能在面板弹出时把它们淡掉——观感就是"一开更多，封面凭空消失"。
    // 现在面板改到这两个节点**之后**组合（见文件末尾的 TrackInfoSheet），
    // 层级自然压在封面之上：面板从下往上把它盖住，没盖到的那一截还看得见。封面不再淡出。

    val ctx = LocalContext.current
    val activity = ctx as? Activity
    // 播放页是深色底：它可见时状态栏图标必须是白的（首页白天主题是深色图标）
    // v1.5.73：状态栏图标颜色只认"页面真的露出来了"（progress>0.02），不再认 visible——
    // visible 现在会在冷启动预热时提前为真（进度还是 0），按旧逻辑首页状态栏图标
    // 会被提前刷成白色，在浅色首页上几乎看不见。
    // v1.6.1：队列页也是深色（播放页同款烟雾），它开着时状态栏图标同样得是白的，
    // 否则从播放条直接开队列时，深色烟底上压着深色图标，时间电量看不见。
    val pageRevealed by remember { derivedStateOf { PlayerPage.progress > 0.02f || PlayerPage.showQueue } }
    LaunchedEffect(pageRevealed) {
        val w = activity?.window ?: return@LaunchedEffect
        WindowInsetsControllerCompat(w, w.decorView).isAppearanceLightStatusBars = !pageRevealed
    }
    DisposableEffect(Unit) {
        onDispose {
            val w = activity?.window ?: return@onDispose
            WindowInsetsControllerCompat(w, w.decorView).isAppearanceLightStatusBars = true
        }
    }

    // 返回键只在播放页真的露出来了才接管。
    // v1.5.71：原来判的是 PlayerPage.visible —— 这个状态为了复用组合，收起后还要滞留 1.5s，
    // 而且每次 close() 都会把滞留计时重排一遍。于是收起后按返回会被这里吃掉：既收不到首页
    // "再按一次退出"的 Toast，也退不出去；连按返回等于反复重排 1.5s，永远退不出去。
    // 现在只认"有进度 / 队列页开着"，播放条状态下返回键完全交还给首页。
    val backIntercept by remember {
        derivedStateOf {
            PlayerPage.showQueue || PlayerPage.showComments || PlayerPage.progress > 0.005f
        }
    }
    BackHandler(enabled = backIntercept) {
        when {
            // v1.5.81：评论页在最上面，返回键先收它
            PlayerPage.showComments -> PlayerPage.closeComments()
            PlayerPage.showQueue -> PlayerPage.showQueue = false
            else -> PlayerPage.close()
        }
    }

    val barColor = MaterialTheme.colorScheme.surface
    val onBar = MaterialTheme.colorScheme.onSurface
    val onBarDim = MaterialTheme.colorScheme.onSurfaceVariant

    // 横滑切歌的跟手位移（只在 p≈0 时接管）
    var dragPx by remember { mutableFloatStateOf(0f) }
    var swapJob by remember { mutableStateOf<Job?>(null) }
    var hintOn by remember { mutableStateOf(false) }
    val tracker = remember { VelocityTracker() }
    val canNext = queue.isNotEmpty() && currentIndex >= 0 &&
            (playMode != PlayMode.SEQUENTIAL || currentIndex < queue.lastIndex)
    val canPrev = queue.isNotEmpty() &&
            (playMode != PlayMode.SEQUENTIAL || currentIndex > 0)

    fun keyNow(): String {
        val q = PlayerManager.queue.value
        val s = q.getOrNull(PlayerManager.currentIndex.value) ?: return ""
        return "${s.id}|${s.title}|${s.artist}"
    }

    fun settleBack() {
        swapJob?.cancel()
        swapJob = scope.launch {
            // 回弹用弹簧，与 MiniPlayer 原实现一致（拖到一半松手的手感）
            animate(dragPx, 0f, animationSpec = spring(dampingRatio = 0.74f, stiffness = 620f, visibilityThreshold = 0.4f)) { v, _ ->
                dragPx = v
            }
            hintOn = false
        }
    }

    fun commit(dir: Int) {
        swapJob?.cancel()
        swapJob = scope.launch {
            val w = textSlotW
            animate(dragPx, dir * w, animationSpec = tween(SWIPE_EXIT_MS, easing = LinearOutSlowInEasing)) { v, _ ->
                dragPx = v
            }
            hintOn = false
            val old = keyNow()
            val switched = if (dir < 0) PlayerManager.nextTrack() else PlayerManager.prevTrack()
            if (!switched) {
                animate(dragPx, 0f, animationSpec = tween(SWIPE_ENTER_MS, easing = FastOutSlowInEasing)) { v, _ ->
                    dragPx = v
                }
                return@launch
            }
            withTimeoutOrNull(1200L) {
                while (keyNow() == old) delay(16)
            }
            dragPx = dir * w * SWIPE_ENTER_FRACTION
            animate(dragPx, 0f, animationSpec = tween(SWIPE_ENTER_MS, easing = FastOutSlowInEasing)) { v, _ ->
                dragPx = v
            }
        }
    }

    // v1.6.1：队列页的滑动量（1=完全收起，0=完全展开）提到这里声明——
    // 播放页的封面 / 标题 / 歌词 / 控制键要跟着它一起藏，得在容器之前就能读到它。
    val queueSlide = remember { Animatable(1f) }
    LaunchedEffect(PlayerPage.showQueue) {
        if (PlayerPage.showQueue) queueSlide.animateTo(0f, tween(280))
        else queueSlide.animateTo(1f, tween(280))
    }

    /**
     * 队列页盖住播放页的比例（0=没盖，1=全盖）。
     *
     * 前 45% 行程不淡：那会儿玻璃面板才走到半屏，封面和歌词还在它上面露着，
     * 一上来就淡会看到"还没盖到就先消失"。淡出从 45% 开始、到完全弹出正好淡完，
     * 也就是面板盖严的那一刻，下面一点内容都不剩；收起时反过来，缩到底正好全亮回来。
     */
    fun queueCoverNow(): Float {
        val open = (1f - queueSlide.value).coerceIn(0f, 1f)
        val t = ((open - 0.45f) / 0.55f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    Box(Modifier.fillMaxSize()) {
        // 1) 吞掉落在空白处的点击：播放页开着时不能在首页列表上点歌
        if (blocking) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } })
        }

        // 2) 唯一的容器：底边钉住屏幕底部，高度随 p 长大
        Box(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .layout { measurable, c ->
                    val p = PlayerPage.progress.coerceIn(0f, 1f)
                    val w = c.maxWidth.coerceAtLeast(0)
                    val full = if (c.maxHeight == Constraints.Infinity) screenH.roundToInt() else c.maxHeight
                    // 子节点要在整页坐标系里算目标位置，先把真实整页高度交出去
                    PlayerPage.fullHeightPx = full.toFloat()
                    PlayerPage.heightPx = full.toFloat()
                    val h = (barH + (full - barH) * p).roundToInt().coerceAtLeast(1)
                    // 容器此刻的真实高度交出去：底部那排控件被压扁时量到的高度不能用来算封面位置
                    PlayerPage.containerPx = h.toFloat()
                    val ph = measurable.measure(Constraints.fixed(w, h))
                    layout(w, h) { ph.place(0, 0) }
                }
                .clipToBounds()
                .drawBehind {
                    // 这块面永远是实心的：播放页自己的底色只是"洗"在它上面（p≈0.28 才盖实），
                    // 所以往上拉的过程中不会透出首页列表
                    if (barStart <= 0f) {
                        drawRect(barColor)
                    } else {
                        // v1.5.70 平板：左侧常驻侧栏那条要通高，播放条只铺侧栏右侧；
                        // 一旦开始往上拉（有进度）整块面才铺满全宽，那时露出来的本来就是整屏双栏页
                        val p = PlayerPage.progress.coerceIn(0f, 1f)
                        drawRect(
                            barColor,
                            topLeft = Offset(barStart, 0f),
                            size = Size((size.width - barStart).coerceAtLeast(0f), size.height)
                        )
                        if (p > 0f) {
                            drawRect(
                                barColor,
                                size = Size(barStart, size.height),
                                alpha = (p / 0.02f).coerceIn(0f, 1f)
                            )
                        }
                    }
                }
                // 按下就把播放页组合出来（进度 0、看不见）：拖开/点开时不会卡在"首帧还没画出来"
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        awaitFirstDown(requireUnconsumed = false)
                        PlayerPage.prewarm()
                    }
                }
                // 竖向拖动：p≈0 时往上拉开页、页开着时往下拖收起
                .pointerInput(Unit) {
                    val vt = VelocityTracker()
                    var active = false
                    detectVerticalDragGestures(
                        onDragStart = { off ->
                            // 队列页 / 评论页盖着的时候，竖向拖动不归播放页管
                            active = !PlayerPage.showQueue && !PlayerPage.showComments
                            if (active) {
                                PlayerPage.dragBegin(screenH)
                                vt.resetTracking()
                                vt.addPosition(0, off)
                            }
                        },
                        onVerticalDrag = { change, dy ->
                            if (active) {
                                change.consume()
                                vt.addPosition(change.uptimeMillis, change.position)
                                PlayerPage.dragBy(dy)
                            }
                        },
                        onDragEnd = {
                            if (active) {
                                val vy = runCatching { vt.calculateVelocity().y }.getOrDefault(0f)
                                PlayerPage.dragEnd(vy)
                            }
                            active = false
                        },
                        onDragCancel = {
                            if (active) PlayerPage.abortDrag()
                            active = false
                        }
                    )
                }
                // 横滑切歌：只有播放条状态（p≈0）接管，页面开着时不抢歌词/进度条的手势
                .pointerInput(canNext, canPrev) {
                    var started = false
                    detectHorizontalDragGestures(
                        onDragStart = {
                            started = PlayerPage.progress < 0.02f
                            if (started) {
                                swapJob?.cancel()
                                swapJob = null
                                tracker.resetTracking()
                                hintOn = true
                            }
                        },
                        onHorizontalDrag = { change, delta ->
                            if (!started) return@detectHorizontalDragGestures
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val w = textSlotW
                            var next = dragPx + delta
                            if (next < 0f && !canNext) next = next.coerceAtLeast(-w * SWIPE_EDGE_LIMIT)
                            if (next > 0f && !canPrev) next = next.coerceAtMost(w * SWIPE_EDGE_LIMIT)
                            dragPx = next.coerceIn(-w * 1.2f, w * 1.2f)
                        },
                        onDragEnd = {
                            if (!started) return@detectHorizontalDragGestures
                            val w = textSlotW
                            val vx = runCatching { tracker.calculateVelocity().x }.getOrDefault(0f)
                            val passed = w * SWIPE_COMMIT_FRACTION
                            val flung = abs(vx) >= SWIPE_FLING_VELOCITY && abs(dragPx) > w * 0.04f
                            when {
                                dragPx < 0f && canNext && (dragPx <= -passed || (flung && vx < 0f)) -> commit(-1)
                                dragPx > 0f && canPrev && (dragPx >= passed || (flung && vx > 0f)) -> commit(1)
                                else -> settleBack()
                            }
                            started = false
                        },
                        onDragCancel = {
                            if (started) settleBack()
                            started = false
                        }
                    )
                }
                // 点一下播放条 = 打开播放页（页面开着时这里不当"点空白收起"）
                .pointerInput(barStart) {
                    detectTapGestures { off ->
                        // v1.5.70 平板：容器是满宽的，但播放条只从侧栏右边开始画；
                        // 落在侧栏那条上的点击不算点播放条，免得侧栏底部的条目点不动还误开播放页
                        val onBarArea = barStart <= 0f || off.x >= barStart || PlayerPage.progress > 0.05f
                        if (onBarArea && PlayerPage.progress < 0.05f) PlayerPage.openFromTap()
                    }
                }
        ) {
            // 2.1 播放页本身：排版与 main 完全一致，只是它的封面和标题由下面两个节点代替
            if (pageOn) {
                DisposableEffect(Unit) {
                    onDispose { PlayerPage.pageDrawn = false }
                }
                // v1.5.72：告诉 PlayerPage "这一页真的画出来了"，点开的展开动画等的就是它。
                // 只报"排完版"不够——首次绘制（封面解码、歌词换行、烟雾渐变第一帧）还要一两百毫秒，
                // 那几帧同样会把 300ms 的 tween 吃掉；这个钩子落在绘制阶段，是最晚也最准的时机。
                Box(
                    Modifier.fillMaxSize().drawWithContent {
                        drawContent()
                        // v1.5.73：先画完内容再回报。以前在 drawContent 之前就置位，
                        // 等动画的那边一看到 pageDrawn 就起步，首帧绘制的后半截
                        // （封面/烟雾的图层记录）正好压在动画第一帧上。
                        if (!PlayerPage.pageDrawn) PlayerPage.pageDrawn = true
                    }
                ) {
                    PlayerScreen(
                        onOpenQueue = { PlayerPage.showQueue = true },
                        backgroundRunning = blocking,
                        onClose = { PlayerPage.close() },
                        openProgress = { PlayerPage.progress },
                        contentMix = { 1f },   // 文字层按进度淡入；缩放被 morphMode 关掉
                        morphMode = true,
                        morphControlsOn = controlsOn,
                        // v1.6.1：队列页盖上来时把这一页的内容整层藏掉（封面/标题由旁边的节点画，另算）
                        queueCover = { queueCoverNow() },
                        onOpenAlbum = nav?.let { n -> { albumId: Long ->
                            PlayerPage.close()
                            openAlbumPage(n, albumId)
                        } },
                    )
                }
            }

            // 2.2 唯一那张封面：播放条 40dp 小方图 → 页面里那块方图（手机=整宽，平板=左栏）
            MorphCover(
                song = song,
                barH = barH,
                barStart = barStart,
                barPad = barPad,
                barCover = barCover,
                targetSide = targetSide,
                targetCx = targetCx,
                targetCy = targetCy,
                radiusStart = coverRadiusStart,
                radiusEnd = targetRadiusEnd,
                fitInside = wide,
                queueCover = { queueCoverNow() },
            )

            // 2.3 唯一那份标题 / 歌手：从"封面右边"长到页面里的标题位（手机顶部 / 平板右栏）
            Box(Modifier.graphicsLayer { translationX = PlayerPage.coverSlidePx }) {
            MorphTitle(
                song = song,
                barH = barH,
                barStart = barStart,
                barPad = barPad,
                barCover = barCover,
                barGap = barGap,
                barButtons = barButtons,
                targetX = titleTargetX,
                targetTop = titleTargetTop,
                targetW = titleTargetW,
                targetRowH = titleTargetRowH,
                titleSpEnd = titleSpEnd,
                artistSpEnd = artistSpEnd,
                hintW = textSlotW,
                barTitleColor = onBar,
                barArtistColor = onBarDim,
                dragPx = dragPx,
                hintOn = hintOn,
                queueCover = { queueCoverNow() },
                onOpenArtist = if (nav == null) null else openArtist,
            )
            }

            // 2.35 歌曲信息（更多）面板：v1.5.72 挪到封面/标题**之后**组合，层级压在它们上面。
            // 这样面板往上弹的时候是把封面盖住（没盖到的那一截照旧看得见），
            // 而不是像以前那样让封面淡出——观感上"一开更多封面就凭空消失"。
            // 也顺带干掉了那 160ms 的 sheetAlpha：它以前在组合里读动画状态，
            // 面板每弹/收一次整个外壳就跟着重组 160ms。
            if (PlayerPage.sheetOpen && pageOn && song != null) {
                TrackInfoSheet(
                    song = song,
                    ctx = ctx,
                    onDismiss = { PlayerPage.sheetOpen = false },
                    // v1.5.80：艺术家 / 专辑两行可点。点完先收播放页（缩回底部播放条），
                    // 再把首页导航到对应的艺术家页 / 专辑页——播放页是画在内容之上的浮层，
                    // 不收起的话跳过去也是被它整屏盖住，看着像"点了没反应"。
                    // v1.6.4：`if (nav == null) null else {...}` 会被 K2 误报"条件永远为真"，
                    // 换成 `?.let`（语义一样：nav 为空时这两行不可点）。
                    onOpenArtist = if (nav == null) null else openArtist,
                    onOpenAlbum = nav?.let { n -> { albumId: Long ->
                        PlayerPage.close()
                        openAlbumPage(n, albumId)
                    } },
                    // v1.5.81：评论行——评论页是播放页内的浮层，不收起播放页，返回键回来还是这首歌
                    // v1.6.5：把面板上那个评论数一起带过去，评论页顶部直接显示同一个数
                    onOpenComments = { qqId, count ->
                        PlayerPage.openComments(qqId, song.title, song.artist, count)
                    },
                )
            }

            if (artistChoices.isNotEmpty()) {
                AlertDialog(
                    onDismissRequest = { artistChoices = emptyList() },
                    containerColor = Color(0xFF23242A),
                    title = { Text("选择艺术家", color = Color(0xFFF5F5F7), fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
                    text = {
                        Column {
                            artistChoices.forEach { name ->
                                Text(
                                    name,
                                    color = Color(0xFFF5F5F7),
                                    fontSize = 16.sp,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable {
                                            artistChoices = emptyList()
                                            nav?.let { PlayerPage.close(); openArtistPage(it, name) }
                                        }
                                        .padding(vertical = 12.dp)
                                )
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        Text("取消", color = Color(0xFFFF7A1A), modifier = Modifier.clickable { artistChoices = emptyList() }.padding(8.dp))
                    }
                )
            }

            // 2.4 播放条右侧两个按钮：只在播放条状态存在，随面板洗色淡出
            if (barButtonsOn) {
                Row(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .height(MorphSpec.BarHeight)
                        .padding(end = MorphSpec.BarPad)
                        .graphicsLayer {
                            // v1.6.1：乘以队列页的隐藏比例，玻璃盖上来时这两个键一起藏
                            alpha = ((1f - PlayerPage.bgAlphaOf(PlayerPage.progress.coerceIn(0f, 1f)))
                                    * (1f - queueCoverNow())).coerceIn(0f, 1f)
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (buffering) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = { PlayerManager.togglePlayPause() }) {
                            Icon(
                                if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = if (isPlaying) NeoColors.Accent else onBar,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    IconButton(onClick = { PlayerPage.openFromTap(showQueuePage = true) }) {
                        Icon(Icons.Filled.QueueMusic, contentDescription = null, tint = onBar)
                    }
                }
            }
        }

        // 3) 队列页：整屏浮层（从播放条直接开队列时容器还很矮，塞在容器里会被裁掉）
        //    v1.6.1：底下那层改成"播放页同款烟雾"，上面盖一层毛玻璃。
        //    烟那层钉死在屏幕上（不跟手滑）——它必须和播放页的烟逐帧对齐才像同一张背景，
        //    跟着面板一起滑就会看到两份烟错位；滑动的是上面这层玻璃。
        if (PlayerPage.showQueue || queueSlide.value < 1f) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    // 比面板快一点点铺住（不然从播放条直接开队列时，上半屏还露着首页列表），
                    // 但也不能太急——一开始就让烟盖满，播放条那几下按钮会先暗一下
                    alpha = ((1f - queueSlide.value) * 1.6f).coerceIn(0f, 1f)
                }
            ) {
                Box(Modifier.fillMaxSize().background(NeoColors.Bg))
                // v1.6.7-ui1：烟雾只留一层淡淡的氛围（设计图是炭灰底），不再铺满
                Box(Modifier.fillMaxSize().alpha(0.07f)) {
                    SmokeBackdrop(
                        palette = PlayerPage.smokePalette,
                        running = true,
                        centerFill = PlayerPage.smokeBase
                    )
                }
            }
            Box(
                Modifier.fillMaxSize().graphicsLayer { translationY = queueSlide.value * size.height }
            ) {
                // 队列页背景：和播放页一样的近黑炭灰渐变，不再带封面色
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(
                                NeoColors.BgTop.copy(alpha = 0.92f),
                                NeoColors.BgBottom.copy(alpha = 0.96f)
                            )
                        )
                    )
                )
                QueueScreen(onClose = { PlayerPage.showQueue = false })
            }
        }

        // 4) 评论页浮层（v1.5.81）：从右侧整屏滑入，盖在播放页上。
        //    它属于播放页内部的一层，不是首页导航的目的地——所以返回键回到的是这首歌，不是列表页。
        val commentsSlide = remember { Animatable(1f) }
        LaunchedEffect(PlayerPage.showComments) {
            if (PlayerPage.showComments) commentsSlide.animateTo(0f, tween(280))
            else commentsSlide.animateTo(1f, tween(280))
        }
        if (PlayerPage.showComments || commentsSlide.value < 1f) {
            Box(
                Modifier.fillMaxSize().graphicsLayer { translationX = commentsSlide.value * size.width }
            ) {
                CommentsScreen(
                    qqId = PlayerPage.commentQqId,
                    songTitle = PlayerPage.commentSongTitle,
                    songArtist = PlayerPage.commentSongArtist,
                    knownTotal = PlayerPage.commentTotal,
                    onClose = { PlayerPage.closeComments() },
                )
            }
        }
    }
}

/**
 * 同一个封面节点：播放条 40dp 的小方图 → 页面里那块整宽方图。
 * 位置 / 边长都在 layout 里按 progress 插值（只重排，不重组）。
 */
@Composable
private fun MorphCover(
    song: Song?,
    barH: Float,
    barStart: Float,
    barPad: Float,
    barCover: Float,
    targetSide: Float,
    targetCx: Float,
    targetCy: Float,
    radiusStart: Float,
    radiusEnd: Float,
    fitInside: Boolean,
    /** v1.6.1：队列页盖住播放页时的隐藏比例（0=原样，1=全藏） */
    queueCover: () -> Float = { 0f },
) {
    // 换歌时原地交叉溶解（不位移、不缩放），与播放条原来的处理一致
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
            previous = null; shown = null; shownKey = ""; return@LaunchedEffect
        }
        // v1.5.73-cold2：展开动画进行中、或上一张封面还没淡完就又换歌（快速连点）时
        // 直接切到最新封面，不再把中间那首垫在下面演一遍交叉溶解——
        // 否则快速切到第三首时，封面会从第一首、第二首依次闪过去。
        val snap = fade.value < 0.99f ||
                (PlayerPage.progress > 0.005f && PlayerPage.progress < 0.98f)
        if (snap) {
            previous = null
            shown = song
            shownKey = key
            fade.snapTo(1f)
            return@LaunchedEffect
        }
        previous = shown
        shown = song
        shownKey = key
        fade.snapTo(0f)
        fade.animateTo(1f, tween(COVER_FADE_MS))
        previous = null
    }
    fun modelOf(x: Song?): Any? = x?.let {
        if (it.coverId.isNotEmpty()) FnApi.coverUrl(it.coverId)
        else "content://media/external/audio/albumart/${it.albumId}"
    }
    // v1.6.7-ui1：新拟物托盘 + 橙色霓虹勾边，随展开进度淡入（量化成 8 级，拖动只重组几次）。
    // 托盘/勾边画在缩放图层里面，尺寸都要除以缩放系数 s，视觉上才是恒定的 dp。
    val coverDensity = LocalDensity.current
    val trayStep by remember {
        derivedStateOf {
            (PlayerPage.contentScaleOf(PlayerPage.progress.coerceIn(0f, 1f)) * 8f).roundToInt()
        }
    }
    val trayAlpha = trayStep / 8f
    // 浮雕托盘美术资源（阴影渐变烘焙在图里，代码只贴图缩放）
    val trayBitmap = ImageBitmap.imageResource(R.drawable.tray_neumorphic)
    val eApprox = trayAlpha
    val sApprox = ((barCover + (targetSide - barCover) * eApprox) / targetSide).coerceIn(0.02f, 1f)
    val radiusLocalDp = with(coverDensity) {
        ((radiusStart + (radiusEnd - radiusStart) * eApprox) / sApprox).toDp()
    }
    // 画布恒为「页面尺寸」，播放条上的小图靠 graphicsLayer 等比缩小：
    // 这样封面只按页面尺寸解码一次（放大后再采样会糊，缩小不会）。
    // 位置按"播放条里的原位 → 页面里的目标位"插值，参数与缩放系数 e 完全一致，
    // 也就是录屏反解出的 s = 1-(1-p)^1.8 那套：拖动时封面边走边长大，不会先沉到底再往上跑。
    Box(
        Modifier
            // v1.6.1：队列页盖上来时封面一起藏（藏在玻璃后面会透出一块方形虚影）
            .graphicsLayer { alpha = (1f - queueCover()).coerceIn(0f, 1f) }
            .layout { measurable, c ->
            val p = PlayerPage.progress.coerceIn(0f, 1f)
            val e = PlayerPage.contentScaleOf(p)
            val h = c.maxHeight.toFloat()
            val w = c.maxWidth.toFloat()
            // 横向：播放条封面中线 → 目标封面中线（手机=屏幕中线，平板=左栏中线）
            val barCx = barStart + barPad + barCover / 2f
            val cx = barCx + (targetCx - barCx) * e
            // 纵向：播放条里那条中线 → 页面里封面区域的中线。
            // p=0 时容器高度正好是播放条高度，所以播放条中线在容器坐标里就是 barH/2，
            // 这里的基准都是"容器自身的坐标"，不掺屏幕坐标，跟着容器一起长
            val barCy = barH / 2f
            val cy = barCy + (targetCy - barCy) * e
            val px = targetSide.roundToInt().coerceAtLeast(1)
            val ph = measurable.measure(Constraints.fixed(px, px))
            layout(w.roundToInt(), h.roundToInt()) {
                ph.place((cx - targetSide / 2f).roundToInt(), (cy - targetSide / 2f).roundToInt())
            }
        }
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val e = PlayerPage.contentScaleOf(PlayerPage.progress.coerceIn(0f, 1f))
                    val side = barCover + (targetSide - barCover) * e
                    val s = (side / targetSide).coerceIn(0.02f, 1f)
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                    // 播放页里左滑封面时，外面这张封面跟着滑走（歌词从右边进来）
                    translationX = PlayerPage.coverSlidePx
                }
        ) {
            // 浮雕托盘（美术资源 tray_neumorphic.png）：外阴影/左上高光/内凹槽阴影
            // 全部烘焙在图里，中间透明开口对齐封面。资源图开口占图宽 71.1%，
            // 所以贴图边长 = 封面边长 / 0.711，左上角偏移 -20.3% 封面边长。
            if (trayAlpha > 0f) {
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        // 环境光晕：封面后一团淡淡的橙色反光（设计图 C 的那点骚气）
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    NeoColors.AccentGlow.copy(alpha = 0.16f * trayAlpha),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.width * 0.78f
                            ),
                            radius = size.width * 0.78f,
                            center = center
                        )
                        val imgSide = size.width / 0.711f
                        val imgOff = -size.width * 0.203f
                        drawImage(
                            image = trayBitmap,
                            dstOffset = androidx.compose.ui.unit.IntOffset(
                                imgOff.roundToInt(), imgOff.roundToInt()
                            ),
                            dstSize = androidx.compose.ui.unit.IntSize(
                                imgSide.roundToInt(), imgSide.roundToInt()
                            ),
                            alpha = trayAlpha,
                            filterQuality = FilterQuality.High
                        )
                    }
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val e = PlayerPage.contentScaleOf(PlayerPage.progress.coerceIn(0f, 1f))
                        val side = barCover + (targetSide - barCover) * e
                        val s = (side / targetSide).coerceIn(0.02f, 1f)
                        // 视觉圆角 6dp → 20dp；图层被缩小了，半径要按同一比例放大回来
                        shape = RoundedCornerShape(
                            CornerSize((radiusStart + (radiusEnd - radiusStart) * e) / s)
                        )
                        clip = true
                    }
            ) {
                previous?.let {
                    AsyncImage(
                        model = modelOf(it), contentDescription = null,
                        contentScale = if (fitInside) ContentScale.Fit else ContentScale.Crop,
                        // 大幅缩小时用 mipmap 采样，播放条上的小图不会闪/毛
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                AsyncImage(
                    model = modelOf(shown),
                    contentDescription = null,
                    contentScale = if (fitInside) ContentScale.Fit else ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }
                )
            }
            // 橙色霓虹勾边 + 光晕：设计图里那一点"小骚气"就落在这条边上
            if (trayAlpha > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .shadow(
                            elevation = (16f / sApprox).dp,
                            shape = RoundedCornerShape(radiusLocalDp),
                            clip = false,
                            ambientColor = NeoColors.AccentGlow.copy(alpha = 0.8f * trayAlpha),
                            spotColor = NeoColors.AccentGlow.copy(alpha = 0.8f * trayAlpha)
                        )
                        .border(
                            width = (1.5f / sApprox).dp,
                            color = NeoColors.Accent.copy(alpha = 0.9f * trayAlpha),
                            shape = RoundedCornerShape(radiusLocalDp)
                        )
                )
            }
        }
    }
}

/**
 * 同一份标题 / 歌手：位置从播放条里（封面右边、竖直居中）连续挪到页面里（顶部标题行），
 * 字号 14→20sp、歌手 12→13sp、行距 0→4dp、颜色从主题色过渡到白色（页面是深色底）。
 * 位置在 layout 里按 progress 插值；字号 / 颜色 / 字重按小步量化，一次拖动只重组几次。
 */
@Composable
private fun MorphTitle(
    song: Song?,
    barH: Float,
    barStart: Float,
    barPad: Float,
    barCover: Float,
    barGap: Float,
    barButtons: Float,
    targetX: Float,
    targetTop: Float,
    targetW: Float,
    targetRowH: Float,
    titleSpEnd: Float,
    artistSpEnd: Float,
    hintW: Float,
    barTitleColor: Color,
    barArtistColor: Color,
    dragPx: Float,
    hintOn: Boolean,
    /** v1.6.1：队列页盖住播放页时的隐藏比例（0=原样，1=全藏） */
    queueCover: () -> Float = { 0f },
    onOpenArtist: ((String) -> Unit)? = null,
) {
    val titleSp by remember {
        derivedStateOf {
            val e = PlayerPage.contentScaleOf(PlayerPage.progress.coerceIn(0f, 1f))
            (MorphSpec.BarTitleSp + (titleSpEnd - MorphSpec.BarTitleSp) * e).roundToInt()
        }
    }
    val artistSp by remember {
        derivedStateOf {
            val e = PlayerPage.contentScaleOf(PlayerPage.progress.coerceIn(0f, 1f))
            (MorphSpec.BarArtistSp + (artistSpEnd - MorphSpec.BarArtistSp) * e).roundToInt()
        }
    }
    // 0..8 级：颜色 / 行距 / 字重都按它量化，跨一级才重组
    val mixStep by remember {
        derivedStateOf {
            (PlayerPage.contentScaleOf(PlayerPage.progress.coerceIn(0f, 1f)) * 8f).roundToInt()
        }
    }
    val mix = mixStep / 8f
    val titleColor = lerp(barTitleColor, Color.White, mix)
    val artistColor = lerp(barArtistColor, Color.White.copy(alpha = 0.6f), mix)
    val weight = FontWeight.Medium
    val gapDp = (4f * mix).roundToInt()

    // 走马灯只在"播放页完全展开、静止"时跑：播放条那条窄带里不滚，拖动的过程中也不滚
    val pageOpen by remember {
        derivedStateOf { PlayerPage.progress >= 0.999f }
    }
    // 换歌（或播放页重新展开）时从头再滚一遍
    val marqueeKey = song?.id ?: -1L

    Box(
        Modifier.layout { measurable, c ->
            val e = PlayerPage.contentScaleOf(PlayerPage.progress.coerceIn(0f, 1f))
            val h = c.maxHeight.toFloat()
            val w = c.maxWidth.toFloat()
            val barTextX = barStart + barPad + barCover + barGap
            val barTextW = (w - barTextX - barButtons - barPad).coerceAtLeast(1f)
            val textW = barTextW + (targetW - barTextW) * e
            val ph = measurable.measure(
                Constraints(
                    minWidth = textW.roundToInt().coerceAtLeast(1),
                    maxWidth = textW.roundToInt().coerceAtLeast(1),
                    minHeight = 0,
                    maxHeight = h.roundToInt().coerceAtLeast(1)
                )
            )
            // 两个"条带"的顶边按同一个 e 插值，基准都是容器自身的坐标：
            // 播放条那条在 p=0 时正好是容器顶边（0），页面那条是状态栏下面那个常量，
            // p=1 时容器就是整屏，两者同坐标。这样拖动中标题一直贴着"露出来的那条边"往上走，
            // 不会先沉到底部再往上跑。
            val barTop = 0f
            val bandTop = barTop + (targetTop - barTop) * e
            val x = barTextX + (targetX - barTextX) * e
            // 行高：手机页面态是"居中在 56dp 标题行里"，平板是"居中在标题块自己的高度里"（= 顶部对齐）。
            // 注意 ph 是那个 fillMaxSize 的内层 Box（高度 = 整屏），文字在里面垂直居中，
            // 所以"文字中心 = bandTop + rowH/2"，rowH 给多少就决定了文字块落在哪儿：
            //   rowH = 56dp（播放条/手机标题行）→ 居中在 56dp 条里；
            //   rowH = 标题块实测高度（平板）→ 文字块顶边正好压在 bandTop 上。
            val rowH = barH + (targetRowH - barH) * e
            val y = bandTop + (rowH - ph.height) / 2f
            layout(w.roundToInt(), h.roundToInt()) {
                ph.place(x.roundToInt(), y.roundToInt())
            }
        }
    ) {
        Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.CenterStart) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        // 横滑切歌只属于播放条状态
                        translationX = if (PlayerPage.progress > 0.02f) 0f else dragPx
                        // v1.6.1：队列页盖上来时标题/歌手一起藏
                        alpha = (1f - queueCover()).coerceIn(0f, 1f)
                    }
            ) {
                MarqueeOnceText(
                    text = song?.title ?: stringResource(R.string.not_playing),
                    color = titleColor,
                    fontSize = titleSp.sp,
                    fontWeight = weight,
                    active = pageOpen,
                    restartKey = marqueeKey,
                )
                if (gapDp > 0) Spacer(Modifier.height(gapDp.dp))
                // 只在播放页展开时挂点击层：禁用态 clickable 也会吃掉播放条的点击展开
                Box(
                    if (pageOpen && onOpenArtist != null) Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { song?.artist?.takeIf { it.isNotBlank() }?.let { onOpenArtist?.invoke(it) } }
                    else Modifier
                ) {
                MarqueeOnceText(
                    text = song?.artist ?: "—",
                    color = artistColor,
                    fontSize = artistSp.sp,
                    active = pageOpen,
                    restartKey = marqueeKey,
                )
                }
            }
            // 方向提示：和手指同向移动，但走得更快，拖到切歌阈值时正好停在文本区中间
            Text(
                stringResource(R.string.mini_swipe_next),
                fontSize = 13.sp,
                maxLines = 1,
                color = artistColor,
                modifier = Modifier.graphicsLayer {
                    val d = dragPx
                    translationX = SWIPE_HINT_LEAD * d + hintW * SWIPE_HINT_START
                    alpha = if (hintOn && d < 0f && PlayerPage.progress < 0.02f)
                        (abs(d) / (hintW * 0.12f)).coerceIn(0f, 1f) else 0f
                }
            )
            Text(
                stringResource(R.string.mini_swipe_prev),
                fontSize = 13.sp,
                maxLines = 1,
                color = artistColor,
                modifier = Modifier.graphicsLayer {
                    val d = dragPx
                    translationX = SWIPE_HINT_LEAD * d - hintW * SWIPE_HINT_START
                    alpha = if (hintOn && d > 0f && PlayerPage.progress < 0.02f)
                        (abs(d) / (hintW * 0.12f)).coerceIn(0f, 1f) else 0f
                }
            )
        }
    }
}

/** 走马灯的句间距 */
private val MarqueeGap = 48.dp
/** 走马灯速度（按参考录屏反解，约 48dp/s：一句长标题滚完十几秒，不晃眼） */
private val MarqueeSpeedPerSec = 48.dp

/**
 * 单行文本"滚一遍就停"的走马灯（v1.5.72）。
 *
 * 参考录屏（Salt Player）里的行为：标题超出可视宽度时从原位向左平移，滚过"一整句 + 一点间距"后停下，
 * 停在初始位置不再动；没超宽就还是普通单行（超宽时省略号，和以前一样）。
 * 这里摆两块同内容的文本，位移量正好等于"一整句 + 间距"——滚完那一刻第二块正好落在第一块的起点上，
 * 画面与初始态完全一致，所以收尾把位移归零看不出跳变。
 *
 * 宽度全部来自**真实排版结果**，不另建测量样式：静置那行用省略号排版，`hasVisualOverflow` 就是
 * "超没超宽"；开滚之后第一块按无约束排版，`onTextLayout` 报回来的就是整句的精确宽度。
 * 字体族 / 字距 / 行高都和真正画出来的那行一致，落点才刚好压在"第二块的正起点"上。
 */
@Composable
internal fun MarqueeOnceText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight? = null,
    /** 只有播放页完全展开、静止时才滚（播放条那条窄带里不滚） */
    active: Boolean,
    /** 变化时从头再滚一遍（换歌 / 重新展开播放页） */
    restartKey: Any?,
) {
    val density = LocalDensity.current
    var fullWidth by remember(text) { mutableFloatStateOf(0f) }
    var overflow by remember(text) { mutableStateOf(false) }
    val scrolling = active && overflow
    val offset = remember(text) { Animatable(0f) }
    // 滚到半路被收起/被换页时不瞬移归位：这期间仍用同一个双文本 Row 画，位移在 160ms 内滑回原位。
    // 否则那一下标题会突然跳回起点（v1.5.72 补）。
    var keepRow by remember(text) { mutableStateOf(false) }
    val gapPx = with(density) { MarqueeGap.toPx() }

    LaunchedEffect(restartKey, scrolling, fullWidth) {
        if (!scrolling) {
            if (offset.value != 0f) {
                keepRow = true
                offset.animateTo(0f, tween(160))
            }
            keepRow = false
            offset.snapTo(0f)
            return@LaunchedEffect
        }
        if (fullWidth <= 0f) {
            offset.snapTo(0f)
            return@LaunchedEffect
        }
        keepRow = true
        offset.snapTo(0f)
        val distance = fullWidth + gapPx
        val speedPx = with(density) { MarqueeSpeedPerSec.toPx() }.coerceAtLeast(1f)
        val durationMs = ((distance / speedPx) * 1000f).toInt().coerceAtLeast(800)
        // 跑完一遍停 5 秒再跑，如此循环
        while (true) {
            offset.animateTo(-distance, tween(durationMs, easing = LinearEasing))
            // 位移量 = 一整句 + 间距，与 0 位置画面完全等价，归零不会看到跳
            offset.snapTo(0f)
            kotlinx.coroutines.delay(5000)
        }
    }

    Box(Modifier.fillMaxWidth().clipToBounds()) {
        if (scrolling || keepRow) {
            Row(
                Modifier
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .graphicsLayer { translationX = offset.value }
            ) {
                Text(
                    text,
                    color = color,
                    fontSize = fontSize,
                    fontWeight = fontWeight,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Visible,
                    onTextLayout = { fullWidth = it.size.width.toFloat() }
                )
                Spacer(Modifier.width(MarqueeGap))
                Text(
                    text,
                    color = color,
                    fontSize = fontSize,
                    fontWeight = fontWeight,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Visible
                )
            }
        } else {
            Text(
                text,
                color = color,
                fontSize = fontSize,
                fontWeight = fontWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { r ->
                    // 只判"超没超宽"。这句排版在 morph 过程里每帧都在变，回写宽度会变成
                    // 每帧一次重组（v1.5.72 掉帧的一个来源），精确宽度交给下面滚动分支的无约束排版。
                    overflow = r.hasVisualOverflow
                }
            )
        }
    }
}

// ---------------- v1.5.80：播放页「更多」面板里艺术家 / 专辑两行的跳转 ----------------
// 走的是首页 NavHost 已有的两条路由（和专辑列表 / 艺术家列表点条目完全一样）：
//   artist/<URL 编码后的艺术家名>   album/<albumId>
// 已经在同一个目的地时不重复入栈（launchSingleTop），避免连点两下退两次。
// v1.6.4：从 private 放开为 internal——列表行「⋮」打开的信息面板（ListSongInfoSheet）
// 也要用同两条路由跳转，行为保持一致。
internal fun openArtistPage(nav: NavHostController, name: String) {
    val encoded = java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    nav.navigate("artist/$encoded") { launchSingleTop = true }
}

internal fun openAlbumPage(nav: NavHostController, albumId: Long) {
    nav.navigate("album/$albumId") { launchSingleTop = true }
}
