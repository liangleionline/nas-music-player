package com.lianglei.nasmusic.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 歌词上屏时序诊断日志（v1.5.48 引入，v1.5.49 起默认关闭）。
 *
 * 实时追加写到 Download/NASMusic/nas-music-lyrics-<启动时间>.log（Android 10+ 走 MediaStore，
 * 无需存储权限；低版本写公共 Download，失败退回应用专属目录）。只记录歌词加载/上屏时序、
 * 来源、耗时与异常，不写任何 token / 凭据。用户复现“先转圈、内嵌没先上屏”后，把最新一个
 * 日志文件回传即可定位是哪一步挡住了内嵌歌词上屏。
 *
 * 平时保持 [ENABLED] = false（init/d 直接返回，不建文件、不写 logcat）；需要再次排查歌词
 * 上屏顺序时，把 [ENABLED] 改为 true 重新编译安装即可，无需改动各调用点。
 */
object LyricsDebugLog {
    private const val TAG = "LyricsDebug"
    private const val DIR = "NASMusic"
    private const val PREFIX = "nas-music-lyrics-"

    /** 诊断日志总开关：false=完全关闭（默认，v1.5.49）；true=实时写 Download/NASMusic。 */
    private const val ENABLED = false

    @Volatile private var appContext: Context? = null
    @Volatile private var uri: Uri? = null
    @Volatile private var legacyFile: File? = null
    @Volatile private var started = false
    private val lock = Any()
    private val wall = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val bootAt = System.currentTimeMillis()

    fun init(ctx: Context) {
        if (!ENABLED) return
        if (started) return
        synchronized(lock) {
            if (started) return
            appContext = ctx.applicationContext
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val name = PREFIX + stamp + ".log"
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/$DIR")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val inserted = appContext!!.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    uri = inserted
                    if (inserted != null) {
                        appContext!!.contentResolver.openOutputStream(inserted)?.use { os ->
                            os.write(header(name).toByteArray())
                            os.flush()
                        }
                        val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                        appContext!!.contentResolver.update(inserted, done, null, null)
                    } else {
                        legacyFile = fallbackFile(name)
                    }
                } else {
                    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DIR)
                    if (dir.exists() || dir.mkdirs()) {
                        legacyFile = File(dir, name)
                        legacyFile?.writeText(header(name))
                    } else {
                        legacyFile = fallbackFile(name)
                    }
                }
                started = true
                d("INIT", "日志文件已创建: $name  mediaUri=$uri  legacy=$legacyFile")
            } catch (t: Throwable) {
                // 诊断日志绝不能影响播放；失败时仅输出 logcat
                Log.w(TAG, "init failed", t)
                started = true
            }
        }
    }

    private fun header(name: String): String = buildString {
        append("# NAS Music 歌词上屏时序诊断日志\n")
        append("# 文件: ").append(name).append('\n')
        append("# 时间: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
        append("# 设备: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append("  Android ").append(Build.VERSION.SDK_INT).append('\n')
        append("# 版本: ").append(com.lianglei.nasmusic.BuildConfig.VERSION_NAME)
            .append(" (").append(com.lianglei.nasmusic.BuildConfig.VERSION_CODE).append(")\n")
        append("# 说明: 复现“先转圈、内嵌未先上屏”后把本文件发给开发者；不含 token。\n")
        append("# ----------------------------------------------------\n")
    }

    private fun fallbackFile(name: String): File? {
        return try {
            val ctx = appContext ?: return null
            val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "logs").apply { mkdirs() }
            File(dir, name)
        } catch (_: Throwable) {
            null
        }
    }

    fun d(tag: String, msg: String) {
        if (!ENABLED) return
        val line = "${wall.format(Date())} +${System.currentTimeMillis() - bootAt}ms [$tag] $msg"
        Log.i(TAG, line)
        val ctx = appContext ?: return
        synchronized(lock) {
            try {
                val u = uri
                if (u != null) {
                    ctx.contentResolver.openOutputStream(u, "wa")?.use { os ->
                        os.write((line + "\n").toByteArray())
                        os.flush()
                    }
                } else {
                    legacyFile?.appendText(line + "\n")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "write failed: ${t.message}")
            }
        }
    }
}
