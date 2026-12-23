package com.lianglei.nasmusic.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsControllerCompat
import com.lianglei.nasmusic.ui.screens.PlayerScreen
import com.lianglei.nasmusic.ui.screens.QueueScreen
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.pow

/**
 * 播放页浮层（v1.5.63）。
 *
 * 为什么从独立 Activity 改回同窗口浮层：
 *  - v1.5.62 用 overridePendingTransition 走系统窗口动画，Android 14（targetSdk 34）上点开播放页
 *    完全没有动画——这版改成自己驱动的浮层，不再依赖系统窗口动画；
 *  - 更关键的是"手指按住底部播放条往上拖、播放页跟着手指长出来"这种跟手效果窗口动画做不到：
 *    手指还属于首页那个窗口，另一个 Activity 的窗口没法被这只手指驱动。
 *
 * 性能：整页只合成一次，动画和拖动只改 graphicsLayer 的 translationY / scale（RenderNode 层变换），
 * 手势过程不重组、不重新布局；烟雾背景与歌词仍各自局部更新。
 *
 * 动效参数来自对 Salt Player 录屏（Screen_Recording_20261216_114001，720×1568 / 30fps / 524 帧）的
 * 逐帧量测。v1.5.64 按量测结果重做了模型——v1.5.63 的"整页缩放 + 圆角 + 黑幕"与录屏不符，是
 * 用户反馈"跟手动画差太多"的主因：
 *  - 点按弹出：纯平移，不缩放不淡入，560ms 指数软着陆（前 37% 时间走完 93% 行程）；
 *  - 手指拖动：**面板本身不缩放、不圆角、满宽到边**（f430 行剖面实测 x=5 与 x=715 在面板内
 *    同一亮度、顶边是一条横贯全宽直线），只用 translationY = (1-p)·屏高 跟手，1:1；
 *  - 缩放的只有**面板内容**：s = 1 - (1-p)^1.8，绕 (0.16·W, 顶边) 缩放（固定原点 x≈115/720
 *    能同时复现 f430 与 f275 的封面左右边，用中心原点会偏 40~150px）；
 *  - **没有遮罩**：拖动全程露出首页的亮度比 0.997~0.998，点按弹出也只在 0.949（面板投影过境那一帧）；
 *  - 非封面内容（标题/进度/控制）随 p 淡出，封面始终不透明（f430 p=0.40 时只剩封面还亮着）；
 *  - 收起尾段面板整体淡出（f476 还有面板、f478 检测不到），视觉上是"化进底部播放条"。
 */
internal object PlayerPage {

    /** 0 = 完全收起（整页停在屏幕下方一屏处），1 = 铺满 */
    var progress by mutableFloatStateOf(0f)
        private set

    /** 1 = 按进度缩放内容层（拖动的手感）；0 = 纯平移（点按弹出，录屏里点按不缩放） */
    var scaleMix by mutableFloatStateOf(0f)
        private set

    /** 是否参与组合（收起后延迟释放，避免每次点开都重新组合一遍） */
    var visible by mutableStateOf(false)
        private set

    /**
     * 遮罩层是否可以拦截触摸（进度 > 0 时才铺）。
     *
     * 这个状态必须有：按下播放条会先 prewarm（visible=true、进度还是 0），
     * 如果遮罩这时候就铺上去，它会把播放条的点击吃掉——点播放条会变成"点空白收起"。
     */
    var blocking by mutableStateOf(false)
        private set

    /** 队列页展开状态 */
    var showQueue by mutableStateOf(false)

    /**
     * v1.5.81：评论页展开状态。
     *
     * 从「更多」面板的「评论」行点进来，整屏盖在播放页上（和队列页一样是播放页内的浮层，
     * 不是首页导航的目的地）——这样返回键回去的是正在放着的这首歌，而不是回到列表页。
     */
    var showComments by mutableStateOf(false)
    /** 评论页对应的 QQ 音乐 songid（面板查评论数时已经拿到，直接带过来） */
    internal var commentQqId by mutableStateOf("")
    internal var commentSongTitle by mutableStateOf("")
    internal var commentSongArtist by mutableStateOf("")
    /** v1.6.5：「更多」面板上那个评论数，带到评论页顶部显示。
     *  列表接口自己的 commenttotal 有些歌是 0（Watson 就是），只靠它顶部会是空的。 */
    internal var commentTotal by mutableIntStateOf(0)

    fun openComments(qqId: String, title: String, artist: String, total: Int = 0) {
        commentQqId = qqId
        commentSongTitle = title
        commentSongArtist = artist
        commentTotal = total
        showComments = true
    }

    fun closeComments() {
        showComments = false
    }

    // ---------------- v1.6.1：队列页毛玻璃共用播放页那套烟雾 ----------------
    /**
     * 播放页当前的烟雾调色板（4 色，已做切歌渐变）。
     *
     * 队列页要在自己脸上盖一层"毛玻璃"，而那层玻璃后面要透出**和播放页同一张烟雾**，
     * 所以调色板不能各算一份（各算一份必然有一帧对不上），统一由播放页发布到这里。
     */
    internal var smokePalette by mutableStateOf(
        listOf(Color(0xFF6A6A6E), Color(0xFF9A7A4B), Color(0xFF5E7A6A), Color(0xFF4A5A7A))
    )

    /** 播放页当前的底色（烟雾的中心填充色 + 暗角基色） */
    internal var smokeBase by mutableStateOf(Color(0xFF2A2A2E))

    /**
     * 烟雾相位（累计秒数）。播放页与队列页共用**同一个**时钟：
     * 两层画面同相位才可能逐帧一模一样，否则玻璃后面那份烟是"另一张图"，一动就露馅。
     */
    internal val smokePhase = Animatable(0f)

    /**
     * v1.5.72：播放页子树是否已经画过至少一帧（由 [com.lianglei.nasmusic.ui.MorphPlayerHost] 在绘制阶段回报）。
     *
     * 只在"排完版"上做同步是不够的：量到的是组合+排版之后、**首次绘制**还有一两百毫秒
     * （封面解码、歌词换行、烟雾那几层渐变第一帧都要铺），这部分同样落在 tween 里，
     * 300ms 的动画一样被啃掉大半。所以这里认的是"这一页真的画出来了"。
     */
    internal var pageDrawn by mutableStateOf(false)

    /** 当前浮层高度（px）：拖动换算进度用，由浮层自己量出来 */
    internal var heightPx = 0f

    /**
     * 底部播放条封面的矩形（根坐标），由 [com.lianglei.nasmusic.ui.MiniPlayer] 里量出来。
     *
     * v1.5.65：拖动时内容层要"从这个小封面长出来"——缩放支点直接放在这个矩形的中心，
     * 于是 p→0 时整块内容正好收成播放条封面的位置和大小，视觉上和播放条是同一个控件
     * （录屏里就是这个效果：封面从小图标变大，而不是一个页面从下面盖上来）。
     */
    internal var barCoverRect: Rect? by mutableStateOf<Rect?>(null)

    /** 浮层自身在根坐标里的左上角（用来把 [barCoverRect] 换到内容层的本地坐标） */
    internal var layerOrigin: Offset by mutableStateOf<Offset>(Offset.Zero)

    /**
     * v1.5.66（分支）：播放页里"封面 ↔ 歌词"左右滑动的位移由 PlayerScreen 写、MorphPlayerHost 读，
     * 这样被抽出来单独画的那张封面才会跟着滑走、歌词从右边进来。
     */
    internal var coverSlidePx by mutableFloatStateOf(0f)

    /** 歌词按钮点击计数：PlayerScreen 监听后动画切换封面/歌词 */
    internal var lyricToggleRequest by mutableIntStateOf(0)

    /** 容器铺满时的真实高度（px）：页面态封面要在整页里居中，不能拿屏幕参数估 */
    internal var fullHeightPx = 0f

    /** 播放页底部那排控件（进度条 + 三键 + 操作行）的实测高度：页面态封面要在它上方居中 */
    internal var pageBottomBlockPx by mutableFloatStateOf(0f)

    /**
     * 平板右栏"标题 + 歌手"这一块文字的实测高度（px），由 PlayerWideContent 量出来回填。
     *
     * morph 的标题节点是"在一个 fillMaxSize 的盒子里垂直居中"画的，所以它落在哪儿完全取决于
     * 传进去的行高：行高 = 这块文字自己的高度时，文字的顶边正好压在目标顶边上（= 封面顶边）。
     * 之前平板传 0，标题就被放到了半个屏以下，跑到歌词下面去了。
     */
    internal var wideTitleBlockPx by mutableFloatStateOf(0f)

    /**
     * 平板"方形对"里左边封面那一格的实测矩形（根坐标），由 PlayerWideContent 量出来回填。
     *
     * v1.5.71-pad6：封面是 morph 那个节点画的，它的落点原先按"屏幕参数反推"的一套公式算，
     * 和版面里真正排出来的那一格差着一条系统栏的高度（版面用的是父容器扣掉系统栏之后的高度，
     * morph 那边又按 Configuration 的屏幕高再扣了一次）——结果就是右栏底边（时间那一行）
     * 比封面底边低了五十多 dp，时间数字掉到封面下面去了。
     * 现在改成直接照这一格的实测矩形画：封面、标题、右栏底边永远是同一条线。
     */
    internal var wideCoverRect: Rect? by mutableStateOf<Rect?>(null)

    /**
     * 播放页里的浮层（歌曲信息面板）是否正在显示。
     *
     * v1.5.72：它现在决定面板**在哪儿被组合**——由 MorphPlayerHost 在封面 / 标题之后画，
     * 层级压在它们上面，面板往上弹是把封面盖住（没盖到的那一截照旧看得见），
     * 不再靠把封面、标题淡出到透明来让位（那样观感就是"一开更多，封面凭空消失"）。
     */
    internal var sheetOpen by mutableStateOf(false)

    /** 单控件容器此刻的真实高度（px）：判断底部那排控件是不是被压扁着量的，要用它 */
    @Volatile
    internal var containerPx = 0f

    /** 手指正在拖动：拖动期间任何"量出来的几何"都不许回填，否则封面会被顶一下（v1.5.69） */
    @Volatile
    internal var gestureActive = false

    /** 本次拖动开始时的展开进度：松手时按"净位移"判定开合，而不是看当前进度到没到一半（v1.5.72） */
    private var dragStartProgress = 0f

    /**
     * 回填底部控件高度。
     *
     * v1.5.69（用户反馈"封面刚开始有明显的一处跳跃"）的根因就在这儿：
     * 容器还很矮的时候，这排控件被 Column 分不到高度，量出来是 0~几十 px；以前一量到就直接用，
     * 于是 `pageCy`（页面态封面在屏幕上的中心）从 fallback 一步跳到"控件只有 40px 高"的错误值，
     * 封面立刻往下一坠，再随着容器长高慢慢爬回来——录屏里就是起始段那一下跳。
     * 现在只有同时满足：① 手指没在拖；② 容器已经展开到整页高度（静止在页面态）；
     * ③ 容器高度足够把这排控件（加上上方标题行与三道 8dp 间距）完整放下来，
     * 才认这个数字。也就是说它只会在"页面完全展开、静止"时被学习一次，
     * 任何拖动或点开的运动过程里几何都是常量，封面轨迹只剩一条平滑插值曲线。
     */
    internal fun reportBottomBlock(hPx: Int, minAbovePx: Float) {
        if (hPx <= 0) return
        if (gestureActive) return
        if (containerPx < hPx + minAbovePx) return
        // 只在整页展开时采信：容器没长到整页高度，这排控件仍可能被压缩
        // （用 fullHeightPx：它只由容器 layout 写入整页高度，不会被页面自身的 onSizeChanged 覆盖）
        if (fullHeightPx <= 0f || containerPx < fullHeightPx - 2f) return
        val v = hPx.toFloat()
        if (pageBottomBlockPx != v) pageBottomBlockPx = v
    }

    private var scope: kotlinx.coroutines.CoroutineScope? = null
    private var job: Job? = null
    private var idleJob: Job? = null

    private const val OPEN_MS = 560
    /**
     * v1.5.72：收起不再用 220ms 的 tween 硬砸（FastOutLinearIn 是"越走越快"，30fps 下少数几帧要跳
     * 200~340px，而且松手瞬间是从 0 速重新起步——录屏逐帧量到"169px/帧 → 15px/帧 → 再加速"，
     * 用户看到的"掉帧/砸下去"就是这个速度断崖）。
     * 改成和展开同一路的弹簧：临界阻尼（不反弹）、尾巴软着陆，位移单位是进度，
     * 起手时把手指速度带进来（见 [animateTo] 的 initialVelocity），松手后第一帧的速度和手指连续。
     */
    private val CLOSE_SPEC: AnimationSpec<Float> =
        spring(dampingRatio = 1f, stiffness = 250f, visibilityThreshold = 0.002f)
    /** v1.5.70：点按展开单独一条曲线 —— 0.3s，减速别那么"前重后轻"，
     *  让封面长大这段真的看得见（原来的 560ms 前 30% 就走完 80%，观感像 200ms 的收起动画） */
    private const val TAP_OPEN_MS = 300
    private val TAP_OPEN_EASING = CubicBezierEasing(0.22f, 0.68f, 0.24f, 1f)
    /** v1.5.70：往上拖过屏高 1/8 松手就展开（progress 与拖动距离 1:1，屏高 = 1） */
    private const val OPEN_DRAG_FRACTION = 0.125f
    /** v1.5.72：从展开态往下拖过屏高 1/8 松手就收回（和展开对称） */
    private const val CLOSE_DRAG_FRACTION = 0.125f
    /** 录屏反解的软着陆曲线：controlX1=0.14 Y1=1.0 X2=0.30 Y2=1.0 */
    private val OPEN_EASING = CubicBezierEasing(0.14f, 1f, 0.30f, 1f)
    /** v1.5.72：时间轴动画的单帧步进封顶（ms），超过它的长帧只按这个值推进，见 [animateClamped] */
    // v1.5.73：40 -> 32。冷开时每一帧都可能很长，封顶越小、长帧被切成的段数越多，
    // 位移越不容易被两三帧吃完；60fps(16.7ms) 不受影响，30fps(33ms) 只慢一点点。
    private const val FRAME_STEP_CAP_MS = 32f

    internal fun attach(s: kotlinx.coroutines.CoroutineScope) {
        scope = s
    }

    /**
     * 点按弹出：纯平移 + 软着陆曲线。
     * 录屏里点按弹出的封面纹理宽度全程不变（不缩放）、亮度不变（不淡入），所以这里 scaleMix 归零。
     *
     * v1.5.72：起手一律先等主线程空下来（见 [openAfterSettle]）——
     * 从播放条点开时页面早就组合好了，代价只有两三帧（≈30ms，看不出来），
     * 但从列表点歌时这一下是冷开，组合 + 首次绘制全在 tween 前面那一两百毫秒里，不隔离就看不到动画。
     */
    fun openFromTap(showQueuePage: Boolean = false) {
        showQueue = showQueuePage
        scaleMix = 0f
        // 冷开（这一页还没画过）多给 90ms：万一设备慢到连"等主线程空下来"都救不回来，
        // 至少还留得下一段看得见的位移，而不是一帧到位。
        val cold = !pageDrawn
        visible = true
        // v1.5.73：冷开时长再放宽到 480ms。冷开那几帧必然掉帧，时长给足，
        // 就算掉掉一半帧，剩下的位移也足够看清是"展开"而不是"闪现"。
        openAfterSettle(if (cold) TAP_OPEN_MS + 180f else TAP_OPEN_MS.toFloat())
    }

    /**
     * v1.5.72：等这棵子树画出来，再从 0 起步播展开动画。
     *
     * 冷开（从列表点歌、从搜索/详情直接开播）时，播放页**第一次**组合 + 排版 + 首次绘制
     * 要一两百毫秒，这几帧全落在动画里，动画等于整段被吃掉 —— 用户看到的就是
     * "点了歌，播放页啪一下直接到位，没有展开动画"（实拍录屏 f20~f25：先静止 5 帧再整屏切）。
     *
     * 光等绘制还不够（实测停顿发生在动画起步**之后**：切歌时构建一万多条 MediaItem、
     * 封面调色板、首帧 JIT 连着压几个长帧），所以动画本身也换成按帧步进的
     * [animateClamped]：卡住的那一帧只当 40ms 用，整段位移一定看得见。
     */
    private fun openAfterSettle(durationMs: Float) {
        val sc = scope
        if (sc == null) {
            applyProgress(1f)
            return
        }
        job?.cancel()
        idleJob?.cancel()
        idleJob = null
        job = sc.launch {
            // 等这一页真的画出来。v1.5.73：兜底从"30 帧"改成"600ms"——
            // 冷开时单帧可能长达一两百毫秒，按帧数等会把点击后的静止拖到好几秒；
            // 画出来之后再多让两帧，把首帧绘制的尾巴（封面上传、烟雾渐变）也让过去，
            // 动画起步时主线程才是真的空的。
            val waitStart = withFrameNanos { it }
            while (!pageDrawn && withFrameNanos { it } - waitStart < 600_000_000L) {
                // withFrameNanos 本身就是等下一帧
            }
            withFrameNanos { }
            withFrameNanos { }
            if (progress != 0f) applyProgress(0f)
            animateClamped(progress, 1f, durationMs, TAP_OPEN_EASING) { applyProgress(it) }
            if (progress != 1f) applyProgress(1f)
        }
    }

    /**
     * v1.5.72：按"单帧最多认 [FRAME_STEP_CAP_MS] 毫秒"推进的时间轴动画。
     *
     * 系统自带的 animate 按 withFrameNanos 的真实时间戳推进：主线程一被卡住 250~300ms，
     * 恢复后的那一帧就一次性把整段进度跳完 —— 实拍录屏 f97~f105 正是"一帧走完 84%，
     * 再静止 33ms，然后 16/10/2/0 收尾"，用户话叫"点了歌直接闪进去，没有动画"。
     * 这里把单帧步进封顶：卡住的那一帧只当 40ms 用，动画整体略拉长，但每一段位移都出得来。
     * 正常 60fps（16.7ms）/ 30fps（33ms）都低于封顶值，不影响原本的时长与手感。
     */
    private suspend fun animateClamped(
        from: Float,
        to: Float,
        durationMs: Float,
        easing: androidx.compose.animation.core.Easing,
        onValue: (Float) -> Unit,
    ) {
        val total = durationMs.coerceAtLeast(1f)
        onValue(from)
        var t = 0f
        var last = withFrameNanos { it }
        while (t < total) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000f).coerceIn(0f, FRAME_STEP_CAP_MS)
            last = now
            t = (t + dt).coerceAtMost(total)
            onValue(from + (to - from) * easing.transform(t / total))
        }
        onValue(to)
    }

    /** 收起：缩回底部播放条（v1.5.72：走 CLOSE_SPEC 弹簧，和展开同一套软着陆观感） */
    fun close() {
        showQueue = false
        // 评论页也一起退场，别让它留在缩小后的容器里
        showComments = false
        // 面板跟着页面一起退场：它现在是画在封面之后的兄弟层，不收掉就会留在缩小的容器里
        sheetOpen = false
        animateTo(0f, CLOSE_SPEC)
    }

    // ---------------- 手指拖动 ----------------

    /**
     * 手指按下：先把页面组合出来（进度仍是 0，看不见），后面拖动/点开就不用等首帧。
     * [holdMs] 是组合好之后保留多久再释放：手指按下默认 1.5s；
     * v1.5.73 冷启动空闲预热传 30s，覆盖"打开 App 后点第一首歌"这个最常见的冷开场景。
     */
    fun prewarm(holdMs: Long = 1500L) {
        idleJob?.cancel()
        idleJob = null
        if (!visible) visible = true
        // 只是按下没拖也没点（比如横向滑走切歌）→ holdMs 后释放，不让它一直空跑
        idleJob = scope?.launch {
            delay(holdMs)
            if (progress <= 0.001f && scaleMix == 0f) visible = false
        }
    }

    /** 开始拖：进入"卡片"模式（按进度缩放） */
    fun dragBegin(h: Float = 0f) {
        job?.cancel()
        idleJob?.cancel()
        idleJob = null
        if (h > 0f) heightPx = h
        dragStartProgress = progress
        gestureActive = true
        visible = true
        scaleMix = 1f
    }

    /** 跟手：dy < 0 是手指往上（页面往上长） */
    fun dragBy(dy: Float) {
        val h = heightPx.coerceAtLeast(1f)
        applyProgress((progress - dy / h).coerceIn(0f, 1f))
    }

    /** 唯一的进度写入口：顺带维护 blocking（只在跨过阈值时写一次，不会每帧触发重组） */
    private fun applyProgress(v: Float) {
        progress = v
        val b = v > 0.004f
        if (blocking != b) blocking = b
    }

    /** 松手：按速度 / 净拖过的距离决定开还是收 */
    fun dragEnd(velocityY: Float) {
        gestureActive = false
        val h = heightPx.coerceAtLeast(1f)
        // 净位移（px，正数 = 手指往下拖了多远）：进度与拖动距离 1:1，乘回屏高就是像素
        val dragDown = (dragStartProgress - progress) * h
        // v1.5.70：展开阈值从"过一半"降到"拖过屏高 1/8"——往上拉一点点再松手就直接开完，
        // 不用非得拖到屏幕中间，手感不再老是回弹（progress 与拖动距离是 1:1，屏高=1）。
        // v1.5.72：往回（收起方向）对称处理——从展开态往下拖过屏高 1/8，松手就直接收回。
        // 之前只认"当前进度过没过一半"，所以往下拖一小段松手会弹回展开态。
        // 从播放条起手的拖动仍按"往上拖过 1/8"判开，两侧都不看当前进度落在哪儿。
        val open = when {
            velocityY <= -1100f -> true
            velocityY >= 1100f -> false
            dragStartProgress >= 0.999f && dragDown >= h * CLOSE_DRAG_FRACTION -> false
            dragStartProgress <= 0.001f && -dragDown >= h * OPEN_DRAG_FRACTION -> true
            progress >= 0.5f -> true
            else -> progress >= OPEN_DRAG_FRACTION
        }
        if (open) {
            // 剩余行程越短，补完的动画也越短，松手后不会"拖泥带水"
            val ms = (200 + 360 * (1f - progress)).toInt().coerceIn(200, 560)
            animateTo(1f, tween(ms, easing = OPEN_EASING))
        } else {
            // v1.5.72：收起把手指速度（px/s → 进度/秒，向下为负）带进弹簧——
            // 录屏逐帧量过：松手前手指带 169px/帧，松手后动画第一帧只有 15px，
            // 这个速度断崖就是"掉帧"的观感来源；带上初速后每一帧的速度是连续的。
            animateTo(0f, CLOSE_SPEC, initialVelocity = -velocityY / h)
        }
    }

    /** 拖动中途被打断（多点触控、队列页弹出等） */
    fun abortDrag() {
        gestureActive = false
        if (progress <= 0.001f) {
            visible = false
        } else {
            dragEnd(0f)
        }
    }

    /**
     * 进度动画的唯一入口。
     *
     * [initialVelocity] 单位是"进度/秒"：从拖动松手起手时把手指速度带进来，
     * 动画第一帧就沿着手指的方向继续走；不带的话弹簧从 0 速起步，
     * 松手那一刻会看到"先顿一下再重新加速"（v1.5.72 修的就是这个）。
     */
    private fun animateTo(
        target: Float,
        spec: AnimationSpec<Float>,
        initialVelocity: Float = 0f,
    ) {
        val sc = scope
        if (sc == null) {
            applyProgress(target)
            visible = target > 0f
            return
        }
        job?.cancel()
        idleJob?.cancel()
        idleJob = null
        job = sc.launch {
            animate(progress, target, initialVelocity, animationSpec = spec) { v, _ -> applyProgress(v) }
            // 弹簧落在容差内就收，差 0.008 就是屏底残留一条十几 px 的页面；
            // 收尾一律对齐到终点，后面 visible / scheduleIdleDispose 的判定才准。
            if (progress != target) applyProgress(target)
            if (target <= 0f) scheduleIdleDispose()
        }
    }

    /** 收起 1.5s 后释放组合（保留一会儿是为了"关了马上又点开"不用重新组合） */
    private fun scheduleIdleDispose() {
        idleJob?.cancel()
        idleJob = scope?.launch {
            delay(1500)
            if (progress <= 0.001f) {
                visible = false
                // v1.5.71：拖动收起后 scaleMix 一直留在 1，[prewarm] 里"按下没动就释放"的
                // 条件（scaleMix == 0）就永远不成立 → 页面白驮着不释放。这里一并归零。
                scaleMix = 0f
            }
        }
    }

    /**
     * 内容层缩放：**只缩内容、不缩面板**。系数由录屏逐帧反解：
     * 面板顶边 = (1-p)·屏高（不缩放），此时量出的内容缩放正好落在 s = 1-(1-p)^1.8
     * （p=0.21→0.31、0.30→0.46、0.47→0.68、0.62→0.84、0.79→0.95、1.0→1.0，
     *  open/close 两段互相吻合，偏差 ≤0.015）。
     */
    fun contentScaleOf(p: Float): Float {
        if (p >= 1f) return 1f
        if (p <= 0f) return 0f
        return (1f - (1f - p).pow(1.8f)).coerceIn(0f, 1f)
    }

    /** 面板底色/烟雾的淡入：拖动初期半透明，p≈0.28 就完全变实。
     *  录屏 f186（p=0.14）面板只是一层薄薄的洗色、下面播放条的内容还看得见，
     *  f228（p=0.31）就已经完全不透了 */
    fun bgAlphaOf(p: Float): Float {
        val t = ((p - 0.02f) / 0.26f).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 非封面内容（标题/进度/控制）随进度淡出：录屏实测 p≥0.90 满亮、0.70≈0.33、0.62 已看不见 */
    fun contentAlpha(p: Float): Float = ((p - 0.60f) / 0.30f).coerceIn(0f, 1f)
}

/**
 * 播放页浮层宿主：盖在首页之上，负责压暗、位移动画、拖动收起、返回键与队列页浮层。
 * 必须作为根 Box 的最后一个子节点组合，才能在抽屉/播放条之上。
 */
@Composable
internal fun PlayerPageOverlay() {
    val scope = rememberCoroutineScope()
    // 必须先 attach：列表页点歌的 openPlayer() 也要能驱动动画
    LaunchedEffect(scope) { PlayerPage.attach(scope) }

    if (!PlayerPage.visible) return

    val ctx = LocalContext.current
    val activity = ctx as? Activity

    // 播放页是深色底：这层在的时候状态栏图标必须是白的（首页白天主题是深色图标）
    LaunchedEffect(Unit) {
        val w = activity?.window ?: return@LaunchedEffect
        WindowInsetsControllerCompat(w, w.decorView).isAppearanceLightStatusBars = false
    }
    DisposableEffect(Unit) {
        onDispose {
            val w = activity?.window ?: return@onDispose
            WindowInsetsControllerCompat(w, w.decorView).isAppearanceLightStatusBars = true
        }
    }

    // 返回键：先收队列页，再收播放页（这里的组合晚于首页的返回处理，优先级更高）
    BackHandler {
        if (PlayerPage.showQueue) PlayerPage.showQueue = false else PlayerPage.close()
    }

    // 记住回调，避免队列页开合时把整页重组带出来
    val onOpenQueue = remember { { PlayerPage.showQueue = true } }
    val onClosePage = remember { { PlayerPage.close() } }

    Box(Modifier.fillMaxSize()) {
        // 1) 触摸拦截层：不再压暗（录屏里首页全程不暗），只负责挡住穿透到首页列表的点击。
        //    必须只在真正开始时铺（progress > 0），否则 prewarm 阶段会把播放条的点击吃掉。
        if (PlayerPage.blocking) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { /* 吞掉，不主动收起 */ } }
            )
        }

        // 2) 播放页本体：**只做平移**（面板不缩放、不圆角、满宽到边，和录屏一致）。
        //    clip 在图层本地坐标里裁（先裁后平移），所以面板顶边是一条干净的横线，
        //    内容层超出顶边的那一小截（-58px 漂移）也正好被裁掉。
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { PlayerPage.heightPx = it.height.toFloat() }
                .onGloballyPositioned { PlayerPage.layerOrigin = it.positionInRoot() }
                .graphicsLayer {
                    val p = PlayerPage.progress
                    translationY = (1f - p) * size.height
                    clip = true
                }
                .pointerInput(Unit) {
                    // 页面上往下拖 = 收起（歌词列表、进度条的拖动会被子节点消费掉，不会走到这里）
                    val tracker = VelocityTracker()
                    var active = false
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            active = !PlayerPage.showQueue && PlayerPage.progress > 0.02f
                            if (active) {
                                PlayerPage.dragBegin()
                                tracker.resetTracking()
                                tracker.addPosition(0, offset)
                            }
                        },
                        onVerticalDrag = { change, dy ->
                            if (active) {
                                change.consume()
                                tracker.addPosition(change.uptimeMillis, change.position)
                                PlayerPage.dragBy(dy)
                            }
                        },
                        onDragEnd = {
                            if (active) {
                                val vy = runCatching { tracker.calculateVelocity().y }.getOrDefault(0f)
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
        ) {
            PlayerScreen(
                onOpenQueue = onOpenQueue,
                onClose = onClosePage,
                // prewarm 阶段（还看不见）先把烟雾帧循环停掉，别让它在后台空转
                backgroundRunning = PlayerPage.blocking,
                // 内容层的缩放/淡出读这两个 lambda（在绘制阶段读，跟手不触发重组）
                openProgress = { PlayerPage.progress },
                contentMix = { PlayerPage.scaleMix },
            )

            // 3) 队列页浮层（迁移自 PlayerActivity，280ms 滑入）
            val queueSlide = remember { Animatable(1f) }
            LaunchedEffect(PlayerPage.showQueue) {
                if (PlayerPage.showQueue) queueSlide.animateTo(0f, tween(280))
                else queueSlide.animateTo(1f, tween(280))
            }
            if (PlayerPage.showQueue || queueSlide.value < 1f) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        translationY = queueSlide.value * size.height
                    }
                ) {
                    QueueScreen(onClose = { PlayerPage.showQueue = false })
                }
            }
        }
    }
}
