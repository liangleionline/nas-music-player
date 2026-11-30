package com.lianglei.nasmusic.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 歌词整体时间偏移校准（v1.5.55）：默认 0，全局生效（不按歌曲记忆）。
 *
 * 语义：effectivePos = 播放位置 pos + offsetMs。
 * - offsetMs > 0：歌词提前显示（唱到 T 时按 T+offset 找当前句/逐字），用于歌词整体偏晚；
 * - offsetMs < 0：歌词延后显示，用于歌词整体偏早。
 *
 * 用于对齐歌词源时间基准、蓝牙耳机/音箱输出延迟或设备音频缓冲造成的整体偏差。
 * 范围 -3000..+3000ms，步进 100ms；作用于当前句高亮判定与逐字扫色，不影响进度条真实位置。
 */
object LyricOffsetPrefs {
    private const val PREFS = "lyric_offset"
    private const val KEY_OFFSET_MS = "offset_ms"

    const val MIN_MS = -3000L
    const val MAX_MS = 3000L
    const val STEP_MS = 100L

    private var prefs: SharedPreferences? = null
    private val _offsetMs = MutableStateFlow(0L)
    val offsetMs: StateFlow<Long> = _offsetMs.asStateFlow()

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _offsetMs.value = prefs?.getLong(KEY_OFFSET_MS, 0L)?.coerceIn(MIN_MS, MAX_MS) ?: 0L
    }

    fun setOffsetMs(ctx: Context, value: Long) {
        if (prefs == null) init(ctx)
        val v = value.coerceIn(MIN_MS, MAX_MS)
        prefs?.edit()?.putLong(KEY_OFFSET_MS, v)?.apply()
        _offsetMs.value = v
    }
}
