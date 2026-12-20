/*
 * 播放页「更多」面板里的「评论」字段：这首歌在 QQ 音乐的评论数。
 *
 * 匹配规则（按需求）：
 *  1. 同名 + 同艺术家 + 同专辑 的候选里，取评论最多的那一首；
 *  2. 没有同专辑的，降级成「同名 + 同艺术家」，同样取评论最多的；
 *  3. 还是找不到 → 认为这首歌没有评论。
 *
 * 不需要登录 QQ 音乐：评论数走网页端自己在用的
 * GlobalComment.GlobalCommentReadServer / GetCommentCount（uin 传空也回数据），
 * 找歌走 client_search_cp 公开搜索。所以设置里不加账号开关。
 */
package com.lianglei.nasmusic.data

import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** 一首歌在 QQ 音乐的评论数查询结果。 */
sealed interface QQCommentResult {
    /**
     * 找到了对应歌曲：[count] 为评论数（可能是 0：歌在库里但还没人评论），
     * [qqId] 是那首歌在 QQ 音乐的 songid，评论页要用它拉列表。
     */
    data class Found(val count: Int, val qqId: String) : QQCommentResult

    /** QQ 音乐里没有同名同艺术家的歌，按「无评论」处理。 */
    data object NotFound : QQCommentResult

    /** 网络 / 接口异常，查不到。 */
    data object Failed : QQCommentResult
}

/** 评论页里的一条评论（含楼中楼回复）。 */
data class QQComment(
    val id: String,
    val nick: String,
    val avatarUrl: String,
    val content: String,
    val likes: Int,
    val timeSeconds: Long,
    val replies: List<QQCommentReply>,
)

/** 楼中楼回复：谁回复了谁。 */
data class QQCommentReply(
    val nick: String,
    val replyToNick: String,
    val content: String,
)

/** 评论列表的一页。 */
data class QQCommentPage(
    val total: Int,
    val comments: List<QQComment>,
    val hasMore: Boolean,
)

object QQCommentCounter {

    private const val SEARCH_URL = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp"
    private const val COUNT_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"
    private const val COMMENT_URL = "https://c.y.qq.com/base/fcgi-bin/fcg_global_comment_h5.fcg"

    /** 一次最多查几首候选的评论数（批量接口一次请求就够）。 */
    private const val MAX_CANDIDATES = 8

    private const val OK_TTL_MS = 30L * 60 * 1000
    private const val MISS_TTL_MS = 10L * 60 * 1000
    private const val FAIL_TTL_MS = 60L * 1000

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
            .build()
    }

    private data class CacheEntry(val result: QQCommentResult, val at: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private val artistSeparator = Regex(
        "\\s*(?:/|、|,|，|&|＆|;|；|·|・|\\bfeat\\.?\\b|\\bft\\.?\\b)\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val whitespace = Regex("\\s+")
    private val htmlTag = Regex("<[^>]+>")
    /** QQ 评论里的表情码：[em]e400106[/em] */
    private val emCode = Regex("\\[em\\].*?\\[/em\\]")

    /** 查评论数。UI 里直接拿结果显示，别在外面再套 try/catch。 */
    suspend fun count(song: Song): QQCommentResult = withContext(Dispatchers.IO) {
        val title = song.title.trim()
        val artist = song.artist.trim()
        if (title.isEmpty() || artist.isEmpty()) return@withContext QQCommentResult.NotFound

        val key = cacheKey(title, artist, song.album)
        cache[key]?.let { entry ->
            val ttl = when (entry.result) {
                is QQCommentResult.Found -> OK_TTL_MS
                QQCommentResult.NotFound -> MISS_TTL_MS
                QQCommentResult.Failed -> FAIL_TTL_MS
            }
            if (System.currentTimeMillis() - entry.at < ttl) return@withContext entry.result
        }

        val result = try {
            query(title, artist, song.album)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            QQCommentResult.Failed
        }
        if (cache.size > 400) cache.clear()
        cache[key] = CacheEntry(result, System.currentTimeMillis())
        result
    }

    private fun query(title: String, artist: String, album: String): QQCommentResult {
        val candidates = search(title, artist)
        if (candidates.isEmpty()) return QQCommentResult.NotFound

        val titleKey = titleKey(title)
        val artistKey = artistKey(listOf(artist))
        val albumKey = titleKey(album)

        fun hits(candidate: Candidate, sameAlbum: Boolean): Boolean {
            if (titleKey(candidate.title) != titleKey) return false
            if (artistKey(candidate.artists) != artistKey) return false
            if (!sameAlbum) return true
            return albumKey.isNotEmpty() && titleKey(candidate.album) == albumKey
        }

        val strict = candidates.filter { hits(it, sameAlbum = true) }
        val picked = strict.ifEmpty { candidates.filter { hits(it, sameAlbum = false) } }
        if (picked.isEmpty()) return QQCommentResult.NotFound

        val ids = picked.map { it.id }.distinct().take(MAX_CANDIDATES)
        val counts = fetchCounts(ids)
        if (counts.isEmpty()) return QQCommentResult.Failed
        val best = counts.entries.maxByOrNull { it.value }!!
        return QQCommentResult.Found(best.value, best.key)
    }

    /**
     * 拉一页评论（cmd=8 = 最新评论）。
     * 失败直接抛异常，由调用方转成「加载失败，点一下重试」。
     */
    suspend fun comments(qqId: String, page: Int, pageSize: Int = 30): QQCommentPage =
        withContext(Dispatchers.IO) {
            val text = getText(
                COMMENT_URL,
                linkedMapOf(
                    "g_tk" to "5381",
                    "format" to "json",
                    "biztype" to "1",
                    "topid" to qqId,
                    "cmd" to "8",
                    "pagenum" to page.toString(),
                    "pagesize" to pageSize.toString(),
                ),
            )
            val root = JSONObject(text)
            if (root.optInt("code", -1) != 0) error("QQ 评论列表 code=${root.optInt("code", -1)}")
            val node = root.optJSONObject("comment")
                ?: return@withContext QQCommentPage(0, emptyList(), false)
            val total = node.optInt("commenttotal", 0)
            val list = node.optJSONArray("commentlist") ?: JSONArray()
            val out = ArrayList<QQComment>(list.length())
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val content = clean(item.optString("rootcommentcontent"))
                if (content.isEmpty()) continue
                val replies = ArrayList<QQCommentReply>(2)
                val replyArray = item.optJSONArray("middlecommentcontent")
                if (replyArray != null) {
                    for (j in 0 until replyArray.length()) {
                        val r = replyArray.optJSONObject(j) ?: continue
                        val replyText = clean(r.optString("subcommentcontent"))
                        if (replyText.isEmpty()) continue
                        replies.add(
                            QQCommentReply(
                                nick = clean(r.optString("replynick")),
                                replyToNick = clean(r.optString("replyednick")),
                                content = replyText,
                            ),
                        )
                    }
                }
                out.add(
                    QQComment(
                        id = item.optString("commentid"),
                        nick = clean(item.optString("nick")).ifEmpty { "QQ 音乐用户" },
                        avatarUrl = https(item.optString("avatarurl")),
                        content = content,
                        likes = item.optInt("praisenum", 0),
                        timeSeconds = item.optLong("time", 0L),
                        replies = replies,
                    ),
                )
            }
            // QQ 的 commenttotal 是主楼总数，比 GetCommentCount 的口径小；分页以它为准
            val hasMore = list.length() >= pageSize && (page + 1) * pageSize < total
            QQCommentPage(total = total, comments = out, hasMore = hasMore)
        }

    /** 头像 URL 都是 http://thirdqq.qlogo.cn，明文会被拦，统一升成 https。 */
    private fun https(url: String): String = when {
        url.startsWith("http://") -> "https://" + url.removePrefix("http://")
        else -> url
    }

    /** 评论正文：去掉 [em]…[/em] 表情码、HTML 高亮标签，首尾空白清掉。 */
    private fun clean(raw: String): String = decode(raw)
        .replace(emCode, "")
        .trim()

    private data class Candidate(
        val id: String,
        val title: String,
        val artists: List<String>,
        val album: String,
    )

    private fun search(title: String, artist: String): List<Candidate> {
        val text = getText(
            SEARCH_URL,
            linkedMapOf(
                "w" to "$title $artist".trim(),
                "format" to "json",
                "p" to "1",
                "n" to "20",
                "cr" to "1",
                "g_tk" to "5381",
            ),
        )
        val root = JSONObject(text)
        if (root.optInt("code", -1) != 0) return emptyList()
        val list = root.optJSONObject("data")
            ?.optJSONObject("song")
            ?.optJSONArray("list")
            ?: return emptyList()

        val out = ArrayList<Candidate>(list.length())
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val id = item.optString("songid").trim()
            val name = decode(item.optString("songname")).trim()
            if (id.isEmpty() || name.isEmpty()) continue
            val singers = ArrayList<String>(2)
            val singerArray = item.optJSONArray("singer")
            if (singerArray != null) {
                for (j in 0 until singerArray.length()) {
                    val singer = decode(singerArray.optJSONObject(j)?.optString("name").orEmpty()).trim()
                    if (singer.isNotEmpty()) singers.add(singer)
                }
            }
            out.add(
                Candidate(
                    id = id,
                    title = name,
                    artists = singers,
                    album = decode(item.optString("albumname")).trim(),
                ),
            )
        }
        return out
    }

    /** 批量取评论数，一次请求查完所有候选；返回 biz_id -> 评论数。 */
    private fun fetchCounts(ids: List<String>): Map<String, Int> {
        if (ids.isEmpty()) return emptyMap()
        val requestList = JSONArray()
        ids.forEach { id ->
            requestList.put(
                JSONObject()
                    .put("biz_type", 1)
                    .put("biz_id", id)
                    .put("biz_sub_type", 0),
            )
        }
        val payload = JSONObject()
            .put("comm", JSONObject().put("ct", 24).put("cv", 0))
            .put(
                "req",
                JSONObject()
                    .put("method", "GetCommentCount")
                    .put("module", "GlobalComment.GlobalCommentReadServer")
                    .put(
                        "param",
                        JSONObject()
                            .put("uin", "")
                            .put("request_list", requestList),
                    ),
            )

        val root = JSONObject(postJson(COUNT_URL, payload.toString()))
        if (root.optInt("code", -1) != 0) return emptyMap()
        val responseList = root.optJSONObject("req")
            ?.optJSONObject("data")
            ?.optJSONArray("response_list")
            ?: return emptyMap()

        val out = HashMap<String, Int>(responseList.length())
        for (i in 0 until responseList.length()) {
            val item = responseList.optJSONObject(i) ?: continue
            val id = item.optString("biz_id")
            if (id.isNotEmpty()) out[id] = item.optInt("count", 0)
        }
        return out
    }

    private fun getText(url: String, query: Map<String, String>): String {
        val target = url.toHttpUrl().newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val request = Request.Builder()
            .url(target)
            .header("Referer", "https://y.qq.com/")
            .header("User-Agent", UA)
            .header("Accept", "application/json, text/plain, */*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("QQ 搜索 HTTP ${response.code}")
            return response.body?.string().orEmpty()
        }
    }

    private fun postJson(url: String, body: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Referer", "https://y.qq.com/")
            .header("User-Agent", UA)
            .header("Content-Type", "application/json")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("QQ 评论 HTTP ${response.code}")
            return response.body?.string().orEmpty()
        }
    }

    private fun cacheKey(title: String, artist: String, album: String): String =
        titleKey(title) + "|" + artistKey(listOf(artist)) + "|" + titleKey(album)

    /** 标题 / 专辑比较用的键：全半角归一、小写、去掉所有空白，保留括号和标点。 */
    private fun titleKey(value: String): String = normalize(value).replace(whitespace, "")

    /** 艺术家比较用的键：按 / 、 , & ; · 和 feat. 劈开，各自归一后排序拼起来。 */
    private fun artistKey(values: List<String>): String = values
        .flatMap { artistSeparator.split(it) }
        .map { normalize(it).replace(whitespace, "") }
        .filter { it.isNotEmpty() }
        .sorted()
        .joinToString("/")

    private fun normalize(value: String): String = Normalizer
        .normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .replace('（', '(')
        .replace('）', ')')
        .trim()

    /** QQ 接口里偶尔带 <em> 高亮和 HTML 实体，这里清干净。 */
    private fun decode(value: String): String = value
        .replace(htmlTag, "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
}
