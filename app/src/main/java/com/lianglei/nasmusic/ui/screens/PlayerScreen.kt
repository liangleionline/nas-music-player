package com.lianglei.nasmusic.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import com.lianglei.nasmusic.R
import com.lianglei.nasmusic.data.LyricsDebugLog
import com.lianglei.nasmusic.data.Favorites
import com.lianglei.nasmusic.data.nasGuidOf
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.annotation.RequiresApi
import android.graphics.RuntimeShader
import android.os.Build
import coil.imageLoader
import coil.request.ImageRequest
import com.lianglei.nasmusic.data.Song
import com.lianglei.nasmusic.data.LyricMatchPrefs
import com.lianglei.nasmusic.data.LyricSourcePrefs
import com.lianglei.nasmusic.data.LyricOffsetPrefs
import com.lianglei.nasmusic.data.SourceManager
import com.lianglei.nasmusic.lyrics.OnlineLyricsMatcher
import com.lianglei.nasmusic.lyrics.OnlineMatch
import coil.transform.Transformation
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import com.lianglei.nasmusic.player.PlayMode
import com.lianglei.nasmusic.player.PlayerManager
import com.lianglei.nasmusic.ui.PlayerPage
import com.lianglei.nasmusic.ui.MorphSpec
import com.lianglei.nasmusic.ui.isWideLayout
import com.lianglei.nasmusic.ui.theme.NeoColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/** 逐字歌词中的一个字/词：[startMs, endMs] 为相对歌曲开头的时间，text 为该字文本 */
data class LrcWord(val startMs: Long, val endMs: Long, val text: String)

/**
 * 一行歌词。
 * @param words 逐字时间（增强 LRC 的 `<mm:ss.xx>` 或 TTML 的 `<span>`），为空表示整行同步
 * @param agent 对唱演唱者 id（TTML 的 ttm:agent，如 v1/v2），普通 LRC 为 null
 */
data class LrcLine(
    val time: Long,
    val text: String,
    val words: List<LrcWord> = emptyList(),
    val agent: String? = null
)

/** 播放页可手动切换的一个歌词来源（在线渠道或本地 TTML/LRC/内嵌） */
data class LyricCandidate(
    val key: String,          // netease / qq / kugou / ttml / lrc / embedded
    val label: String,       // 来源选择弹窗里的显示名
    val lines: List<LrcLine>,
    val online: Boolean,
    val wordByWord: Boolean,
)

/** 歌词加载三来源事件（v1.5.46 并行竞速）：本地侧车(ttml/lrc) / 音频内嵌 / 在线匹配 */
private sealed class LyricLoadEvent {
    data class Sidecar(val candidates: List<LyricCandidate>) : LyricLoadEvent()
    data class Embedded(val candidate: LyricCandidate?) : LyricLoadEvent()
    data class Online(val match: OnlineMatch?) : LyricLoadEvent()
}

/** 逐字歌词拼接时判断相邻词是否需要补空格（英文按词切分、词间无空格；中文按字不补） */
private fun needsLyricWordSpace(prev: Char, curr: Char): Boolean {
    if (prev.isWhitespace() || curr.isWhitespace()) return false
    val pWord = prev in 'a'..'z' || prev in 'A'..'Z' || prev in '0'..'9'
    val cWord = curr in 'a'..'z' || curr in 'A'..'Z' || curr in '0'..'9'
    if (pWord && cWord) return true
    if (prev in ".,!?;:" && cWord) return true
    val pCjk = prev.code in 0x3400..0x9FFF || prev.code in 0xF900..0xFAFF
    val cCjk = curr.code in 0x3400..0x9FFF || curr.code in 0xF900..0xFAFF
    if ((pCjk && cWord) || (pWord && cCjk)) return true
    return false
}

/**
 * 把逐字歌词行拼接成可显示的纯文本：词间按中英文边界幂等补空格（英文逐字不连成一坨）；
 * 无逐字时间的行直接用原始文本。供卡拉 OK 双层扫色的上下两层 Text 共用，保证两层换行完全一致。
 */
private fun lyricDisplayText(line: LrcLine): String {
    if (line.words.isEmpty()) return line.text
    val sb = StringBuilder()
    var lastChar: Char? = null
    line.words.forEach { w ->
        val raw = w.text
        if (raw.isNotEmpty()) {
            val first = raw.first()
            val prev = lastChar
            if (!first.isWhitespace() && prev != null && needsLyricWordSpace(prev, first)) {
                sb.append(' ')
            }
            sb.append(raw)
            lastChar = raw.last()
        }
    }
    return sb.toString()
}

/**
 * 逐字歌词的连续演唱进度（0..1）：已结束的词按整词长度计入，当前正在唱的词按其时间区间线性插值，
 * 未开始的词不计。用于卡拉 OK 扫色边界从左到右平滑移动（positionMs 每 500ms 刷新，外层再用 animateFloat 补间）。
 */
private fun lyricWordFillFraction(line: LrcLine, posMs: Long): Float {
    val words = line.words
    if (words.isEmpty()) return 0f
    // 分母必须是整句所有词的长度之和。若在循环中途用“已遍历词长度”当分母，唱到句中时
    // 进度会被系统性放大（刚开口就扫过半句），且每进入下一个词分母跳变、fill 从接近 1 跳降，
    // 被外层补间做成白色往回扫。
    val total = words.sumOf { it.text.length.coerceAtLeast(1) }.toFloat()
    if (total <= 0f) return 0f
    var filled = 0f
    for (w in words) {
        val len = w.text.length.coerceAtLeast(1).toFloat()
        when {
            posMs >= w.endMs -> filled += len
            posMs >= w.startMs -> {
                val dur = (w.endMs - w.startMs).coerceAtLeast(1L)
                val local = ((posMs - w.startMs).toFloat() / dur).coerceIn(0f, 1f)
                filled += len * local
                return (filled / total).coerceIn(0f, 1f)
            }
            else -> return (filled / total).coerceIn(0f, 1f)
        }
    }
    return 1f
}

/**
 * 下采样模糊变换：多次 1/2 缩放（BoxBlur 近似高斯模糊）后放大回原尺寸。
 * Coil 2.6.0 的 coil-base 不含 BlurTransformation，且 Modifier.blur 的实时 RenderEffect
 * 在层矩阵动画时会在部分设备产生残影。此实现输出静态模糊位图——动画只移动位图层，零 RenderEffect。
 */
class DownscaleBlurTransformation(private val levels: Int = 5) : Transformation {
    override val cacheKey: String = "downscaleBlur-$levels"

    override suspend fun transform(input: Bitmap, size: coil.size.Size): Bitmap {
        if (input.width <= 32 || input.height <= 32) return input
        var w = input.width
        var h = input.height
        var current = input
        repeat(levels) {
            if (w <= 32 || h <= 32) return current
            w = (w + 1) / 2
            h = (h + 1) / 2
            val next = Bitmap.createScaledBitmap(current, w, h, true)
            if (current !== input) current.recycle()
            current = next
        }
        val out = Bitmap.createScaledBitmap(current, input.width, input.height, true)
        if (current !== input && current !== out) current.recycle()
        return out
    }
}

/** 行级时间戳 [mm:ss.xx] */
private val LRC_TIME_TAG = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?]")

/** 逐字时间戳 `<mm:ss.xx>`（增强 LRC / A2 格式，行内每个字前一个） */
private val LRC_WORD_TAG = Regex("<(\\d+):(\\d+)(?:[.:](\\d+))?>")

/** 逐字 LRC 把同一句按词重复成多行时，相邻同文本行的合并窗口（毫秒）；真正的副歌重复间隔远大于此 */
private const val LRC_DUP_MERGE_WINDOW_MS = 2000L

/** 当前演唱句整体轻微上移的距离（dp）：卡拉 OK 演唱时当前句浮起一点，切句平滑回位；真机想更明显/更弱可调此值 */
private val LYRIC_ACTIVE_LIFT_DP = 6.dp

private fun lrcTimeToMs(min: String, sec: String, frac: String): Long {
    // 小数部分位数决定单位：1 位=十分之一秒(×100)，2 位=百分之一秒(×10)，3 位及以上=毫秒(×1)
    // 注意：kuwo 等中文歌词工具生成的是 3 位毫秒（如 [00:13.217] = 13.217 秒），
    // 若统一按 2 位 ×10 计算会放大第 3 位 10 倍，导致歌词提前最多 9 秒——这是不同步的根因
    val ms = when {
        frac.isEmpty() -> 0L
        frac.length >= 3 -> frac.take(3).toLong()
        frac.length == 2 -> frac.toLong() * 10
        else -> frac.toLong() * 100
    }
    return min.toLong() * 60000 + sec.toLong() * 1000 + ms
}

fun parseLrc(text: String): List<LrcLine> {
    val rawLines = mutableListOf<LrcLine>()
    // 纯标签行：整行只是一个 [xxx] 标签（ti/ar/al/by/ver/offset 等 LRC 元数据），不显示为歌词
    val tagLine = Regex("^\\[[^\\]]+\\]$")
    text.lines().forEach { line ->
        val timeMatches = LRC_TIME_TAG.findAll(line).toList()
        val wordMatches = LRC_WORD_TAG.findAll(line).toList()
        // 去掉行级时间标签与逐字标签后的纯文本
        val content = line.replace(LRC_TIME_TAG, "").replace(LRC_WORD_TAG, "").trim()
        // 过滤 LRC 元数据标签行（如 [ver:v1.0]、[ti:标题]、[ar:歌手]）：它们没有时间戳，
        // 常见于把整个 .lrc 文件内嵌进 ID3 USLT 的情况，不当作歌词显示
        if (content.isEmpty() || tagLine.matches(content)) return@forEach

        // 解析逐字词：每个 `<time>` 到下一个 `<time>` 之间的文本属于该词
        val words = if (wordMatches.isNotEmpty()) {
            wordMatches.mapIndexed { i, m ->
                val start = lrcTimeToMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                val end = if (i + 1 < wordMatches.size)
                    lrcTimeToMs(wordMatches[i + 1].groupValues[1], wordMatches[i + 1].groupValues[2], wordMatches[i + 1].groupValues[3])
                else start + 500
                val segStart = m.range.last + 1
                val segEnd = if (i + 1 < wordMatches.size) wordMatches[i + 1].range.first else line.length
                val wtext = line.substring(segStart, segEnd).trim()
                LrcWord(start, end.coerceAtLeast(start + 1L), wtext)
            }.filter { it.text.isNotEmpty() }
        } else {
            emptyList()
        }

        val lineStart = timeMatches.firstOrNull()?.let {
            lrcTimeToMs(it.groupValues[1], it.groupValues[2], it.groupValues[3])
        } ?: words.firstOrNull()?.startMs ?: 0L

        if (timeMatches.isEmpty()) {
            // 没有行级时间戳但有逐字标签：用第一个词的时间作为整行时间
            if (words.isNotEmpty()) rawLines.add(LrcLine(lineStart, content, words))
        } else {
            // 一行内多个行级时间戳（如 [t1][t2]文本）各生成一条，保持原有行为
            timeMatches.forEach { m ->
                val t = lrcTimeToMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                rawLines.add(LrcLine(t, content, words))
            }
        }
    }

    // 合并"逐字 LRC 把整句按词重复成多行"的情况：相邻同文本、时间间隔很短（≤2s）的行合并为一行，
    // 时间取最早；真正的副歌重复（间隔通常数秒以上）不会被合并。
    val merged = mutableListOf<LrcLine>()
    var prevRawTime = Long.MIN_VALUE
    rawLines.sortedBy { it.time }.forEach { l ->
        val last = merged.lastOrNull()
        // 与"上一条原始行"的时间差比较（不是合并后最早时间），避免逐字重复长链在中途断开
        if (last != null && last.text == l.text && l.time - prevRawTime <= LRC_DUP_MERGE_WINDOW_MS) {
            val words = if (last.words.isEmpty() && l.words.isNotEmpty()) l.words else last.words
            merged[merged.size - 1] = last.copy(words = words)
        } else {
            merged.add(l)
        }
        prevRawTime = l.time
    }
    return merged
}

/** 假名（平假名/片假名/半角片假名）判断 */
fun isKana(c: Char): Boolean =
    (c in '\u3040'..'\u30FF') || (c in '\uFF66'..'\uFF9F')

/**
 * 拆分"同一行混排 日文原文+翻译"的歌词行：
 * 按空格/斜杠/顿号等常见分隔符切段，含假名的段 = 日文原文，不含假名且含字母的段 = 翻译。
 * 返回 Pair(日文原文, 翻译)；已是单语种行（纯日文/纯中文/纯英文）返回 Pair(原文本, null) 保持原样。
 */
fun splitLrcLine(text: String): Pair<String, String?> {
    // 1) 空格/符号分隔拆分（覆盖绝大多数"日文 中文"混排格式）
    val parts = text.split(Regex("[ 　/／|｜·・,，、]+")).filter { it.isNotBlank() }
    if (parts.size >= 2) {
        val jp = parts.filter { it.any { c -> isKana(c) } }
        val trans = parts.filter { it.none { c -> isKana(c) } && it.any { c -> c.isLetter() } }
        if (jp.isNotEmpty() && trans.isNotEmpty()) {
            return jp.joinToString("") to trans.joinToString(" ")
        }
    }
    // 2) 无空格连续混排兜底：最后一个假名之后连续 ≥3 个汉字视为中文翻译
    //    （≥3 保护：日文行末尾的汉字词如"景色""未来"只有 2 字，不会误拆）
    var lastKana = -1
    text.forEachIndexed { i, c -> if (isKana(c)) lastKana = i }
    if (lastKana >= 0) {
        var cnStart = -1
        var cnCount = 0
        for (i in lastKana + 1 until text.length) {
            val c = text[i]
            if (c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF') {
                if (cnStart < 0) cnStart = i
                cnCount++
            } else if (cnStart >= 0) {
                break
            }
        }
        if (cnCount >= 3) {
            val jp = text.substring(0, cnStart).trim()
            val cn = text.substring(cnStart).trim()
            if (jp.isNotBlank() && cn.isNotBlank()) return jp to cn
        }
    }
    return text to null
}

/** 把解析出的歌词行做中日拆分：带逐字时间的行保持整行，其余按 splitLrcLine 拆成原文 + 翻译两行 */
private fun List<LrcLine>.splitLyricLines(): List<LrcLine> = flatMap { line ->
    if (line.words.isNotEmpty()) listOf(line)
    else {
        val (jp, trans) = splitLrcLine(line.text)
        if (trans != null) listOf(LrcLine(line.time, jp), LrcLine(line.time, trans))
        else listOf(line)
    }
}

/** 在线来源 key → 来源选择弹窗显示名 */
private fun onlineSourceLabel(key: String): String = when (key.lowercase()) {
    "netease" -> "网易云音乐"
    "qq" -> "QQ 音乐"
    "kugou" -> "酷狗音乐"
    else -> key.uppercase()
}

@Composable
fun PlayerScreen(
    onOpenQueue: () -> Unit = {},
    backgroundRunning: Boolean = true,
    // v1.5.63：播放页改回首页同窗口浮层，收起动作交给浮层自己（传 null 时退回系统返回键，
    // 独立 Activity 入口仍然可用）
    onClose: (() -> Unit)? = null,
    // v1.5.64：浮层跟手拖动的进度（0=收起，1=铺满）与"是否按进度变形"的混合系数。
    // 两个都是 lambda：只在 graphicsLayer 的绘制阶段读，拖动过程不触发重组。
    // 默认值让独立 Activity 入口 / 预览保持"完全展开、无变形"的静态行为。
    openProgress: () -> Float = { 1f },
    contentMix: () -> Float = { 0f },
    // v1.5.66（分支 feature/morph-player）：播放条与播放页是同一个控件时，页面不再画自己的
    // 标题行和封面（那两样由 MorphPlayerHost 画在上面长大），内容从 morphTopInset 开始往下铺；
    // 歌词这类重内容等容器长大到能容下它们（p>0.5）再组合，拖动时不白算布局。
    morphMode: Boolean = false,
    morphControlsOn: Boolean = true,
    // v1.6.1：队列页把整页盖住时，播放页的内容（封面 / 歌词 / 进度 / 控制键）要藏起来——
    // 队列页现在是半透明的毛玻璃，后面那层东西不藏会透得乱七八糟。
    // 传的是"被盖住的比例"（0=完全露着，1=全藏），只在 graphicsLayer 绘制阶段读，动画过程不重组。
    queueCover: () -> Float = { 0f },
    onOpenAlbum: ((Long) -> Unit)? = null,
) {
    val queue by PlayerManager.queue.collectAsStateWithLifecycle()
    val idx by PlayerManager.currentIndex.collectAsStateWithLifecycle()
    val bound by PlayerManager.bound.collectAsStateWithLifecycle()
    // v1.5.56：恢复终结状态 / 放弃原因 / 曲库加载中与曲库大小，用于区分“恢复中”和明确空态。
    val recoveryDone by PlayerManager.recoveryDone.collectAsStateWithLifecycle()
    val recoveryNote by PlayerManager.recoveryNote.collectAsStateWithLifecycle()
    val libLoading by SourceManager.loading.collectAsStateWithLifecycle()
    val libSongs by SourceManager.songs.collectAsStateWithLifecycle()
    // 注意：pos/dur/playing 不在顶层收集！pos/dur 每 500ms 更新、playing 在播放开始瞬间变化，
    // 顶层 collect 会导致整屏重组（弱设备上滑入/运行都会掉帧）。
    // pos/dur 下沉到 PlayerProgressRow（进度条）与 LyricPanelContent（歌词面板），
    // playing 下沉到 PlayerControlsRow（播放三键）→ 每次变化只重组对应小组件。
    val song = queue.getOrNull(idx)

    val ctx = androidx.compose.ui.platform.LocalContext.current

    // 播放模式（随机按钮循环切换）+ 定时关闭状态
    val playMode by PlayerManager.playMode.collectAsStateWithLifecycle()
    var sleepUntil by remember { mutableStateOf(0L) }        // SystemClock.elapsedRealtime 截止点，0=未启用
    var showSleepDialog by remember { mutableStateOf(false) }
    var sleepH by remember { mutableStateOf(0) }
    var sleepM by remember { mutableStateOf(0) }
    var remainingSec by remember { mutableStateOf(0) }
    // "更多" → 歌曲信息底部弹窗。v1.5.72 改成全局状态，由 MorphPlayerHost 在封面之后画（盖住封面）

    // 定时关闭倒计时：每秒刷新；到点停止播放并退出应用
    LaunchedEffect(sleepUntil) {
        if (sleepUntil <= 0L) return@LaunchedEffect
        while (sleepUntil > 0L) {
            remainingSec = ((sleepUntil - SystemClock.elapsedRealtime()) / 1000L).toInt()
            if (remainingSec <= 0) break
            delay(1000)
        }
        if (sleepUntil > 0L) {
            sleepUntil = 0L
            remainingSec = 0
            PlayerManager.stopPlayback()
            (ctx as? Activity)?.finishAffinity()
        }
    }

    fun startSleepTimer() {
        val totalMs = ((sleepH * 3600L) + (sleepM * 60L)) * 1000L
        if (totalMs <= 0L) return
        sleepUntil = SystemClock.elapsedRealtime() + totalMs
        remainingSec = (totalMs / 1000L).toInt()
    }

    fun openSystemEqualizer() {
        val intent = Intent("android.media.action.DISPLAY_AUDIO_EFFECT_CONTROL_PANEL")
        try {
            ctx.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(ctx, ctx.getString(R.string.eq_unavailable), Toast.LENGTH_SHORT).show()
        }
    }

    // v1.5.3 切歌不跳：歌词状态不再按 song.id 重置（原来切歌瞬间会先清空成"暂无歌词"再填新歌词，
    // 歌词面板因此整块消失又出现）。现在保留上一首的歌词，等新歌词解析完成再整体替换。
    var lrcLines by remember { mutableStateOf(emptyList<LrcLine>()) }
    // 歌词来源标签（对齐设计图左下角"词 EMBEDDED"）：EMBEDDED=内嵌标签 / LRC=同目录 .lrc 文件
    var lyricSource by remember { mutableStateOf("") }
    // 可手动切换的全部歌词来源候选 + 当前选中 key + 在线多源懒加载状态
    var candidates by remember { mutableStateOf<List<LyricCandidate>>(emptyList()) }
    var selectedSourceKey by remember { mutableStateOf<String?>(null) }
    var onlineLoading by remember { mutableStateOf(false) }
    // 用户在本次播放中是否手动改过来源：一旦手动选择，后台自动匹配/懒加载结果不得覆盖其选择（v1.5.42）
    var userPicked by remember { mutableStateOf(false) }
    // 歌词首屏加载中：本地/在线任一上屏或最终失败前为 true，面板显示“正在匹配”而非误显“暂无歌词”（v1.5.44）
    var lyricsLoading by remember { mutableStateOf(false) }
    // 在线歌词自动匹配开关（设置页可关，默认开）；开关变化时重新加载当前歌曲歌词
    val autoMatchEnabled by LyricMatchPrefs.enabled.collectAsState()
    LaunchedEffect(song?.id, autoMatchEnabled) {
        // v1.5.73：morph 展开动画进行中先不启动歌词三源加载。歌词解析结果一回来
        // 就要整块重组+重排歌词面板，冷开时这一下正好压在动画上；等动画播完
        // （约 480ms）再开始，歌词晚半秒上屏，换动画完整。页面已展开时切歌不延迟。
        if (morphMode && openProgress() < 0.98f) delay(480)
        val currentSong = song
        if (currentSong == null) {
            LyricsDebugLog.d("EFFECT", "song=null，清空歌词并返回")
            lrcLines = emptyList(); lyricSource = ""
            candidates = emptyList(); selectedSourceKey = null
            userPicked = false
            lyricsLoading = false
            return@LaunchedEffect
        }
        val effT0 = System.currentTimeMillis()
        fun effMs() = System.currentTimeMillis() - effT0
        // 切歌先清空候选与选中（lrcLines 保留上一首直到新结果替换，避免歌词面板整块消失）
        candidates = emptyList(); selectedSourceKey = null
        userPicked = false
        lyricsLoading = true
        val onlineKeys = setOf("netease", "qq", "kugou")
        // 用户上次手动选择的来源（按歌曲指纹持久化）；没有则走自动匹配 + 本地兜底
        val savedKey = LyricSourcePrefs.getChoice(ctx, OnlineLyricsMatcher.songFingerprint(currentSong))
        val isNasStream = currentSong.data.startsWith("http://") || currentSong.data.startsWith("https://")
        LyricsDebugLog.d(
            "EFFECT",
            "start +${effMs()}ms id=${currentSong.id} title=${currentSong.title} artist=${currentSong.artist} " +
                "isNas=$isNasStream savedKey=$savedKey autoMatch=$autoMatchEnabled fileSize=${currentSong.fileSize} " +
                "data=${currentSong.data}"
        )

        // v1.5.46：三个来源真正并行，谁先返回有效歌词谁先上屏；慢的 NAS 内嵌 Range 不再阻塞
        // 在线磁盘缓存命中与本地侧车。在线网络结果回来后按“未手动锁定本地源”规则替换本地显示。
        val events = Channel<LyricLoadEvent>(Channel.UNLIMITED)

        // 来源一：同名 .ttml / .lrc 本地侧车（仅本地文件歌曲；NAS 的 data 是 URL，File(url) 永远不存在，直接跳过）
        launch(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            LyricsDebugLog.d("SIDE", "start isNas=$isNasStream")
            val sidecar = runCatching {
                if (isNasStream) {
                    emptyList()
                } else {
                    supervisorScope {
                        val file = File(currentSong.data)
                        val ttmlFile = File(file.parentFile, file.nameWithoutExtension + ".ttml")
                        val lrcFile = File(file.parentFile, file.nameWithoutExtension + ".lrc")
                        val dTtml = async {
                            runCatching {
                                if (ttmlFile.exists()) {
                                    parseLyricsAuto(ttmlFile.readText()).splitLyricLines().takeIf { it.isNotEmpty() }
                                } else null
                            }.getOrNull()
                        }
                        val dLrc = async {
                            runCatching {
                                if (lrcFile.exists()) {
                                    parseLrc(lrcFile.readText()).splitLyricLines().takeIf { it.isNotEmpty() }
                                } else null
                            }.getOrNull()
                        }
                        val ttml = dTtml.await()
                        val lrc = dLrc.await()
                        buildList {
                            if (ttml != null) add(LyricCandidate("ttml", "TTML 文件", ttml, false, ttml.any { it.words.isNotEmpty() }))
                            if (lrc != null) add(LyricCandidate("lrc", "LRC 文件", lrc, false, lrc.any { it.words.isNotEmpty() }))
                        }
                    }
                }
            }.getOrNull() ?: emptyList()
            LyricsDebugLog.d("SIDE", "done +${System.currentTimeMillis() - t0}ms candidates=${sidecar.map { it.key }}")
            events.send(LyricLoadEvent.Sidecar(sidecar))
        }

        // 来源二：音频内嵌歌词（本地读标签区 / 飞牛 URL Range 读头尾，带磁盘缓存）；独立任务，慢也不阻塞其他来源
        launch(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            LyricsDebugLog.d("EMB", "start")
            val embedded = runCatching {
                val raw = readEmbeddedLyricsCached(currentSong, ctx)
                LyricsDebugLog.d("EMB", "readCached +${System.currentTimeMillis() - t0}ms rawLen=${raw.length}")
                if (raw.isNotBlank()) parseLyricsAuto(raw).splitLyricLines().takeIf { it.isNotEmpty() } else null
            }.onFailure { LyricsDebugLog.d("EMB", "ERROR ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
            val cand = embedded?.let {
                LyricCandidate("embedded", "内嵌歌词", it, false, it.any { w -> w.words.isNotEmpty() })
            }
            LyricsDebugLog.d("EMB", "done +${System.currentTimeMillis() - t0}ms lines=${embedded?.size ?: 0} cand=${cand != null}")
            events.send(LyricLoadEvent.Embedded(cand))
        }

        // 来源三：在线歌词。上次手动选过在线源则优先该源（缓存命中不联网，失败回退全局最佳，不受自动开关限制）；
        // 否则开关开启时走自动最佳（内部先读磁盘缓存），开关关闭则不联网。
        launch(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            val branch = when {
                savedKey != null && savedKey in onlineKeys -> "source:$savedKey"
                autoMatchEnabled -> "auto"
                else -> "disabled"
            }
            LyricsDebugLog.d("ONLINE", "start branch=$branch")
            val online = runCatching {
                when {
                    savedKey != null && savedKey in onlineKeys ->
                        OnlineLyricsMatcher.matchSource(ctx, currentSong, savedKey)
                    autoMatchEnabled ->
                        OnlineLyricsMatcher.match(ctx, currentSong)
                    else -> null
                }
            }.onFailure { LyricsDebugLog.d("ONLINE", "ERROR ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
            LyricsDebugLog.d(
                "ONLINE",
                "done +${System.currentTimeMillis() - t0}ms source=${online?.sourceKey} lines=${online?.lines?.size ?: 0}"
            )
            events.send(LyricLoadEvent.Online(online))
        }

        // 单消费者串行处理三个来源结果，避免并发写 Compose 状态；切歌竞态保护
        val localCandidates = mutableListOf<LyricCandidate>()
        var onlineMatch: OnlineMatch? = null
        var displayedKey: String? = null

        fun onlineCandidate(m: OnlineMatch): LyricCandidate = LyricCandidate(
            key = m.sourceKey,
            label = onlineSourceLabel(m.sourceKey),
            lines = m.lines,
            online = true,
            wordByWord = m.lines.any { l -> l.words.isNotEmpty() }
        )

        fun rebuildCandidates(): List<LyricCandidate> {
            val onlineCand = onlineMatch?.takeIf { it.lines.isNotEmpty() }?.let { onlineCandidate(it) }
            return (listOfNotNull(onlineCand) + localCandidates).distinctBy { it.key }
        }

        fun showLocal(pick: LyricCandidate) {
            if (userPicked) {
                LyricsDebugLog.d("DECIDE", "showLocal 被 userPicked 拦截 key=${pick.key} +${effMs()}ms")
                return
            }
            displayedKey = pick.key
            lyricsLoading = false
            candidates = rebuildCandidates()
            selectedSourceKey = pick.key
            lrcLines = pick.lines
            lyricSource = pick.key.uppercase()
            LyricsDebugLog.d("SHOW", "本地歌词上屏 key=${pick.key} lines=${pick.lines.size} +${effMs()}ms")
        }

        fun showOnline(m: OnlineMatch) {
            if (userPicked) {
                LyricsDebugLog.d("DECIDE", "showOnline 被 userPicked 拦截 source=${m.sourceKey} +${effMs()}ms")
                return
            }
            displayedKey = m.sourceKey
            lyricsLoading = false
            candidates = rebuildCandidates()
            selectedSourceKey = m.sourceKey
            lrcLines = m.lines
            lyricSource = m.sourceKey.uppercase()
            LyricsDebugLog.d("SHOW", "在线歌词上屏 source=${m.sourceKey} lines=${m.lines.size} +${effMs()}ms")
        }

        // 按当前已到达来源决定上屏：
        // - 用户上次明确选了本地源：在线只作候选不抢显，优先恢复该本地源；该源未到达前不抢先显示在线。
        // - 其余情况（从未选择 / 上次选在线源）：在线成功优先（磁盘缓存命中也秒出），否则本地先上屏。
        fun decideDisplay() {
            if (userPicked) return
            val savedLocal = savedKey != null && savedKey !in onlineKeys
            val online = onlineMatch
            val onlineValid = online != null && online.lines.isNotEmpty()
            LyricsDebugLog.d(
                "DECIDE",
                "savedLocal=$savedLocal savedKey=$savedKey onlineValid=$onlineValid " +
                    "localKeys=${localCandidates.map { it.key }} displayed=$displayedKey +${effMs()}ms"
            )
            if (savedLocal) {
                val pick = localCandidates.firstOrNull { it.key == savedKey }
                if (pick != null) showLocal(pick) else LyricsDebugLog.d("DECIDE", "等待本地源 $savedKey 到达，暂不上屏")
                return
            }
            if (onlineValid) {
                showOnline(online!!)
                return
            }
            val firstLocal = localCandidates.firstOrNull()
            if (firstLocal != null) showLocal(firstLocal) else LyricsDebugLog.d("DECIDE", "暂无可用本地/在线歌词，保持加载态")
        }

        var received = 0
        while (received < 3) {
            val ev = events.receive()
            received++
            // 切歌竞态保护：IO 期间协程可能被取消，或返回时已切到别的歌，旧结果不得覆盖新歌
            if (song?.id != currentSong.id) {
                LyricsDebugLog.d("EFFECT", "切歌竞态保护，丢弃旧结果 received=$received")
                return@LaunchedEffect
            }
            when (ev) {
                is LyricLoadEvent.Sidecar -> {
                    LyricsDebugLog.d("RECV", "Sidecar #$received keys=${ev.candidates.map { it.key }}")
                    ev.candidates.forEach { c -> if (localCandidates.none { it.key == c.key }) localCandidates.add(c) }
                    decideDisplay()
                }
                is LyricLoadEvent.Embedded -> {
                    LyricsDebugLog.d("RECV", "Embedded #$received candidate=${ev.candidate?.key} lines=${ev.candidate?.lines?.size ?: 0}")
                    if (ev.candidate != null && localCandidates.none { it.key == ev.candidate.key }) {
                        localCandidates.add(ev.candidate)
                    }
                    decideDisplay()
                }
                is LyricLoadEvent.Online -> {
                    LyricsDebugLog.d("RECV", "Online #$received source=${ev.match?.sourceKey} lines=${ev.match?.lines?.size ?: 0}")
                    onlineMatch = ev.match
                    decideDisplay()
                }
            }
        }

        // 三个来源都已结束：loading 一定结束；仍无任何歌词则明确显示“暂无歌词”，避免一直转圈或残留上一首
        if (song?.id != currentSong.id) return@LaunchedEffect
        lyricsLoading = false
        LyricsDebugLog.d("EFFECT", "三源结束 displayed=$displayedKey userPicked=$userPicked total=${effMs()}ms")
        if (displayedKey == null && !userPicked) {
            val online = onlineMatch
            if (online != null && online.lines.isNotEmpty()) {
                showOnline(online)
            } else {
                LyricsDebugLog.d("EFFECT", "无任何歌词，清空显示“暂无歌词”")
                candidates = emptyList()
                selectedSourceKey = null
                lrcLines = emptyList()
                lyricSource = ""
            }
        } else if (displayedKey != null) {
            candidates = rebuildCandidates()
        }
    }

    // v1.5.48：记录 UI 层歌词加载态/行数/来源翻转，用于核对“屏幕为何先显示正在匹配”
    LaunchedEffect(lyricsLoading, lrcLines.size, selectedSourceKey) {
        LyricsDebugLog.d(
            "UI",
            "state lyricsLoading=$lyricsLoading lines=${lrcLines.size} source=$selectedSourceKey"
        )
    }

    // 手动切换来源：更新当前歌词与左下角标签，并按歌曲持久化用户最终选择（v1.5.42）。
    // 下次播放同一首歌时优先恢复该来源：在线源走按源缓存，本地源直接读文件/内嵌缓存。
    val lyricSelectScope = rememberCoroutineScope()
    val onSelectSource: (String) -> Unit = { key ->
        candidates.firstOrNull { it.key == key }?.let { c ->
            selectedSourceKey = c.key
            lrcLines = c.lines
            lyricSource = c.key.uppercase()
            userPicked = true
            song?.let { s ->
                LyricSourcePrefs.setChoice(ctx, OnlineLyricsMatcher.songFingerprint(s), key)
                // 在线源：把本次选中的歌词立即落盘到该源独立缓存，下次直接命中、不再联网
                if (c.online) {
                    lyricSelectScope.launch(Dispatchers.IO) {
                        runCatching { OnlineLyricsMatcher.saveSourceCache(ctx, s, key, c.lines) }
                    }
                }
            }
        }
    }

    // 来源弹窗打开时懒加载全部在线来源（网易/QQ/酷狗），合并进候选；失败保留已有候选不打断
    val refreshOnlineSources: suspend () -> Unit = {
        val current = song
        if (current != null) {
            onlineLoading = true
            try {
                val fresh = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    OnlineLyricsMatcher.matchAll(ctx, current)
                }
                if (fresh.isNotEmpty()) {
                    val freshCands = fresh.map { m ->
                        LyricCandidate(
                            key = m.sourceKey,
                            label = onlineSourceLabel(m.sourceKey),
                            lines = m.lines,
                            online = true,
                            wordByWord = m.lines.any { l -> l.words.isNotEmpty() }
                        )
                    }
                    val localCands = candidates.filter { !it.online }
                    candidates = freshCands + localCands
                    selectedSourceKey?.let { sel ->
                        freshCands.firstOrNull { it.key == sel }?.let { c ->
                            lrcLines = c.lines
                            lyricSource = c.key.uppercase()
                        }
                    }
                }
            } catch (_: Exception) {
                // 在线多源懒加载失败时沿用首次加载的候选
            } finally {
                onlineLoading = false
            }
        }
    }

    // 有歌词时保持屏幕常亮（听歌看歌词时防止屏幕熄灭/锁屏）；无歌词或离开播放页时恢复正常。
    // 双保险：①窗口 FLAG_KEEP_SCREEN_ON；②PowerManager WakeLock——部分 TV 盒子/ROM 固件
    // 会在系统熄屏超时（如 5 分钟）时无视窗口 flag，WakeLock 直接阻止系统进入休眠。
    val keepAwake = lrcLines.isNotEmpty()
    DisposableEffect(keepAwake) {
        val activity = ctx.findActivity()
        val powerManager = ctx.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
        val wakeLock = powerManager?.newWakeLock(
            android.os.PowerManager.FULL_WAKE_LOCK,
            "nas-music:lyrics"
        )
        if (keepAwake) {
            activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            wakeLock?.acquire(12 * 60 * 60 * 1000L) // 12 小时上限保险，防极端异常泄漏
        }
        onDispose {
            if (keepAwake) {
                activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (wakeLock?.isHeld == true) wakeLock.release()
            }
        }
    }

    // 当前播放到的歌词行（整行亮起用）：由 LyricPanelContent 内部基于 pos 计算（局部重组）

    val coverModel = song?.let {
        if (it.coverId.isNotEmpty()) com.lianglei.nasmusic.data.FnApi.coverUrl(it.coverId)
        else "content://media/external/audio/albumart/${it.albumId}"
    }

    // 从封面提取主色（缩小位图 IO 线程执行），作为底色 + 烟雾动画调色板
    // 复用 App 级全局 ImageLoader（App 实现 ImageLoaderFactory），不每屏新建实例
    val bgLoader = ctx.imageLoader
    // key 同时含 coverModel 与 song?.id：无封面歌曲（本地 albumId=0 / NAS coverId 为空）的
    // coverModel 可能是同一兜底 URL → key 不变会永远不重跑；加入 song id 保证每首歌独立提色
    val palette by produceState<List<Color>>(initialValue = emptyList(), coverModel, song?.id) {
        // v1.5.73：同歌词——调色板一回来就触发底色/烟雾 400ms 颜色动画和整页重组，
        // 展开动画期间先等一等，动画播完再提色（底色先用默认深灰，观感无差）。
        if (morphMode && openProgress() < 0.98f) delay(480)
        value = withContext(kotlinx.coroutines.Dispatchers.IO) {
            paletteOfCover(bgLoader, ctx, coverModel, song)
        }
    }
    val coverBase = palette.firstOrNull()?.let { darkenToLuminance(it, 0.36f) } ?: Color(0xFF2A2A2E)
    // v1.5.3 切歌不跳：底色与烟雾配色做 400ms 过渡。
    // 原来 palette 一到就直接换色（外加封面重新加载），整页像"跳"了一下；平滑过渡后切歌只看到滤镜渐变。
    val animatedBase by animateColorAsState(coverBase, tween(400), label = "playerBase")
    val smokePalette = listOf(
        animateColorAsState(palette.getOrNull(0) ?: Color(0xFF6A6A6E), tween(900), label = "smoke0").value,
        animateColorAsState(palette.getOrNull(1) ?: Color(0xFF9A7A4B), tween(900), label = "smoke1").value,
        animateColorAsState(palette.getOrNull(2) ?: Color(0xFF5E7A6A), tween(900), label = "smoke2").value,
        animateColorAsState(palette.getOrNull(3) ?: Color(0xFF4A5A7A), tween(900), label = "smoke3").value
    )
    // v1.6.1：把这套配色与底色交给 PlayerPage，队列页的毛玻璃要画"同一张烟"
    SideEffect {
        PlayerPage.smokePalette = smokePalette
        PlayerPage.smokeBase = animatedBase
    }

    // 根容器拦截已上移到 HomeRoot 浮层（条件拦截：显示时拦截、隐藏时不拦截），
    // 内部 Slider/IconButton 等子节点不受影响，正常响应。
    // v1.5.58：平板横屏改双栏播放页（左封面 + 右歌词/控制，右侧可自动隐藏）；手机与平板竖屏不变。
    val isWide = isWideLayout()
    // v1.5.65：底色 + 烟雾整层随进度变实（拖动初期是半透明的）。
    // 录屏 f186（p=0.14）里面板只是薄薄一层洗色、下面播放条的内容还看得见；
    // 到 p≈0.30 就基本不透。这样"拉起来"的是同一块面，而不是另做的一页从下面盖上来。
    // 平板横屏保持常驻不透明（双栏页不做内容缩放，半透明只会显得脏）。
    val bgAlphaMod = Modifier.graphicsLayer {
        val mix = contentMix()
        // v1.5.70：平板横屏也走 morph 了，整块面同样随进度变实；
        // 只有"非 morph 的旧双栏浮层"才恒为不透明
        alpha = if ((isWide && !morphMode) || mix <= 0.001f) 1f
        else PlayerPage.bgAlphaOf(openProgress().coerceIn(0f, 1f))
    }
    Box(
        Modifier.fillMaxSize()
    ) {
        Box(Modifier.fillMaxSize().then(bgAlphaMod)) {
            // v1.6.7-ui2：炭灰渐变底（设计图上亮下暗），烟雾只留 7% 氛围，主体是托盘与霓虹
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(NeoColors.BgTop, NeoColors.BgBottom))
                )
            )
            Box(Modifier.fillMaxSize().alpha(0.07f)) {
                SmokeBackdrop(palette = smokePalette, running = backgroundRunning, centerFill = animatedBase)
            }
        }
        // v1.6.1：队列页（毛玻璃）盖上来时，这一页的内容整层淡出——只留背景那层烟，
        // 玻璃后面就只有烟，不会透出歪七扭八的封面和歌词。
        val queueFadeMod = Modifier.graphicsLayer { alpha = 1f - queueCover() }
        if (isWide) {
            // 平板横屏：左封面 + 右歌词/控制（右侧静置自动隐藏，点封面唤出）
            // v1.5.70：morph 模式下封面与标题由 MorphPlayerHost 那一个节点画（它一路长到左栏/右栏），
            // 这里只保留排版占位，双栏的排布一个字没动
            Box(Modifier.fillMaxSize().then(queueFadeMod)) {
            PlayerWideContent(
                song = song,
                coverModel = coverModel,
                morphMode = morphMode,
                lrcLines = lrcLines,
                lyricSource = lyricSource,
                candidates = candidates,
                selectedKey = selectedSourceKey,
                onlineLoading = onlineLoading,
                lyricsLoading = lyricsLoading,
                onSelectSource = onSelectSource,
                onRefreshOnline = refreshOnlineSources,
                playMode = playMode,
                sleepUntil = sleepUntil,
                remainingSec = remainingSec,
                onSleepClick = {
                    if (sleepUntil > 0L) { sleepUntil = 0L; remainingSec = 0 }
                    else { sleepH = 0; sleepM = 0; showSleepDialog = true }
                },
                onEqualizer = { openSystemEqualizer() },
                onOpenQueue = onOpenQueue,
                onMore = { PlayerPage.sheetOpen = true },
                onClose = {
                    onClose?.invoke()
                        ?: (ctx.findActivity() as? androidx.activity.ComponentActivity)
                            ?.onBackPressedDispatcher?.onBackPressed()
                },
            )
            }
        } else {
        // v1.5.64：整块内容（不含背景烟雾层）在跟手拖动时绕 (0.16W, 顶边) 缩放——
        // 录屏逐帧反解：面板本身不缩放，缩的只有内容，且横向压缩原点偏左（x≈0.16W）。
        // 点按弹出走 contentMix=0 → 恒等变换，与 v1.5.63 的点按手感一致。
        val contentScaleMod = Modifier.graphicsLayer {
            val mix = contentMix()
            if (mix <= 0.001f || morphMode) {
                scaleX = 1f
                scaleY = 1f
                translationY = 0f
            } else {
                val p = openProgress().coerceIn(0f, 1f)
                val s = 1f + (PlayerPage.contentScaleOf(p) - 1f) * mix
                scaleX = s
                scaleY = s
                // v1.5.65：支点 = 底部播放条封面的中心（不在屏幕上时退回屏宽 16% / 顶边）。
                // p→0 时整块内容正好收成那个小封面，拖出来就是"小图标变大"，同一个控件的伸缩；
                // 而不是一整页从下面盖上来（用户反馈的"两个东西"）。
                val r = PlayerPage.barCoverRect
                transformOrigin = if (r != null && r.width > 0f) {
                    val cx = r.center.x - PlayerPage.layerOrigin.x
                    val cy = r.center.y - PlayerPage.layerOrigin.y
                    TransformOrigin(
                        (cx / size.width).coerceIn(-1f, 2f),
                        ((cy - size.height) / size.height).coerceIn(-1f, 1f)
                    )
                } else {
                    TransformOrigin(0.16f, 0f)
                }
            }
        }
        // 非封面内容（标题/进度/控制）随进度淡出，封面保持不透明：录屏 f430（p=0.40）里只剩封面还亮着
        val textAlphaMod = Modifier.graphicsLayer {
            val mix = contentMix()
            alpha = if (mix <= 0.001f) 1f
            else 1f - (1f - PlayerPage.contentAlpha(openProgress())) * mix
        }
        // 系统栏边距记最大值：分享弹窗盖上来时 insets 临时变小，systemBarsPadding 会让顶栏往上跳；
        // 记最大值后弹窗期间边距不变，顶栏/底部都不动（首帧 0 也会被真实值补上）
        val density = LocalDensity.current
        val orientation = LocalConfiguration.current.orientation
        val statusTopNow = WindowInsets.statusBars.getTop(density).toFloat()
        val navBottomNow = WindowInsets.navigationBars.getBottom(density).toFloat()
        val statusTopState = remember(orientation) { mutableFloatStateOf(statusTopNow) }
        val navBottomState = remember(orientation) { mutableFloatStateOf(navBottomNow) }
        SideEffect {
            if (statusTopNow > statusTopState.floatValue) statusTopState.floatValue = statusTopNow
            if (navBottomNow > navBottomState.floatValue) navBottomState.floatValue = navBottomNow
        }
        val statusTopDp = with(density) { statusTopState.floatValue.toDp() }
        val navBottomDp = with(density) { navBottomState.floatValue.toDp() }
        Column(
            // graphicsLayer 在 padding 之前：图层矩形 = 整屏，缩放原点才是"面板左上角"（与录屏量测一致）
            Modifier.fillMaxSize().then(queueFadeMod).then(contentScaleMod)
                .padding(start = 24.dp, end = 24.dp, top = statusTopDp + 8.dp, bottom = navBottomDp)
        ) {
            // v1.6.7-ui1 顶部栏（设计图版式）：左收起圆钮 / 中 NOW PLAYING / 右更多圆钮。
            // 标题/歌手已挪到封面下方（morph 模式由 MorphPlayerHost 画，落点同步改过）。
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).then(textAlphaMod),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NeoCircleButton(
                    size = 34.dp, iconSize = 17.dp,
                    icon = Icons.Filled.KeyboardArrowDown,
                    contentDescription = "收起播放页",
                    onClick = {
                        onClose?.invoke()
                            ?: (ctx.findActivity() as? androidx.activity.ComponentActivity)
                                ?.onBackPressedDispatcher?.onBackPressed()
                    }
                )
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "NOW PLAYING",
                        color = Color(0xFF8E9198),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 3.sp
                    )
                    Text(
                        "正在播放",
                        color = Color(0xFFC9CBD0),
                        fontSize = 12.sp
                    )
                }
                NeoCircleButton(
                    size = 34.dp, iconSize = 17.dp,
                    icon = Icons.Filled.MoreHoriz,
                    contentDescription = "更多",
                    onClick = { PlayerPage.sheetOpen = true }
                )
            }
            Spacer(Modifier.height(8.dp))

            // 封面/歌词 左右滑动切换（两块玻璃跟手平移：封面左滑出屏、歌词右滑入，反向亦然）
            // 面板占剩余全部高度(weight 1f)，歌词块垂直居中后中心自动落在屏幕 ~43%（与 Salt 一致），
            // 且任何屏高都不溢出、不挤压底部控件
            // 关键几何：面板原点在屏幕左侧 24dp（Column padding）处，封面 fillMaxWidth 铺满面板宽 W。
            // 若只滑出 W，封面右边缘会停在屏幕 x=24dp，露出与左侧边距同宽的封面条（用户指出的"留边"）。
            // 修复：滑出量 = W + edgePx（edgePx = 24dp 边距），封面右边缘到达屏幕 x=0，完全干净出屏；
            // 歌词面板 offset = slide + W + edgePx：初始在右侧一屏外，到位时正好 = 0 占据原位；
            // 切换阈值 = (W+edgePx)/2：从任何一端回滑半程即切换，行程对称
            val edgePx = with(LocalDensity.current) { 24.dp.toPx() }
            var panelWidth by remember { mutableStateOf(0) }
            val slide = remember { Animatable(0f) } // 0 = 显示封面；-(panelWidth+edgePx) = 显示歌词
            // 歌词按钮：点击直接动画切换封面/歌词（再点滑回），不用手动左滑
            LaunchedEffect(PlayerPage.lyricToggleRequest) {
                if (PlayerPage.lyricToggleRequest == 0 || panelWidth == 0) return@LaunchedEffect
                val lim = -(panelWidth + edgePx)
                val target = if (slide.value > lim / 2f) lim else 0f
                slide.animateTo(target, animationSpec = tween(320))
            }
            // v1.4.35 手势判定彻底重写（此前多版不稳定根因）：
            // 旧逻辑基于"当前位置/起点位置"判断切换，存在两类问题：
            // ① 位置判断不对称（v1.4.29/31/32 从封面端实际需半程才切）；
            // ② scope.launch(默认 Main) 协程队列让 onDragEnd 读取的 slide.value 可能不是最新值（v1.4.33/34）。
            // v1.4.44 改为严格单向手势（用户要求）：封面态仅"左滑"跟手并切歌词，右滑完全忽略；
            // 歌词态仅"右滑"跟手并切回封面，左滑完全忽略。实现：onDragStart 记录起点所在端，
            // onHorizontalDrag 只放行"该端唯一有效方向"，onDragEnd/onDragCancel 只按"起点端+净位移方向"判定。
            // snapTo/stop/animateTo 全部用 Dispatchers.Main.immediate：调用即同步执行，跟手无延迟。
            var dragStart by remember { mutableStateOf(0f) }
            val scope = rememberCoroutineScope()
            Box(
                Modifier.fillMaxWidth().weight(1f)
                    .onSizeChanged { panelWidth = it.width }
                    .pointerInput(Unit) {
                        // morph 模式下这层手势只在播放页完全展开后才接管，
                        // 否则往上拉播放条的时候横向滑动会被它悄悄吃掉
                        var pagerActive = false
                        detectHorizontalDragGestures(
                            onDragStart = {
                                pagerActive = !morphMode || openProgress() >= 0.98f
                                if (pagerActive) {
                                    scope.launch(Dispatchers.Main.immediate) { slide.stop() }
                                    dragStart = slide.value
                                }
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                if (!pagerActive) return@detectHorizontalDragGestures
                                change.consume()
                                if (panelWidth > 0) {
                                    val lim = -panelWidth.toFloat() - edgePx
                                    val startIsLyric = dragStart < lim / 2f
                                    // 单向：歌词态只放行右滑(>0)，封面态只放行左滑(<0)，反向忽略（不跟手）
                                    val allowed = if (startIsLyric) dragAmount > 0f else dragAmount < 0f
                                    if (allowed) {
                                        scope.launch(Dispatchers.Main.immediate) {
                                            // 跟手平移；下限 -(面板宽+左侧边距)，封面右边缘正好到屏幕 x=0
                                            slide.snapTo((slide.value + dragAmount).coerceIn(lim, 0f))
                                        }
                                    }
                                }
                            },
                            onDragEnd = {
                                if (!pagerActive) return@detectHorizontalDragGestures
                                scope.launch(Dispatchers.Main.immediate) {
                                    val limit = -panelWidth.toFloat() - edgePx
                                    val delta = slide.value - dragStart // 净位移：向左<0，向右>0
                                    val startIsLyric = dragStart < limit / 2f
                                    // 单向切换：歌词态仅右滑(净位移>阈值)回封面，否则保持歌词；
                                    // 封面态仅左滑(净位移<-阈值)切歌词，否则保持封面
                                    val target = if (startIsLyric) {
                                        if (delta > edgePx) 0f else limit
                                    } else {
                                        if (delta < -edgePx) limit else 0f
                                    }
                                    slide.animateTo(target, animationSpec = tween(260))
                                }
                            },
                            onDragCancel = {
                                if (!pagerActive) return@detectHorizontalDragGestures
                                scope.launch(Dispatchers.Main.immediate) {
                                    val limit = -panelWidth.toFloat() - edgePx
                                    val delta = slide.value - dragStart
                                    val startIsLyric = dragStart < limit / 2f
                                    val target = if (startIsLyric) {
                                        if (delta > edgePx) 0f else limit
                                    } else {
                                        if (delta < -edgePx) limit else 0f
                                    }
                                    slide.animateTo(target, animationSpec = tween(260))
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                // 封面面板：slide=0 原位；左滑时向左平移出屏（无边框，直接显示封面图）
                // 位移用 graphicsLayer（GPU 合成），不用 offset{}（每帧重新布局更耗、易抖动）
                // v1.5.3 切歌不跳：新封面要从 NAS 下载，加载期间保持上一张封面不动，
                // 原实现会先变空白再弹出新图，视觉上就是"跳一下"。
                val coverPainter = rememberAsyncImagePainter(model = coverModel)
                val trayBitmap = ImageBitmap.imageResource(R.drawable.tray_neumorphic)
                var lastCoverPainter by remember { mutableStateOf<Painter?>(null) }
                val coverLoaded = coverPainter.state is AsyncImagePainter.State.Success
                if (coverLoaded) lastCoverPainter = coverPainter
                if (morphMode) {
                    // v1.5.66：封面由 MorphPlayerHost 画（同一张图从小方图长大），这里只占同样的位置，
                    // 顺便把左右滑动的位移报出去，外面那张封面才会跟着滑走、歌词从右边进来
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f)
                            .graphicsLayer {
                                translationX = slide.value
                                PlayerPage.coverSlidePx = slide.value
                            }
                    )
                } else {
                    Image(
                        painter = if (coverLoaded) coverPainter else (lastCoverPainter ?: coverPainter),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                            .graphicsLayer { translationX = slide.value }
                            .shadow(
                                elevation = 10.dp,
                                shape = RoundedCornerShape(14.dp),
                                clip = false,
                                ambientColor = NeoColors.AccentGlow.copy(alpha = 0.55f),
                                spotColor = NeoColors.AccentGlow.copy(alpha = 0.55f)
                            )
                            .drawBehind {
                                // 浮雕托盘美术资源（与 morph 模式同一张图，开口占图宽 71.1%）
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
                                    filterQuality = FilterQuality.High
                                )
                            }
                            .border(1.5.dp, NeoColors.Accent.copy(alpha = 0.95f), RoundedCornerShape(14.dp))
                            .clip(RoundedCornerShape(14.dp))
                    )
                }
                // 歌词面板：初始在右侧一屏外（slide+panelWidth+edgePx），滑到位后正好占据原位；透明背景，直接叠在渐变上
                Box(
                    Modifier.fillMaxWidth().fillMaxHeight()
                        .graphicsLayer { translationX = slide.value + panelWidth + edgePx.roundToInt() },
                    contentAlignment = Alignment.Center
                ) {
                    // 歌词渲染独立组件：内部 collect positionMs → 播放进度只触发歌词面板局部重组，
                    // 不再每 500ms 整屏重组（弱设备上滑入/运行都不掉帧）
                    LyricPanelContent(
                        lrcLines = lrcLines,
                        lyricSource = lyricSource,
                        candidates = candidates,
                        selectedKey = selectedSourceKey,
                        onlineLoading = onlineLoading,
                        lyricsLoading = lyricsLoading,
                        onSelectSource = onSelectSource,
                        onRefreshOnline = refreshOnlineSources,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            // 进度条 + 播放三键 + 底部操作行：跟手收起时一起淡出（封面留到最后）
            // morph 模式下容器还很矮时，这排控件正好压在播放条上（看不见但会吃掉触摸），
            // 所以等容器长过 42% 再组合进来；高度顺手报出去，封面在页面里的位置要按它算
            if (!morphMode || morphControlsOn) {
            // v1.5.69：容器还很矮时这排控件是被压扁着量的（Column 把高度分完，它只剩 0~几十 px），
            // 那个数字不能用来算封面在页面里的位置——只用"容器放得下 + 手指没在拖"时量到的真值
            val blockMinAbove = with(LocalDensity.current) { 80.dp.toPx() }
            Column(
                Modifier.fillMaxWidth().then(textAlphaMod)
                    .onGloballyPositioned {
                        PlayerPage.reportBottomBlock(it.size.height, blockMinAbove)
                    }
            ) {
            // v1.6.7-ui1：非 morph 入口的标题/歌手（morph 模式由宿主节点画在封面下方）
            if (!morphMode) {
                Text(
                    song?.title ?: "—",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    song?.artist ?: "",
                    color = Color.White.copy(alpha = 0.62f),
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(10.dp))
            }
            // 音质/格式标签 + 收藏/分享（收藏与分享先做 UI 占位，接口后补）
            Box(Modifier.offset(y = (-16).dp)) {
                val pageSettled by remember { derivedStateOf { openProgress() > 0.9f } }
                PlayerMetaRow(song, if (pageSettled) onOpenAlbum else null)
            }
            Spacer(Modifier.height(6.dp))
            // Progress bar（独立组件：内部 collect pos/dur → 每 500ms 只重组进度条局部）
            PlayerProgressRow()
            Spacer(Modifier.height(6.dp))

            // Play controls：随机/循环圆钮 + 上一首 + 霓虹环播放键 + 下一首
            // 独立组件内部 collect playing：播放开始/暂停瞬间只重组本行，不整屏重组
            PlayerControlsRow(playMode = playMode, onOpenQueue = onOpenQueue)
            Spacer(Modifier.height(8.dp))

            // 底部操作行（v1.5.58：抽成独立组件，手机单栏与平板横屏共用同一份）
            PlayerActionRow(
                playMode = playMode,
                sleepUntil = sleepUntil,
                remainingSec = remainingSec,
                onSleepClick = {
                    if (sleepUntil > 0L) { sleepUntil = 0L; remainingSec = 0 }
                    else { sleepH = 0; sleepM = 0; showSleepDialog = true }
                },
                onEqualizer = { openSystemEqualizer() },
                onOpenQueue = onOpenQueue,
                onMore = { PlayerPage.sheetOpen = true },
            )
            // 当前歌词行 + 橙色小刻度（设计图底部那一行）
            PlayerCurrentLyricLine(lrcLines)
            // 设计图底部留白：内容不贴屏幕底边
            Spacer(Modifier.height(12.dp))
            }
            }
            Spacer(Modifier.height(8.dp))
        }
        } // v1.5.58：平板横屏分支结束；以上为原手机单栏布局（内容未改动）

        // v1.5.26：数据还没到位时给一句明确提示。旧实现 queue 为空时整页只剩背景和几个
        // 空白控件（看起来像白屏），用户不知道是在恢复还是卡死。
        if (song == null) {
            val emptyMessage = when {
                !bound -> "正在连接播放服务…"
                libLoading -> "正在加载歌曲…"
                !recoveryDone && libSongs.isEmpty() -> "当前音源暂无歌曲，从歌曲列表选一首播放"
                !recoveryDone -> "正在恢复上次播放…"
                else -> recoveryNote.ifBlank { "暂无恢复的歌曲，从歌曲列表选一首播放" }
            }
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    emptyMessage,
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 14.sp
                )
            }
        }
    }

    // 定时关闭时间选择器
    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            containerColor = Color(0xFF23242A),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            confirmButton = {
                TextButton(onClick = { startSleepTimer(); showSleepDialog = false }) {
                    Text(stringResource(R.string.ok), color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSleepDialog = false }) {
                    Text(stringResource(R.string.cancel), color = Color.White.copy(alpha = 0.7f))
                }
            },
            title = { Text(stringResource(R.string.sleep_timer)) },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
                        IconButton(onClick = { if (sleepH < 9) sleepH++ }) {
                            Icon(Icons.Outlined.Add, null, tint = Color.White)
                        }
                        Text(stringResource(R.string.hour_unit, sleepH), fontSize = 16.sp)
                        IconButton(onClick = { if (sleepH > 0) sleepH-- }) {
                            Icon(Icons.Outlined.Remove, null, tint = Color.White)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
                        IconButton(onClick = { if (sleepM < 59) sleepM += 5 }) {
                            Icon(Icons.Outlined.Add, null, tint = Color.White)
                        }
                        Text(stringResource(R.string.minute_unit, sleepM), fontSize = 16.sp)
                        IconButton(onClick = { if (sleepM > 0) sleepM -= 5 }) {
                            Icon(Icons.Outlined.Remove, null, tint = Color.White)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (sleepH == 0 && sleepM == 0) stringResource(R.string.sleep_hint_pick)
                        else stringResource(R.string.sleep_hint_stop),
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.6f)
                    )
                }
            }
        )
    }
    // 歌曲信息底部弹窗（更多按钮）
    // v1.5.72：改由 MorphPlayerHost 在封面/标题之后组合（PlayerPage.sheetOpen 驱动），
    // 层级压在封面之上——面板往上弹是把封面盖住，而不是让封面淡出。
}

/**
 * v1.6.7-ui1 新拟物圆钮：炭灰凸起面 + 左上亮边/右下暗影的双向阴影，
 * 设计图里返回/更多/收藏/分享/随机/循环都是这一颗。
 */
@Composable
private fun NeoCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    tint: Color = Color(0xFFA8ABB2),
    // 手指触摸时线条变橙，松开恢复
    pressTint: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    // 圆钮底是美术资源 btn_circle.png（打光/阴影烘焙在图里，圆占图宽 70%）
    // 浮雕样式统一（与分享按钮一致），启用与否只靠图标线条颜色区分
    val circleBitmap = ImageBitmap.imageResource(R.drawable.btn_circle)
    Box(
        modifier
            .size(size)
            .drawBehind {
                val imgSide = this.size.width / 0.70f
                val imgOff = -this.size.width * 0.214f
                drawImage(
                    image = circleBitmap,
                    dstOffset = androidx.compose.ui.unit.IntOffset(
                        imgOff.roundToInt(), imgOff.roundToInt()
                    ),
                    dstSize = androidx.compose.ui.unit.IntSize(
                        imgSide.roundToInt(), imgSide.roundToInt()
                    ),
                    filterQuality = FilterQuality.High
                )
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription, tint = if (pressTint && isPressed) NeoColors.Accent else tint, modifier = Modifier.size(iconSize))
    }
}

/** v1.6.7-ui1 信息标签：HQ 无损音质 / 格式 / 专辑，凹槽小胶囊。 */
@Composable
private fun NeoChip(text: String, accent: Boolean = false) {
    Box(
        Modifier
            .background(NeoColors.Surface, RoundedCornerShape(7.dp))
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(7.dp))
            .padding(horizontal = 8.dp, vertical = 1.dp)
    ) {
        Text(
            text,
            color = if (accent) NeoColors.Accent else Color.White.copy(alpha = 0.75f),
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * v1.6.7-ui1 标题下方信息行：左音质/格式/专辑标签，右收藏/分享圆钮。
 *
 * v1.6.7-r388：收藏接上飞牛音乐真正的「我喜欢」（`/favorite-track`）——点亮把歌收进 NAS 的收藏，
 * 再点一次取消。状态以服务端 guid 集合为准（见 data/Favorites.kt），本地歌曲没有 guid，不显示收藏钮。
 */
@Composable
private fun PlayerMetaRow(song: Song?, onOpenAlbum: ((Long) -> Unit)? = null) {
    val ctx = LocalContext.current
    val favScope = androidx.compose.runtime.rememberCoroutineScope()
    val guid = remember(song?.id) { nasGuidOf(song) }
    val favGuids by Favorites.guids.collectAsStateWithLifecycle()
    val liked = guid != null && favGuids?.contains(guid) == true
    var favBusy by remember(guid) { mutableStateOf(false) }
    LaunchedEffect(guid) {
        // 进页面时对齐一次服务端收藏状态（5 分钟内不重复拉，见 Favorites.STALE_MS）
        if (guid != null) Favorites.refreshIfStale()
    }
    val shareScope = androidx.compose.runtime.rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().height(32.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (song?.isHighQuality == true) NeoChip("HQ 无损音质", accent = true)
            val fmt = song?.format?.trim()?.uppercase().orEmpty()
            if (fmt.isNotEmpty()) NeoChip(fmt)
            val album = song?.album?.trim().orEmpty()
            if (album.isNotEmpty()) {
                Box(
                    Modifier.weight(1f, fill = false).widthIn(max = 150.dp)
                        .then(
                            if (onOpenAlbum != null && song != null) Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onOpenAlbum(song.albumId) }
                            else Modifier
                        )
                ) { NeoChip(album) }
            }
        }
        Spacer(Modifier.width(10.dp))
        if (guid != null) {
            NeoCircleButton(
                size = 32.dp, iconSize = 16.dp,
                icon = if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = if (liked) "取消收藏" else "收藏",
                tint = if (liked) NeoColors.Accent else Color(0xFFA8ABB2),
                onClick = click@{
                    if (favBusy) return@click
                    favBusy = true
                    favScope.launch {
                        val target = !liked
                        val err = Favorites.setFavorite(guid, target)
                        favBusy = false
                        Toast.makeText(
                            ctx,
                            when {
                                err == null && target -> "收藏成功"
                                err == null -> "取消收藏"
                                else -> "收藏失败：$err"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
            Spacer(Modifier.width(10.dp))
        }
        NeoCircleButton(
            size = 32.dp, iconSize = 16.dp,
            icon = Icons.Outlined.IosShare,
            contentDescription = "分享",
            pressTint = true,
            onClick = {
                if (song != null) {
                    shareScope.launch {
                        val ok = com.lianglei.nasmusic.player.SongShare.share(ctx, song) {
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                Toast.makeText(ctx, "正在下载，请稍等", Toast.LENGTH_LONG).show()
                            }
                        }
                        if (!ok) Toast.makeText(ctx, "分享失败，请稍后再试", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }
}

/**
 * v1.6.7-ui1 当前歌词行：设计图底部居中那一句 + 下面一小段橙色刻度。
 * 固定高度：没歌词时也占位，底部控件高度不跳（morph 封面落点按它算）。
 */
@Composable
private fun PlayerCurrentLyricLine(lrcLines: List<LrcLine>) {
    val pos by PlayerManager.positionMs.collectAsStateWithLifecycle()
    // 同一时间戳的原文+翻译为一组，底部只取原文行，与上方歌词当前行一致
    val mainLines = remember(lrcLines) {
        lrcLines.filterIndexed { i, l -> i == 0 || l.time != lrcLines[i - 1].time }
    }
    val idx = remember(mainLines, pos) {
        mainLines.indexOfLast { it.time <= pos }
    }
    val current = if (idx >= 0) mainLines[idx].text.trim() else ""
    val next = if (idx + 1 in mainLines.indices) mainLines[idx + 1].text.trim() else ""
    val prev = if (idx - 1 in mainLines.indices) mainLines[idx - 1].text.trim() else ""
    Column(
        Modifier.fillMaxWidth().height(88.dp).padding(top = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            prev,
            color = Color.White.copy(alpha = 0.42f),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            if (current.isNotEmpty()) current else "♪",
            color = Color.White.copy(alpha = if (current.isNotEmpty()) 0.85f else 0.35f),
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            next,
            color = Color.White.copy(alpha = 0.42f),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .width(22.dp)
                .height(3.dp)
                .background(NeoColors.Accent, RoundedCornerShape(2.dp))
        )
    }
}

/**
 * 播放页底部操作行（v1.6.7-ui1 按设计图重做）：歌词 / 音效 / 投播 / 播放列表 / 定时，
 * 图标 + 文字标签。歌词与投播先占位（歌词左滑封面看、投播等飞牛接口），其余接现有功能。
 * 平板横屏 compact=true：只留图标并多一个「更多」（手机端更多已挪到顶部栏）。
 */
@Composable
private fun PlayerActionRow(
    playMode: PlayMode,
    sleepUntil: Long,
    remainingSec: Int,
    onSleepClick: () -> Unit,
    onEqualizer: () -> Unit,
    onOpenQueue: () -> Unit,
    onMore: () -> Unit,
    compact: Boolean = false,
) {
    val ctx = LocalContext.current
    @Composable
    fun RowScope.item(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        label: String,
        active: Boolean = false,
        onClick: () -> Unit,
    ) {
        Column(
            Modifier
                .weight(1f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick
                )
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                icon, label,
                tint = if (active) NeoColors.Accent else Color(0xFFA8ABB2),
                modifier = Modifier.size(if (compact) 28.dp else 22.dp)
            )
        }
    }
    Row(
        Modifier.fillMaxWidth().height(if (compact) 48.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (compact) item(
            Icons.Outlined.Timer,
            if (sleepUntil > 0L) {
                if (remainingSec >= 3600) "${remainingSec / 3600}h"
                else "${(remainingSec / 60).coerceAtLeast(1)}m"
            } else "定时",
            active = sleepUntil > 0L,
            onClick = onSleepClick
        )
        if (compact) {
            item(Icons.Outlined.MoreVert, "更多", onClick = onMore)
        }
    }
}

/** v1.5.71 平板歌词窗口：五行行高（24sp 正文行盒 ≈31dp + 组末 27dp 间距 ≈58dp） */
private val WIDE_LYRIC_LINE_H = 43.dp
// v1.5.71-pad7：5 → 7。用户反馈这一块上下还有一两行的余量，左边"词 EMBEDDED"那条太靠上；
// 窗口给到 7 行后整块自然变高（下方还有空间就长、没有就贴着可用高封顶），来源 chip 跟着被压下来。
// 上限仍是"右栏给歌词留下的可用高"，不会挤到进度条。
private const val WIDE_LYRIC_LINES = 7

/**
 * 平板横屏播放页（v1.5.58 双栏；v1.5.59 去掉自动收起；v1.5.71 收成"方形对"）。
 *
 * 布局（v1.5.71）：左边封面与右边内容块并排，两块的**边长为同一个值**（封面边长），
 * 整体在页面里水平垂直都居中：
 *  - 封面按 1:1 完整显示（ContentScale.Fit，不裁切、也不放大铺满）：多数歌曲没有高清方图，
 *    硬铺全屏既会糊，又会把上下裁掉；尺寸与旧版一致，只是不再占满整个左半屏；
 *  - 右块宽 = 高 = 封面边长：标题从封面顶边开始（不再顶到状态栏），歌词、进度、控制、
 *    五个功能键都收在这块方形里，比旧版窄也矮；
 *  - 歌词只留一个五行窗口，当前句在正中、上下各两行；
 *  - 左上角「⌄」放在封面上方那条空带里垂直居中，离封面远一点；它与返回键同一条路径退出播放页。
 */
@Composable
private fun PlayerWideContent(
    song: Song?,
    coverModel: Any?,
    morphMode: Boolean = false,
    lrcLines: List<LrcLine>,
    lyricSource: String,
    candidates: List<LyricCandidate>,
    selectedKey: String?,
    onlineLoading: Boolean,
    lyricsLoading: Boolean,
    onSelectSource: (String) -> Unit,
    onRefreshOnline: (suspend () -> Unit)?,
    playMode: PlayMode,
    sleepUntil: Long,
    remainingSec: Int,
    onSleepClick: () -> Unit,
    onEqualizer: () -> Unit,
    onOpenQueue: () -> Unit,
    onMore: () -> Unit,
    onClose: () -> Unit,
) {
    // v1.5.71（平板 UI 收拢）：左边封面与右边内容块并排成一个"方形对"，方形对下面横着一排按键，
    // 整块在页面里居中。
    //  - 封面尺寸仍是 min(半屏宽, 可用高) - 2×32dp，再扣掉底部那排按键的高度；
    //  - 右块宽 = 高 = 封面边长：标题从封面顶边开始，歌词五行窗口在中间，进度条贴住块底；
    //  - 三个走带键与 5 个功能键不再叠在右栏里（那一列太窄，三排挤在一起不好看），
    //    改成方形对下方的一排：左段与封面同宽放功能键，右段与右栏同宽放走带键；
    //  - 右上角那个竖排「⋮」去掉；功能键那一排里的「⋮」保留（歌曲信息还是从那里进）；
    //  - 左上角「⌄」在封面上方那条空带的上三分之一处，水平与封面左缘对齐。
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.Center) {
        val wideRowH = MorphSpec.WideRowH
        val wideRowGap = MorphSpec.WideRowGap
        // 封面边长与 MorphPlayer 的 targetSide 同一个公式：宽度按半屏算，
        // 高度扣掉上下留白、「⌄」空带，以及底部那排按键
        // 新版：底部不再横排按键，控件收进右栏下半部，封面边长不再扣按键排高度
        // 按设计图比例：封面图边长 ≈ 屏高 62% / 屏宽 38%，浮雕托盘比封面图大一圈
        // （托盘图开口占 71.1%，托盘总宽 = 封面/0.711），左栏按托盘总宽占位，
        // 右栏从托盘右缘之后开始，标题/歌词不侵入浮雕范围
        val wideSide = minOf(maxHeight * 0.62f, maxWidth * 0.38f).coerceAtLeast(160.dp)
        val trayW = wideSide / 0.711f
        // 托盘图四周有约 8% 羽化透明边，真正看得见的浮雕只占图宽约 84%。
        // 左栏按浮雕视觉宽占位（图本身居中溢出），整块居中后：
        // 左边浮雕离屏左 = 右边内容离屏右，视觉留白对称，不再左边空右边挤
        val trayBoxW = trayW * 0.84f
        val rightW = (maxWidth - trayBoxW - MorphSpec.WideGap - MorphSpec.WidePagePad * 5)
            .coerceAtLeast(240.dp)
        val widePairW = trayBoxW + MorphSpec.WideGap + rightW
        val wideBlockH = trayBoxW
        val wideTopGap = ((maxHeight - wideBlockH) / 2f).coerceAtLeast(0.dp)
        // 点封面/歌词切换：全歌词 <-> 收缩七行+播放控件。collapse 0=全歌词 1=控件态，
        // 歌词排版本身不动，只裁掉下方五行并淡入控件（当前行锚点两种状态同一位置）
        var showControls by remember { mutableStateOf(true) }
        val collapse = remember { Animatable(1f) }
        LaunchedEffect(showControls) {
            collapse.animateTo(
                if (showControls) 1f else 0f,
                tween(durationMillis = 420, easing = FastOutSlowInEasing)
            )
        }

        // 实机量得左留白仍比右宽约一截，整块再左移补偿托盘羽化边的视觉占位
        Column(Modifier.width(widePairW).offset(x = (-12).dp)) {
            Row(Modifier.width(widePairW).height(trayBoxW)) {
                // ---------------- 左：封面（1:1 完整显示，不裁切、不铺满；尺寸保持不变） ----------------
                Box(Modifier.width(trayBoxW).height(trayBoxW), contentAlignment = Alignment.Center) {
                Box(
                    // v1.5.71-pad6：把这一格的实测矩形回填给 morph —— 封面就画在这一格上，
                    // 于是"右栏底边（时间那一行）"和"封面底边"永远同一条线，两套公式各算各的不会再差一条系统栏。
                    // 只在整页展开、静止时量：收起/拖动过程里这一格是被压扁的，量到的不是页面态的位置
                    Modifier.size(wideSide)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showControls = !showControls }
                        .onGloballyPositioned { c ->
                        val b = c.boundsInRoot()
                        val full = PlayerPage.fullHeightPx
                        if (b.width > 240f && full > 0f && !PlayerPage.gestureActive &&
                            PlayerPage.containerPx >= full - 2f &&
                            PlayerPage.wideCoverRect != b
                        ) {
                            PlayerPage.wideCoverRect = b
                        }
                    },
                    contentAlignment = Alignment.Center
                ) {
                    val coverPainter = rememberAsyncImagePainter(model = coverModel)
                val trayBitmap = ImageBitmap.imageResource(R.drawable.tray_neumorphic)
                    var lastCoverPainter by remember { mutableStateOf<Painter?>(null) }
                    val coverLoaded = coverPainter.state is AsyncImagePainter.State.Success
                    if (coverLoaded) lastCoverPainter = coverPainter
                    if (!morphMode) {
                        Image(
                            painter = if (coverLoaded) coverPainter else (lastCoverPainter ?: coverPainter),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                                .border(
                                    1.2.dp,
                                    NeoColors.Accent.copy(alpha = 0.9f),
                                    RoundedCornerShape(MorphSpec.WideCoverRadius)
                                )
                                .clip(RoundedCornerShape(MorphSpec.WideCoverRadius))
                        )
                    }
                }
                }
                Spacer(Modifier.width(MorphSpec.WideGap))
                // ---------------- 右：标题 + 歌词 + 控件（高与封面图同高，宽占剩余） ----------------
                Column(
                    Modifier.width(rightW).height(trayBoxW)
                        // 展开/收起动画中右栏元素不提前露：接近全开才淡入
                        .graphicsLayer {
                            alpha = ((PlayerPage.progress - 0.7f) / 0.3f).coerceIn(0f, 1f); clip = false
                        }
                ) {
                    // morph 模式下这两行文字由外面那个节点画（同一个"标题"从小字长大），
                    // 这里留着占位、透明度归零，右栏的行高与下方歌词位置都不变
                    Column(
                        Modifier.fillMaxWidth()
                            // v1.5.71：把这块文字的真实高度量出来回填给 morph 标题用，
                            // 让它在这一行里居中时顶边正好压在封面顶边上（不再靠猜 56/58dp）
                            .onGloballyPositioned { c ->
                                // 只认"整页展开、手指没在拖"时的实测：收起/半开时右栏被压扁，
                                // 量到的不是标题块的自然高度（会把 morph 标题往上带）
                                val h = c.size.height.toFloat()
                                val full = PlayerPage.fullHeightPx
                                if (h > 40f && !PlayerPage.gestureActive && full > 0f &&
                                    PlayerPage.containerPx >= full - 2f &&
                                    PlayerPage.wideTitleBlockPx != h
                                ) {
                                    PlayerPage.wideTitleBlockPx = h
                                }
                            }
                            .then(
                                if (morphMode) Modifier.graphicsLayer { alpha = 0f } else Modifier
                            )
                    ) {
                        Text(
                            song?.title ?: "—",
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            song?.artist ?: "",
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    // 歌词区占满右栏剩余高（与封面同高对齐）。两种状态同一排版：
                    // 当前行锚定在歌词区顶部往下第 4 行（上方 3 行），全歌词时下方铺满到封面底边；
                    // 点封面/歌词后下方五行从下往上收起（裁剪高度动画），空出区域淡入播放控件。
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val lyricAreaH = maxHeight
                        // 收缩态可见七行；控件区 = 歌词区剩余高
                        val collapsedLyricH = WIDE_LYRIC_LINE_H * WIDE_LYRIC_LINES.toFloat()
                        Box(
                            Modifier.fillMaxSize()
                                .drawWithContent {
                                    val reveal = lyricAreaH.toPx() -
                                        (lyricAreaH - collapsedLyricH).toPx() * collapse.value
                                    clipRect(bottom = reveal) { this@drawWithContent.drawContent() }
                                }
                                // 轻点歌词切换状态：只观察不消费，不影响歌词上下滑动浏览
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        var downPos: Offset? = null
                                        var downTime = 0L
                                        while (true) {
                                            val event = awaitPointerEvent(
                                                androidx.compose.ui.input.pointer.PointerEventPass.Initial
                                            )
                                            val change = event.changes.firstOrNull()
                                            if (change != null) {
                                                if (change.pressed && downPos == null) {
                                                    downPos = change.position
                                                    downTime = change.uptimeMillis
                                                } else if (!change.pressed && downPos != null) {
                                                    val moved = (change.position - downPos!!).getDistance()
                                                    if (moved < 24f &&
                                                        change.uptimeMillis - downTime < 400
                                                    ) showControls = !showControls
                                                    downPos = null
                                                }
                                            }
                                        }
                                    }
                                }
                        ) {
                            LyricPanelContent(
                                lrcLines = lrcLines,
                                lyricSource = lyricSource,
                                candidates = candidates,
                                selectedKey = selectedKey,
                                onlineLoading = onlineLoading,
                                lyricsLoading = lyricsLoading,
                                onSelectSource = onSelectSource,
                                onRefreshOnline = onRefreshOnline,
                                lyricFontSp = 24.sp,
                                // 当前行锚点：歌词区顶往下 3 行（上方留 3 行），两种状态不变
                                lyricAnchorUpDp = (lyricAreaH / 2f - WIDE_LYRIC_LINE_H * 3f).coerceAtLeast(0.dp),
                                lyricSidePad = 0.dp,
                                lyricGroupGapDp = 12.dp,
                            )
                        }
                        // 播放控件：收缩后在空出的下半部淡入，底边与封面底边齐平
                        if ((collapse.value > 0.01f || showControls) && PlayerPage.progress > 0.85f) {
                            Column(
                                Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                                    .graphicsLayer { alpha = (collapse.value * 1.8f).coerceIn(0f, 1f); clip = false }
                            ) {
                                Box {
                                    PlayerProgressRow(timeBottomNudge = 0.dp)
                                }
                                Box {
                                    PlayerControlsRow(playMode = playMode, compact = true, onOpenQueue = onOpenQueue)
                                }
                                Box {
                                PlayerActionRow(
                                    playMode = playMode,
                                    sleepUntil = sleepUntil,
                                    remainingSec = remainingSec,
                                    onSleepClick = onSleepClick,
                                    onEqualizer = onEqualizer,
                                    onOpenQueue = onOpenQueue,
                                    onMore = onMore,
                                    compact = true,
                                )
                                }
                            }
                        }
                    }
                }
            }

        }

        // 左上角「⌄」：横在封面上方那条空带里、靠上放（图标中心落在空带上三分之一处），
        // 水平与封面左缘对齐——离封面远一点，也不再挤在封面角上
        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).offset(
                x = (maxWidth - widePairW) / 2f,
                // 48dp 是按钮高度：空带三分之一处再减去半个按钮 = 图标中心落在带上 1/3
                y = (wideTopGap / 3f - 24.dp)
                    .coerceAtLeast(0.dp)
                    .coerceAtMost((wideTopGap - 48.dp).coerceAtLeast(0.dp))
            )
        ) {
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = "收起播放页",
                tint = Color(0xFFA8ABB2),
                modifier = Modifier.size(36.dp)
            )
        }
    }
}

/** 从任意 Context 向上查找宿主 Activity（用于设置 FLAG_KEEP_SCREEN_ON 等窗口标志） */
private fun android.content.Context.findActivity(): android.app.Activity? {
    var c: android.content.Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * 读取歌曲内嵌歌词（带磁盘缓存），统一返回 LRC 格式文本（行带 [mm:ss.cc] 时间戳）。
 * 结果写入 cacheDir/lyrics/ 磁盘缓存，同一首歌重复进入播放页 / 重启 APP 直接命中缓存。
 *
 * v1.5.25：缓存不再是"一次写入永久命中"。NAS 上替换了音频文件（比如用户把歌拷出来改了内嵌歌词
 * 再传回去）时 URL 不变，旧实现会一直显示改之前的词，连重启 APP 都没用（缓存文件在磁盘上）。
 * 现在缓存文件头带一行来源指纹 `#v3 size=<曲库文件大小> total=<服务器当前总长>`：
 *   - 曲库里的大小和指纹不一致 → 失效重读；
 *   - 直接向服务器发一个 `Range: bytes=0-0` 小请求问当前总长，和指纹不一致 → 失效重读；
 *   - 请求失败（网络抖动）保留缓存，不让歌词凭空消失；
 *   - 老格式（没有 `#v3` 头，含 v1/v2）一律视为失效，升级后第一次进播放页就会刷成最新歌词。
 *
 * 本地文件（song.data 为路径）直接读文件头/尾标签区；
 * 飞牛 NAS（song.data 为流式 URL）用 HTTP Range 请求读头/尾 1MB。
 * 支持：MP3(ID3v2.2/2.3/2.4 USLT/ULT+SYLT/SLT)、FLAC(Vorbis Comment LYRICS)、M4A(iTunes ©lyr)。
 * 内嵌歌词原样缓存（纯文本/LRC/TTML），解析统一走 parseLyricsAuto；纯文本兜底补时间戳在解析层完成。
 */
internal suspend fun readEmbeddedLyricsCached(song: Song, ctx: android.content.Context): String {
    val t0 = System.currentTimeMillis()
    // v1.5.47：内嵌歌词缓存改到持久私有目录 filesDir/lyrics_embedded（旧版在 cacheDir/lyrics，
    // 会被系统/手机管家清理，导致冷启动只能重新走 NAS 网络 Range 读标签、长时间转圈）。
    val cacheDir = File(ctx.filesDir, "lyrics_embedded")
    val cacheFile = File(cacheDir, lyricCacheName(song) + ".txt")
    LyricsDebugLog.d("EMB-CACHE", "cacheFile=${cacheFile.absolutePath} exists=${cacheFile.exists()} fileSize=${song.fileSize}")
    // 首次升级：把旧 cacheDir/lyrics 里的同名缓存一次性搬过来，已读过的歌不重新联网
    migrateLegacyEmbeddedCache(ctx, cacheFile)
    if (cacheFile.exists()) {
        val raw = runCatching { cacheFile.readText() }.getOrNull().orEmpty()
        // 命中即返回（纯本地判定，不再发网络校验总长），保证冷启动毫秒级上屏
        val cached = usableCachedLyrics(song, raw)
        LyricsDebugLog.d("EMB-CACHE", "readLocal rawLen=${raw.length} usable=${cached != null} +${System.currentTimeMillis() - t0}ms")
        if (cached != null) return cached
    }
    LyricsDebugLog.d("EMB-CACHE", "缓存未命中/失效，开始网络读取内嵌标签 +${System.currentTimeMillis() - t0}ms")
    val lyrics = readEmbeddedLyrics(song)
    LyricsDebugLog.d("EMB-CACHE", "networkRead done len=${lyrics.length} +${System.currentTimeMillis() - t0}ms")
    if (lyrics.isNotEmpty()) {
        // 原子写，避免写一半被杀留下截断文件；total 仅作记录写 0，本地写盘不阻塞返回
        runCatching {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            writeTextAtomic(cacheFile, "#v3 size=${song.fileSize} total=0\n" + lyrics)
        }
    }
    return lyrics
}

/** v1.5.47：把旧版 cacheDir/lyrics/<name> 迁移到 filesDir/lyrics_embedded/<name>（仅当目标不存在） */
private fun migrateLegacyEmbeddedCache(ctx: android.content.Context, target: File) {
    try {
        if (target.exists()) return
        val legacy = File(ctx.cacheDir, "lyrics")
        val old = File(legacy, target.name)
        if (old.exists()) {
            target.parentFile?.mkdirs()
            old.copyTo(target, overwrite = false)
        }
    } catch (_: Exception) {
    }
}

/** 先写 .tmp 再原子改名，失败退化为直接写，防止缓存写一半被进程杀死留下截断文件 */
private fun writeTextAtomic(file: File, text: String) {
    try {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            runCatching { file.writeText(text) }
            tmp.delete()
        }
    } catch (_: Exception) {
    }
}

/** 歌词磁盘缓存文件名：同一首歌（id + 源 URL）固定一个文件，内容变了由文件头指纹判定 */
private fun lyricCacheName(song: Song): String =
    java.lang.Long.toHexString((song.id.toString() + "_" + song.data).hashCode().toLong())

/**
 * 缓存文本还能用吗？能用返回歌词正文，否则返回 null 让调用方重新读文件。
 * 头部格式：`#v3 size=<曲库文件大小> total=<服务器当前文件总长>`（任一为 0 表示未知）。
 */
private fun usableCachedLyrics(song: Song, raw: String): String? {
    if (raw.isEmpty()) return null
    val head = raw.substringBefore('\n')
    if (!head.startsWith("#v3 ")) return null
    val body = raw.substringAfter('\n', "")
    if (body.isEmpty()) return null
    val size = head.substringAfter("size=", "").substringBefore(' ').trim().toLongOrNull() ?: 0L
    // 仅做本地文件大小比对：曲库重新同步后大小变化 → 缓存失效重读。
    // v1.5.47：fileSize 缺失（飞牛 audioSpec.size 为 0）时直接信任缓存，不再发网络 Range 校验总长，
    // 避免慢网下 bytes=0-0 阻塞数十秒、歌词迟迟不上屏；文件被替换且大小相同的极端情况可在设置页清缓存。
    if (size > 0 && song.fileSize > 0 && size != song.fileSize) return null
    return body
}

/** 读取歌曲内嵌歌词（无缓存版）。扩展名判定：本地取 song.data 真实路径；飞牛取 song.folder（相对路径含文件名）。
 *  两者都不可用时靠文件魔数嗅探兜底（ID3/fLaC/ftyp），避免误判。 */
private suspend fun readEmbeddedLyrics(song: Song): String {
    return try {
        val data = song.data
        // 本地 data 是真实文件路径（扩展名可靠）；飞牛 data 是 "…/track/stream?guid=…"，
        // 绝不能从 URL 取扩展名（substringAfterLast('.') 会取到 IP/域名带点后的乱码），改用 folder（含真实文件名）
        val ext = if (data.startsWith("http")) {
            song.folder.substringAfterLast('.', "").lowercase()
        } else {
            data.substringAfterLast('.', "").lowercase()
        }
        if (data.startsWith("http")) {
            // 飞牛：Range 读头部 1MB（MP3/FLAC 标签区在头部；M4A moov 若不在头部再试尾部 1MB）
            val head = com.lianglei.nasmusic.data.FnApi.fetchRange(data, 0L, 1024L * 1024 - 1) ?: run {
                return ""
            }
            val fromHead = readEmbeddedLyricsBytes(head, ext)
            if (fromHead.isNotEmpty()) fromHead
            else {
                val tail = com.lianglei.nasmusic.data.FnApi.fetchRange(data, -1024L * 1024, -1) ?: run {
                    return ""
                }
                val fromTail = readEmbeddedLyricsBytes(tail, ext)
                fromTail
            }
        } else {
            val file = File(data)
            if (file.exists()) readEmbeddedLyricsFile(file, ext) else ""
        }
    } catch (e: Exception) {
        ""
    }
}

/** 按扩展名分发 bytes 解析；扩展名无法识别时按文件魔数嗅探（ID3 / fLaC / ftyp[moov]）兜底 */
private fun readEmbeddedLyricsBytes(bytes: ByteArray, ext: String): String = try {
    when {
        ext == "mp3" || ext == "mp2" || ext == "mpa" -> readId3LyricsBytes(bytes)
        ext == "flac" -> readFlacLyricsBytes(bytes)
        ext == "m4a" || ext == "mp4" || ext == "aac" || ext == "m4b" || ext == "m4r" -> readM4aLyricsBytes(bytes)
        ext == "ogg" || ext == "opus" || ext == "oga" -> "" // OGG 容器歌词暂未支持
        bytes.size >= 3 && bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte() -> readId3LyricsBytes(bytes)
        bytes.size >= 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "fLaC" -> readFlacLyricsBytes(bytes)
        bytes.size >= 8 && String(bytes, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> readM4aLyricsBytes(bytes)
        else -> ""
    }
} catch (e: Exception) {
    ""
}

/** 本地文件读取：MP3/FLAC 读头部标签区（2MB 足够）；M4A 头/尾各 2MB 兜底（moov 可能在尾部） */
private fun readEmbeddedLyricsFile(file: File, ext: String): String = try {
    when (ext) {
        "mp3", "mp2", "mpa" -> readId3LyricsBytes(readPrefix(file, 2 * 1024 * 1024))
        "flac" -> readFlacLyricsBytes(readPrefix(file, 2 * 1024 * 1024))
        "m4a", "mp4", "aac", "m4b", "m4r" -> {
            val head = readM4aLyricsBytes(readPrefix(file, 2 * 1024 * 1024))
            if (head.isNotEmpty()) head else readM4aLyricsBytes(readSuffix(file, 2 * 1024 * 1024))
        }
        else -> {
            // 扩展名未知时按魔数嗅探
            val prefix = readPrefix(file, 2 * 1024 * 1024)
            when {
                prefix.size >= 3 && prefix[0] == 'I'.code.toByte() && prefix[1] == 'D'.code.toByte() && prefix[2] == '3'.code.toByte() -> readId3LyricsBytes(prefix)
                prefix.size >= 4 && String(prefix, 0, 4, Charsets.ISO_8859_1) == "fLaC" -> readFlacLyricsBytes(prefix)
                prefix.size >= 8 && String(prefix, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> readM4aLyricsBytes(prefix)
                else -> ""
            }
        }
    }
} catch (e: Exception) {
    ""
}

private fun readPrefix(file: File, n: Int): ByteArray {
    java.io.RandomAccessFile(file, "r").use { raf ->
        val len = raf.length()
        val size = minOf(n, len.toInt())
        val b = ByteArray(size)
        raf.readFully(b)
        return b
    }
}

private fun readSuffix(file: File, n: Int): ByteArray {
    java.io.RandomAccessFile(file, "r").use { raf ->
        val len = raf.length()
        val size = minOf(n, len.toInt())
        raf.seek(len - size)
        val b = ByteArray(size)
        raf.readFully(b)
        return b
    }
}

/** ID3 同步安全整数（28-bit） */
private fun syncsafeInt(b: ByteArray, off: Int): Int =
    ((b[off].toInt() and 0x7F) shl 21) or ((b[off + 1].toInt() and 0x7F) shl 14) or
        ((b[off + 2].toInt() and 0x7F) shl 7) or (b[off + 3].toInt() and 0x7F)

/** 32-bit 大端整数 */
private fun be32Int(b: ByteArray, off: Int): Int =
    ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
        ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)

/** 32-bit 小端整数 */
private fun le32Int(b: ByteArray, off: Int): Int =
    (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
        ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

/**
 * ID3 文本解码。encoding：0=ISO-8859-1，1=UTF-16(带BOM)，2=UTF-16BE，3=UTF-8。
 * 带 BOM 时优先按 BOM 判断实际字节序。
 * encoding=0 时很多中文 MP3 实际存的是 UTF-8 或 GBK（工具不规范），
 * 依次尝试严格 UTF-8 → GBK，命中非 ASCII 可解码文本即使用；全 ASCII 或都失败再回 ISO-8859-1。
 */
private fun id3Decode(b: ByteArray, start: Int, end: Int, encoding: Int): String {
    if (start < 0 || end > b.size || start > end) return ""
    val s = b.copyOfRange(start, end)
    return when {
        s.size >= 2 && s[0] == 0xFF.toByte() && s[1] == 0xFE.toByte() ->
            String(s, 2, s.size - 2, Charsets.UTF_16LE)
        s.size >= 2 && s[0] == 0xFE.toByte() && s[1] == 0xFF.toByte() ->
            String(s, 2, s.size - 2, Charsets.UTF_16BE)
        encoding == 0 -> {
            val utf8 = tryDecodeStrict(s, "UTF-8")
            if (utf8 != null && utf8.any { it.code > 127 }) utf8
            else {
                val gbk = tryDecodeStrict(s, "GBK")
                if (gbk != null && gbk.any { it.code > 127 }) gbk else String(s, Charsets.ISO_8859_1)
            }
        }
        encoding == 1 -> String(s, Charsets.UTF_16)
        encoding == 2 -> String(s, Charsets.UTF_16BE)
        else -> String(s, Charsets.UTF_8)
    }
}

/** 严格模式解码（非法字节抛异常），用于探测实际编码 */
private fun tryDecodeStrict(bytes: ByteArray, name: String): String? = try {
    java.nio.charset.Charset.forName(name)
        .newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
} catch (e: Exception) {
    null
}

/** 返回 ID3 帧内 null 结尾字符串（descriptor/歌词行）结束后的位置；找不到返回 -1 */
private fun id3Terminator(b: ByteArray, start: Int, encoding: Int): Int {
    val nulLen = if (encoding == 1 || encoding == 2) 2 else 1
    var p = start
    while (p + nulLen <= b.size) {
        val isNull = if (nulLen == 2) b[p].toInt() == 0 && b[p + 1].toInt() == 0 else b[p].toInt() == 0
        if (isNull) return p + nulLen
        p += nulLen
    }
    return -1
}

/** 纯文本歌词 → 逐行 4 秒间隔的 LRC；已含时间戳的行原样保留。供 parseLyricsAuto 兜底调用 */
internal fun plainToLrc(text: String): String {
    if (text.isBlank()) return ""
    val timeTag = Regex("\\[\\d+:\\d+([.:]\\d+)?]")
    val sb = StringBuilder()
    var t = 0L
    text.lines().forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@forEach
        if (timeTag.containsMatchIn(line)) sb.append(line).append('\n')
        else {
            sb.append(fmtLrcTime(t)).append(line).append('\n')
            t += 4000L
        }
    }
    return sb.toString()
}

private fun fmtLrcTime(ms: Long): String {
    val m = ms / 60000
    val s = (ms % 60000) / 1000
    val cs = (ms % 1000) / 10
    return String.format(java.util.Locale.US, "[%02d:%02d.%02d]", m, s, cs)
}

/** 解析 MP3 的 ID3v2 内嵌歌词（USLT/ULT + SYLT/SLT），bytes 含 ID3 头（从 0 开始），返回歌词原始文本（LRC/纯文本/TTML） */
private fun readId3LyricsBytes(bytes: ByteArray): String {
    if (bytes.size < 10) return ""
    val header = bytes
    if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) return ""
    val major = header[3].toInt() and 0xFF
    val flags = header[5].toInt() and 0xFF
    val tagSize = syncsafeInt(header, 6)
    if (tagSize <= 0) return ""
    val avail = minOf(tagSize, bytes.size - 10)
    var pos = 0
    // 跳过 Extended header（v2.3：4 字节大端 size 不含自身；v2.4：4 字节 syncsafe size 含自身）
    if (flags and 0x40 != 0 && pos + 10 <= avail) {
        val extSize = if (major >= 4) syncsafeInt(bytes, 10) else be32Int(bytes, 10)
        if (extSize > 0) pos += if (major >= 4) extSize else 4 + extSize
    }
    val frameIdLen = if (major == 2) 3 else 4
    val frameHeaderLen = if (major == 2) 6 else 10
    var uslt = ""
    val sylt = StringBuilder()
    while (pos + frameHeaderLen <= avail) {
        val frameId = String(bytes, 10 + pos, frameIdLen, Charsets.ISO_8859_1)
        val frameSize = if (major == 2) {
            ((bytes[10 + pos + 3].toInt() and 0xFF) shl 16) or ((bytes[10 + pos + 4].toInt() and 0xFF) shl 8) or (bytes[10 + pos + 5].toInt() and 0xFF)
        } else if (major >= 4) syncsafeInt(bytes, 10 + pos + 4) else be32Int(bytes, 10 + pos + 4)
        if (frameSize <= 0 || pos + frameHeaderLen + frameSize > avail) break
        val body = bytes.copyOfRange(10 + pos + frameHeaderLen, 10 + pos + frameHeaderLen + frameSize)
        val isUslt = if (major == 2) frameId == "ULT" else frameId == "USLT"
        val isSylt = if (major == 2) frameId == "SLT" else frameId == "SYLT"
        if (isUslt && body.size >= 5) {
            val enc = body[0].toInt() and 0xFF
            val descEnd = id3Terminator(body, 4, enc) // 跳过 encoding(1)+language(3)+descriptor
            if (descEnd in 4..body.size) {
                val lyrics = id3Decode(body, descEnd, body.size, enc).trim()
                if (lyrics.isNotEmpty()) { uslt = lyrics; break }
            }
        } else if (isSylt && body.size >= 7) {
            val enc = body[0].toInt() and 0xFF
            var p = id3Terminator(body, 6, enc) // 跳过 encoding(1)+language(3)+format(1)+contentType(1)+descriptor
            if (p < 0) p = 7
            // 内容区：[text \0][time: 4 字节大端毫秒] 反复
            while (p < body.size) {
                val textEnd = id3Terminator(body, p, enc)
                if (textEnd < 0 || textEnd > body.size) break
                val text = id3Decode(body, p, textEnd, enc).trim()
                if (text.isNotEmpty() && textEnd + 4 <= body.size) {
                    sylt.append(fmtLrcTime(be32Int(body, textEnd).toLong() and 0xFFFFFFFFL)).append(text).append('\n')
                }
                p = textEnd + 4
            }
        }
        pos += frameHeaderLen + frameSize
    }
    // USLT/ULT 原样返回（可能是纯文本、LRC 或 TTML XML），由 parseLyricsAuto 统一识别；
    // SYLT/SLT 已在上面拼成带时间戳的 LRC 文本，直接返回
    if (uslt.isNotEmpty()) return uslt
    return sylt.toString()
}

/** 解析 FLAC 的 Vorbis Comment 歌词（LYRICS/UNSYNCEDLYRICS/SYNCEDLYRICS），bytes 含 fLaC 头，返回歌词原始文本（LRC/纯文本/TTML） */
private fun readFlacLyricsBytes(bytes: ByteArray): String {
    if (bytes.size < 8 || String(bytes, 0, 4, Charsets.ISO_8859_1) != "fLaC") return ""
    var p = 4
    var lyrics = ""
    while (p + 4 <= bytes.size) {
        val type = bytes[p].toInt() and 0x7F
        val len = ((bytes[p + 1].toInt() and 0xFF) shl 16) or ((bytes[p + 2].toInt() and 0xFF) shl 8) or (bytes[p + 3].toInt() and 0xFF)
        if (len <= 0 || len > 16 * 1024 * 1024) break
        if (p + 4 + len > bytes.size) break
        if (type == 4) { // VORBIS_COMMENT
            val payload = bytes.copyOfRange(p + 4, p + 4 + len)
            var q = 0
            if (q + 4 > payload.size) break
            val vendorLen = le32Int(payload, q); q += 4
            if (vendorLen < 0 || vendorLen > payload.size - q) break
            q += vendorLen
            if (q + 4 > payload.size) break
            val count = le32Int(payload, q); q += 4
            if (count < 0 || count > 1024) break
            repeat(count) {
                if (q + 4 > payload.size) return@repeat
                val clen = le32Int(payload, q); q += 4
                if (clen < 0 || clen > payload.size - q) return@repeat
                val keyVal = String(payload, q, clen, Charsets.UTF_8)
                q += clen
                val idx = keyVal.indexOf('=')
                if (idx > 0) {
                    val key = keyVal.substring(0, idx).uppercase()
                    if ((key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "SYNCEDLYRICS") && lyrics.isEmpty()) {
                        lyrics = keyVal.substring(idx + 1)
                    }
                }
            }
            if (lyrics.isNotEmpty()) break
        }
        if (bytes[p].toInt() and 0x80 != 0) break // last metadata block
        p += 4 + len
    }
    // 原样返回（可能是纯文本/LRC/TTML），由 parseLyricsAuto 统一识别
    return lyrics
}

/** 在 bytes 的 [start,end) 内查找指定类型 box，返回其 payload 区（起始、结束）；找不到返回 null */
private fun findM4aBoxBytes(b: ByteArray, start: Int, end: Int, type: String): Pair<Int, Int>? {
    var p = start
    while (p + 8 <= end) {
        var size = be32Int(b, p).toLong() and 0xFFFFFFFFL
        val t = String(b, p + 4, 4, Charsets.ISO_8859_1)
        var headerLen = 8
        if (size == 1L && p + 16 <= end) {
            size = 0
            for (i in 0..7) size = (size shl 8) or (b[p + 8 + i].toLong() and 0xFF)
            headerLen = 16
        }
        val boxEnd = if (size == 0L) end else (p + size).toInt()
        if (size != 0L && boxEnd > end) return null
        if (t == type) return Pair(p + headerLen, boxEnd)
        if (size == 0L) return null
        p = boxEnd
    }
    return null
}

/** 解析 M4A/MP4 的 iTunes ©lyr 内嵌歌词，bytes 从文件任意位置开始（需含 moov→udta→meta→ilst→©lyr 链），返回 LRC 文本 */
private fun readM4aLyricsBytes(bytes: ByteArray): String {
    val len = bytes.size
    val moov = findM4aBoxBytes(bytes, 0, len, "moov") ?: return ""
    val udta = findM4aBoxBytes(bytes, moov.first, moov.second, "udta") ?: return ""
    val meta = findM4aBoxBytes(bytes, udta.first, udta.second, "meta") ?: return ""
    // meta 是 fullbox：version/flags 占 4 字节，子 box 从 +4 开始
    val ilst = findM4aBoxBytes(bytes, meta.first + 4, meta.second, "ilst") ?: return ""
    val lyr = findM4aBoxBytes(bytes, ilst.first, ilst.second, "\u00A9lyr") ?: return ""
    // ©lyr 的 payload 是 data box：[type(4)][locale(4)] + 文本
    val data = findM4aBoxBytes(bytes, lyr.first, lyr.second, "data")
    val textStart = if (data != null) data.first + 8 else lyr.first + 8
    val textEnd = if (data != null) data.second else lyr.second
    if (textStart >= textEnd || textStart >= bytes.size) return ""
    val n = minOf(textEnd, bytes.size) - textStart
    // 原样返回（可能是纯文本/LRC/TTML），由 parseLyricsAuto 统一识别
    return String(bytes, textStart, n, Charsets.UTF_8)
}

private fun fmtTime(ms: Long): String {
    if (ms <= 0) return "00:00"
    val s = ms / 1000
    return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
}

/** coverModel → 调色板内存缓存：同一封面反复进出播放页不再重复提色（32 个封面足够覆盖一轮听歌） */
private val PALETTE_CACHE = android.util.LruCache<String, List<Color>>(32)

/**
 * 取当前封面的调色板（v1.5.5）：
 * 1. `allowHardware(false)` —— Coil 默认可能返回硬件位图，硬件位图 `getPixel()` 会抛异常，
 *    旧实现因此经常走进兜底分支；
 * 2. 提色走 [dominantColors] 的"有彩色倾向"算法，取的是封面的点缀色而不是黑底/白边；
 * 3. 取不到彩色（黑白封面、无封面、加载失败）才用歌曲 id 哈希兜底色，保证每首歌仍有区分度。
 */
private suspend fun paletteOfCover(
    loader: coil.ImageLoader,
    ctx: android.content.Context,
    coverModel: String?,
    song: Song?
): List<Color> {
    if (coverModel.isNullOrEmpty()) return fallbackColors(song)
    PALETTE_CACHE.get(coverModel)?.let { return it }
    val extracted = try {
        val result = loader.execute(
            ImageRequest.Builder(ctx)
                .data(coverModel)
                .size(96)
                .allowHardware(false)
                .build()
        )
        val bmp = (result.drawable as? BitmapDrawable)?.bitmap
        // v1.5.72：提色是逐像素循环（96×96 约 9000 次 getPixel + 聚类），之前在 UI 线程上跑，
        // 切歌那一刻正好压在播放页展开动画上（冷启动首次还要现编译这段代码，更慢）。
        // 挪到 Default 线程，界面线程只剩一次协程切换。
        if (bmp == null) emptyList() else withContext(Dispatchers.Default) { dominantColors(bmp, 5) }
    } catch (e: Exception) {
        emptyList()
    }
    val colors = if (extracted.size >= 3) extracted else fallbackColors(song)
    PALETTE_CACHE.put(coverModel, colors)
    return colors
}

/**
 * 从封面提取主色（v1.5.5 重写）：
 * 旧实现按"像素数量"跑 KMeans 取 top3，而封面里占比最大的往往是黑底、白边、灰背景，
 * 于是每首歌拿到的都是近似的中性色，提亮后整页变成同一团灰褐色 —— 表现为"没从封面取色"。
 * 现在：先剔除近黑 / 近白 / 低饱和像素，再按 饱和度×明度 加权聚类，按权重挑 3 个色相相隔 ≥26° 的簇，
 * 并把饱和度提到可见水平（地板 0.42），保证不同封面渲染出不同且看得见的颜色。
 */
fun dominantColors(bmp: Bitmap, k: Int = 5): List<Color> {
    // 硬件位图不能逐像素读，先转成软件位图；其余图按步长抽样，控制耗时
    val src = if (bmp.config == Bitmap.Config.HARDWARE) {
        (bmp.copy(Bitmap.Config.ARGB_8888, false) ?: return emptyList())
    } else bmp
    val w = src.width
    val h = src.height
    if (w <= 0 || h <= 0) return emptyList()
    val step = maxOf(1, maxOf(w, h) / 72)
    val pts = ArrayList<FloatArray>(4096)
    val wts = ArrayList<Float>(4096)
    var x = 0
    while (x < w) {
        var y = 0
        while (y < h) {
            val p = src.getPixel(x, y)
            if (((p ushr 24) and 0xFF) >= 128) {
                val r = ((p shr 16) and 0xFF) / 255f
                val g = ((p shr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                val mx = maxOf(r, g, b)
                val mn = minOf(r, g, b)
                val s = if (mx <= 0f) 0f else (mx - mn) / mx
                // 只留有彩色倾向的像素：黑底(v<0.12)、白边(v>0.94)、灰背景(s<0.10) 全部丢弃
                if (mx >= 0.12f && mx <= 0.94f && s >= 0.10f) {
                    pts.add(floatArrayOf(r, g, b))
                    wts.add(s * mx)
                }
            }
            y += step
        }
        x += step
    }
    if (pts.size < 40) return emptyList()
    // 加权 KMeans：权重 = 饱和度×明度，越鲜艳的像素对聚类中心影响越大
    val centers = ArrayList<FloatArray>(k)
    for (i in 0 until k) centers.add(pts[(pts.size * i) / k].copyOf())
    val wsum = FloatArray(k)
    repeat(20) {
        val sums = Array(k) { FloatArray(3) }
        wsum.fill(0f)
        for (i in pts.indices) {
            val p = pts[i]
            val wt = wts[i]
            var best = 0
            var bestD = Float.MAX_VALUE
            for (ci in 0 until k) {
                val c = centers[ci]
                val d = (p[0] - c[0]) * (p[0] - c[0]) + (p[1] - c[1]) * (p[1] - c[1]) + (p[2] - c[2]) * (p[2] - c[2])
                if (d < bestD) { bestD = d; best = ci }
            }
            sums[best][0] += p[0] * wt
            sums[best][1] += p[1] * wt
            sums[best][2] += p[2] * wt
            wsum[best] += wt
        }
        for (ci in 0 until k) {
            if (wsum[ci] > 0f) {
                centers[ci][0] = sums[ci][0] / wsum[ci]
                centers[ci][1] = sums[ci][1] / wsum[ci]
                centers[ci][2] = sums[ci][2] / wsum[ci]
            }
        }
    }
    val order = (0 until k).sortedByDescending { wsum[it] }
    val picked = ArrayList<Int>(4)
    for (ci in order) {
        if (picked.size >= 4) break
        val hue = hsvOf(centers[ci])[0]
        val separated = picked.all {
            val d = kotlin.math.abs(hue - hsvOf(centers[it])[0])
            minOf(d, 360f - d) >= 22f
        }
        if (separated) picked.add(ci)
    }
    for (ci in order) { if (picked.size >= 4) break; if (ci !in picked) picked.add(ci) }
    return picked.map { ci ->
        val hsv = hsvOf(centers[ci])
        // 饱和度先增强 1.6 倍、再保证不低于 0.42：淡彩封面也能看出色相，而不是一律灰
        hsv[1] = minOf(1f, maxOf(hsv[1] * 1.6f, 0.42f))
        hsv[2] = minOf(1f, maxOf(hsv[2], 0.45f))
        Color(android.graphics.Color.HSVToColor(hsv))
    }
}

/** RGB(0~1) → HSV（色相 0~360，饱和度/明度 0~1） */
private fun hsvOf(c: FloatArray): FloatArray {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(
        android.graphics.Color.rgb(
            (c[0] * 255f).toInt().coerceIn(0, 255),
            (c[1] * 255f).toInt().coerceIn(0, 255),
            (c[2] * 255f).toInt().coerceIn(0, 255)
        ),
        hsv
    )
    return hsv
}

/**
 * 无封面 / 提色失败时的兜底配色（v1.4.83）：
 * 用歌曲 id 哈希生成稳定且互不相同的主题色（主色 + 色相偏移变体），
 * 避免本地无专辑封面（albumId=0）或 NAS 无封面的歌曲全部显示同一个默认深灰。
 */
fun fallbackColors(song: Song?): List<Color> {
    val h = (song?.id?.hashCode() ?: 0).let { if (it == Int.MIN_VALUE) 0 else kotlin.math.abs(it) }
    val hue = h % 360f
    return listOf(
        Color.hsl(hue, 0.62f, 0.55f),
        Color.hsl((hue + 40) % 360, 0.5f, 0.47f),
        Color.hsl((hue + 170) % 360, 0.42f, 0.40f),
        Color.hsl((hue + 230) % 360, 0.55f, 0.50f)
    )
}

/**
 * 播放页背景：封面主色墨水烟雾（v1.5.73-smoke2 重写，smoke1 备份在 backup-smoke1/，
 * 更早的 cold3 在 backup-cold3/）。
 *
 * smoke1 是 8 团径向渐变各占一块漂移——颜色是一团推着一团走，不是小磊要的
 * "不同颜色墨水混在一起流动、你中有我我中有你"。smoke2 改用 AGSL 着色器
 * （Android 13+）做三层域扭曲（domain warping）噪声：坐标先被一层噪声场
 * 扭曲、再被第二层扭曲，四个主色各自绑一个流动场按权重归一化混合，
 * 于是每种颜色的边界都被卷进其他颜色里面，交界处拉出墨丝，整片像墨水
 * 在水里慢慢扩散翻涌；浓度（density）也随场变化，稀薄处透出压暗的底色，
 * 像烟雾有浓有淡。切歌时调色板本身有 900ms 过渡，整片墨色跟着漫过去。
 *
 * 性能：Canvas 只占父容器 50% 尺寸再用 graphicsLayer 放大回全屏，
 * 着色像素只有全屏 1/4，放大正好把墨丝柔化；phase 只在绘制阶段被读，
 * 30fps 推进只重绘这一层。Android 12 及以下没有 RuntimeShader，
 * 回退到 smoke1 的烟雾团画法（BlobBackdrop），不至于没背景。
 */
// 烟雾团参数（旧系统回退用）：中心x, 中心y（屏占比）, 轨道半径x, 轨道半径y,
// 角速度x, 角速度y, 相位, 半径（相对长边）, 基础浓度。8 团两两共用一个主色。
private val SMOKE_BLOBS = listOf(
    floatArrayOf(0.18f, 0.16f, 0.16f, 0.10f, 0.071f, 0.053f, 0.0f, 0.62f, 0.62f),
    floatArrayOf(0.84f, 0.12f, 0.13f, 0.12f, 0.059f, 0.083f, 1.7f, 0.55f, 0.55f),
    floatArrayOf(0.76f, 0.44f, 0.17f, 0.09f, 0.047f, 0.067f, 3.1f, 0.66f, 0.58f),
    floatArrayOf(0.20f, 0.50f, 0.12f, 0.13f, 0.089f, 0.061f, 4.4f, 0.52f, 0.52f),
    floatArrayOf(0.52f, 0.74f, 0.18f, 0.08f, 0.055f, 0.079f, 2.3f, 0.68f, 0.60f),
    floatArrayOf(0.90f, 0.84f, 0.11f, 0.10f, 0.077f, 0.049f, 5.2f, 0.54f, 0.54f),
    floatArrayOf(0.10f, 0.88f, 0.14f, 0.09f, 0.063f, 0.091f, 0.9f, 0.58f, 0.56f),
    floatArrayOf(0.46f, 0.30f, 0.15f, 0.11f, 0.051f, 0.073f, 3.8f, 0.60f, 0.50f),
)

// 墨水烟雾着色器：三层域扭曲 fbm + 四色权重混合。time 单位秒，流速在着色器内放慢。
private const val INK_SMOKE_SHADER = """
uniform float2 resolution;
uniform float time;
uniform float4 color0;
uniform float4 color1;
uniform float4 color2;
uniform float4 color3;
uniform float4 baseColor;

float hash(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    float a = hash(i);
    float b = hash(i + float2(1.0, 0.0));
    float c = hash(i + float2(0.0, 1.0));
    float d = hash(i + float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm(float2 p) {
    float v = 0.0;
    float amp = 0.5;
    for (int i = 0; i < 4; i++) {
        v += amp * noise(p);
        p = float2(1.6 * p.x + 1.2 * p.y, -1.2 * p.x + 1.6 * p.y);
        amp *= 0.5;
    }
    return v;
}

// 每个主色的出场权重：场值越高越浓，pow 拉开差距让颜色有主有次又互不盖死
float weight(float field) {
    float w = smoothstep(0.18, 0.82, field);
    return 0.06 + pow(w, 2.2);
}

half4 main(float2 fragCoord) {
    float2 p = fragCoord / resolution.y * 2.2;
    float tt = time * 0.035;
    // 第一层扭曲场 q、第二层 r：坐标被噪声反复揉过，色块边界才会被卷成墨丝
    float2 q = float2(
        fbm(p + tt * float2(0.9, 0.6)),
        fbm(p + float2(5.2, 1.3) + tt * float2(-0.7, 0.8)));
    float2 r = float2(
        fbm(p + 2.6 * q + float2(1.7, 9.2) + tt * float2(0.5, -0.4)),
        fbm(p + 2.6 * q + float2(8.3, 2.8) + tt * float2(-0.4, -0.6)));
    float f = fbm(p + 2.8 * r);
    // 四个主色各绑一个场、权重归一化混合：你中有我，而不是一团盖一团
    float w0 = weight(f);
    float w1 = weight(r.x);
    float w2 = weight(r.y);
    float w3 = weight(q.x);
    float3 col = (color0.rgb * w0 + color1.rgb * w1 + color2.rgb * w2 + color3.rgb * w3)
        / (w0 + w1 + w2 + w3);
    // 细节层：明暗起伏 + 脊线墨丝
    float detail = fbm(p * 2.8 + 3.2 * r - tt * float2(0.6, 0.3));
    float wisp = 1.0 - abs(2.0 * detail - 1.0);
    col *= 0.68 + 0.42 * detail + 0.18 * pow(wisp, 3.0);
    // 互补色混合会互相抵消发灰，轻微提饱和把颜色找回来
    float luma = dot(col, float3(0.299, 0.587, 0.114));
    col = mix(float3(luma), col, 1.18);
    // 浓度随场变化：稀薄处透出压暗底色，像烟雾有浓有淡
    float density = 0.42 + 0.58 * smoothstep(0.12, 0.72, f * 0.55 + detail * 0.6);
    col = mix(baseColor.rgb, col, density);
    return half4(half3(col), 1.0);
}
"""

@Composable
fun SmokeBackdrop(palette: List<Color>, running: Boolean, centerFill: Color = Color(0xFF2A2A2E)) {
    // v1.6.1：相位改成播放页与队列页共享的同一个时钟。
    // 队列页那层毛玻璃后面要透出"和播放页同一张烟"，两个 SmokeBackdrop 各推一份相位
    // 必然对不上（谁先组合谁先跑），玻璃一动就能看出背后是另一张图。
    // 每个实例按同一个绝对时间算相位（而不是自己往上累加），谁在推都一样、停了也不会卡住别人。
    val phase = PlayerPage.smokePhase
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        // 以"当前相位"为基准换算起点，保证这层接过时钟时画面不跳
        val base = withFrameNanos { it } - (phase.value * 1e9f).toLong()
        var frame = 0
        while (true) {
            val now = withFrameNanos { it }
            frame++
            // 30fps 推进：墨水流动极慢，30fps 与 60fps 肉眼无差，着色成本减半
            if (frame % 2 == 0) {
                phase.snapTo(((now - base) / 1e9f) % 100000f)
            }
        }
    }
    val fallback = listOf(Color(0xFF6A6A6E), Color(0xFF9A7A4B), Color(0xFF5E7A6A), Color(0xFF4A5A7A))
    val cs = (0 until 4).map { i ->
        lightenIfDark(palette.getOrNull(i) ?: fallback[i], 0.40f)
    }
    val base = darkenToLuminance(centerFill, 0.20f)
    if (Build.VERSION.SDK_INT >= 33) {
        InkBackdrop(phase, cs, base)
    } else {
        BlobBackdrop(phase, cs, base)
    }
}

/** Android 13+：AGSL 墨水烟雾。着色器编译失败（极少数驱动问题）时回退烟雾团。 */
@RequiresApi(33)
@Composable
private fun InkBackdrop(phase: Animatable<Float, AnimationVector1D>, cs: List<Color>, base: Color) {
    val shader = remember {
        try {
            RuntimeShader(INK_SMOKE_SHADER)
        } catch (e: Exception) {
            null
        }
    }
    if (shader == null) {
        BlobBackdrop(phase, cs, base)
        return
    }
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Canvas(
            Modifier.fillMaxSize(0.5f).graphicsLayer {
                scaleX = 2f
                scaleY = 2f
                transformOrigin = TransformOrigin(0f, 0f)
            }
        ) {
            shader.setFloatUniform("resolution", size.width, size.height)
            shader.setFloatUniform("time", phase.value)
            for (i in 0 until 4) {
                shader.setFloatUniform("color$i", cs[i].red, cs[i].green, cs[i].blue, 1f)
            }
            shader.setFloatUniform("baseColor", base.red, base.green, base.blue, 1f)
            drawRect(brush = ShaderBrush(shader), size = size)
            drawSmokeOverlays()
        }
    }
}

/** Android 12 及以下回退：smoke1 的 8 团径向渐变烟雾（Screen 混合、漂移呼吸）。 */
@Composable
private fun BlobBackdrop(phase: Animatable<Float, AnimationVector1D>, cs: List<Color>, base: Color) {
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Canvas(
            Modifier.fillMaxSize(0.35f).graphicsLayer {
                scaleX = 1f / 0.35f
                scaleY = 1f / 0.35f
                transformOrigin = TransformOrigin(0f, 0f)
            }
        ) {
            val t = phase.value
            val cw = size.width
            val ch = size.height
            val longSide = maxOf(cw, ch)
            // 底：主色压暗的深色，烟雾在它上面发光
            drawRect(base, size = size)
            for (i in SMOKE_BLOBS.indices) {
                val b = SMOKE_BLOBS[i]
                val cx = (b[0] + sin(t * b[4] + b[6]) * b[2]) * cw
                val cy = (b[1] + cos(t * b[5] + b[6] * 1.3f) * b[3]) * ch
                val breathe = 0.5f + 0.5f * sin(t * 0.11f + b[6] * 2.1f)
                val radius = b[7] * longSide * (0.88f + 0.24f * breathe)
                val alpha = b[8] * (0.78f + 0.38f * breathe)
                val mixK = 0.5f + 0.5f * sin(t * 0.063f + b[6] * 1.7f)
                val col = lerp(cs[i % 4], cs[(i + 1) % 4], mixK)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            col.copy(alpha = alpha),
                            col.copy(alpha = alpha * 0.55f),
                            col.copy(alpha = alpha * 0.18f),
                            col.copy(alpha = 0f)
                        ),
                        center = Offset(cx, cy),
                        radius = radius
                    ),
                    radius = radius,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen
                )
            }
            drawSmokeOverlays()
        }
    }
}

/** 四周暗角 + 上下暗化：让墨色聚在画面中部、保证白字可读（两种画法共用）。 */
private fun DrawScope.drawSmokeOverlays() {
    val cw = size.width
    val ch = size.height
    val longSide = maxOf(cw, ch)
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.28f)),
            center = Offset(cw * 0.5f, ch * 0.46f),
            radius = longSide * 0.72f
        ),
        size = size
    )
    drawRect(
        brush = Brush.verticalGradient(
            listOf(
                Color.Black.copy(alpha = 0.30f),
                Color.Black.copy(alpha = 0.06f),
                Color.Black.copy(alpha = 0.36f)
            )
        ),
        size = size
    )
}

/** 压暗到指定最大亮度（0~1），保证白字可读；分量钳制 [0,1] 防止浮点/放大越界 */
private fun darkenToLuminance(c: Color, maxLum: Float): Color {
    val lum = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
    val f = if (lum > maxLum) maxLum / lum else 1f
    return Color(
        (c.red * f).coerceIn(0f, 1f),
        (c.green * f).coerceIn(0f, 1f),
        (c.blue * f).coerceIn(0f, 1f)
    )
}

/** 暗色提亮：低于 minLum 时按比例提升 RGB（保留色相），让暗封面的烟雾团也能"发光"而非黑洞。
 *  注意：亮度比例放大只保证加权平均亮度达标，纯色分量（如暗蓝的 blue）可能被放大超过 1.0
 *  → 必须逐分量钳制 [0,1]，否则 Color() 构造抛 IllegalArgumentException（v1.4.85 修复）。 */
private fun lightenIfDark(c: Color, minLum: Float): Color {
    val lum = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
    if (lum >= minLum) return c
    val f = minLum / lum
    return Color(
        (c.red * f).coerceIn(0f, 1f),
        (c.green * f).coerceIn(0f, 1f),
        (c.blue * f).coerceIn(0f, 1f)
    )
}

// ── 歌曲信息底部弹窗（v1.4.65 交互定稿，v1.5.73-cold3 重写动画）──

/**
 * 按"单帧最多认 40ms"推进的面板动画（和 PlayerPageOverlay 里的展开动画同一套思路）。
 *
 * 系统的 animateTo 按 withFrameNanos 的真实时间戳推进：主线程被卡住 200~300ms 时，
 * 恢复的那一帧会把整段行程一次跳完。这里把单帧步进封顶 40ms：卡住的那一帧
 * 只当 40ms 用，动画略拉长，但每一段位移都出得来。
 */
private suspend fun animateSheetTo(
    anim: Animatable<Float, AnimationVector1D>,
    to: Float,
    durationMs: Float,
) {
    val from = anim.value
    if (kotlin.math.abs(to - from) < 0.5f) {
        anim.snapTo(to)
        return
    }
    val total = durationMs.coerceAtLeast(1f)
    var t = 0f
    var last = withFrameNanos { it }
    while (t < total) {
        val now = withFrameNanos { it }
        val dt = ((now - last) / 1_000_000f).coerceIn(0f, 40f)
        last = now
        t = (t + dt).coerceAtMost(total)
        anim.snapTo(from + (to - from) * FastOutSlowInEasing.transform(t / total))
    }
    anim.snapTo(to)
}

// 不再使用 material3 ModalBottomSheet（其窗口层返回键处理不可外部定制，已弃用）。
// 自实现面板：直接在页面组合内绘制（无独立窗口），返回键必然到达 Activity 的
// OnBackPressedDispatcher，一次返回即收起。
// 交互：一段式弹出到内容自然高度 → 手指上下拖动跟手；往下拖过屏高 1/8 松手
// 整块收起，没拖够回到内容高度；返回键/遮罩点击一次平滑收起（动画到 0 后移除）。
//
// v1.5.73-cold3 修三件事（旧实现残留的二段式痕迹）：
// 1) 偶尔只展开一段：旧版目标高度取"隐藏测量副本"量到的内容高，而 info 是
//    异步加载的——量的时候 info 还没到，量到的是"加载中"那一小块，目标被
//    钳到半屏 45%，面板就停在半屏。现在首帧就用 Song 自带字段拼一份占位
//    信息（行数与最终一致），内容高度从第一帧起就是最终高度，一次弹到底。
// 2) 掉帧：旧版把整块内容组合两份（本体 + alpha=0 的隐藏测量副本），info
//    到达时两份一起重组、面板 height() 跟着变、动画中途整块重新排版。
//    现在只组合一份，高度由面板自己的 onSizeChanged 回报，动画全程只有
//    graphicsLayer 位移 + 遮罩 alpha，不重组、不重排。
// 3) 慢 + 背景突变暗：旧版时长按行程放大到 420~780ms，且遮罩 alpha 公式
//    在 sheetH=0 时就是 0.30——点下去背景先"啪"地暗一截。现在入场固定
//    320ms、收起 240ms，遮罩 alpha 与面板展开比例严格同步（0 → 0.45）。
@Composable
internal fun TrackInfoSheet(
    song: Song,
    ctx: android.content.Context,
    onDismiss: () -> Unit,
    // v1.5.80：艺术家 / 专辑两行可点，点了跳到对应的艺术家页 / 专辑页
    onOpenArtist: ((String) -> Unit)? = null,
    onOpenAlbum: ((Long) -> Unit)? = null,
    // v1.5.81：评论行可点，点进去是这首歌在 QQ 音乐的评论列表（参数是 songid + 评论数）
    onOpenComments: ((String, Int) -> Unit)? = null,
) {
    var info by remember { mutableStateOf<com.lianglei.nasmusic.data.TrackInfo?>(null) }
    LaunchedEffect(song.id) {
        info = com.lianglei.nasmusic.data.trackInfoOf(song, ctx)
    }
    // v1.5.81：评论数——面板打开时才去 QQ 音乐查（同名同艺术家同专辑，没有就降级到
    // 同名同艺术家，取评论最多的那首），查到就换成「xxx条评论」，查不到显示「—」。
    // null = 还在查。查询本身有缓存，反复开关面板不会重复请求。
    var commentResult by remember(song.id) {
        mutableStateOf<com.lianglei.nasmusic.data.QQCommentResult?>(null)
    }
    LaunchedEffect(song.id) {
        commentResult = com.lianglei.nasmusic.data.QQCommentCounter.count(song)
    }
    // 占位信息：字段几乎都已在 Song 里（飞牛端拉取时解析好），与最终 info
    // 只差本地文件的比特率/采样率/完整目录。行数一致 → 高度一致，info 到达
    // 时只是换几个字，不改变面板高度。
    val placeholder = remember(song.id) {
        val isNas = song.data.startsWith("http://") || song.data.startsWith("https://")
        com.lianglei.nasmusic.data.TrackInfo(
            title = song.title,
            artist = song.artist,
            album = song.album,
            source = if (isNas) "飞牛NAS" else "本地",
            playCount = com.lianglei.nasmusic.data.StatsStore.playCount(song.id),
            durationMs = song.duration,
            bitrateBps = song.bitrate,
            sampleRateHz = song.sampleRate,
            fileSizeBytes = song.fileSize,
            format = song.format,
            directory = song.folder,
        )
    }
    var dismissing by remember { mutableStateOf(false) }
    // 二段式：一段高度 = 把手标题 + 标题/艺术家/专辑/评论 + 永久删除 + 底部留白（各块 onSizeChanged 实测）
    var headerH by remember { mutableFloatStateOf(0f) }
    var stage1RowsH by remember { mutableFloatStateOf(0f) }
    var deleteH by remember { mutableFloatStateOf(0f) }
    val bottomPadPx = with(LocalDensity.current) { 24.dp.toPx() }
    val stage1H = headerH + stage1RowsH + deleteH + bottomPadPx
    val stage1HState = rememberUpdatedState(stage1H)
    val headerHState = rememberUpdatedState(headerH)
    val stage1RowsHState = rememberUpdatedState(stage1RowsH)
    val deleteHState = rememberUpdatedState(deleteH)
    var expanded by remember { mutableStateOf(false) } // false=一段，true=二段全屏
    val sheetH = remember { Animatable(0f) }           // 当前露出高度 px，0 = 全收起
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var sheetJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // 往下拖过屏高 1/8 松手就整块收起
    val closeFraction = 0.125f
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenH = constraints.maxHeight.toFloat()

        // 所有面板动画走同一个 Job：新动画先取消旧的，入场/收起/回弹不会打架
        fun animateSheet(target: Float, ms: Float, onDone: (() -> Unit)? = null) {
            sheetJob?.cancel()
            sheetJob = scope.launch {
                animateSheetTo(sheetH, target, ms)
                onDone?.invoke()
            }
        }
        // 松手后带初速度的弹簧动画：面板以手指松开时的速度继续走，不从静止重新加速
        fun animateSheetSpring(target: Float, initialVelocity: Float, onDone: (() -> Unit)? = null) {
            sheetJob?.cancel()
            sheetJob = scope.launch {
                sheetH.animateTo(
                    target,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    initialVelocity = initialVelocity
                )
                onDone?.invoke()
            }
        }
        fun dismiss(initialVelocity: Float = 0f) {
            if (!dismissing) {
                dismissing = true
                // 面板由 MorphPlayerHost 在封面之后画（盖住封面），不能先把
                // sheetOpen 置 false——那等于把正在下滑的面板当场拆掉。
                // 收起结束再通过 onDismiss() 交回状态。
                if (initialVelocity != 0f) {
                    animateSheetSpring(0f, initialVelocity) { onDismiss() }
                } else {
                    val ratio = (sheetH.value / stage1HState.value.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    animateSheet(0f, (240f * ratio).coerceIn(120f, 240f)) { onDismiss() }
                }
            }
        }
        // v1.5.80：点「艺术家」/「专辑」行——面板先收回、再交出去跳转。
        // 不这样做的话面板还挂在播放页上，下面页面已经换了，退回来时状态对不上。
        fun dismissThen(action: () -> Unit) {
            if (dismissing) return
            dismissing = true
            val ratio = (sheetH.value / stage1HState.value.coerceAtLeast(1f)).coerceIn(0f, 1f)
            animateSheet(0f, (160f * ratio).coerceIn(90f, 160f)) {
                onDismiss()
                action()
            }
        }
        // 入场：面板量到高度的下一帧就起步，一次弹到内容高度。
        // 若 info 到达让高度微调（长目录换行之类），弹完再补一小段跟上，
        // 不停在半截。
        LaunchedEffect(Unit) {
            // 等三块都量到真实高度再起步：stage1H 初始只有底部留白那一截，
            // 拿它当目标面板只会在底部冒个小头
            while (headerHState.value <= 1f || stage1RowsHState.value <= 1f ||
                deleteHState.value <= 1f
            ) withFrameNanos { }
            animateSheet(stage1HState.value, 320f)
        }
        // 返回键：一次返回直接平滑收起关闭
        BackHandler { dismiss() }
        Box(Modifier.fillMaxSize()) {
            // 遮罩：alpha 与展开比例同步，从 0 渐到 0.45；点击一次直接收起
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val ratio = (sheetH.value / stage1HState.value.coerceAtLeast(1f))
                            .coerceIn(0f, 1f)
                        alpha = 0.45f * ratio
                    }
                    .background(Color.Black)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { dismiss() }
            )
            // 面板：高度 = 内容自然高度（最多 92% 屏高），弹起/跟手/收起只改合成位移（translationY）。
            // v1.5.75：信息行改成内部滚动 + 底部按钮固定，长标题/长目录再也不会把
            // 【永久删除】挤扁挤没；内容不需要滚动时，整块面板依旧可以拖着收起。
            // 面板拖拽手势：一段上滑过屏高 1/8 松手展开二段全屏；下滑过 1/8 整块收回（不分段）
            fun sheetDrag(): Modifier = Modifier.pointerInput(screenH) {
                var dragStart = 0f
                // 速度采样：(时间ms, sheetH)，松手时取最近 100ms 算速度
                val samples = mutableListOf<Pair<Long, Float>>()
                detectVerticalDragGestures(
                    onDragStart = {
                        sheetJob?.cancel()
                        dragStart = sheetH.value
                        samples.clear()
                        samples.add(System.currentTimeMillis() to sheetH.value)
                    },
                    onVerticalDrag = { _, dy ->
                        val target = (sheetH.value - dy).coerceIn(0f, screenH)
                        scope.launch { sheetH.snapTo(target) }
                        samples.add(System.currentTimeMillis() to target)
                        while (samples.size > 2 &&
                            samples.last().first - samples.first().first > 100
                        ) samples.removeAt(0)
                    },
                    onDragEnd = {
                        if (dismissing) return@detectVerticalDragGestures
                        val moved = sheetH.value - dragStart // >0 手指净往上，<0 净往下
                        // 松手速度 px/s（>0 面板往上展开方向）
                        val velocity = if (samples.size >= 2) {
                            val (t0, v0) = samples.first()
                            val (t1, v1) = samples.last()
                            if (t1 > t0) (v1 - v0) / (t1 - t0) * 1000f else 0f
                        } else 0f
                        when {
                            moved <= -screenH * closeFraction -> dismiss(velocity)
                            !expanded && moved >= screenH * closeFraction -> {
                                expanded = true
                                animateSheetSpring(screenH, velocity)
                            }
                            else -> animateSheetSpring(
                                if (expanded) screenH else stage1HState.value, velocity
                            )
                        }
                    },
                    onDragCancel = {
                        if (!dismissing) animateSheet(
                            if (expanded) screenH else stage1HState.value, 200f
                        )
                    }
                )
            }
            Surface(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .graphicsLayer {
                        translationY = screenH - sheetH.value
                    }
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .then(sheetDrag()),
                color = Color(0xFF23242A),
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
            ) {
                Column(Modifier.fillMaxWidth()) {
                    // 顶部：拖拽把手 + 标题（固定不滚动，永远可拖）
                    Column(
                        Modifier.fillMaxWidth()
                            .onSizeChanged { headerH = it.height.toFloat() }
                            .padding(start = 24.dp, end = 24.dp, top = 14.dp)
                    ) {
                        Box(
                            Modifier.align(Alignment.CenterHorizontally)
                                .width(36.dp).height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color.White.copy(alpha = 0.3f))
                        )
                        Spacer(Modifier.height(18.dp))
                        Text(
                            stringResource(R.string.track_info_title),
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    // 一段信息行：标题/艺术家/专辑/评论
                    Column(
                        Modifier.fillMaxWidth()
                            .onSizeChanged { stage1RowsH = it.height.toFloat() }
                            .padding(start = 24.dp, end = 24.dp, top = 8.dp)
                    ) {
                        val commentHit = commentResult as? com.lianglei.nasmusic.data.QQCommentResult.Found
                        val commentText = when (val comment = commentResult) {
                            null -> stringResource(R.string.comment_count_loading)
                            is com.lianglei.nasmusic.data.QQCommentResult.Found ->
                                stringResource(R.string.comment_count_value, comment.count)
                            // v1.6.3：QQ 库里没匹配到这首 → 显示「—」。
                            // 以前这里写 0，看起来像"确认没有评论"，其实只是没查到
                            com.lianglei.nasmusic.data.QQCommentResult.NotFound ->
                                stringResource(R.string.comment_count_unknown)
                            com.lianglei.nasmusic.data.QQCommentResult.Failed ->
                                stringResource(R.string.comment_count_unknown)
                        }
                        // 只有真查到歌、而且确实有评论时才可点（0 条点进去是空页面，没意义）
                        val onCommentClick: (() -> Unit)? = if (
                            onOpenComments != null && commentHit != null && commentHit.count > 0
                        ) {
                            { dismissThen { onOpenComments(commentHit.qqId, commentHit.count) } }
                        } else null
                        TrackInfoRows(
                            song = song,
                            it = info ?: placeholder,
                            commentText = commentText,
                            onOpenComments = onCommentClick,
                            onOpenArtist = if (onOpenArtist == null) null else { name ->
                                dismissThen { onOpenArtist(name) }
                            },
                            onOpenAlbum = if (onOpenAlbum == null) null else { albumId ->
                                dismissThen { onOpenAlbum(albumId) }
                            },
                            stage = 1,
                        )
                    }
                    // 二段信息行：高度 = 展开量（sheetH - 一段高），一段时为 0 不显示；
                    // 展开时这块长高把删除按钮往下推，面板同时上移，删除按钮屏幕位置不动。
                    // 高度在 layout 阶段读 sheetH，不进组合阶段——动画每帧只重排这一小块，
                    // 不重组整个面板（之前组合阶段读值，松手展开时整块重组掉帧）
                    Column(
                        Modifier.fillMaxWidth()
                            .clipToBounds()
                            .layout { measurable, constraints ->
                                val reveal = (sheetH.value - stage1HState.value)
                                    .coerceIn(0f, screenH).toInt()
                                val placeable = measurable.measure(
                                    constraints.copy(minHeight = 0, maxHeight = Int.MAX_VALUE)
                                )
                                layout(placeable.width, reveal) {
                                    placeable.place(0, 0)
                                }
                            }
                            .padding(start = 24.dp, end = 24.dp)
                    ) {
                        TrackInfoRows(
                            song = song,
                            it = info ?: placeholder,
                            stage = 2,
                        )
                    }
                    // 【永久删除】（红底白字）：一段时紧跟评论行下方露出，展开二段位置不动
                    Column(
                        Modifier.fillMaxWidth()
                            .background(Color(0xFF23242A))
                            .onSizeChanged { deleteH = it.height.toFloat() }
                            .padding(start = 24.dp, end = 24.dp)
                    ) {
                        SongDeleteSection(song = song, ctx = ctx, onDeleted = { dismiss() })
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

/** 弹窗里的信息行（标题/艺术家/…/所在目录）。放在可滚动容器里，需为 ColumnScope */
@Composable
private fun ColumnScope.TrackInfoRows(
    song: Song,
    it: com.lianglei.nasmusic.data.TrackInfo,
    commentText: String = "",
    onOpenComments: (() -> Unit)? = null,
    onOpenArtist: ((String) -> Unit)? = null,
    onOpenAlbum: ((Long) -> Unit)? = null,
    stage: Int = 1,
) {
    if (stage == 2) {
        TrackInfoRow(stringResource(R.string.info_label_source), it.source)
        TrackInfoRow(stringResource(R.string.info_label_playcount), it.playCount.toString())
        TrackInfoRow(stringResource(R.string.info_label_duration), it.durationText)
        TrackInfoRow(stringResource(R.string.info_label_bitrate), it.bitrateText)
        TrackInfoRow(stringResource(R.string.info_label_samplerate), it.sampleRateText)
        TrackInfoRow(stringResource(R.string.info_label_size), it.sizeText)
        TrackInfoRow(stringResource(R.string.info_label_format), it.formatText)
        TrackInfoRow(stringResource(R.string.info_label_dir), it.directory.ifEmpty { "—" })
        return
    }
    TrackInfoRow(stringResource(R.string.info_label_title), it.title)
    // v1.5.80：艺术家 / 专辑两行做成可点——跳去艺术家分类里这位艺术家的页面、
    // 专辑分类里这张专辑的页面。名字为空（没有归属）时不给点，避免跳到空页面。
    // 跳转用的是 song 上的原始字段：艺术家页按 song.artist 精确分组、
    // 专辑页按 song.albumId 过滤，和列表页进详情页走的是同一套键。
    val artistName = song.artist.trim()
    TrackInfoRow(
        stringResource(R.string.info_label_artist),
        it.artist,
        onClick = if (onOpenArtist != null && artistName.isNotEmpty()) {
            { onOpenArtist(artistName) }
        } else null
    )
    val albumName = song.album.trim()
    TrackInfoRow(
        stringResource(R.string.info_label_album),
        it.album,
        onClick = if (onOpenAlbum != null && albumName.isNotEmpty()) {
            { onOpenAlbum(song.albumId) }
        } else null
    )
    // v1.5.81：专辑下方多一行「评论」，值是从 QQ 音乐查到的评论数。查到有评论时可点，
    // 点进评论查看页；没查到 / 0 条就是纯文本行。
    TrackInfoRow(stringResource(R.string.info_label_comment), commentText.ifEmpty { "—" }, onClick = onOpenComments)
}

// v1.5.73-cold3：TrackInfoRow 的定义在改写 TrackInfoContent 时被一起删掉了，补回来（原来那一版）
// v1.5.80：加了可选 onClick——传了就是可点的行（右侧多一个箭头、整行有涟漪），没传就是原来的纯文本行。
@Composable
private fun TrackInfoRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable { onClick() } else Modifier
            )
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp, modifier = Modifier.width(76.dp))
        Box(Modifier.weight(1f)) {
            com.lianglei.nasmusic.ui.MarqueeOnceText(
                text = value,
                color = Color.White,
                fontSize = 14.sp,
                active = true,
                restartKey = value,
            )
        }
        if (onClick != null) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.45f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * 进度条区（Slider + 时间文本）：内部 collect positionMs/durationMs。
 * 播放进度每 500ms tick 更新一次，若在 PlayerScreen 顶层收集会导致整屏重组；
 * 拆成独立组件后，每次 tick 只重组本组件（Slider + 两个时间文本），
 * 封面/标题/背景/歌词面板不动 → 滑入动画与运行中都不掉帧。
 */
/**
 * v1.6.7-ui2 自定义进度条（设计图版式）：8dp 粗橙轨 + 发光圆钮，
 * 不再用 Material Slider 的细轨大球。点按跳播、拖动预览、松手 seek。
 */
@Composable
private fun PlayerProgressRow(
    timeBottomNudge: Dp = 0.dp,
) {
    val pos by PlayerManager.positionMs.collectAsStateWithLifecycle()
    val dur by PlayerManager.durationMs.collectAsStateWithLifecycle()
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    val grooveBitmap = ImageBitmap.imageResource(R.drawable.progress_groove)
    val fillBitmap = ImageBitmap.imageResource(R.drawable.progress_fill)
    val thumbBitmap = ImageBitmap.imageResource(R.drawable.progress_thumb)
    val frac = dragFrac ?: if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
    Column {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(dur) {
                    detectTapGestures { off ->
                        if (dur > 0L) {
                            val f = (off.x / size.width.toFloat()).coerceIn(0f, 1f)
                            PlayerManager.seekTo((f * dur).roundToLong())
                        }
                    }
                }
                .pointerInput(dur) {
                    detectDragGestures(
                        onDragStart = { off ->
                            dragFrac = (off.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onDrag = { change, _ ->
                            dragFrac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            change.consume()
                        },
                        onDragEnd = {
                            val f = dragFrac
                            if (f != null && dur > 0L) {
                                PlayerManager.seekTo((f * dur).roundToLong())
                            }
                            dragFrac = null
                        },
                        onDragCancel = { dragFrac = null }
                    )
                },
            contentAlignment = Alignment.CenterStart
        ) {
            // 凹槽 + 已播填充：美术资源（打光烘焙在图里），填充按进度裁剪
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .align(Alignment.CenterStart)
                    .drawBehind {
                        drawImage(
                            image = grooveBitmap,
                            dstSize = androidx.compose.ui.unit.IntSize(
                                size.width.roundToInt(), size.height.roundToInt()
                            ),
                            filterQuality = FilterQuality.High
                        )
                        if (frac > 0f) {
                            clipRect(right = 34.dp.toPx() * 0.3375f + 12.dp.toPx() + (size.width - 34.dp.toPx() * 0.675f - 12.dp.toPx()) * frac) {
                                drawImage(
                                    image = fillBitmap,
                                    dstSize = androidx.compose.ui.unit.IntSize(
                                        size.width.roundToInt(), size.height.roundToInt()
                                    ),
                                    filterQuality = FilterQuality.High
                                )
                            }
                        }
                        // 光泽圆钮（美术资源，球体占图宽 67.5%，设计图直径约 23dp）
                        val thumbSide = 34.dp.toPx()
                        drawImage(
                            image = thumbBitmap,
                            dstOffset = androidx.compose.ui.unit.IntOffset(
                                (thumbSide * 0.3375f + 12.dp.toPx() + (size.width - thumbSide * 0.675f - 12.dp.toPx()) * frac - thumbSide / 2f).roundToInt(),
                                ((size.height - thumbSide) / 2f).roundToInt()
                            ),
                            dstSize = androidx.compose.ui.unit.IntSize(
                                thumbSide.roundToInt(), thumbSide.roundToInt()
                            ),
                            filterQuality = FilterQuality.High
                        )
                    }
            )
        }
        Row(Modifier.fillMaxWidth().offset(y = timeBottomNudge)) {
            val shownPos = if (dragFrac != null && dur > 0L) (frac * dur).roundToLong() else pos
            Text(fmtTime(shownPos), color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            // 设计图右侧是「-剩余 总时长」
            Text(
                "-${fmtTime((dur - shownPos).coerceAtLeast(0L))}  ${fmtTime(dur)}",
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 12.sp
            )
        }
    }
}

/**
 * 歌词面板内容：内部 collect positionMs 计算当前高亮行 → 播放进度只触发本面板局部重组。
 * 渲染窗口 = 当前句(组)前 3 组 + 当前组 + 后 3 组；组内每行分行显示（日文原文 + 翻译各行独占一行）。
 * 字号统一 20sp（对齐设计图），仅亮度区分当前行；左下角显示来源标签"词 EMBEDDED/LRC"。
 */
@Composable
private fun LyricPanelContent(
    lrcLines: List<LrcLine>,
    lyricSource: String,
    candidates: List<LyricCandidate>,
    selectedKey: String?,
    onlineLoading: Boolean,
    lyricsLoading: Boolean,
    onSelectSource: (String) -> Unit,
    onRefreshOnline: (suspend () -> Unit)?,
    // v1.5.58：歌词字号与"当前句锚点上提量"改成参数——手机 20sp/106dp 不变，平板横屏 24sp/126dp
    lyricFontSp: TextUnit = 20.sp,
    lyricAnchorUpDp: Dp = 106.dp,
    // v1.5.71：歌词左右内缩量。手机保持 24dp；平板右栏传 0，歌词与上方标题左对齐
    lyricSidePad: Dp = 0.dp,
    // 组末间距：手机 27dp 不变；平板新版行距收紧传 12dp
    lyricGroupGapDp: Dp = 27.dp,
) {
    val pos by PlayerManager.positionMs.collectAsStateWithLifecycle()
    // 歌词整体时间校准（v1.5.55）：正=歌词提前，负=延后；作用于当前句判定与逐字扫色
    val lyricOffsetMs by LyricOffsetPrefs.offsetMs.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val effectivePos = (pos + lyricOffsetMs).coerceAtLeast(0L)
    // 来源选择弹窗开关（点击左下角来源 chip 打开）
    var showSourceDialog by remember { mutableStateOf(false) }
    // 按时间戳分组（同 time 的 日文行+翻译行 为一组），供歌词面板分行渲染
    val lyricGroups = remember(lrcLines) {
        lrcLines.groupBy { it.time }.entries.sortedBy { it.key }.map { it.value }
    }
    var activeGroupIdx = -1
    lyricGroups.forEachIndexed { i, g -> if (g.first().time <= effectivePos) activeGroupIdx = i }
    val activeGroup = lyricGroups.getOrNull(activeGroupIdx) ?: emptyList()
    // 当前组的高亮行：优先含假名的日文行；纯中文/纯英文歌词组取第一行
    val activeJp = activeGroup.firstOrNull { l -> l.text.any { c -> isKana(c) } } ?: activeGroup.firstOrNull()

    // 歌词列表用 LazyColumn 自动跟随。锚点模型：top/bottom contentPadding 之和=歌词视口高度，
    // animateScrollToItem(index)（scrollOffset=0）把目标组锚定在 top padding 内边缘；v1.5.49 起
    // top 比半高少 lyricAnchorUpDp、bottom 多同样数值，当前句锚点落在视口正中上方约两行，不再居中。
    val lyricListState = rememberLazyListState()
    // 切歌/换来源（lrcLines 引用变化）时先瞬时定位到目标组，避免跨歌长距离平滑滚动
    var lastLyricLinesRef by remember { mutableStateOf<Any?>(null) }
    // 用户手指是否正按在歌词列表上：按住/拖动期间跨句不打断手动浏览；抬起后下一句再自动回中。
    var userTouching by remember { mutableStateOf(false) }

    // 底部来源 chip 悬浮条预留高度：LazyColumn 底部内缩该高度，歌词视口不进入 chip 条带，从布局上杜绝穿字重叠（v1.5.44）
    val chipReserveDp = if (lyricFontSp < 24.sp) 56.dp else 36.dp
    // v1.5.49：当前高亮句锚点从视口正中向上提“两行歌词”的距离（用户反馈不要放在正中间）。
    // 单行歌词步进 ≈ 正文行盒(~26dp @20sp) + 组末 27dp 间距 ≈ 53dp，两行约 106dp；
    // v1.5.58 起该值改为函数参数（lyricAnchorUpDp，默认 106dp，平板横屏按 24sp 字号传 126dp）。
    // clipToBounds：歌词自动换行后内容可能高于面板，超出部分裁掉，避免压到下方进度条/控制键
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.TopStart) {
        // 歌词视口高度（扣除底部 chip 预留条）。原上下各半高把当前组锚在正中；v1.5.49 改为
        // top 减 lyricAnchorUpDp、bottom 加同样数值（top+bottom 守恒），锚点整体上移两行，
        // 首/末组仍有足够留白可滚到该锚点。
        val viewportH = with(LocalDensity.current) {
            (maxHeight.toPx() - chipReserveDp.toPx()).coerceAtLeast(0f).toDp()
        }
        val halfPadDp = viewportH * 0.5f
        val topPadDp = (halfPadDp - lyricAnchorUpDp).coerceAtLeast(0.dp)
        val bottomPadDp = (halfPadDp + lyricAnchorUpDp).coerceAtLeast(0.dp)
        // 单一跟随 effect：歌词列表变化（切歌/换源）瞬时居中；同歌跨句时若手指正按在列表上则不打断，
        // 否则平滑把当前组滚到视口正中。key 不含 userTouching：松手本身不触发回中（保留手动浏览），只在下一句判定。
        LaunchedEffect(lrcLines, activeGroupIdx, lyricGroups.size) {
            if (lyricGroups.isEmpty()) return@LaunchedEffect
            val target = activeGroupIdx.coerceAtLeast(0)
            val linesChanged = lrcLines !== lastLyricLinesRef
            if (linesChanged) lastLyricLinesRef = lrcLines
            // 同歌跨句且手指在屏（按住/拖动）：跳过，不打断用户浏览
            if (!linesChanged && userTouching) return@LaunchedEffect
            // scrollOffset=0：目标组顶部锚定在 top contentPadding 内边缘（v1.5.49 起为正中上方两行）。
            // 切歌/换源瞬时定位；同歌跨句平滑滚动。
            if (linesChanged) {
                lyricListState.scrollToItem(target)
            } else {
                lyricListState.animateScrollToItem(target)
            }
        }
        if (lrcLines.isEmpty()) {
            if (lyricsLoading) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = Color.White.copy(alpha = 0.6f),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(R.string.lyrics_loading),
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 14.sp
                    )
                }
            } else {
                Text(
                    stringResource(R.string.no_lyrics),
                    color = Color.White.copy(alpha = 0.5f),
                    fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        } else {
            LazyColumn(
                state = lyricListState,
                modifier = Modifier
                    .fillMaxSize()
                    // 底部内缩 chip 预留条，歌词滚动视口不进入悬浮来源标签区域，杜绝文字与 chip 重叠
                    .padding(bottom = chipReserveDp)
                    // 只观察触摸、不消费事件，不影响 LazyColumn 自身上下滑动；
                    // 手指按下/拖动期间 userTouching=true，全部手指抬起后复位（多点触控也覆盖）。
                    .pointerInput(Unit) {
                        // 与 SuppressClick 同款纯观察循环：不 consume，避免打断 LazyColumn 自身上下滚动
                        awaitPointerEventScope {
                            var pressed = false
                            while (true) {
                                val event = awaitPointerEvent(
                                    androidx.compose.ui.input.pointer.PointerEventPass.Initial
                                )
                                val anyPressed = event.changes.any { it.pressed }
                                if (anyPressed && !pressed) {
                                    pressed = true
                                    userTouching = true
                                } else if (!anyPressed && pressed) {
                                    pressed = false
                                    userTouching = false
                                }
                            }
                        }
                    },
                contentPadding = PaddingValues(start = lyricSidePad, end = lyricSidePad, top = topPadDp, bottom = bottomPadDp)
            ) {
                itemsIndexed(lyricGroups, key = { gi, _ -> gi }) { gi, g ->
                    Column(Modifier.fillMaxWidth()) {
                        for (li in g.indices) {
                            val line = g[li]
                        val isJp = line.text.any { c -> isKana(c) }
                        val isLastInGroup = li == g.lastIndex
                        val isActiveLine = gi == activeGroupIdx && line === activeJp
                        // 当前句整体轻微上浮（graphicsLayer 合成变换，不影响 LazyColumn 布局与滚动锚点）；切句平滑回位
                        val liftPx = with(LocalDensity.current) { LYRIC_ACTIVE_LIFT_DP.toPx() }
                        val activeLift by animateFloatAsState(
                            targetValue = if (isActiveLine) -liftPx else 0f,
                            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                            label = "lyricActiveLift"
                        )
                        Box(Modifier.fillMaxWidth().graphicsLayer { translationY = activeLift }) {
                        if (isActiveLine) {
                            // 当前句：整行亮起（白色加粗）；过长自动换行，不截断。
                            // 带逐字时间（TTML / 增强 LRC）且字词覆盖整句时，按播放进度做卡拉 OK 逐字填充：
                            // 已唱字白色，未唱字半透明灰。
                            val wordsCoverText = line.words.isNotEmpty() &&
                                line.words.joinToString("") { it.text }.replace(Regex("\\s"), "") ==
                                line.text.replace(Regex("\\s"), "")
                            if (wordsCoverText) {
                                // 卡拉 OK 连续扫色：底层整句灰字，上层白字按演唱进度从左裁剪，
                                // 边界随逐字时间在当前字内插值移动；animateFloat 把 500ms 的进度刷新补间成平滑扫过。
                                val displayText = remember(line) { lyricDisplayText(line) }
                                val rawFill = lyricWordFillFraction(line, effectivePos)
                                // 扫色只随演唱向前推进：位置已由 PlayerManager 按 100ms 高频刷新，
                                // 正向用 150ms 短补间抹平采样阶梯；若进度因拖动 / 抖动回退则立即跟随（snap），不做向左回扫。
                                // remember(line) 让切歌 / 换源 / 切句后动画状态按行重建，避免复用旧句满值反向补间。
                                val fillAnim = remember(line) { Animatable(rawFill.coerceIn(0f, 1f)) }
                                LaunchedEffect(line, rawFill) {
                                    if (rawFill >= fillAnim.value) {
                                        fillAnim.animateTo(
                                            rawFill,
                                            tween(durationMillis = 150, easing = LinearEasing)
                                        )
                                    } else {
                                        fillAnim.snapTo(rawFill)
                                    }
                                }
                                val smoothFill = fillAnim.value
                                // 上层白字自身的排版结果，用于多行时按行构造裁剪区域
                                var lyricLayout by remember(line) {
                                    mutableStateOf<TextLayoutResult?>(null)
                                }
                                Box(Modifier.fillMaxWidth()) {
                                    // 底层：未唱部分（半透明灰）
                                    Text(
                                        displayText,
                                        color = Color.White.copy(alpha = 0.42f),
                                        fontSize = lyricFontSp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = Int.MAX_VALUE,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    // 上层：已唱部分（纯白）。按 Text 实际排版逐行构造裁剪区域：
                                    // 已唱完的行整行显示、当前行裁到当前字符 x、未唱的行完全不显示，
                                    // 避免多行时一个水平矩形把第二行左半也同步染白。
                                    Text(
                                        displayText,
                                        color = Color.White,
                                        fontSize = lyricFontSp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = Int.MAX_VALUE,
                                        onTextLayout = { lyricLayout = it },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .drawWithContent {
                                                val endOffset =
                                                    (smoothFill * displayText.length).roundToInt()
                                                        .coerceIn(0, displayText.length)
                                                val layout = lyricLayout
                                                if (layout == null) {
                                                    // 首次布局完成前的兜底：按组件宽度水平裁剪（仅一帧）
                                                    clipRect(right = size.width * smoothFill) {
                                                        this@drawWithContent.drawContent()
                                                    }
                                                    return@drawWithContent
                                                }
                                                val clip = Path()
                                                for (li in 0 until layout.lineCount) {
                                                    val lineStart = layout.getLineStart(li)
                                                    val lineEnd = layout.getLineEnd(li)
                                                    if (lineEnd <= lineStart) continue
                                                    val top = layout.getLineTop(li)
                                                    val bottom = layout.getLineBottom(li)
                                                    val left = layout.getLineLeft(li)
                                                    val right = layout.getLineRight(li)
                                                    when {
                                                        endOffset >= lineEnd ->
                                                            clip.addRect(Rect(left, top, right, bottom))
                                                        endOffset > lineStart -> {
                                                            val x = layout
                                                                .getHorizontalPosition(
                                                                    endOffset.coerceAtMost(lineEnd),
                                                                    true
                                                                )
                                                                .coerceAtLeast(left)
                                                            clip.addRect(Rect(left, top, x, bottom))
                                                        }
                                                    }
                                                }
                                                clipPath(clip) {
                                                    this@drawWithContent.drawContent()
                                                }
                                            }
                                    )
                                }
                            } else {
                                Text(
                                    line.text,
                                    color = Color.White,
                                    fontSize = lyricFontSp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = Int.MAX_VALUE,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            Text(
                                line.text,
                                color = Color.White.copy(alpha = if (gi == activeGroupIdx) 0.55f else 0.38f),
                                fontSize = lyricFontSp,
                                maxLines = Int.MAX_VALUE,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        } // 闭合当前句轻微上移 Box
                        // 间距：日文行后小间距（翻译紧跟），组末行正常间距（组与组分开）
                        Spacer(Modifier.height(if (!isLastInGroup && isJp) 6.dp else lyricGroupGapDp))
                        }
                    }
                }
            }
        }
        // 歌词来源标签（左下角，可点击打开来源选择；带背景与下拉箭头提示可切换）
        if (lyricSource.isNotEmpty() && lrcLines.isNotEmpty()) {
            Row(
                Modifier.align(Alignment.BottomStart)
                    // v1.5.71：跟随 lyricSidePad —— 手机仍是 8dp（文字进 16dp），平板 0（与歌词/标题同一条左缘）
                    .padding(start = (lyricSidePad - 16.dp).coerceAtLeast(0.dp), bottom = if (lyricFontSp < 24.sp) 16.dp else 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.10f))
                    .clickable { showSourceDialog = true }
                    .padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "词 $lyricSource",
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp
                )
                Icon(
                    Icons.Filled.ArrowDropDown,
                    contentDescription = "选择歌词来源",
                    tint = Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        // 来源选择弹窗：列出在线渠道与本地来源，点击即切换；打开时懒加载全部在线源
        if (showSourceDialog) {
            LaunchedEffect(Unit) { onRefreshOnline?.invoke() }
            AlertDialog(
                onDismissRequest = { showSourceDialog = false },
                title = { Text("选择歌词来源", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
                text = {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        if (candidates.isEmpty() && !onlineLoading) {
                            Text("暂无可用歌词来源", color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp)
                        }
                        candidates.forEach { c ->
                            val selected = c.key == selectedKey
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        onSelectSource(c.key)
                                        showSourceDialog = false
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        c.label,
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                    val sub = buildList {
                                        add(if (c.online) "在线" else "本地")
                                        if (c.wordByWord) add("逐字")
                                    }.joinToString(" · ")
                                    Text(sub, color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
                                }
                                if (selected) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = Color(0xFF4CAF50),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        // 歌词同步校准（v1.5.55）：整体提前/延后，全局持久化，默认 0
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier.fillMaxWidth().height(1.dp)
                                .background(Color.White.copy(alpha = 0.12f))
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "歌词同步校准",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "歌词比声音晚就向右调「提前」，比声音早就向左调「延后」；校准值全局保存。",
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                        val offsetText = when {
                            lyricOffsetMs > 0L -> "提前 +${lyricOffsetMs / 1000.0}s"
                            lyricOffsetMs < 0L -> "延后 ${lyricOffsetMs / 1000.0}s"
                            else -> "已对齐 0.0s"
                        }
                        Text(
                            offsetText,
                            color = Color(0xFF4CAF50),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        Slider(
                            value = lyricOffsetMs.toFloat(),
                            onValueChange = { v ->
                                val snapped = (v / LyricOffsetPrefs.STEP_MS.toFloat()).roundToLong() *
                                    LyricOffsetPrefs.STEP_MS
                                LyricOffsetPrefs.setOffsetMs(ctx, snapped)
                            },
                            valueRange = LyricOffsetPrefs.MIN_MS.toFloat()..LyricOffsetPrefs.MAX_MS.toFloat(),
                            steps = 59,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = {
                                LyricOffsetPrefs.setOffsetMs(ctx, lyricOffsetMs - LyricOffsetPrefs.STEP_MS)
                            }) { Text("延后 0.1s", fontSize = 12.sp) }
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                enabled = lyricOffsetMs != 0L,
                                onClick = { LyricOffsetPrefs.setOffsetMs(ctx, 0L) }
                            ) { Text("重置", fontSize = 12.sp) }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {
                                LyricOffsetPrefs.setOffsetMs(ctx, lyricOffsetMs + LyricOffsetPrefs.STEP_MS)
                            }) { Text("提前 0.1s", fontSize = 12.sp) }
                        }
                        if (onlineLoading) {
                            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("正在获取其他在线来源…", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSourceDialog = false }) {
                        Text("关闭", color = Color(0xFFFF7A1A))
                    }
                },
                containerColor = Color(0xFF202126),
                titleContentColor = Color.White,
                textContentColor = Color.White
            )
        }
    }
}

/**
 * 播放控制三键（上一曲/播放暂停/下一曲）：内部 collect isPlaying / buffering / retryPrompt。
 * 中央按钮三态：缓冲中转圈动画 → 加载失败静止转圈图标（点击重试）→ 正常播放/暂停。
 * 播放开始/暂停瞬间状态变化只触发本行重组，不整屏重组（滑入动画期间播放启动也不卡）。
 */
/**
 * v1.6.7-ui1 播放控制行（设计图版式）：
 * 左随机圆钮 / 上一首 / 中央橙色霓虹环播放键 / 下一首 / 右循环圆钮。
 * 随机与循环暂时都走现有的播放模式循环（PlayerManager 只有一个 cycle 入口），
 * 当前模式对应的那颗亮橙色；等接口补齐再拆成独立开关。
 * 本行固定高度：缓冲/失败/正常三态同高，封面与进度条不上下跳（v1.5.4 的教训）。
 */
@Composable
private fun PlayerControlsRow(playMode: PlayMode, compact: Boolean = false, onOpenQueue: () -> Unit = {}) {
    val playing by PlayerManager.playWhenReady.collectAsStateWithLifecycle()
    val buffering by PlayerManager.buffering.collectAsStateWithLifecycle()
    val retryPrompt by PlayerManager.retryPrompt.collectAsStateWithLifecycle()
    val ringSize = if (compact) 52.dp else 62.dp
    Row(
        Modifier.fillMaxWidth().height(if (compact) 56.dp else 64.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        NeoCircleButton(
            icon = when (playMode) {
                PlayMode.REPEAT_ONE -> Icons.Outlined.RepeatOne
                PlayMode.REPEAT_ALL -> Icons.Outlined.Repeat
                PlayMode.SHUFFLE -> Icons.Outlined.Shuffle
                else -> Icons.Outlined.QueueMusic
            },
            contentDescription = "循环播放",
            size = if (compact) 40.dp else 38.dp,
            iconSize = 18.dp,
            tint = NeoColors.Accent,
            onClick = { PlayerManager.cycleRepeatMode() }
        )
        run {
            var pressed_prev by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .size(48.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(onPress = {
                            pressed_prev = true
                            tryAwaitRelease()
                            pressed_prev = false
                            PlayerManager.prev()
                        })
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.SkipPrevious, null,
                    tint = if (pressed_prev) NeoColors.Accent else Color.White,
                    modifier = Modifier.size(if (compact) 30.dp else 26.dp)
                )
            }
        }
        // 中央播放键：美术资源（霓虹环/光晕/符号打光全烘焙在图里，圆占图宽 62.5%）
        // 播放键整图美术素材（设计图原图裁切）：按压无弹起/凹陷联动，只切换中间图标
        val playBitmap = ImageBitmap.imageResource(
            if (playing && !buffering && !retryPrompt) R.drawable.btn_pause
            else R.drawable.btn_play_design
        )
        Box(
            Modifier
                .size(ringSize)
                .drawBehind {
                    val imgSide = size.width / 0.625f
                    val imgOff = (size.width - imgSide) / 2f
                    drawImage(
                        image = playBitmap,
                        dstOffset = androidx.compose.ui.unit.IntOffset(
                            imgOff.roundToInt(), imgOff.roundToInt()
                        ),
                        dstSize = androidx.compose.ui.unit.IntSize(
                            imgSide.roundToInt(), imgSide.roundToInt()
                        ),
                        filterQuality = FilterQuality.High
                    )
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (retryPrompt) PlayerManager.retryNow()
                    else if (!buffering) PlayerManager.togglePlayPause()
                },
            contentAlignment = Alignment.Center
        ) {
            when {
                buffering -> CircularProgressIndicator(
                    modifier = Modifier.size(26.dp),
                    color = NeoColors.Accent,
                    strokeWidth = 2.5.dp
                )
                retryPrompt -> Icon(
                    Icons.Filled.Refresh, contentDescription = "重试",
                    tint = NeoColors.Accent,
                    modifier = Modifier.size(28.dp)
                )
                else -> Unit
            }
        }
        run {
            var pressed_next by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .size(48.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(onPress = {
                            pressed_next = true
                            tryAwaitRelease()
                            pressed_next = false
                            PlayerManager.next()
                        })
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.SkipNext, null,
                    tint = if (pressed_next) NeoColors.Accent else Color.White,
                    modifier = Modifier.size(if (compact) 30.dp else 26.dp)
                )
            }
        }
        NeoCircleButton(
            icon = Icons.Outlined.QueueMusic,
            contentDescription = "播放列表",
            size = if (compact) 40.dp else 38.dp,
            iconSize = 18.dp,
            tint = Color(0xFFA8ABB2),
            onClick = onOpenQueue
        )
    }
}
