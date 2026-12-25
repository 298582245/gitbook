package cn.wqwlkj.gitbook.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 与 iOS Design.swift 对齐的配色。 */
val pop = Color(0xFFFF2548)
val paper = Color.White
val mist = Color(0xFFF2F2F7)
val ink = Color(0xFF1C1C1E)
val secondaryText = Color(0xFF6C6C70)

/** iOS 系统色，用于无图卡片的渐变底色。 */
val toneIndigo = Color(0xFF5856D6)
val toneTeal = Color(0xFF30B0C7)
val toneBlue = Color(0xFF007AFF)
val toneOrange = Color(0xFFFF9500)
val tonePurple = Color(0xFFAF52DE)
val toneMint = Color(0xFF00C7BE)
val tonePink = Color(0xFFFF2D55)
val toneCyan = Color(0xFF32ADE6)
val cardTones = listOf(toneIndigo, toneTeal, toneBlue, toneOrange, tonePurple, toneMint, tonePink, toneCyan)

/** App 全局主题：把 MD3 组件（刷新圈、按钮、开关等）统一成品牌红，对齐 iOS 原版强调色。 */
@Composable
fun GitBookTheme(content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        primary = pop,
        onPrimary = Color.White,
        secondary = pop,
        onSecondary = Color.White,
        background = paper,
        onBackground = ink,
        surface = paper,
        onSurface = ink,
        surfaceVariant = mist,
        onSurfaceVariant = secondaryText,
        error = pop,
        outlineVariant = Color(0xFFE5E5EA),
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
