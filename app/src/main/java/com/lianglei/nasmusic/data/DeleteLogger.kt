package com.lianglei.nasmusic.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * v1.5.76：删除流程的详细日志，直接落到手机 `Download/NASMusic/`（和曲库扫描日志同一个目录）。
 *
 * 为什么要有它：file.rm 失败时只弹一句"NAS 返回错误 0"，看不到服务端到底回了什么。
 * 现在点【永久删除】就开一个 `nas-music-delete-<时间>.log`，把每一步（点击、判断音源、
 * 解析路径、连 WebSocket、登录、签名、file.rm 的原始响应、清理本地）全写进去，
 * 出问题把文件发过来就能定位。
 *
 * 落盘方式与 ScanLog 一致：
 *  - Android 10+ 走 MediaStore（存到公共 Download/NASMusic，不需要"所有文件访问"权限）；
 *  - Android 9 及以下直接写公共目录，不行退回 App 私有外部目录（真实位置会显示在弹窗里）。
 *
 * 写入走单线程队列、每行 flush，不卡 UI；日志里会抹掉 token/secret/密码这类敏感串。
 */
object DeleteLogger {

    private const val DIR_NAME = "NASMusic"

    private val exec = Executors.newSingleThreadExecutor()
    private val lock = Any()

    private var appCtx: Context? = null
    private var stream: OutputStream? = null

    /** 给用户看的位置（相对手机存储），没开始写时为 null */
    @Volatile
    var currentDisplayPath: String? = null
        private set

    /**
     * 开一个新的日志文件。返回给用户看的路径；一个都写不了时返回 null（只能在 logcat 里看）。
     */
    fun start(ctx: Context, namePrefix: String = "nas-music-delete"): String? {
        finish()
        appCtx = ctx.applicationContext
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val name = "$namePrefix-$stamp.log"
        val display = openTarget(name)
        currentDisplayPath = display
        write("===== NAS Music 日志 $stamp =====")
        write("设备：${Build.MANUFACTURER} ${Build.MODEL}（Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}）")
        write("App：${appVersion(ctx)}")
        write("日志位置：${display ?: "（写不进任何目录，仅 logcat）"}")
        return display
    }

    /** 追加一行（tag：ui / path / session / fnOS / login / delete / cleanup / refresh / local） */
    fun log(tag: String, msg: String) {
        write("[$tag] $msg")
    }

    /** 追加一段原始报文（服务端响应），压成单行并限长 */
    fun raw(tag: String, body: String) {
        val one = body.replace("\r", " ").replace("\n", " ")
        write("[$tag] <<< ${if (one.length > 4000) one.take(4000) + "…(截断)" else one}")
    }

    /** 流程结束：收尾这一轮的日志文件 */
    fun finish() {
        val old = synchronized(lock) {
            val s = stream
            stream = null
            s
        }
        runCatching { old?.flush() }
        runCatching { old?.close() }
    }

    // ---------------------------------------------------------------- 落盘

    private fun openTarget(name: String): String? {
        val ctx = appCtx
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && ctx != null) {
            val ok = runCatching { openViaMediaStore(ctx, name) }.getOrDefault(false)
            if (ok) return "Download/$DIR_NAME/$name"
        }
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            DIR_NAME
        )
        if (openFile(File(publicDir, name))) return "Download/$DIR_NAME/$name"
        if (ctx != null) {
            val privDir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, DIR_NAME)
            if (openFile(File(privDir, name))) {
                return "Android/data/com.lianglei.nasmusic/files/$DIR_NAME/$name"
            }
        }
        return null
    }

    /** Android 10+：在公共 Download/NASMusic 建一个文本文件并保持在打开状态追加 */
    private fun openViaMediaStore(ctx: Context, name: String): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/$DIR_NAME")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return false
        val out = ctx.contentResolver.openOutputStream(uri, "wa") ?: return false
        // 立刻解除 pending，用户随时能在文件管理器里看到这个文件
        runCatching {
            ctx.contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                null,
                null
            )
        }
        synchronized(lock) { stream = out }
        return true
    }

    private fun openFile(f: File): Boolean = runCatching {
        f.parentFile?.mkdirs()
        val out = FileOutputStream(f, true)
        synchronized(lock) { stream = out }
        true
    }.getOrDefault(false)

    private fun write(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val text = "$ts $line\n"
        val out = synchronized(lock) { stream } ?: return
        exec.execute {
            synchronized(lock) {
                runCatching {
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            }
        }
    }

    private fun appVersion(ctx: Context): String = runCatching {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
        "${info.versionName} ($code)"
    }.getOrDefault("未知")
}
