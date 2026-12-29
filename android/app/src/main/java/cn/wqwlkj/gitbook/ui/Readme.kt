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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Account
import cn.wqwlkj.gitbook.data.Project
import kotlinx.coroutines.launch

/** README 解析，对应 Repository.swift 的 Readme 枚举。 */
object Readme {

    /** 从 README 原文提取预览图（最多 6 张），过滤徽章/logo 等。 */
    fun previewImages(text: String, project: Project): List<String> {
        val base = "https://raw.githubusercontent.com/${project.fullName}/${project.defaultBranch ?: "HEAD"}/"
        val candidates = Regex("!\\[[^\\]]*\\]\\(([^)\\n]+)\\)|<img[^>]*?src=[\"']([^\"']+)[\"']")
            .findAll(text)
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

    /** 纯文本化（供摘要等场景）：去掉 HTML 标签与图片标记，收敛空行。 */
    fun render(text: String): String =
        text.replace(Regex("<[^>\\n]+>"), "")
            .replace(Regex("!\\[[^\\]]*\\]\\([^\\n)]*\\)"), "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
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

/** Markdown 图片项：url 已解析为绝对地址；alt 兼作 SVG 徽章的胶囊文字。 */
data class Img(val url: String, val alt: String)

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
private val imgLineRe = Regex("!\\[([^\\]]*)\\]\\(([^)\\s]+)\\)")
/** 表格分隔行：只含 | - : 空格 且至少有一个 -。 */
private val tableDelimiterRe = Regex("^\\|?[\\s:|-]+$")
/** GFM 任务列表前缀：- [ ] / - [x] */
private val taskListRe = Regex("^\\[( |x|X)\\]\\s*")
/** HTML 图片标签（议题正文常见，可跨多行）：提取 src。 */
private val imgTagRe = Regex("<img\\b[^>]*?\\bsrc=[\"']([^\"']+)[\"'][^>]*>", RegexOption.IGNORE_CASE)

/** <img src="..."> 标签统一转成独立行的 ![](src)，交给既有 Markdown 图片管线渲染。 */
private fun normalizeImageTags(raw: String): String =
    imgTagRe.replace(raw) { m ->
        val src = m.groupValues[1].trim()
        if (src.isEmpty()) "" else "\n\n![]($src)\n\n"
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
    s = normalizeImageTags(s)
    // 纯图片链接 <a href>![](x)</a> → ![](x)
    s = s.replace(Regex("(?i)<a\\s[^>]*>\\s*(!\\[[^\\]]*\\]\\([^)\\s]*\\))\\s*</a>"), "$1")
    // 其余 <a href="U">t</a> → [t](U)
    s = s.replace(Regex("(?i)<a\\s[^>]*?href=[\"']([^\"']+)[\"'][^>]*>([^<\\n]*)</a>"), "[$2]($1)")
    s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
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

/** 行级解析：HTML 预处理后，切成标题/段落/代码块/引用/列表/表格/分隔线。 */
private fun parse(raw0: String, imageBase: String? = null): List<Block> {
    val raw = prep(raw0)
    val rawLines = raw.lines()
    val cleaned = raw
        .replace(Regex("<[^>\\n]+>"), "")
        .replace(Regex("!\\[[^\\]]*\\]\\([^\\n)]*\\)"), "")
    val blocks = mutableListOf<Block>()
    // 整行都是图片的行（徽章行等）提前登记，行号与 cleaned 对齐
    val imageLines = mutableMapOf<Int, List<Img>>()
    raw.lines().forEachIndexed { idx, l ->
        val t = l.trim()
        if (t.isEmpty()) return@forEachIndexed
        val matches = imgLineRe.findAll(t).toList()
        if (matches.isNotEmpty() && t.replace(imgLineRe, " ").isBlank()) {
            val items = matches.mapNotNull { m ->
                resolveImageUrl(m.groupValues[2], imageBase)?.let { Img(it, m.groupValues[1]) }
            }
            if (items.isNotEmpty()) imageLines[idx] = items
        }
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
 * repoFull：#123 引用链接解析到对应仓库的 issues（null 时 #123 按普通文本处理）。
 */
private fun annotate(text0: String, linkColor: Color, repoFull: String? = null): AnnotatedString = buildAnnotatedString {
    val text = emoji(text0)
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
            g[5].isNotEmpty() -> {
                pushStringAnnotation("URL", g[6])
                withStyle(
                    SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                ) { append(g[5]) }
                pop()
            }
            g[7].isNotEmpty() -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(g[7]) }
            g[8].isNotEmpty() -> {
                // @提及 用内部协议标记，点击进 App 内作者主页（见 withUserLinks）
                pushStringAnnotation("URL", "gitbook-user://${g[8]}")
                withStyle(SpanStyle(color = linkColor)) { append("@${g[8]}") }
                pop()
            }
            g[9].isNotEmpty() -> {
                val refUrl = repoFull?.let { "https://github.com/$it/issues/${g[9]}" }
                if (refUrl == null) append("#${g[9]}")
                else {
                    pushStringAnnotation("URL", refUrl)
                    withStyle(SpanStyle(color = linkColor)) { append("#${g[9]}") }
                    pop()
                }
            }
            g[10].isNotEmpty() -> {
                pushStringAnnotation("URL", g[10])
                withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) { append(g[10]) }
                pop()
            }
        }
        last = m.range.last + 1
    }
    if (last < text.length) append(text.substring(last))
}

/** Markdown 内链接的统一处理：@提及（gitbook-user:// 前缀）进 App 内作者主页，其余走浏览器。 */
fun withUserLinks(onPush: (Route) -> Unit, openWeb: (String) -> Unit): (String) -> Unit = { url ->
    if (url.startsWith("gitbook-user://")) {
        onPush(Route.Author(Account(login = url.removePrefix("gitbook-user://")), null))
    } else openWeb(url)
}

/** 「阅读」模式的 Markdown 正文渲染。imageBase：仓库内相对路径图片的解析基准；repoFull：#数字 议题引用的解析上下文，兼作图片保存的项目名。 */
@Composable
fun MarkdownBody(text: String, onLink: (String) -> Unit, imageBase: String? = null, repoFull: String? = null) {
    val blocks = remember(text) { parse(text, imageBase) }
    var viewing by remember { mutableStateOf<Img?>(null) }
    var tableZoom by remember { mutableStateOf<Block.Table?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
        blocks.forEach { block ->
            when (block) {
                is Block.Heading -> Text(
                    annotate(block.text, pop, repoFull),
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
                    annotate(block.text, pop, repoFull),
                    fontSize = 15.sp, lineHeight = 23.sp,
                    onLink = onLink,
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
                        annotate(block.text, pop, repoFull),
                        fontSize = 14.sp, lineHeight = 21.sp,
                        color = secondaryText,
                        onLink = onLink,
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
                                annotate(item, pop, repoFull),
                                fontSize = 15.sp, lineHeight = 23.sp,
                                onLink = onLink,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                is Block.Table -> Box(Modifier.fillMaxWidth()) {
                    MarkdownTable(block.header, block.rows, imageBase, repoFull, onLink) { viewing = it }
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
                            chunk.forEach { img -> MarkdownImage(img, Modifier.weight(1f), onOpen = { viewing = img }) }
                        }
                    }
                }
                Block.Rule -> HorizontalDivider(color = Color.Black.copy(alpha = 0.1f))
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
                    MarkdownTable(t.header, t.rows, imageBase, repoFull, onLink) { viewing = it }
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
    onLink: (String) -> Unit,
    onOpen: (Img) -> Unit,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val imgs = imgLineRe.findAll(cell).toList()
        val text = cell.replace(imgLineRe, "").trim()
        if (imgs.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                imgs.forEach { m ->
                    val url = resolveImageUrl(m.groupValues[2], imageBase)
                    if (url != null) {
                        val img = Img(url, m.groupValues[1])
                        MarkdownImage(img, Modifier.weight(imgs.size.toFloat()), onOpen = { onOpen(img) })
                    }
                }
            }
        }
        if (text.isNotEmpty()) LinkText(
            annotate(text, pop, repoFull),
            fontSize = 13.sp, lineHeight = 18.sp,
            onLink = onLink,
            color = color,
            fontWeight = fontWeight,
        )
    }
}

/** README 正文图片：位图直接显示（Fit 限高），SVG 徽章等解不了的显示为 alt 文字胶囊；点击全屏预览。 */
@Composable
private fun MarkdownImage(img: Img, modifier: Modifier = Modifier, onOpen: () -> Unit = {}) {
    var bitmap by remember(img.url) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var failed by remember(img.url) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(img.url) {
        bitmap = runCatching { Thumbnails.load(img.url, 760) }.getOrNull()
        if (bitmap == null) failed = true
    }
    val loaded = bitmap
    when {
        loaded != null -> Box(
            modifier.height(170.dp).clickable { onOpen() },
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
            modifier
                .clip(RoundedCornerShape(9.dp))
                .background(mist)
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Text(img.alt, fontSize = 12.sp, color = secondaryText, maxLines = 1)
        }
        failed -> Box(modifier.height(34.dp))
        else -> Box(modifier.height(90.dp).clip(RoundedCornerShape(10.dp)).background(mist))
    }
}

/** 带链接点击的文本：点击命中 URL 注解时回调（走统一的浏览器选择逻辑）。 */
@Composable
private fun LinkText(
    text: AnnotatedString,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    onLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        fontSize = fontSize,
        lineHeight = lineHeight,
        color = color,
        fontWeight = fontWeight,
        textAlign = textAlign,
        onTextLayout = { layout = it },
        modifier = modifier.pointerInput(text) {
            detectTapGestures { pos ->
                layout?.let { l ->
                    val offset = l.getOffsetForPosition(pos)
                    l.layoutInput.text.getStringAnnotations("URL", offset, offset)
                        .firstOrNull()?.item?.let(onLink)
                }
            }
        },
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
    onLink: (String) -> Unit,
    onOpen: (Img) -> Unit,
) {
    val colCount = header.size
    val weights = (0 until colCount).map { c ->
        val longest = (sequenceOf(header[c]) + rows.asSequence().mapNotNull { it.getOrNull(c) })
            .maxOfOrNull { w -> w.sumOf { ch -> if (ch.code >= 0x2E80) 2.0 else 1.0 }.toInt() } ?: 1
        kotlin.math.sqrt(maxOf(longest, 1).toDouble()).toFloat()
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minCol = 55.dp
        val sumW = weights.sum()
        val widths = weights.map { maxWidth * (it / sumW) }.map { it.coerceAtLeast(minCol) }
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
                            cell, imageBase, repoFull, onLink, onOpen = onOpen,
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
                            TableCell(row.getOrElse(c) { "" }, imageBase, repoFull, onLink, onOpen = onOpen)
                        }
                    }
                }
                if (r == rows.lastIndex)
                    HorizontalDivider(color = Color.Black.copy(alpha = 0.08f), thickness = 0.5.dp)
            }
        }
    }
}
