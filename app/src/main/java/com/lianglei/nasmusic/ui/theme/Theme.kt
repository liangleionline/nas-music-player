package com.lianglei.nasmusic.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lianglei.nasmusic.data.ThemeMode
import com.lianglei.nasmusic.data.ThemePrefs

/**
 * v1.6.7-ui1（分支 feature/ui-neon-neumorphism）：深色新拟物 + 橙色霓虹。
 * 设计图定稿：炭灰底 #191A1E（不再纯黑，新拟物的凹凸阴影才立得住）；
 * 卡片 / 面板 / 播放条 #202126，凸起一层 #26272E；
 * 主文字近白 #F5F5F7，次要文字灰 #9A9CA3；
 * 唯一点缀色橙 #FF7A1A——淡雅打底、一点小骚气，骚只骚在勾边/进度/播放键上。
 */
object NeoColors {
    /** 播放页炭灰底 */
    val Bg = Color(0xFF191A1E)
    /** 播放页背景渐变（设计图上亮下暗） */
    val BgTop = Color(0xFF1E1F24)
    val BgBottom = Color(0xFF131418)
    /** 新拟物凸起面（圆钮/标签，比底色明显亮一档，凹凸才立得住） */
    val Surface = Color(0xFF26272E)
    /** 封面托盘面 */
    val Tray = Color(0xFF23242B)
    /** 圆钮渐变亮端 */
    val SurfaceHi = Color(0xFF30313A)
    /** 凹陷阴影侧 */
    val ShadowDark = Color(0xFF101114)
    /** 橙色霓虹点缀 */
    val Accent = Color(0xFFFF7A1A)
    /** 霓虹光晕（更亮一档，做发光用） */
    val AccentGlow = Color(0xFFFF8A2A)
    val TextDim = Color(0xFF9A9CA3)
}

// 霓虹主题完整色板（v1.6.7-ui23）：所有页面与播放页同语言——
// 炭灰分层（底 #191A1E → 面 #202126 → 凸起 #26272E → 更高 #2C2D35），
// 橙只做点缀（主色/选中/强调），次要信息灰 #9A9CA3，描边 #33343B。
private val DarkColors = darkColorScheme(
    primary = NeoColors.Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3D2412),
    onPrimaryContainer = Color(0xFFFFB27A),
    secondary = Color(0xFFA8ABB2),
    onSecondary = Color(0xFF191A1E),
    secondaryContainer = Color(0xFF2C2D35),
    onSecondaryContainer = Color(0xFFE8E9EC),
    tertiary = Color(0xFFFFB27A),
    onTertiary = Color(0xFF2A1708),
    tertiaryContainer = Color(0xFF3D2412),
    onTertiaryContainer = Color(0xFFFFC79B),
    background = NeoColors.Bg,
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF202126),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF26272E),
    onSurfaceVariant = NeoColors.TextDim,
    surfaceTint = NeoColors.Accent,
    inverseSurface = Color(0xFFE8E9EC),
    inverseOnSurface = Color(0xFF191A1E),
    inversePrimary = Color(0xFFE85D04),
    outline = Color(0xFF45464F),
    outlineVariant = Color(0xFF33343B),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF2C2D35),
    surfaceDim = Color(0xFF141518),
    surfaceContainerLowest = Color(0xFF121317),
    surfaceContainerLow = Color(0xFF1D1E23),
    surfaceContainer = Color(0xFF202126),
    surfaceContainerHigh = Color(0xFF26272E),
    surfaceContainerHighest = Color(0xFF2C2D35),
    error = Color(0xFFEF6B5E),
    onError = Color(0xFF2A0E0B),
    errorContainer = Color(0xFF3D1A16),
    onErrorContainer = Color(0xFFFFB4A8)
)

/**
 * 列表里"正在播放"那一行标题的强调色：v1.6.7-ui1 起跟全 App 一起换成橙。
 * 深色炭灰底用霓虹橙 #FF7A1A；浅色底压深一档 #E85D04 保对比。
 * 由 NasMusicTheme 统一提供，列表行只读不算，免得每行都去解析一遍主题偏好。
 */
val LocalNowPlayingAccent = staticCompositionLocalOf { NeoColors.Accent }

@Composable
fun NasMusicTheme(content: @Composable () -> Unit) {
    val mode by ThemePrefs.mode.collectAsStateWithLifecycle()
    val systemDark = isSystemInDarkTheme()
    val dark = ThemePrefs.resolveDark(mode, systemDark)
    // 霓虹主题：全 App 炭灰深色；经典主题：原配色，明暗按模式走
    val scheme = DarkColors // 固定霓虹深色

    // 状态栏图标跟随最终生效的深浅模式：浅色深图标，夜间浅图标
    val view = LocalView.current
    LaunchedEffect(dark) {
        (view.context as? Activity)?.window?.let { window ->
            WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = !dark
        }
    }

    // v1.6.7-ui1：全局圆角放大一档，卡片/弹窗跟播放页的托盘圆角同语言
    MaterialTheme(
        colorScheme = scheme,
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp),
            extraLarge = RoundedCornerShape(24.dp)
        )
    ) {
        // 未显式指定颜色的 Text / Icon 统一跟随 onSurface，避免深色模式下默认黑字落在黑底上
        CompositionLocalProvider(
            LocalContentColor provides scheme.onSurface,
            LocalNowPlayingAccent provides NeoColors.Accent,
            content = content
        )
    }
}
