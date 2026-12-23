package com.lianglei.nasmusic.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lianglei.nasmusic.player.PlayerManager

/** 没在播歌时用的哨兵值：真实歌曲 id 不会是 Long.MIN_VALUE */
private const val NO_SONG_ID = Long.MIN_VALUE

/**
 * v1.6.2：当前播放歌曲的 id（队列空 / 还没起播时返回 Long.MIN_VALUE）。
 *
 * 歌曲列表、专辑曲目、文件夹、播放列表、艺术家、统计页这些列表行都拿它跟自己的
 * `song.id` 比一比，命中的那一行标题染成橙色——不用点进播放页也知道现在放的是哪首。
 * 正在播放列表（队列页）本来就有自己的高亮，不用这个。
 *
 * 队列与当前序号都是 StateFlow，换歌 / 切歌会自动重组，不需要手写刷新。
 */
@Composable
fun rememberNowPlayingId(): Long {
    val queue by PlayerManager.queue.collectAsStateWithLifecycle()
    val index by PlayerManager.currentIndex.collectAsStateWithLifecycle()
    return queue.getOrNull(index)?.id ?: NO_SONG_ID
}
