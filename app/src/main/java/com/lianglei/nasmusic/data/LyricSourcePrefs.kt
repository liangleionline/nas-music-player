package com.lianglei.nasmusic.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 歌词来源手动选择持久化（v1.5.42）。
 *
 * 用户在播放页左下角「词 来源」弹窗里手动选定某来源（网易云 / QQ 音乐 / 酷狗 / TTML / LRC / 内嵌）后，
 * 按歌曲指纹记录；下次播放同一首歌时优先恢复该来源：
 * - 在线源：优先读该源的磁盘缓存（命中不联网），未命中再并行抓取；
 * - 本地源：直接读同名 .ttml / .lrc 或内嵌歌词缓存。
 *
 * 仅记录用户明确的手动选择，自动匹配的默认结果不写入，避免污染用户偏好。
 */
object LyricSourcePrefs {
    private const val PREFS = "lyric_source_choice"
    private const val KEY_PREFIX = "choice_"

    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs == null) {
            prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    /** 读取某首歌上次手动选择的来源 key；从未选择返回 null。 */
    fun getChoice(ctx: Context, songKey: String): String? {
        init(ctx)
        return prefs?.getString(KEY_PREFIX + songKey, null)?.takeIf { it.isNotBlank() }
    }

    /** 记录某首歌的手动选择（覆盖旧选择）。 */
    fun setChoice(ctx: Context, songKey: String, sourceKey: String) {
        init(ctx)
        prefs?.edit()?.putString(KEY_PREFIX + songKey, sourceKey)?.apply()
    }

    /** 清除某首歌的手动选择（预留：恢复自动匹配时使用）。 */
    fun clearChoice(ctx: Context, songKey: String) {
        init(ctx)
        prefs?.edit()?.remove(KEY_PREFIX + songKey)?.apply()
    }
}
