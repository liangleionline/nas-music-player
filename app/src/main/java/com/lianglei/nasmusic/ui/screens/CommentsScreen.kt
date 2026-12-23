/*
 * 评论查看页（v1.5.81）：从播放页「更多」面板的「评论」行点进来，整屏盖在播放页上。
 *
 * 数据来自 QQ 音乐公开评论接口，不需要登录；这里只读、不给点赞/回复，
 * 用户名和评论正文都不做点击跳转。
 * 颜色一律走 MaterialTheme.colorScheme，明暗两套主题都能正常显示。
 */
package com.lianglei.nasmusic.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.core.view.WindowInsetsControllerCompat
import com.lianglei.nasmusic.R
import com.lianglei.nasmusic.data.QQComment
import com.lianglei.nasmusic.data.QQCommentCounter
import com.lianglei.nasmusic.data.QQCommentReply
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** QQ 的评论接口只认 10 这个页宽档位：给 12 及以上，第一页会把剩下的全塞进来、
 *  第二页直接返回空，翻页就断了。常量放在 QQCommentCounter 里统一维护。 */
private const val PAGE_SIZE = QQCommentCounter.PAGE_SIZE

@Composable
fun CommentsScreen(
    qqId: String,
    songTitle: String,
    songArtist: String,
    /** 「更多」面板上显示的那个评论数（GetCommentCount 口径，QQ 音乐 App 也拿它显示）。
     *  列表接口自己带的 commenttotal 对部分歌是 0 或明显偏小（见 QQCommentCounter.fetchList），
     *  所以顶部总数优先用这个，接口的 total 只做兜底。 */
    knownTotal: Int = 0,
    onClose: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val listState = rememberLazyListState()

    // 播放页把状态栏图标刷成了白色（它自己是深色底）。评论页会跟着主题变白/变黑，
    // 所以这里按当前底色重刷一次：浅色主题用深色图标，深色主题保持白色；退出去恢复播放页的白色。
    val view = LocalView.current
    val darkBg = cs.background.luminance() < 0.5f
    DisposableEffect(view, darkBg) {
        val window = (view.context as? android.app.Activity)?.window
        if (window != null) {
            WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = !darkBg
        }
        onDispose {
            if (window != null) {
                WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
            }
        }
    }

    var comments by remember(qqId) { mutableStateOf<List<QQComment>>(emptyList()) }
    // v1.6.3：顶部的「精彩评论」——QQ 自己那套里，精彩和最新是两拨数据，精彩那几条
    // 有时候根本不在最新列表的前几页里，光看最新会漏
    var hot by remember(qqId) { mutableStateOf<List<QQComment>>(emptyList()) }
    var total by remember(qqId) { mutableIntStateOf(0) }
    var hasMore by remember(qqId) { mutableStateOf(false) }
    var loading by remember(qqId) { mutableStateOf(true) }
    var loadingMore by remember(qqId) { mutableStateOf(false) }
    var failed by remember(qqId) { mutableStateOf(false) }
    var moreFailed by remember(qqId) { mutableStateOf(false) }
    var nextPage by remember(qqId) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    fun load(page: Int) {
        val first = page == 0
        if (first) {
            loading = true
            failed = false
            // 精彩评论跟正文并行拉，失败了就只是没有这一块，不影响正文
            scope.launch {
                runCatching { QQCommentCounter.hotComments(qqId) }.onSuccess { hot = it }
            }
        } else {
            loadingMore = true
            moreFailed = false
        }
        scope.launch {
            runCatching { QQCommentCounter.comments(qqId, page, PAGE_SIZE) }
                .onSuccess { pageData ->
                    // 翻页时新评论会把旧页面往后挤，两页可能重叠；按 commentid 去重，
                    // 否则 LazyColumn 的 key 重复会直接崩。
                    val merged = if (first) pageData.comments
                    else (comments + pageData.comments).distinctBy { it.id }
                    val added = merged.size - comments.size
                    comments = merged
                    total = pageData.total
                    // 一整页全是重复的（列表已经在最底）就别再往下翻了，否则会原地反复请求
                    hasMore = pageData.hasMore && added > 0
                    nextPage = page + 1
                    failed = false
                    moreFailed = false
                }
                .onFailure {
                    if (first) failed = true else moreFailed = true
                }
            loading = false
            loadingMore = false
        }
    }

    LaunchedEffect(qqId) { load(0) }

    // 滚到底部自动续页；失败就停在底部的手动重试上，不自动重连。
    // v1.6.3：判据改成"可见项离列表末尾还有 3 项以内"（用总项数算），
    // 这样上面多了「精彩评论」那些头项也不会算错位置。
    LaunchedEffect(listState, qqId) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                val items = listState.layoutInfo.totalItemsCount
                if (items > 0 && last >= items - 3 && hasMore && !loading && !loadingMore && !moreFailed) {
                    load(nextPage)
                }
            }
    }

    Column(
        Modifier.fillMaxSize()
            .background(cs.background)
            .systemBarsPadding()
    ) {
        // 顶栏：返回 + 标题 + 这首歌唱的是哪一首 + 总数
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = cs.onSurface
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.comment_page_title),
                    color = cs.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold
                )
                Text(
                    listOf(songTitle, songArtist).filter { it.isNotBlank() }.joinToString(" · "),
                    color = cs.onSurfaceVariant, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            // 顶部总数：优先用面板上那个数（和 QQ 音乐 App 一致），接口的 total 兜底
            val displayTotal = if (knownTotal > 0) knownTotal else total
            if (displayTotal > 0) {
                Text(
                    stringResource(R.string.comment_page_total, displayTotal),
                    color = cs.onSurfaceVariant, fontSize = 12.sp
                )
            }
        }
        HorizontalDivider(color = cs.onSurface.copy(alpha = 0.08f))

        Box(Modifier.fillMaxSize()) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                }
                failed -> Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(stringResource(R.string.comment_page_failed), color = cs.onSurfaceVariant, fontSize = 14.sp)
                    TextButton(onClick = { load(0) }) {
                        Text(stringResource(R.string.comment_page_retry), color = cs.primary)
                    }
                }
                comments.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.comment_page_empty), color = cs.onSurfaceVariant, fontSize = 14.sp)
                }
                else -> LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    // 精彩评论：单列在最上面，下面才是最新评论
                    if (hot.isNotEmpty()) {
                        item(key = "hot-title") {
                            SectionTitle(stringResource(R.string.comment_section_hot))
                        }
                        itemsIndexed(hot, key = { i, c -> "h-" + c.id.ifEmpty { i.toString() } }) { _, comment ->
                            CommentCard(comment)
                        }
                        item(key = "all-title") {
                            SectionTitle(stringResource(R.string.comment_section_all))
                        }
                    }
                    itemsIndexed(comments, key = { i, c -> "c-" + c.id.ifEmpty { i.toString() } }) { _, comment ->
                        CommentCard(comment)
                    }
                    item(key = "footer") {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                loadingMore -> CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                                moreFailed -> TextButton(onClick = { load(nextPage) }) {
                                    Text(
                                        stringResource(R.string.comment_page_more_failed),
                                        color = cs.primary, fontSize = 13.sp
                                    )
                                }
                                // 还有下一页、只是这一帧还没开始拉（自动续页有一帧延迟）：
                                // 这时候别急着写「没有更多了」，不然滚到底会闪一下"到底了"
                                hasMore -> CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                                else -> Text(
                                    stringResource(R.string.comment_page_no_more),
                                    color = cs.onSurfaceVariant.copy(alpha = 0.7f), fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 分组小标题（精彩评论 / 全部评论）：与整页风格一致，只用主题色和字重区分层级。 */
@Composable
private fun SectionTitle(text: String) {
    val cs = MaterialTheme.colorScheme
    Text(
        text,
        color = cs.onSurface,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
    )
}

/** 一条主楼评论：头像 + 昵称 + 时间 + 正文 + 楼中楼 + 点赞数。 */
@Composable
private fun CommentCard(comment: QQComment) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Avatar(comment.nick, comment.avatarUrl)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    comment.nick,
                    color = cs.onSurfaceVariant,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    formatCommentTime(comment.timeSeconds),
                    color = cs.onSurfaceVariant.copy(alpha = 0.65f),
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(
                comment.content,
                color = cs.onSurface,
                fontSize = 15.sp,
                lineHeight = 22.sp
            )
            if (comment.replies.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                RepliesBox(comment.replies)
            }
            if (comment.likes > 0) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.FavoriteBorder,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        comment.likes.toString(),
                        color = cs.onSurfaceVariant.copy(alpha = 0.7f),
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

/** 楼中楼：最多显示 3 条，多的折成一行提示。 */
@Composable
private fun RepliesBox(replies: List<QQCommentReply>) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.6f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        replies.take(3).forEach { reply ->
            val head = when {
                reply.replyToNick.isNotBlank() -> "${reply.nick} 回复 ${reply.replyToNick}："
                else -> "${reply.nick}："
            }
            Text(
                head + reply.content,
                color = cs.onSurfaceVariant,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }
        if (replies.size > 3) {
            Text(
                stringResource(R.string.comment_page_more_replies, replies.size - 3),
                color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                fontSize = 12.sp
            )
        }
    }
}

/** 头像：Coil 加载失败或还没下来时，底下垫个圆形底 + 昵称首字，不会留一块空白。 */
@Composable
private fun Avatar(nick: String, url: String) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.size(36.dp)
            .clip(CircleShape)
            .background(cs.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Text(
            nick.trim().take(1).ifEmpty { "Q" },
            color = cs.onSurfaceVariant,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        if (url.isNotBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

private fun formatCommentTime(seconds: Long): String {
    if (seconds <= 0L) return ""
    return runCatching {
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(seconds * 1000L))
    }.getOrDefault("")
}
