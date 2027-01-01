package cn.wqwlkj.gitbook.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

/**
 * 全局主题强调色：设置页可切换，持久化到本机 accent.json。
 * - 作文字（白底）时保证可读：过浅的颜色自动加深
 * - 作背景时用 onColor（按相对亮度自动黑/白文字）
 * - 链接、按钮、选中态、MD3 组件全部引用它，换色即时生效
 */
object Accent {
    private val state = mutableStateOf(Color(0xFFFF2548))
    private val file by lazy { java.io.File(cn.wqwlkj.gitbook.data.App.context.filesDir, "accent.json") }

    val color: Color get() = state.value

    /** 强调色作背景时的文字色：亮色底配黑字，深色底配白字。 */
    val onColor: Color get() = if (state.value.luminance() < 0.5f) Color.White else Color(0xFF1C1C1E)

    fun set(c: Color) {
        state.value = readable(c)
        save()
    }

    /** 白底上作文字/强调保证可读：相对亮度过高（>0.62）时逐级加深。 */
    fun readable(c: Color): Color {
        var col = c.copy(alpha = 1f)
        var n = 0
        while (col.luminance() > 0.62f && n < 10) {
            col = Color(col.red * 0.85f, col.green * 0.85f, col.blue * 0.85f)
            n += 1
        }
        return col
    }

    fun parse(hex: String): Color? {
        val s = hex.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
        if (s.length !in 6..8) return null
        val v = s.toLongOrNull(16) ?: return null
        val argb = if (s.length == 6) 0xFF000000L or v else v
        return Color(argb.toInt())
    }

    private fun toHex(c: Color): String = "%08X".format(
        ((c.alpha * 255).toInt() shl 24) or ((c.red * 255).toInt() shl 16) or
            ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt(),
    )

    private fun load() {
        val hex = runCatching {
            org.json.JSONObject(file.readText()).optString("hex")
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return
        parse(hex)?.let { state.value = readable(it) }
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(org.json.JSONObject().put("hex", toHex(state.value)).toString())
        }
    }

    init {
        runCatching { load() }
    }
}

/** 强调色（可变）。全 App 的红色/强调/链接都引用它，换主题即时生效。 */
val pop: Color get() = Accent.color

/** 设置页可选的预设色板（iOS 系统色，白底清晰、白字可读）。 */
val accentPresets = listOf(
    Color(0xFFFF2548), // 品牌红（默认）
    Color(0xFFFF9500), // 橙
    Color(0xFF34C759), // 绿
    Color(0xFF32ADE6), // 天蓝
    Color(0xFF007AFF), // 蓝
    Color(0xFF5856D6), // 靛蓝
    Color(0xFFAF52DE), // 紫
    Color(0xFFFF2D55), // 玫粉
)

val paper = Color.White
val mist = Color(0xFFF2F2F7)
val ink = Color(0xFF1C1C1E)
val secondaryText = Color(0xFF6C6C70)

/** 正向语义色（开放/成功）：状态类颜色统一走 Design.kt 的全局 token，禁止页面里写死十六进制。 */
val success = Color(0xFF34C759)

/** 警告语义色（离线/注意）。 */
val warning = Color(0xFFFF9500)

/** 细分割线（墨色 8%）；浅色轨道底（分段控件、选中条）；图片上的压暗遮罩。 */
val hairline = Color(0xFF1C1C1E).copy(alpha = 0.08f)
val track = Color(0xFFE5E5EA)
val scrim = Color(0xFF000000).copy(alpha = 0.46f)

/** 无图卡片兜底也很少用到的色调（设置页色板预览沿用）。 */
val toneBlue = Color(0xFF007AFF)

/** 代码高亮配色（内容区固定配色，不随主题强调色变化）。 */
val codeKeyword = Color(0xFFCF222E)
val codeString = Color(0xFF0A3069)
val codeComment = Color(0xFF6E7781)
val codeNumber = Color(0xFF0550AE)
/** 行内代码底色与代码块/补丁面板底色。 */
val inlineCodeBg = Color(0x12000000)
val codePanel = Color(0xFFF6F8FA)

/** 补丁配色：新增绿、删除红、区块头蓝、上下文墨色。 */
val diffAddBg = Color(0xFFE6FFEC)
val diffAddFg = Color(0xFF22863A)
val diffDelBg = Color(0xFFFFEEF0)
val diffDelFg = Color(0xFFCB2431)
val diffHunkBg = Color(0xFFDDF1FF)
val diffHunkFg = Color(0xFF005CC5)
val diffInk = Color(0xFF24292F)

/** 图片查看器：纯黑遮罩底，其上白色图标与半透明控件底。 */
val overlayBg = Color(0xFF000000)
val onOverlay = Color(0xFFFFFFFF)
val onOverlayMuted = Color(0x99FFFFFF)
val overlayControl = Color(0x33FFFFFF)

/** 自定义主题色的色相光谱（红→黄→绿→青→蓝→品红→红）。 */
val hueSpectrum = listOf(
    Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
    Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF), Color(0xFFFF0000),
)

/**
 * 相对时间显示：今天 → HH:mm；昨天 → 昨天 HH:mm；7 天内 → N天前 HH:mm；
 * 更早 → yyyy-MM-dd HH:mm。输入 GitHub ISO 时间（UTC），失败回退原样前 16 位。
 */
fun relativeTime(iso: String): String {
    val t = runCatching {
        java.time.Instant.parse(iso)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDateTime()
    }.getOrNull() ?: return iso.take(16).replace('T', ' ')
    val hm = t.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
    val days = java.time.temporal.ChronoUnit.DAYS.between(t.toLocalDate(), java.time.LocalDate.now())
    return when {
        days <= 0L -> hm
        days == 1L -> "昨天 $hm"
        days < 7L -> "${days}天前 $hm"
        else -> t.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }
}

/** App 全局主题：MD3 组件全部对齐 App 配色——强调一律主题色，所有容器/菜单/弹窗纯白，禁用 MD3 默认紫。 */
@Composable
fun GitBookTheme(content: @Composable () -> Unit) {
    val accent = Accent.color
    // 强调色的浅色容器：13% 叠白，任意主题色都能生成协调的容器色
    val tint = accent.copy(alpha = 0.13f).compositeOver(Color.White)
    val scheme = lightColorScheme(
        primary = accent,
        onPrimary = Accent.onColor,
        secondary = accent,
        onSecondary = Accent.onColor,
        tertiary = accent,
        onTertiary = Accent.onColor,
        primaryContainer = tint,
        onPrimaryContainer = ink,
        secondaryContainer = mist,
        onSecondaryContainer = ink,
        tertiaryContainer = tint,
        onTertiaryContainer = ink,
        background = paper,
        onBackground = ink,
        surface = paper,
        onSurface = ink,
        surfaceVariant = mist,
        onSurfaceVariant = secondaryText,
        surfaceDim = Color(0xFFE6E6E6),
        surfaceBright = paper,
        surfaceContainerLowest = paper,
        surfaceContainerLow = paper,
        surfaceContainer = paper,
        surfaceContainerHigh = paper,
        surfaceContainerHighest = paper,
        error = accent,
        onError = Accent.onColor,
        errorContainer = tint,
        onErrorContainer = ink,
        outline = Color(0xFF8A8A8E),
        outlineVariant = Color(0xFFE5E5EA),
        inverseSurface = ink,
        inverseOnSurface = paper,
        inversePrimary = accent,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
