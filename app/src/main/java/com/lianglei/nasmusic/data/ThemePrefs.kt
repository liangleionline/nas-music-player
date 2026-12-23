package com.lianglei.nasmusic.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 外观主题模式（v1.5.30）：跟随系统 / 白天 / 夜间三选一，持久化到本地，
 * 切换后通过 StateFlow 通知主题层即时重绘，不需要重建 Activity。
 */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * 主题风格（v1.6.7-ui22）：NEON = 深色新拟物+橙色霓虹（只有深色一种配色，
 * 全 App 统一，不跟随明暗）；CLASSIC = 原来的经典主题（品牌蓝，
 * 明暗按 ThemeMode 自动/手动切换）。默认 NEON。
 */
enum class ThemeStyle { NEON, CLASSIC }

object ThemePrefs {
    private const val PREFS = "ui_theme"
    private const val KEY_MODE = "theme_mode"
    private const val KEY_STYLE = "theme_style"

    private var prefs: SharedPreferences? = null
    private val _mode = MutableStateFlow(ThemeMode.SYSTEM)
    val mode: StateFlow<ThemeMode> = _mode.asStateFlow()
    private val _style = MutableStateFlow(ThemeStyle.NEON)
    val style: StateFlow<ThemeStyle> = _style.asStateFlow()

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _mode.value = fromName(prefs?.getString(KEY_MODE, null))
        _style.value = ThemeStyle.NEON // 设置入口已隐藏，固定霓虹深色
    }

    fun setMode(mode: ThemeMode) {
        prefs?.edit()?.putString(KEY_MODE, mode.name)?.apply()
        _mode.value = mode
    }

    fun setStyle(style: ThemeStyle) {
        prefs?.edit()?.putString(KEY_STYLE, style.name)?.apply()
        _style.value = style
    }

    /** 按所选模式解析当前是否应为深色；霓虹主题只有深色，直接 true */
    fun resolveDark(mode: ThemeMode, systemDark: Boolean): Boolean {
        if (_style.value == ThemeStyle.NEON) return true
        return when (mode) {
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
            ThemeMode.SYSTEM -> systemDark
        }
    }

    private fun fromName(name: String?): ThemeMode =
        ThemeMode.entries.firstOrNull { it.name == name } ?: ThemeMode.SYSTEM
}
