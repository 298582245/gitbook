package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Account
import cn.wqwlkj.gitbook.data.Project
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** README 解析，对应 Repository.swift 的 Readme 枚举。 */
object Readme {

    /** 从 README 原文提取预览图（最多 6 张），过滤徽章/logo 等。 */
    fun previewImages(text: String, project: Project): List<String> {
        val base = "https://raw.githubusercontent.com/${project.fullName}/${project.defaultBranch ?: "HEAD"}/"
        val candidates = Regex("!\\[[^\\]]*\\]\\(([^)\\n]+)\\)|<img[^>]*?src=[\"']([^\"']+)[\"']")
            .findAll(expandReferenceLinks(text))
        val blocked = listOf(
            "badge", "shield", "logo", "icon", "sponsor", "discord", "workflow", "opencollective", ".svg", "avatar", "telegram",
        )
        val urls = mutableListOf<String>()
        for (match in candidates) {
            val raw0 = (match.groupValues[1].ifEmpty { match.groupValues[2] }).trim()
            if (raw0.isEmpty()) continue
            var raw = raw0
            if (raw.startsWith("https://github.com/") && raw.contains("/blob/")) {
                raw = raw.replace("https://github.com/", "https://raw.githubusercontent.com/").replace("/blob/", "/")
            }
            val lower = raw.lowercase()
            if (blocked.any { lower.contains(it) }) continue
            val resolved = runCatching { java.net.URL(java.net.URL(base), raw) }.getOrNull() ?: continue
            if (!resolved.protocol.equals("https", ignoreCase = true)) continue
            val host = resolved.host?.lowercase() ?: continue
            if (host != "github.com" && !host.endsWith(".githubusercontent.com")) continue
            val ext = raw.substringAfterLast('.', "").lowercase()
            if (ext !in listOf("png", "jpeg", "jpg", "gif", "webp") && !lower.contains("/assets/")) continue
            if (!urls.contains(resolved.toString())) urls.add(resolved.toString())
            if (urls.size == 6) break
        }
        return urls
    }

    /** 纯文本化（供摘要等场景）：去掉 HTML 标签、图片标记与引用定义，收敛空行。 */
    fun render(text: String): String =
        text.replace(Regex("<[^>\\n]+>"), "")
            .replace(Regex("(?m)^[ \\t]{0,3}\\[[^\\]\\n]+]:[ \\t]*\\S+.*$"), "")
            .replace(Regex("!\\[[^\\]]*\\]\\([^\\n)]*\\)"), "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
}

/** 引用式链接定义行：[id]: url "可选 title" */
private val refDefRe = Regex("^[ \\t]{0,3}\\[([^\\]\\n]+)]:[ \\t]*<?([^\\s>]+)>?(?:[ \\t]+.*)?$", RegexOption.MULTILINE)

/** 引用 id 规范化：去空白、转小写、连续空白合并。 */
private fun refId(raw: String): String = raw.trim().lowercase().replace(Regex("\\s+"), " ")

/**
 * 展开 Markdown 引用式链接/图片（GitHub 徽章行常见写法）：
 * 先收集 `[id]: url` 定义并清空定义行（保留行数，行号对齐），
 * 再把 [![alt][img]][link]、![alt][img]、[text][ref]、[ref] 改写成内联形式。
 */
private fun expandReferenceLinks(s: String): String {
    if (!refDefRe.containsMatchIn(s)) return s
    val defs = LinkedHashMap<String, String>()
    val body = refDefRe.replace(s) { m ->
        val id = refId(m.groupValues[1])
        if (id !in defs) defs[id] = m.groupValues[2].trim()
        ""
    }
    if (defs.isEmpty()) return s
    var out = body
    // 链接图片：[![alt][img]][link]
    out = Regex("\\[!\\[([^\\]\\n]*)]\\[([^\\]\\n]+)]]\\[([^\\]\\n]+)]").replace(out) { m ->
        val img = defs[refId(m.groupValues[2])]
        val link = defs[refId(m.groupValues[3])]
        if (img != null && link != null) "[![${m.groupValues[1]}]($img)]($link)" else m.value
    }
    // 图片：![alt][img] 或 ![alt][]
    out = Regex("!\\[([^\\]\\n]*)]\\[([^\\]\\n]*)]").replace(out) { m ->
        val id = refId(m.groupValues[2].ifEmpty { m.groupValues[1] })
        val img = defs[id]
        if (img != null) "![${m.groupValues[1]}]($img)" else m.value
    }
    // 链接：[text][ref] 或 [text][]
    out = Regex("\\[([^\\]\\n]+)]\\[([^\\]\\n]*)]").replace(out) { m ->
        val text = m.groupValues[1]
        val id = refId(m.groupValues[2].ifEmpty { text })
        val url = defs[id]
        if (url != null) "[$text]($url)" else m.value
    }
    // 折叠简写：[ref]（排除已是 ![alt](...)、[text](...) 的部分）
    out = Regex("(?<![\\]!\\\\])\\[([^\\]\\n]+)](?!\\()").replace(out) { m ->
        val id = refId(m.groupValues[1])
        val url = defs[id]
        if (url != null) "[${m.groupValues[1]}]($url)" else m.value
    }
    return out
}

/** 「阅读」模式的 Markdown 块。 */
private sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Paragraph(val text: String, val center: Boolean = false) : Block
    data class Code(val lines: List<String>) : Block
    data class Quote(val text: String) : Block
    data class ListItems(val ordered: Boolean, val items: List<String>) : Block
    data class Table(val header: List<String>, val rows: List<List<String>>) : Block
    /** 整行都是图片的行（含 README 徽章行），一行最多排 3 个。 */
    data class Images(val items: List<Img>) : Block
    data object Rule : Block
}

/** Markdown 图片项：url 已解析为绝对地址；alt 兼作 SVG 徽章的胶囊文字；link 非空表示图片被链接包裹（点击打开链接）。 */
data class Img(val url: String, val alt: String, val link: String? = null)

/** 相对路径 → 绝对地址；github.com/blob 直链转 raw；base 为空时只认绝对地址。 */
private fun resolveImageUrl(raw0: String, base: String?): String? {
    var raw = raw0.trim()
    if (raw.startsWith("//")) raw = "https:$raw"
    if (raw.startsWith("https://github.com/") && raw.contains("/blob/")) {
        raw = raw.replace("https://github.com/", "https://raw.githubusercontent.com/").replace("/blob/", "/")
    }
    if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
    if (base.isNullOrEmpty()) return null
    return runCatching { java.net.URL(java.net.URL(base), raw).toString() }.getOrNull()
}

private val headingRe = Regex("^(#{1,6})\\s*(\\S.*)$")
private val bulletRe = Regex("^([-*+]|\\d{1,3}\\.)\\s+")
private val ruleRe = Regex("^(-{3,}|\\*{3,}|_{3,})$")
/** 图片标记：链接图片 [![alt](src)](href) 或普通 ![alt](src)，一次匹配拿到 alt/src/link。 */
private val imgTokenRe = Regex(
    "\\[!\\[([^\\]]*)\\]\\(([^)\\s]+)\\)\\]\\(([^)\\s]+)\\)" +
        "|!\\[([^\\]]*)\\]\\(([^)\\s]+)\\)",
)
/** 表格分隔行：只含 | - : 空格 且至少有一个 -。 */
private val tableDelimiterRe = Regex("^\\|?[\\s:|-]+$")
/** GFM 任务列表前缀：- [ ] / - [x] */
private val taskListRe = Regex("^\\[( |x|X)\\]\\s*")
/** HTML 图片标签（议题正文常见，可跨多行）：提取 src。 */
private val imgTagRe = Regex("<img\\b[^>]*?\\bsrc=[\"']([^\"']+)[\"'][^>]*>", RegexOption.IGNORE_CASE)

/** <img src="..."> 标签统一转成 ![alt](src)，交给既有 Markdown 图片管线渲染。
 *  普通正文里独立成行（整行图片）；表格行（以 | 开头）里保持行内，否则拆行会破坏表格结构。 */
private fun normalizeImageTags(raw: String): String =
    imgTagRe.replace(raw) { m ->
        val src = m.groupValues[1].trim()
        val alt = htmlAttr(m.value, "alt").replace("]", " ")
        when {
            src.isEmpty() -> ""
            isTableLineAt(raw, m.range.first) -> "![$alt]($src)"
            else -> "\n\n![$alt]($src)\n\n"
        }
    }

/** 判断 raw 中 index 所在行是否为 Markdown 表格行（以 | 开头）。 */
private fun isTableLineAt(raw: String, index: Int): Boolean {
    val start = raw.lastIndexOf('\n', (index - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
    val end = raw.indexOf('\n', index).let { if (it < 0) raw.length else it }
    val line = raw.substring(start.coerceAtMost(end), end).trim()
    return line.startsWith("|")
}

/** 取 HTML 标签中某个属性的值（双引号或单引号）。 */
private fun htmlAttr(tag: String, name: String): String =
    Regex("(?i)\\b$name\\s*=\\s*[\"']([^\"']*)[\"']").find(tag)?.groupValues?.get(1).orEmpty().trim()

/**
 * HTML <a> → Markdown：内嵌 <b>/<i>/<code>/<br> 收敛成行内标记；
 * 内嵌图片时输出链接图片 [![alt](src)](href)，由图片渲染层支持「点击打开链接」。
 * 无 href 或 javascript: 锚点只保留内部内容；空锚点（<a name>）直接丢弃。
 */
private fun htmlAnchorToMd(attrs: String, innerRaw: String, inTable: Boolean = false): String {
    val href = Regex("(?i)\\bhref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))").find(attrs)?.let { m ->
        m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()
    }.orEmpty().trim()
    val safeHref = href.takeIf { it.isNotEmpty() && !it.startsWith("javascript:", ignoreCase = true) }
    val inner = innerRaw.trim()
    if (inner.isEmpty()) return ""
    if (inner.contains("<img", ignoreCase = true)) {
        val imgs = imgTagRe.findAll(inner).map { m ->
            val src = m.groupValues[1].trim()
            val alt = htmlAttr(m.value, "alt").replace("]", " ")
            when {
                src.isEmpty() -> ""
                safeHref != null -> "[![$alt]($src)]($safeHref)"
                else -> "![$alt]($src)"
            }
        }.filter { it.isNotEmpty() }.toList()
        // 独立成行：图片链接交给整行图片渲染（支持「点击图片打开链接」），行内并排的也各自成行；
        // 表格行里必须保持行内，加空行会把表格行拆断导致整表解析失败
        if (imgs.isNotEmpty()) {
            return if (inTable) imgs.joinToString(" ")
            else "\n\n" + imgs.joinToString("\n\n") + "\n\n"
        }
    }
    val text = inner
        .replace(Regex("(?i)<br\\s*/?>"), " ")
        .replace(Regex("(?i)</?(b|strong)>"), "**")
        .replace(Regex("(?i)</?(i|em)>"), "*")
        .replace(Regex("(?i)</?code>"), "`")
        .replace(htmlTagStrip, "")
        .replace(Regex("\\s*\\n\\s*"), " ")
        .trim()
    if (text.isEmpty()) return ""
    return if (safeHref != null) "[$text]($safeHref)" else text
}

/** 由 raw 图片基址推出仓库页面链接基址：raw.githubusercontent.com/o/r/branch/ → github.com/o/r/blob/branch/。 */
private fun linkBaseOf(imageBase: String?): String? {
    val base = imageBase ?: return null
    if (!base.startsWith("https://raw.githubusercontent.com/")) return null
    val parts = base.removePrefix("https://raw.githubusercontent.com/").split("/")
    if (parts.size < 3) return null
    return "https://github.com/${parts[0]}/${parts[1]}/blob/${parts[2]}/"
}

/** 相对链接按仓库页面基址补全；#锚点、带协议链接（http/mailto/gitbook-user 等）原样返回。 */
private fun resolveLinkUrl(raw0: String, linkBase: String?): String {
    val raw = raw0.trim()
    if (raw.isEmpty()) return raw
    if (raw.startsWith("#")) return raw
    if (raw.startsWith("//")) return "https:$raw"
    if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(raw)) return raw
    if (linkBase.isNullOrEmpty()) return raw
    return runCatching { java.net.URL(java.net.URL(linkBase), raw.replace(" ", "%20")).toString() }.getOrDefault(raw)
}

/** 表格行拆列：按未被转义的 | 切分，\| 还原成 |。 */
private fun tableCells(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.substring(1)
    if (s.endsWith("|") && !s.endsWith("\\|")) s = s.substring(0, s.length - 1)
    return s.split(Regex("(?<!\\\\)\\|")).map { it.trim().replace("\\|", "|") }
}
private val inlineRe = Regex(
    "(\\*\\*|__)([^*_\\n]+?)\\1" +      // **粗体** / __粗体__
        "|(?<!\\*)\\*([^*\\n]+?)\\*(?!\\*)" + // *斜体*
        "|`([^`\\n]+?)`" +                  // `行内代码`
        "|\\[([^\\]\\n]+?)\\]\\(([^)\\s]+?)\\)" + // [文本](链接)
        "|~~([^~\\n]+?)~~" +                // ~~删除线~~
        "|(?<![\\w`])@([a-zA-Z0-9](?:[a-zA-Z0-9]|-(?=[a-zA-Z0-9])){0,38})" + // @用户名
        "|(?<![\\w&#])#(\\d+)" +            // #议题引用
        "|(?<![\\w\"'=\\(\\[])(https?://[\\w.-]+(?:/[\\w./?%&=+#:~\\[\\]@!$'*,-]*)?[/\\w#=&%~])", // 裸链接
)

/** GitHub 常用 emoji 短代码（:smile: → 😄），只在命中映射时替换。 */
private val emojiMap = mapOf(
    "+1" to "👍", "-1" to "👎", "smile" to "😄", "smiley" to "😃", "laugh" to "😆",
    "joy" to "😂", "grin" to "😁", "wink" to "😉", "heart" to "❤️", "tada" to "🎉",
    "rocket" to "🚀", "fire" to "🔥", "bug" to "🐛", "warning" to "⚠️", "check" to "✅",
    "x" to "❌", "eyes" to "👀", "thinking" to "🤔", "100" to "💯", "star" to "⭐",
    "sparkles" to "✨", "wrench" to "🔧", "clap" to "👏", "cry" to "😢", "sob" to "😭",
    "ok_hand" to "👌", "pray" to "🙏", "coffee" to "☕", "muscle" to "💪", "handshake" to "🤝",
    "white_check_mark" to "✅", "heavy_exclamation_mark" to "❗", "question" to "❓",
    "arrow_right" to "➡️", "arrow_left" to "⬅️", "point_right" to "👉", "point_up" to "👆",
    "zap" to "⚡", "sweat_smile" to "😅", "upside_down_face" to "🙃", "pencil2" to "✏️",
    "package" to "📦", "book" to "📖", "memo" to "📝", "lock" to "🔒", "art" to "🎨",
    "beers" to "🍺", "birthday" to "🎂", "bulb" to "💡", "chart_with_upwards_trend" to "📈",
    "eight_spoked_asterisk" to "✳️", "no_entry" to "⛔", "shrug" to "🤷", "smiling_imp" to "😈",
)

private fun emoji(text: String): String =
    Regex(":[a-z0-9_+\\-]{1,40}:").replace(text) { m ->
        emojiMap[m.value.trim(':')] ?: m.value
    }

/** 居中段落行标记（prep 阶段由 <p align="center"> 改写而来）。 */
private const val CMARK = "\u0001C\u0001"
private val htmlTagStrip = Regex("<[^>\\n]+>")

/**
 * HTML 预处理：把 GitHub README 常见的 HTML 构造重写成等价 Markdown，
 * 剩下的零散标签由 parse 兜底剔除。顺序敏感：先拆 picture/source，再提图片，
 * 再处理链接/换行/行内标记/居中段落/表格，最后解实体。
 */
private fun prep(raw0: String): String {
    var s = raw0
    s = s.replace(Regex("(?i)<source[^>]*>"), "")
    s = s.replace(Regex("(?i)</?picture>"), "")
    // <a> 先整体改写：支持内嵌加粗/换行/图片（语言切换链接、图片链接）；<a name> 空锚点丢弃
    s = Regex("(?is)<a\\b([^>]*)>(.*?)</a>").replace(s) { m ->
        htmlAnchorToMd(m.groupValues[1], m.groupValues[2], isTableLineAt(s, m.range.first))
    }
    s = normalizeImageTags(s)
    // 表格行内的 <br> 不能换行（会把表格行拆断），改成空格留在同一单元格里
    s = Regex("(?i)<br\\s*/?>").replace(s) { m ->
        if (isTableLineAt(s, m.range.first)) " " else "\n"
    }
    s = s.replace(Regex("(?i)<hr\\s*/?>"), "\n\n---\n\n")
    s = s.replace(Regex("(?i)</?(b|strong)>"), "**")
    s = s.replace(Regex("(?i)</?(i|em)>"), "*")
    s = s.replace(Regex("(?i)</?code>"), "`")
    // 居中段落：纯文字的包上居中标记；含图片的保持原样（徽章行交给图片管线）
    s = Regex("(?is)<(p|div)[^>]*align=[\"']center[\"'][^>]*>(.*?)</\\1>").replace(s) { m ->
        val c = m.groupValues[2].trim()
        when {
            c.isEmpty() -> ""
            c.contains("![") -> c
            else -> CMARK + c.replace(Regex("\\s*\\n\\s*"), " ")
        }
    }
    s = s.replace(Regex("(?is)</?(p|div)\\b[^>]*>"), "")
    s = Regex("(?is)<table[^>]*>(.*?)</table>").replace(s) { m -> htmlTableToMd(m.groupValues[1]) }
    s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
    s = expandReferenceLinks(s)
    return s
}

/** HTML 表格 → Markdown 管道表（单元格内已是 ![]() 图片与文字）。 */
private fun htmlTableToMd(inner: String): String {
    val rows = Regex("(?is)<tr[^>]*>(.*?)</tr>").findAll(inner).mapNotNull { r ->
        val cells = Regex("(?is)<t[dh][^>]*>(.*?)</t[dh]>").findAll(r.groupValues[1]).map { c ->
            c.groupValues[1].replace("\n", " ")
                .replace(Regex("\\s+"), " ")
                .replace(htmlTagStrip, "")
                .trim()
        }.toList()
        if (cells.isEmpty()) null else cells
    }.toList()
    if (rows.isEmpty()) return ""
    val cols = rows.maxOf { it.size }
    val sb = StringBuilder()
    rows.forEachIndexed { idx, row ->
        val full = row + List(cols - row.size) { "" }
        sb.appendLine(full.joinToString(" | ", "| ", " |"))
        if (idx == 0) sb.appendLine(List(cols) { "---" }.joinToString(" | ", "| ", " |"))
    }
    return sb.toString()
}

/** 整行图片解析：支持普通 ![](src) 与链接图片 [![alt](src)](href)；行内还有其它文字时返回 null。 */
private fun parseImageLine(line: String, imageBase: String?, linkBase: String?): List<Img>? {
    val t = line.trim()
    if (t.isEmpty()) return null
    val matches = imgTokenRe.findAll(t).toList()
    if (matches.isEmpty()) return null
    if (t.replace(imgTokenRe, " ").isNotBlank()) return null
    val items = matches.mapNotNull { m ->
        val g = m.groupValues
        val linked = m.value.startsWith("[![")
        val alt = if (linked) g[1] else g[4]
        val src = if (linked) g[2] else g[5]
        val link = if (linked) resolveLinkUrl(g[3], linkBase) else null
        resolveImageUrl(src, imageBase)?.let { Img(it, alt, link) }
    }
    return items.ifEmpty { null }
}

/** 行级解析：HTML 预处理后，切成标题/段落/代码块/引用/列表/表格/分隔线。 */
private fun parse(raw0: String, imageBase: String? = null): List<Block> {
    val linkBase = linkBaseOf(imageBase)
    val raw = prep(raw0)
    val rawLines = raw.lines()
    val cleaned = raw
        .replace(Regex("<[^>\\n]+>"), "")
        .replace(imgTokenRe, "")
    val blocks = mutableListOf<Block>()
    // 整行都是图片的行（徽章/头像链接行等）提前登记，行号与 cleaned 对齐
    val imageLines = mutableMapOf<Int, List<Img>>()
    raw.lines().forEachIndexed { idx, l ->
        parseImageLine(l, imageBase, linkBase)?.let { imageLines[idx] = it }
    }
    val lines = cleaned.lines()
    var i = 0
    while (i < lines.size) {
        imageLines[i]?.let { items ->
            blocks.add(Block.Images(items))
            i += 1
            continue
        }
        val t = lines[i].trim()
        when {
            t.isEmpty() -> i += 1

            t.startsWith(CMARK) -> {
                blocks.add(Block.Paragraph(t.removePrefix(CMARK).trim(), center = true))
                i += 1
            }

            t.startsWith("```") -> {
                i += 1
                val code = mutableListOf<String>()
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    code.add(lines[i])
                    i += 1
                }
                if (i < lines.size) i += 1
                if (code.isNotEmpty()) blocks.add(Block.Code(code))
            }

            t.startsWith("#") && headingRe.matches(t) -> {
                val m = headingRe.find(t)!!
                blocks.add(Block.Heading(m.groupValues[1].length, m.groupValues[2].trim()))
                i += 1
            }

            t.startsWith(">") -> {
                val quote = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quote.add(lines[i].trim().removePrefix(">").trim())
                    i += 1
                }
                blocks.add(Block.Quote(quote.filter { it.isNotEmpty() }.joinToString("\n")))
            }

            ruleRe.matches(t) -> {
                blocks.add(Block.Rule)
                i += 1
            }

            // 表格：当前行含 | 且下一行是分隔行（如 |---|---|）；单元格取预处理原文（保留图片标记）
            t.contains('|') && i + 1 < lines.size && tableDelimiterRe.matches(lines[i + 1].trim()) &&
                lines[i + 1].contains('-') -> {
                val header = tableCells(rawLines[i]).map { it.replace(htmlTagStrip, "") }
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size) {
                    val l = rawLines[i].trim()
                    if (l.isEmpty() || !l.contains('|')) break
                    rows.add(tableCells(l).map { it.replace(htmlTagStrip, "") })
                    i += 1
                }
                if (header.any { it.isNotEmpty() }) blocks.add(Block.Table(header, rows))
            }

            bulletRe.containsMatchIn(t) -> {
                val ordered = t.first().isDigit()
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val l = lines[i].trim()
                    val isItem = bulletRe.containsMatchIn(l) && (l.first().isDigit()) == ordered
                    when {
                        l.isEmpty() -> break
                        isItem -> {
                            // GFM 任务列表：- [ ] / - [x] 转勾选框
                            items.add(
                                taskListRe.replace(
                                    l.substring(bulletRe.find(l)!!.value.length).trim(),
                                ) { m -> if (m.groupValues[1].isBlank()) "☐ " else "☑ " },
                            )
                            i += 1
                        }
                        // 列表项的续行（缩进或普通文本）并入上一项
                        items.isNotEmpty() && !l.startsWith("#") && !l.startsWith("```") &&
                            !l.startsWith(">") && !ruleRe.matches(l) -> {
                            items[items.lastIndex] += " " + l
                            i += 1
                        }
                        else -> break
                    }
                }
                if (items.isNotEmpty()) blocks.add(Block.ListItems(ordered, items))
            }

            else -> {
                val para = mutableListOf<String>()
                // 当前行无条件先吃掉：else 分支保证 i 必定前进，否则外层循环死循环（ANR）
                para.add(t)
                i += 1
                while (i < lines.size) {
                    val l = lines[i].trim()
                    if (l.isEmpty() || l.startsWith("#") || l.startsWith("```") || l.startsWith(">") ||
                        l.startsWith("|") ||
                        ruleRe.matches(l) || bulletRe.containsMatchIn(l)
                    ) break
                    para.add(l)
                    i += 1
                }
                blocks.add(Block.Paragraph(para.joinToString("\n")))
            }
        }
    }
    return blocks
}

/**
 * 内联样式：粗体/斜体/行内代码/链接/删除线/@提及/#议题引用/裸链接/emoji 短代码。
 * 链接走 LinkAnnotation（Text 原生链接，与 SelectionContainer 长按选中互不抢占），
 * 点击由 MarkdownBody 通过 LocalUriHandler 统一回调；相对链接按仓库页面基址补全。
 * repoFull：#123 引用链接解析到对应仓库的 issues（null 时 #123 按普通文本处理）。
 */
private fun annotate(text0: String, linkColor: Color, repoFull: String? = null, linkBase: String? = null): AnnotatedString = buildAnnotatedString {
    val text = emoji(text0)
    val underline = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    val plain = TextLinkStyles(style = SpanStyle(color = linkColor))
    var last = 0
    for (m in inlineRe.findAll(text)) {
        append(text.substring(last, m.range.first))
        val g = m.groupValues
        when {
            g[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(g[2]) }
            g[3].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[3]) }
            g[4].isNotEmpty() -> withStyle(
                SpanStyle(fontFamily = FontFamily.Monospace, background = Color(0x12000000)),
            ) { append(g[4]) }
            g[5].isNotEmpty() -> withLink(LinkAnnotation.Url(resolveLinkUrl(g[6], linkBase), underline)) {
                append(g[5])
            }
            g[7].isNotEmpty() -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(g[7]) }
            g[8].isNotEmpty() -> {
                // @提及 用内部协议标记，点击进 App 内作者主页（见 withUserLinks）
                withLink(LinkAnnotation.Url("gitbook-user://${g[8]}", plain)) { append("@${g[8]}") }
            }
            g[9].isNotEmpty() -> {
                val refUrl = repoFull?.let { "https://github.com/$it/issues/${g[9]}" }
                if (refUrl == null) append("#${g[9]}")
                else withLink(LinkAnnotation.Url(refUrl, plain)) { append("#${g[9]}") }
            }
            g[10].isNotEmpty() -> withLink(LinkAnnotation.Url(g[10], underline)) { append(g[10]) }
        }
        last = m.range.last + 1
    }
    if (last < text.length) append(text.substring(last))
}

/** Markdown 内链接的统一处理：@提及（gitbook-user:// 前缀）进 App 内作者主页，同页锚点忽略，其余走浏览器。 */
fun withUserLinks(onPush: (Route) -> Unit, openWeb: (String) -> Unit): (String) -> Unit = { url ->
    when {
        url.startsWith("gitbook-user://") ->
            onPush(Route.Author(Account(login = url.removePrefix("gitbook-user://")), null))
        url.startsWith("#") -> Unit // 同页锚点暂不处理，避免拿无效地址去起浏览器
        else -> openWeb(url)
    }
}

/** 「阅读」模式的 Markdown 正文渲染。imageBase：仓库内相对路径图片的解析基准；repoFull：#数字 议题引用的解析上下文，兼作图片保存的项目名。 */
@Composable
fun MarkdownBody(text: String, onLink: (String) -> Unit, imageBase: String? = null, repoFull: String? = null) {
    val blocks = remember(text, imageBase) { parse(text, imageBase) }
    val linkBase = remember(imageBase) { linkBaseOf(imageBase) }
    var viewing by remember { mutableStateOf<Img?>(null) }
    var tableZoom by remember { mutableStateOf<Block.Table?>(null) }
    val uriHandler = remember(onLink) {
        object : UriHandler {
            override fun openUri(uri: String) = onLink(uri)
        }
    }
    // Text 内链接通过 LocalUriHandler 回调；外层 SelectionContainer 支持长按选中/全选/复制
    CompositionLocalProvider(LocalUriHandler provides uriHandler) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
                blocks.forEach { block ->
                    when (block) {
                        is Block.Heading -> Text(
                            annotate(block.text, pop, repoFull, linkBase),
                            fontSize = when (block.level) {
                                1 -> 22.sp
                                2 -> 19.sp
                                3 -> 17.sp
                                else -> 15.sp
                            },
                            fontWeight = if (block.level <= 2) FontWeight.Bold else FontWeight.SemiBold,
                            lineHeight = (when (block.level) {
                                1 -> 29
                                2 -> 26
                                else -> 22
                            }).sp,
                            modifier = Modifier.padding(top = if (block.level <= 2) 6.dp else 0.dp),
                        )
                        is Block.Paragraph -> LinkText(
                            annotate(block.text, pop, repoFull, linkBase),
                            fontSize = 15.sp, lineHeight = 23.sp,
                            textAlign = if (block.center) TextAlign.Center else null,
                            modifier = if (block.center) Modifier.fillMaxWidth() else Modifier,
                        )
                        is Block.Code -> Text(
                            block.lines.joinToString("\n"),
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(mist)
                                .padding(horizontal = 13.dp, vertical = 11.dp),
                        )
                        is Block.Quote -> Row {
                            Box(
                                Modifier
                                    .width(3.dp)
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color.Black.copy(alpha = 0.18f)),
                            )
                            LinkText(
                                annotate(block.text, pop, repoFull, linkBase),
                                fontSize = 14.sp, lineHeight = 21.sp,
                                color = secondaryText,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                        is Block.ListItems -> Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            block.items.forEachIndexed { index, item ->
                                Row {
                                    Text(
                                        if (block.ordered) "${index + 1}. " else "• ",
                                        fontSize = 15.sp,
                                        fontWeight = if (block.ordered) FontWeight.SemiBold else FontWeight.Medium,
                                        color = secondaryText,
                                    )
                                    LinkText(
                                        annotate(item, pop, repoFull, linkBase),
                                        fontSize = 15.sp, lineHeight = 23.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                        is Block.Table -> Box(Modifier.fillMaxWidth()) {
                            MarkdownTable(block.header, block.rows, imageBase, repoFull, linkBase, onLink) { viewing = it }
                            // 右上角放大按钮：全屏查看表格
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(mist)
                                    .clickable { tableZoom = block },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("⛶", fontSize = 14.sp, color = secondaryText)
                            }
                        }
                        is Block.Images -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            block.items.chunked(3).forEach { chunk ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    chunk.forEach { img ->
                                        MarkdownImage(
                                            img, Modifier.weight(1f),
                                            onOpen = { viewing = img },
                                            onLink = onLink,
                                        )
                                    }
                                }
                            }
                        }
                        Block.Rule -> HorizontalDivider(color = Color.Black.copy(alpha = 0.1f))
                    }
                }
            }
        }
    }
    viewing?.let { img ->
        ImageViewDialog(img, repoFull, onDismiss = { viewing = null })
    }
    tableZoom?.let { t ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { tableZoom = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Column(Modifier.fillMaxSize().background(paper)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("表格 · 放大查看", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "关闭", fontSize = 14.sp, color = pop,
                        modifier = Modifier.clickable { tableZoom = null },
                    )
                }
                HorizontalDivider(color = Color.Black.copy(alpha = 0.08f), thickness = 0.5.dp)
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    MarkdownTable(t.header, t.rows, imageBase, repoFull, linkBase, onLink) { viewing = it }
                }
            }
        }
    }
}

/** 全屏图片预览：黑色底、双指缩放/拖动，右上角保存原图到 Download/GitBook/images/项目名_时间戳.后缀。 */
@Composable
private fun ImageViewDialog(img: Img, repoFull: String?, onDismiss: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var bitmap by remember(img.url) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(img.url) {
        bitmap = runCatching { Thumbnails.load(img.url, 2400) }.getOrNull()
    }
    var scale by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var saving by remember { mutableStateOf(false) }

    fun saveImage() {
        if (saving) return
        saving = true
        scope.launch {
            val ext = img.url.substringBefore('?').substringAfterLast('.', "").lowercase()
                .takeIf { it in listOf("png", "jpg", "jpeg", "gif", "webp") } ?: "png"
            val project = repoFull?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "GitBook"
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                .format(java.util.Date())
            val name = "${project}_${stamp}.${ext}"
            val bytes = Thumbnails.fetchBytes(img.url)
            val saved = bytes?.let { cn.wqwlkj.gitbook.data.Downloads.save(it, name, cn.wqwlkj.gitbook.data.Downloads.mime(name), "images") }
            saving = false
            android.widget.Toast.makeText(
                context,
                if (saved != null) "已保存到 Download/GitBook/images/$name" else "保存失败",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            val loaded = bitmap
            if (loaded != null) {
                androidx.compose.foundation.Image(
                    bitmap = loaded,
                    contentDescription = img.alt,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(img.url) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 6f)
                                offset = if (scale > 1f) offset + pan else androidx.compose.ui.geometry.Offset.Zero
                            }
                        }
                        // 单击：放大状态下先回到原尺寸，未缩放时直接关闭（习惯操作）
                        .pointerInput(img.url) {
                            detectTapGestures {
                                if (scale > 1f) {
                                    scale = 1f
                                    offset = androidx.compose.ui.geometry.Offset.Zero
                                } else onDismiss()
                            }
                        }
                        .graphicsLayer {
                            scaleX = scale; scaleY = scale
                            translationX = offset.x; translationY = offset.y
                        },
                )
            } else {
                androidx.compose.material3.CircularProgressIndicator(
                    Modifier.size(30.dp), strokeWidth = 2.dp, color = Color.White,
                )
            }
            Row(
                Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = 15.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "✕", fontSize = 20.sp, color = Color.White,
                    modifier = Modifier.padding(8.dp).clickable { onDismiss() },
                )
                androidx.compose.material3.Icon(
                    Icons.Filled.Download,
                    contentDescription = "保存",
                    tint = if (saving) Color(0x99FFFFFF) else pop,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0x33FFFFFF))
                        .clickable(enabled = !saving) { saveImage() }
                        .padding(6.dp),
                )
            }
        }
    }
}

/** 表格单元格：内嵌图片（HTML 表格转换而来）渲染成小图，其余文字走链接文本。 */
@Composable
private fun TableCell(
    cell: String,
    imageBase: String?,
    repoFull: String?,
    linkBase: String?,
    onLink: (String) -> Unit,
    onOpen: (Img) -> Unit,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // 单元格一般只有一个图片（可能被链接包裹）；逐个还原成 Img
        val imgs = imgTokenRe.findAll(cell).mapNotNull { m ->
            val g = m.groupValues
            val linked = m.value.startsWith("[![")
            val alt = if (linked) g[1] else g[4]
            val src = if (linked) g[2] else g[5]
            val link = if (linked) resolveLinkUrl(g[3], linkBase) else null
            resolveImageUrl(src, imageBase)?.let { Img(it, alt, link) }
        }.toList()
        val text = cell.replace(imgTokenRe, "").trim()
        if (imgs.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                imgs.forEach { img ->
                    MarkdownImage(
                        img, Modifier,
                        onOpen = { onOpen(img) }, onLink = onLink, compact = true,
                    )
                }
            }
        }
        if (text.isNotEmpty()) LinkText(
            annotate(text, pop, repoFull, linkBase),
            fontSize = 13.sp, lineHeight = 18.sp,
            color = color,
            fontWeight = fontWeight,
        )
    }
}

/** README 正文图片：滚动到视口附近才加载（懒加载），失败自动重试；位图 Fit 限高，解不了的 SVG 徽章显示为 alt 胶囊；点击全屏预览（被链接包裹时点开链接）。 */
@Composable
private fun MarkdownImage(
    img: Img,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit = {},
    onLink: (String) -> Unit = {},
    compact: Boolean = false,
) {
    var bitmap by remember(img.url) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var failed by remember(img.url) { mutableStateOf(false) }
    var retry by remember(img.url) { mutableIntStateOf(0) }
    var visible by remember(img.url) { mutableStateOf(false) }
    // 懒加载闸门：未进入视口（下方多留 200dp 预热区）前不发起请求
    val density = androidx.compose.ui.platform.LocalDensity.current
    val screenH = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val preloadPx = with(density) { (screenH + 200).dp.toPx() }
    val gate = if (visible) Modifier else Modifier.onGloballyPositioned { coords ->
        val y = coords.positionInRoot().y
        if (y < preloadPx && y + coords.size.height > -preloadPx) visible = true
    }
    LaunchedEffect(img.url, visible, retry) {
        if (!visible) return@LaunchedEffect
        var attempt = 0
        while (true) {
            try {
                val loaded = Thumbnails.load(img.url, 760)
                if (loaded != null) {
                    bitmap = loaded
                    failed = false
                } else {
                    failed = true
                }
                break
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                // 连接超时/网络抖动：退避重试，5 次仍失败才显示 alt 胶囊（点击可重试）
                attempt += 1
                if (attempt >= 5) {
                    failed = true
                    break
                }
                delay(500L * attempt)
            }
        }
    }
    val loaded = bitmap
    val open: () -> Unit = { img.link?.let(onLink) ?: onOpen() }
    Box(modifier.then(gate)) {
        when {
            loaded != null -> Box(
                (if (compact) Modifier.size(40.dp) else Modifier.fillMaxWidth().height(170.dp)).clickable { open() },
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.Image(
                    bitmap = loaded,
                    contentDescription = img.alt,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            failed && img.alt.isNotBlank() -> Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(mist)
                    .clickable { if (img.link != null) onLink(img.link) else { failed = false; retry += 1 } }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(img.alt, fontSize = 12.sp, color = secondaryText, maxLines = 1)
            }
            failed -> Box(
                Modifier.fillMaxWidth().height(34.dp)
                    .clickable { if (img.link != null) onLink(img.link) else { failed = false; retry += 1 } },
            )
            else -> Box(
                modifier = (if (compact) Modifier.size(40.dp) else Modifier.fillMaxWidth().height(90.dp))
                    .clip(RoundedCornerShape(10.dp)).background(mist),
            )
        }
    }
}

/** Markdown 正文文本：链接由 LinkAnnotation + LocalUriHandler 处理，本组件只负责样式与排版。 */
@Composable
private fun LinkText(
    text: AnnotatedString,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
) {
    Text(
        text,
        fontSize = fontSize,
        lineHeight = lineHeight,
        color = color,
        fontWeight = fontWeight,
        textAlign = textAlign,
        modifier = modifier,
    )
}

/**
 * Markdown 表格：列宽按各列最大显示宽度（中文算 2）开方加权——长列更宽但差距压缩；
 * 每列保底 5 字符内容宽（约 35dp），加权算出来再小也不会一字一行。
 * 保底后若总宽超出可用宽度，整表横向滑动（放大概率下多发生在列数多的表）。
 */
@Composable
private fun MarkdownTable(
    header: List<String>,
    rows: List<List<String>>,
    imageBase: String?,
    repoFull: String?,
    linkBase: String?,
    onLink: (String) -> Unit,
    onOpen: (Img) -> Unit,
) {
    val colCount = header.size
    // 列宽按去掉图片标记后的文字长度计算（图片 tokens 的 URL 不该撑宽列）；图片列给一个小基准
    val weights = (0 until colCount).map { c ->
        val cells = sequenceOf(header[c]) + rows.asSequence().mapNotNull { it.getOrNull(c) }
        val longest = cells.maxOfOrNull { cell ->
            val text = cell.replace(imgTokenRe, "")
            val w = text.sumOf { ch -> if (ch.code >= 0x2E80) 2.0 else 1.0 }.toInt()
            if (text.trim() != cell.trim()) maxOf(w, 5) else w
        } ?: 1
        kotlin.math.sqrt(maxOf(longest, 1).toDouble()).toFloat()
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minCol = 55.dp
        val maxMinCol = 120.dp
        val sumW = weights.sum()
        val widths = weights.mapIndexed { c, w ->
            // 保底下限：按该列最长文字的自然宽度估算（上限 120dp，避免超长描述列撑爆整表）
            val textW = (sequenceOf(header[c]) + rows.asSequence().mapNotNull { it.getOrNull(c) })
                .maxOfOrNull { cell ->
                    cell.replace(imgTokenRe, "").trim().sumOf { ch -> if (ch.code >= 0x2E80) 2.0 else 1.0 }.toInt()
                } ?: 0
            val natural = (7.0 * textW + 20.0).dp
            val floor = natural.coerceAtMost(maxMinCol).coerceAtLeast(minCol)
            (maxWidth * (w / sumW)).coerceAtLeast(floor)
        }
        val total = widths.reduce { a, b -> a + b }
        Column(
            Modifier
                .then(if (total > maxWidth) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .width(total)
                .clip(RoundedCornerShape(10.dp))
                .background(paper)
                .border(0.5.dp, Color.Black.copy(alpha = 0.1f), RoundedCornerShape(10.dp)),
        ) {
            Row(Modifier.width(total).background(mist)) {
                header.forEachIndexed { c, cell ->
                    Box(Modifier.width(widths[c]).padding(horizontal = 10.dp, vertical = 8.dp)) {
                        TableCell(
                            cell, imageBase, repoFull, linkBase, onLink, onOpen = onOpen,
                            color = secondaryText, fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            rows.forEachIndexed { r, row ->
                HorizontalDivider(color = Color.Black.copy(alpha = 0.08f), thickness = 0.5.dp)
                Row(Modifier.width(total)) {
                    (0 until colCount).forEach { c ->
                        Box(Modifier.width(widths[c]).padding(horizontal = 10.dp, vertical = 8.dp)) {
                            TableCell(row.getOrElse(c) { "" }, imageBase, repoFull, linkBase, onLink, onOpen = onOpen)
                        }
                    }
                }
                if (r == rows.lastIndex)
                    HorizontalDivider(color = Color.Black.copy(alpha = 0.08f), thickness = 0.5.dp)
            }
        }
    }
}
