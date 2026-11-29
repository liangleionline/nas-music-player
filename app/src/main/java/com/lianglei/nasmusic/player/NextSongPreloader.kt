package com.lianglei.nasmusic.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import com.lianglei.nasmusic.data.LyricMatchPrefs
import com.lianglei.nasmusic.data.LyricSourcePrefs
import com.lianglei.nasmusic.data.Song
import com.lianglei.nasmusic.lyrics.OnlineLyricsMatcher
import com.lianglei.nasmusic.ui.screens.readEmbeddedLyricsCached
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 下一首后台预加载（v1.5.50）。
 *
 * 播放当前歌曲时，提前把“下一首”的音频与歌词准备好，切歌时直接命中缓存、减少等待：
 * - 音频：仅飞牛 NAS 的 http(s) 流、且当前是 WiFi/有线时，用 Media3 [CacheWriter] 把下一首
 *   整首个写入播放共用的 [CacheManager] SimpleCache。DataSpec 不设 key（与播放时 CacheDataSource
 *   默认用 stream URI 当 cache key 完全一致），切歌播放即命中；本地 content:// 歌曲读取极快，不预取。
 * - 歌词：文本量小、不限网络。内嵌歌词走 [readEmbeddedLyricsCached]（命中 filesDir 缓存零网络，
 *   未命中则读音频标签并落盘）；在线歌词按“用户对该歌指定的来源优先，否则自动匹配开关开启时
 *   三源自动匹配”走 [OnlineLyricsMatcher]，结果写入播放页同一套 filesDir 缓存。
 *
 * 下一首按播放模式计算：列表循环回绕、顺序播放到末尾无下一首；单曲循环下一首仍是当前歌（已在
 * 播放/缓存），随机播放的下一首由底层 shuffle 决定、这里不猜测，故这两种模式不预取。
 * 切歌、暂停或队列变化时取消上一次预取，避免抢带宽 / 做无用功。
 */
object NextSongPreloader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appCtx: Context? = null
    private var watchJob: Job? = null
    private var prefetchJob: Job? = null

    /** 在 [PlayerManager.init] 末尾调用一次；幂等。 */
    fun start(ctx: Context) {
        if (watchJob?.isActive == true) return
        appCtx = ctx.applicationContext
        watchJob = scope.launch {
            // 只在“正在播放”时预取；目标下一首 id 变化（切歌/队列/模式变化）才重启预取
            combine(
                PlayerManager.queue,
                PlayerManager.currentIndex,
                PlayerManager.playMode,
                PlayerManager.isPlaying
            ) { q, idx, mode, playing ->
                if (!playing) null else nextSongId(q, idx, mode)
            }.distinctUntilChanged().collect { nextId ->
                prefetchJob?.cancel()
                if (nextId == null) return@collect
                val song = PlayerManager.queue.value.firstOrNull { it.id == nextId } ?: return@collect
                prefetchJob = scope.launch { runPrefetch(song) }
            }
        }
    }

    /** 按播放模式返回下一首 id；不预取的情形返回 null。 */
    private fun nextSongId(q: List<Song>, idx: Int, mode: PlayMode): Long? {
        if (q.isEmpty() || idx !in q.indices) return null
        val cur = q[idx]
        val nextIdx = when (mode) {
            PlayMode.REPEAT_ALL -> (idx + 1) % q.size
            PlayMode.SEQUENTIAL -> if (idx + 1 < q.size) idx + 1 else -1
            PlayMode.REPEAT_ONE, PlayMode.SHUFFLE -> -1
        }
        if (nextIdx !in q.indices) return null
        val next = q[nextIdx]
        // 单曲循环且队列只有一首时，下一首就是当前歌，无需预取
        return if (next.id == cur.id) null else next.id
    }

    private suspend fun runPrefetch(song: Song) {
        val ctx = appCtx ?: return
        coroutineScope {
            // 音频与歌词并行，互不阻塞；任一失败都不影响另一个
            val audio = async { runCatching { prefetchAudio(ctx, song) } }
            val lyrics = async { runCatching { prefetchLyrics(ctx, song) } }
            audio.join()
            lyrics.join()
        }
    }

    /** 把下一首 NAS 流整首写入播放共用的 SimpleCache（仅 WiFi/有线）。 */
    @UnstableApi
    private fun prefetchAudio(ctx: Context, song: Song) {
        val isHttp = song.data.startsWith("http://") || song.data.startsWith("https://")
        if (!isHttp) return
        if (!onWifi(ctx)) return
        val cache = CacheManager.cache(ctx)
        // CacheWriter 1.3.x 接收一个 CacheDataSource（内部持有 cache 与带鉴权的上游），
        // 它 open(dataSpec) 读取时由 CacheDataSource 把字节写入 cache。
        val cacheDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(AuthHttpDataSourceFactory())
            .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(cache))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
        // 不设 key：播放时 CacheDataSource 对 null key 也用 dataSpec.uri.toString()，两边一致
        val dataSpec = DataSpec.Builder().setUri(song.mediaUri).build()
        CacheWriter(cacheDataSource, dataSpec, null, null).cache()
    }

    /** 预取歌词到播放页复用的缓存：内嵌兜底 + 在线（受开关 / 用户指定来源约束）。 */
    private suspend fun prefetchLyrics(ctx: Context, song: Song) {
        // 1) 内嵌歌词（本地兜底；命中 filesDir/lyrics_embedded 时零网络）
        runCatching { readEmbeddedLyricsCached(song, ctx) }

        // 2) 在线歌词：用户对该歌指定的在线源优先；否则自动匹配开关开启时三源自动匹配
        val onlineKeys = setOf("netease", "qq", "kugou")
        val savedKey = LyricSourcePrefs.getChoice(ctx, OnlineLyricsMatcher.songFingerprint(song))
        runCatching {
            when {
                savedKey != null && savedKey in onlineKeys ->
                    OnlineLyricsMatcher.matchSource(ctx, song, savedKey)
                LyricMatchPrefs.enabled.value ->
                    OnlineLyricsMatcher.match(ctx, song)
                else -> null
            }
        }
    }

    /** WiFi 或有线网络才允许预取音频，避免消耗蜂窝流量（与 CoverPrefetcher 口径一致）。 */
    private fun onWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }
}
