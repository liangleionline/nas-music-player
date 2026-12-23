package com.lianglei.nasmusic.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.media3.common.util.UnstableApi
import com.lianglei.nasmusic.data.FnApi
import com.lianglei.nasmusic.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 分享歌曲文件本体（v1.6.7-ui25）：
 * - 本地歌曲：直接分享 MediaStore 的 content Uri；
 * - NAS 歌曲：优先从播放缓存（SimpleCache 分片）拼回完整文件；
 *   没缓存完整则带飞牛登录态把整首下载到 cacheDir/share 再分享。
 * 分享文件放在 cacheDir/share/，经已有 FileProvider 授权给接收方。
 */
object SongShare {

    suspend fun share(ctx: Context, song: Song, onDownloading: () -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val uri: Uri = if (!song.data.startsWith("http")) {
                song.mediaUri
            } else {
                val file = prepareNasFile(ctx, song, onDownloading) ?: return@runCatching false
                FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
            }
            val mime = mimeOf(song)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TITLE, song.title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            withContext(Dispatchers.Main) {
                ctx.startActivity(Intent.createChooser(intent, "分享歌曲"))
            }
            true
        }.getOrDefault(false)
    }

    private fun mimeOf(song: Song): String = when (song.format.lowercase()) {
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "m4a", "aac" -> "audio/mp4"
        "wav" -> "audio/wav"
        "ogg" -> "audio/ogg"
        "ape" -> "audio/x-ape"
        "dsf", "dff" -> "audio/x-dsd"
        else -> "audio/*"
    }

    private fun shareFile(ctx: Context, song: Song): File {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val ext = song.format.lowercase().ifEmpty { "mp3" }
        val safe = song.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifEmpty { "song" }
        return File(dir, "$safe.$ext")
    }

    @OptIn(UnstableApi::class)
    private fun prepareNasFile(ctx: Context, song: Song, onDownloading: () -> Unit): File? {
        val out = shareFile(ctx, song)
        if (song.fileSize > 0 && out.exists() && out.length() == song.fileSize) return out
        // 1) 从播放缓存拼：key 是默认的流 URL，分片按 position 排序拼接
        val assembled = runCatching {
            val cache = CacheManager.cache(ctx)
            val spans = cache.getCachedSpans(song.data)
                .filter { it.isCached && it.file != null }
                .sortedBy { it.position }
            var expect = 0L
            for (span in spans) {
                if (span.position > expect) return@runCatching false
                expect = maxOf(expect, span.position + span.length)
            }
            if (song.fileSize > 0 && expect < song.fileSize) return@runCatching false
            if (spans.isEmpty()) return@runCatching false
            out.outputStream().use { os ->
                var written = 0L
                for (span in spans) {
                    val skip = written - span.position
                    if (skip >= span.length) continue
                    span.file!!.inputStream().use { input ->
                        if (skip > 0) input.skip(skip)
                        val buf = ByteArray(64 * 1024)
                        var remain = span.length - maxOf(skip, 0L)
                        while (remain > 0) {
                            val n = input.read(buf, 0, minOf(buf.size.toLong(), remain).toInt())
                            if (n <= 0) break
                            os.write(buf, 0, n); remain -= n; written += n
                        }
                    }
                }
            }
            song.fileSize <= 0 || out.length() == song.fileSize
        }.getOrDefault(false)
        if (assembled) return out
        // 2) 没缓存完整：带登录态下载整首
        onDownloading()
        return runCatching {
            val conn = URL(song.data).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "NasMusic/0.5")
            if (FnApi.token.isNotEmpty()) conn.setRequestProperty("Authorization", FnApi.token)
            conn.inputStream.use { input ->
                out.outputStream().use { os -> input.copyTo(os, 64 * 1024) }
            }
            if (out.length() > 0) out else null
        }.getOrNull()
    }
}
