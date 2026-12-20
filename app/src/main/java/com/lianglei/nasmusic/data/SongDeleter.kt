package com.lianglei.nasmusic.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.lianglei.nasmusic.player.CacheManager
import com.lianglei.nasmusic.player.PlayerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * v1.5.74：歌曲删除（NAS 走 fnOS 的 file.rm 进回收站；本地音源走 MediaStore/File）。
 *
 * 这里放"跟 UI 无关"的部分：路径解析、会话封装、删完之后的本地数据清理。
 * 弹窗流程在 ui/screens/SongDeleteSection.kt 里。
 */
object SongDeleter {

    /** 是否 NAS 上的歌（飞牛流地址；本地歌 data 是文件路径） */
    fun isNasSong(song: Song): Boolean =
        song.data.startsWith("http://") || song.data.startsWith("https://") || song.nasPath.isNotEmpty()

    /**
     * 取 fnOS 要的删除路径：`vol1/1000/Resources/Media/Music/xxx.mp3`（不带前导斜杠）。
     *
     * 只认真正落在存储卷上的绝对路径。老缓存里没有 nasPath、或者服务端只给了相对路径
     * （`1.中文/xxx.mp3`）时返回 null——**宁可不删，也不能删错文件**：file.rm 是不可逆操作，
     * 传错路径会把别人删除掉。
     */
    fun nasDeletePath(song: Song): String? {
        val p = song.nasPath.trim().trimStart('/')
        if (p.isEmpty()) return null
        val segs = p.split('/').filter { it.isNotEmpty() }
        // 形如 volX/{uid}/... 才算存储卷上的绝对路径（至少三段）
        if (segs.size < 3) return null
        if (!segs[0].startsWith("vol") || !segs[1].all { it.isDigit() }) return null
        return segs.joinToString("/")
    }

    /** 本地音源是否需要我们自己的确认框（Android 10 起系统自己会弹，不用我们插一手） */
    fun localNeedsOwnConfirm(): Boolean = Build.VERSION.SDK_INT < 29

    /** 本地歌曲的 MediaStore uri（用于 createDeleteRequest / delete） */
    fun localUri(song: Song): Uri = song.mediaUri

    // ------------------------------------------------------------ NAS 会话（阻塞调用都在 IO 线程）

    /**
     * 取真实删除路径；缓存里没有（1.5.73 及以前的老缓存）就去服务器现查一次。
     * 查到后回填曲库缓存，后面再删别的歌就不用再查了。
     */
    suspend fun resolveNasPath(song: Song): String? {
        nasDeletePath(song)?.let {
            return it
        }
        val all = withContext(Dispatchers.IO) {
            runCatching { FnApi.fetchAllTracks() }.getOrNull()?.songs ?: return@withContext null
        } ?: run {
            return null
        }
        val hit = all.firstOrNull { it.id == song.id }
            // 同 id 命中不了时按标签找，但要求"唯一命中"——重名歌曲多首时不猜，宁可不删
            ?: all.filter {
                it.title == song.title && it.artist == song.artist && it.album == song.album
            }.singleOrNull()
            ?: all.filter { it.title == song.title && it.artist == song.artist }.singleOrNull()
            ?: run {
                return null
            }
        val path = nasDeletePath(hit) ?: run {
            return null
        }
        runCatching { SourceManager.updateNasPath(song.id, path) }
        return path
    }

    suspend fun openSession(): Pair<FnOsClient?, String?> = withContext(Dispatchers.IO) {
        val wsUrl = FnApi.systemWsUrl()
        if (wsUrl.isEmpty()) {
            return@withContext null to "当前没有可用的 NAS 地址"
        }
        val client = FnOsClient.open(wsUrl, NasAccountStore.deviceId())
        val err = client.connect()
        if (err != null) {
            runCatching { client.close() }
            null to friendlyConnectError(err)
        } else {
            client to null
        }
    }

    suspend fun login(client: FnOsClient, user: String, pwd: String): FnOsClient.LoginOutcome =
        withContext(Dispatchers.IO) {
            client.login(user, pwd)
        }

    suspend fun verifyTwoFactor(
        client: FnOsClient,
        code: String,
        accessToken: String
    ): FnOsClient.LoginOutcome = withContext(Dispatchers.IO) {
        client.verifyTwoFactor(code, accessToken)
    }

    suspend fun removeToTrash(client: FnOsClient, path: String): FnOsClient.DeleteOutcome =
        withContext(Dispatchers.IO) {
            client.removeToTrash(path)
        }

    private fun friendlyConnectError(raw: String): String = when {
        raw.contains("timeout", true) || raw.contains("超时") ->
            "连接飞牛系统超时：NAS 的 5666 端口没通，或手机不在同一网段"
        raw.contains("refused", true) || raw.contains("Failed to connect", true) ->
            "连不上飞牛系统：5666 端口没有开放（或反向代理只转发了音乐接口）"
        raw.contains("SSL", true) || raw.contains("certificate", true) ->
            "飞牛系统的 HTTPS 证书不被信任，删除功能暂不可用"
        else -> "连不上飞牛系统：$raw"
    }

    // ------------------------------------------------------------ 删完之后的本地清理

    /**
     * 把这首歌从 App 里彻底抹掉（不联网）：
     * 曲库列表/磁盘缓存、播放队列、音频缓存、内嵌歌词缓存、在线歌词缓存。
     */
    @androidx.media3.common.util.UnstableApi
    fun cleanupAfterDelete(ctx: Context, song: Song) {
        // 1) 曲库缓存（列表 + filesDir/feiniu_cache.json + 歌单内存缓存）
        runCatching { SourceManager.removeSong(song.id) }
        // 2) 播放队列（含存档，避免下次启动又把它恢复回来）
        runCatching { PlayerManager.removeSongFromQueue(song.id) }
        // 3) 音频缓存：SimpleCache 的 key 就是播放 URL（NAS）或 content:// uri（本地）
        val cache = runCatching { CacheManager.cache(ctx) }.getOrNull()
        if (cache != null) {
            runCatching { cache.removeResource(song.data) }
            runCatching { cache.removeResource(song.mediaUri.toString()) }
        } else {
        }
        // 4) 歌词缓存
        runCatching { deleteLyricsCache(ctx, song) }
        // 5) 标记曲库需要重拉一次（下次切后台才真正去 NAS 拉，平时切后台不拉）
        runCatching { LibraryAutoRefresh.markLibraryDirty() }
    }

    /** 内嵌歌词 + 在线歌词的磁盘缓存一起删（文件名规则和播放页/匹配器保持一致） */
    private fun deleteLyricsCache(ctx: Context, song: Song) {
        // 内嵌：PlayerScreen.lyricCacheName() 的同一套算法（id + "_" + data 的 hashCode）
        val name = java.lang.Long.toHexString((song.id.toString() + "_" + song.data).hashCode().toLong())
        runCatching { File(ctx.filesDir, "lyrics_embedded/$name.txt").delete() }
        runCatching { File(ctx.cacheDir, "lyrics/$name.txt").delete() }
        // 在线：$fp.json / $fp-$source.json
        runCatching {
            val fp = com.lianglei.nasmusic.lyrics.OnlineLyricsMatcher.songFingerprint(song)
            val dir = File(ctx.filesDir, "lyrics_online")
            dir.listFiles()?.forEach { f ->
                if (f.name == "$fp.json" || f.name.startsWith("$fp-")) runCatching { f.delete() }
            }
            val legacy = File(ctx.cacheDir, "lyrics_online")
            legacy.listFiles()?.forEach { f ->
                if (f.name == "$fp.json" || f.name.startsWith("$fp-")) runCatching { f.delete() }
            }
        }
    }

    /** 本地歌曲：我们自己删（Android 9 及以下走这里；Android 10+ 由系统确认框删完再回到这里做清理） */
    fun deleteLocalDirect(ctx: Context, song: Song): Boolean {
        val uri = song.mediaUri
        runCatching { ctx.contentResolver.delete(uri, null, null) }
        // MediaStore 删不掉（没有 WRITE 权限 / 索引已失效）时直接删文件（App 有 MANAGE_EXTERNAL_STORAGE）
        if (song.data.isNotEmpty() && !song.data.startsWith("content://")) {
            val ok = runCatching { File(song.data).delete() }.getOrDefault(false)
        }
        // 判断是否真的没了：MediaStore 查不到即为成功
        val gone = runCatching {
            ctx.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media._ID), null, null, null)?.use { c ->
                !c.moveToFirst()
            } ?: true
        }.getOrDefault(true)
        return gone
    }
}
