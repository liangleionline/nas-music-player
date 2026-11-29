// SPDX-License-Identifier: GPL-3.0-only
// 在线歌词匹配桥接层：三源协调器 + 指纹磁盘缓存 + RawLyrics 转本项目 LrcLine。
package com.lianglei.nasmusic.lyrics

import android.content.Context
import com.lianglei.nasmusic.data.Song
import com.lianglei.nasmusic.ui.screens.LrcLine
import com.lianglei.nasmusic.ui.screens.LrcWord
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 在线匹配结果：lines 已是本项目歌词模型，sourceKey 用于左下角来源标签 */
data class OnlineMatch(val lines: List<LrcLine>, val sourceKey: String)

object OnlineLyricsMatcher {
    private const val PROTOCOL_VERSION = "nas-lyrics-3"
    private const val NEGATIVE_CACHE_TTL_MS = 5 * 60 * 1000L

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(1200, TimeUnit.MILLISECONDS)
            .readTimeout(1800, TimeUnit.MILLISECONDS)
            .build()
    }

    private val coordinator: LyricsMatchCoordinator by lazy {
        LyricsMatchCoordinator(DefaultLyricsSources.create(client))
    }

    /**
     * 匹配一首歌的在线歌词。命中成功缓存直接返回；未找到写 5 分钟负缓存；
     * 网络/解析失败不写缓存，返回 null 让上层回退本地歌词。
     */
    suspend fun match(context: Context, song: Song): OnlineMatch? {
        val fp = fingerprint(song)
        readCache(context, fp)?.let { cached ->
            if (cached.lines.isEmpty()) return null // 负缓存：近期已确认无匹配
            return OnlineMatch(cached.lines, cached.sourceKey)
        }

        val request = LyricsMatchRequest(
            localId = song.id.toString(),
            title = song.title,
            artists = listOf(song.artist).filter { it.isNotBlank() },
            album = song.album.takeIf { it.isNotBlank() },
            durationMs = song.duration.takeIf { it > 0 },
        )
        return when (val result = coordinator.match(request)) {
            is LyricsMatchResult.Found -> {
                val matched = result.lyrics
                val lines = matched.lyrics.toLrcLines()
                if (lines.isEmpty()) {
                    writeNegative(context, fp)
                    null
                } else {
                    val sourceKey = sourceKeyOf(matched.source)
                    writeSuccess(context, fp, lines, sourceKey)
                    OnlineMatch(lines, sourceKey)
                }
            }
            LyricsMatchResult.NotFound -> {
                writeNegative(context, fp)
                null
            }
            LyricsMatchResult.NetworkFailure,
            LyricsMatchResult.InvalidResponse,
            -> null
        }
    }

    /**
     * 强制走网络并行获取所有可用在线来源（网易/QQ/酷狗），每个来源返回最佳一条。
     * 供播放页来源选择弹窗懒加载；不读/不写单源磁盘缓存（缓存只存全局最佳，无法覆盖其他来源）。
     */
    suspend fun matchAll(context: Context, song: Song): List<OnlineMatch> {
        val request = LyricsMatchRequest(
            localId = song.id.toString(),
            title = song.title,
            artists = listOf(song.artist).filter { it.isNotBlank() },
            album = song.album.takeIf { it.isNotBlank() },
            durationMs = song.duration.takeIf { it > 0 },
        )
        val fp = fingerprint(song)
        return coordinator.matchAll(request).mapNotNull { matched ->
            val lines = matched.lyrics.toLrcLines()
            if (lines.isEmpty()) {
                null
            } else {
                val key = sourceKeyOf(matched.source)
                // 弹窗懒加载拿到的各源结果顺带落盘，下次用户手动选到该源时可直接命中按源缓存
                writeSourceCache(context, fp, key, lines)
                OnlineMatch(lines, key)
            }
        }
    }

    /**
     * 按指定在线来源（netease/qq/kugou）取歌词：优先读该源的独立磁盘缓存（命中不联网），
     * 未命中则并行抓取三源并取目标源，成功后落盘该源缓存。供"用户上次手动选择的在线源"恢复使用。
     */
    suspend fun matchSource(context: Context, song: Song, sourceKey: String): OnlineMatch? {
        val fp = fingerprint(song)
        readSourceCache(context, fp, sourceKey)?.let { cached ->
            if (cached.lines.isNotEmpty()) return OnlineMatch(cached.lines, sourceKey)
        }
        // 按源缓存未命中时，若自动匹配的全局最佳缓存恰好就是用户指定来源，直接复用，避免强制三源联网
        readCache(context, fp)?.let { cached ->
            if (cached.lines.isNotEmpty() && cached.sourceKey == sourceKey) {
                return OnlineMatch(cached.lines, sourceKey)
            }
        }
        return matchAll(context, song).firstOrNull { it.sourceKey == sourceKey }
    }

    /**
     * 把用户手动选定的在线源歌词立即写入该源独立缓存（非 suspend，调用方应放在 IO 线程）。
     * 这样下次播放同一首歌时 [matchSource] 可直接命中缓存、不再联网。
     */
    fun saveSourceCache(context: Context, song: Song, sourceKey: String, lines: List<LrcLine>) {
        writeSourceCache(context, fingerprint(song), sourceKey, lines)
    }

    private fun sourceKeyOf(source: LyricsSourceId): String = when (source) {
        LyricsSourceId.Netease -> "netease"
        LyricsSourceId.QqMusic -> "qq"
        LyricsSourceId.Kugou -> "kugou"
    }

    /** RawLyrics → 本项目 LrcLine：主歌词（含逐字）+ 翻译行（同时间、无逐字） */
    private fun RawLyrics.toLrcLines(): List<LrcLine> {
        val out = ArrayList<LrcLine>()
        lines.forEach { line ->
            val main = line.text.trim()
            if (main.isNotEmpty()) {
                val words = line.words.mapNotNull { w ->
                    val t = w.text.trim()
                    if (t.isNotEmpty() && w.endMs > w.startMs) {
                        LrcWord(w.startMs, w.endMs, t)
                    } else {
                        null
                    }
                }
                out.add(LrcLine(line.startMs.coerceAtLeast(0), main, words))
            }
            val trans = line.translation?.trim()
            if (!trans.isNullOrEmpty() && trans != main) {
                out.add(LrcLine(line.startMs.coerceAtLeast(0), trans))
            }
        }
        return out.sortedBy { it.time }
    }

    /** 对外暴露歌曲指纹（供来源选择持久化做 key，与在线缓存同一套口径）。 */
    fun songFingerprint(song: Song): String = fingerprint(song)

    private fun fingerprint(song: Song): String {
        val value = listOf(
            song.id.toString(),
            LyricsCandidateScorer.normalize(song.title),
            LyricsCandidateScorer.normalize(song.artist),
            LyricsCandidateScorer.normalize(song.album),
            song.duration.toString(),
            PROTOCOL_VERSION,
        ).joinToString("\u0000")
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // v1.5.45：在线歌词缓存改放 filesDir（持久私有目录）。旧版放 cacheDir，系统存储紧张或手机管家
    // 清理缓存时可能被回收，导致冷启动后同一首歌又要重新联网匹配；filesDir 不会被系统缓存清理回收。
    @Volatile
    private var legacyCacheMigrated = false

    private fun cacheDir(context: Context): File {
        val dir = File(context.filesDir, "lyrics_online")
        if (!dir.exists()) dir.mkdirs()
        if (!legacyCacheMigrated) {
            synchronized(this) {
                if (!legacyCacheMigrated) {
                    runCatching { migrateLegacyCache(context, dir) }
                    legacyCacheMigrated = true
                }
            }
        }
        return dir
    }

    /** 一次性把旧 cacheDir/lyrics_online 的 JSON 缓存复制到 filesDir，升级后保留已有歌词、不全部重匹配。 */
    private fun migrateLegacyCache(context: Context, target: File) {
        val legacy = File(context.cacheDir, "lyrics_online")
        if (!legacy.exists() || !legacy.isDirectory) return
        legacy.listFiles()?.forEach { f ->
            if (f.isFile && f.extension.equals("json", ignoreCase = true)) {
                val dst = File(target, f.name)
                if (!dst.exists()) runCatching { f.copyTo(dst, overwrite = false) }
            }
        }
    }

    private data class Cached(val lines: List<LrcLine>, val sourceKey: String)

    private fun readCache(context: Context, fp: String): Cached? {
        return try {
        val file = File(cacheDir(context), "$fp.json")
        if (!file.exists()) return null
        val json = JSONObject(file.readText())
        if (json.optString("fp") != fp) return null
        if (json.optLong("expires", 0L) <= System.currentTimeMillis()) return null
        val sourceKey = json.optString("source", "")
        val arr = json.optJSONArray("lines") ?: JSONArray()
        val lines = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("text")
                if (text.isBlank()) continue
                val wordsArr = o.optJSONArray("words")
                val words = if (wordsArr != null) {
                    buildList {
                        for (j in 0 until wordsArr.length()) {
                            val w = wordsArr.optJSONObject(j) ?: continue
                            val wt = w.optString("t")
                            if (wt.isNotBlank()) {
                                add(LrcWord(w.optLong("s"), w.optLong("e"), wt))
                            }
                        }
                    }
                } else {
                    emptyList()
                }
                add(LrcLine(o.optLong("t"), text, words))
            }
        }
        Cached(lines, sourceKey)
        } catch (_: Exception) {
            null
        }
    }

    private fun writeSuccess(context: Context, fp: String, lines: List<LrcLine>, sourceKey: String) {
        try {
            val arr = JSONArray()
            lines.forEach { line ->
                val o = JSONObject()
                    .put("t", line.time)
                    .put("text", line.text)
                if (line.words.isNotEmpty()) {
                    val wa = JSONArray()
                    line.words.forEach { w ->
                        wa.put(JSONObject().put("s", w.startMs).put("e", w.endMs).put("t", w.text))
                    }
                    o.put("words", wa)
                }
                arr.put(o)
            }
            val json = JSONObject()
                .put("fp", fp)
                .put("expires", Long.MAX_VALUE)
                .put("source", sourceKey)
                .put("lines", arr)
            File(cacheDir(context), "$fp.json").writeText(json.toString())
        } catch (_: Exception) {
            // 缓存写失败不影响本次歌词展示
        }
    }

    private fun writeNegative(context: Context, fp: String) {
        try {
            val json = JSONObject()
                .put("fp", fp)
                .put("expires", System.currentTimeMillis() + NEGATIVE_CACHE_TTL_MS)
                .put("source", "")
                .put("lines", JSONArray())
            File(cacheDir(context), "$fp.json").writeText(json.toString())
        } catch (_: Exception) {
        }
    }

    /** 按来源独立缓存文件：$fp-$sourceKey.json（用户手动选择的在线源可单独命中，不被全局最佳覆盖）。 */
    private fun sourceCacheFile(context: Context, fp: String, sourceKey: String): File =
        File(cacheDir(context), "$fp-$sourceKey.json")

    private fun readSourceCache(context: Context, fp: String, sourceKey: String): Cached? {
        return try {
            val file = sourceCacheFile(context, fp, sourceKey)
            if (!file.exists()) return null
            val json = JSONObject(file.readText())
            if (json.optString("fp") != fp) return null
            if (json.optString("source", "") != sourceKey) return null
            if (json.optLong("expires", 0L) <= System.currentTimeMillis()) return null
            val arr = json.optJSONArray("lines") ?: JSONArray()
            val lines = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val text = o.optString("text")
                    if (text.isBlank()) continue
                    val wordsArr = o.optJSONArray("words")
                    val words = if (wordsArr != null) {
                        buildList {
                            for (j in 0 until wordsArr.length()) {
                                val w = wordsArr.optJSONObject(j) ?: continue
                                val wt = w.optString("t")
                                if (wt.isNotBlank()) {
                                    add(LrcWord(w.optLong("s"), w.optLong("e"), wt))
                                }
                            }
                        }
                    } else {
                        emptyList()
                    }
                    add(LrcLine(o.optLong("t"), text, words))
                }
            }
            Cached(lines, sourceKey)
        } catch (_: Exception) {
            null
        }
    }

    private fun writeSourceCache(context: Context, fp: String, sourceKey: String, lines: List<LrcLine>) {
        try {
            val arr = JSONArray()
            lines.forEach { line ->
                val o = JSONObject().put("t", line.time).put("text", line.text)
                if (line.words.isNotEmpty()) {
                    val wa = JSONArray()
                    line.words.forEach { w ->
                        wa.put(JSONObject().put("s", w.startMs).put("e", w.endMs).put("t", w.text))
                    }
                    o.put("words", wa)
                }
                arr.put(o)
            }
            val json = JSONObject()
                .put("fp", fp)
                .put("expires", Long.MAX_VALUE)
                .put("source", sourceKey)
                .put("lines", arr)
            sourceCacheFile(context, fp, sourceKey).writeText(json.toString())
        } catch (_: Exception) {
            // 按源缓存写失败不影响本次歌词展示
        }
    }
}
