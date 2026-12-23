package com.lianglei.nasmusic.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * v1.6.7-r388：飞牛音乐「收藏（我喜欢）」的本地镜像。
 *
 * 为什么要有这一层：收藏是服务端按曲目 guid 存的一份独立数据（`/favorite-track`），
 * 播放页那颗心点之前必须先知道"现在是不是已收藏"，否则已收藏的歌再点会被当成"收藏"、取消不掉。
 * 全库曲目里的 `isFavorite` 字段要跟着曲库缓存一起失效才准，代价大；收藏列表本身很小，
 * 直接拉一份 guid 集合更轻——本地点完立刻改集合，界面不必等下一次全库同步。
 *
 * 约定：`guids == null` 表示"还不知道"（没拉到 / 拉取失败），不要当成"没有收藏"，
 * 否则会把已收藏的歌当成未收藏，点一下只会重复收藏。
 */
object Favorites {

    private val _guids = MutableStateFlow<Set<String>?>(null)
    /** 当前已知的收藏 guid 集合；null = 未知 */
    val guids: StateFlow<Set<String>?> = _guids.asStateFlow()

    private val mutex = Mutex()

    @Volatile
    private var lastLoadedAt = 0L

    /** 收藏集合的保鲜期：超过这段时间再进播放页就重新对一次服务端（网页端改动也能跟上） */
    private const val STALE_MS = 5 * 60 * 1000L

    fun isFavorite(guid: String): Boolean? = _guids.value?.contains(guid)

    /** 首次访问、或距上次拉取超过保鲜期时重新对齐一次服务端；拉失败保留旧集合。 */
    suspend fun refreshIfStale(force: Boolean = false) {
        if (!force && _guids.value != null && System.currentTimeMillis() - lastLoadedAt < STALE_MS) return
        mutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && _guids.value != null && now - lastLoadedAt < STALE_MS) return
            val fresh = FnApi.fetchFavoriteGuids()
            if (fresh != null) {
                _guids.value = fresh
                lastLoadedAt = now
            }
        }
    }

    /**
     * 收藏 / 取消收藏一首歌。
     * 成功返回 null（并同步本地集合），失败返回原因（并尝试重新对账，避免本地状态继续偏离服务端）。
     */
    suspend fun setFavorite(guid: String, favorite: Boolean): String? {
        val err = FnApi.setFavorite(guid, favorite)
        if (err == null) {
            val cur = _guids.value
            if (cur != null) {
                _guids.value = if (favorite) cur + guid else cur - guid
            } else {
                // 之前不知道整体收藏集合：先拉一次，拉不到也要保证这一首的状态是对的
                refreshIfStale(force = true)
                val after = _guids.value
                _guids.value = if (after != null) {
                    if (favorite) after + guid else after - guid
                } else {
                    if (favorite) setOf(guid) else emptySet()
                }
            }
            lastLoadedAt = System.currentTimeMillis()
        } else {
            // 失败可能是本地状态本身就过时（比如已在网页端收藏过）：重新对一次账
            refreshIfStale(force = true)
        }
        return err
    }
}

/**
 * 从飞牛音源地址里取出曲目 guid。
 *
 * NAS 歌曲的 `Song.data` 就是 `$baseUrl/track/stream?guid=<guid>`（见 FnApi.parseTrack），
 * 这里不额外给 Song 加字段，避免动到曲库缓存的序列化口径。
 * 本地歌曲（content:// 或文件路径）返回 null —— 收藏是 NAS 音乐库的能力，本地歌没有对应 guid。
 */
fun nasGuidOf(song: Song?): String? {
    val data = song?.data?.trim().orEmpty()
    if (!data.startsWith("http://") && !data.startsWith("https://")) return null
    val m = Regex("[?&]guid=([^&#]+)").find(data) ?: return null
    val raw = m.groupValues[1]
    return runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }
        .getOrDefault(raw)
        .takeIf { it.isNotBlank() }
}
