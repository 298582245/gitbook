package cn.wqwlkj.gitbook.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import java.util.regex.Matcher
import java.util.regex.Pattern

/** GitHub Light 配色的语法高亮，纯本地正则分词，无第三方依赖。 */
private val KEYWORDS = setOf(
    // C 系 / JVM / Go / Rust / Swift / Dart / JS / TS / PHP
    "abstract", "as", "async", "await", "bool", "boolean", "break", "byte", "case", "catch", "char", "class",
    "const", "continue", "debugger", "default", "defer", "do", "double", "elif", "else", "enum", "event",
    "export", "extends", "extension", "extern", "final", "finally", "float", "for", "foreach", "from",
    "func", "function", "get", "global", "go", "goto", "if", "impl", "implements", "import", "in", "inline",
    "instanceof", "int", "interface", "internal", "is", "let", "long", "match", "mut", "namespace", "new",
    "nil", "nonlocal", "not", "null", "operator", "or", "override", "package", "pass", "private", "protected",
    "public", "raise", "readonly", "ref", "return", "sealed", "self", "set", "short", "signed", "sizeof",
    "static", "struct", "super", "suspend", "switch", "synchronized", "template", "this", "throw", "throws",
    "trait", "transient", "try", "type", "typealias", "typeof", "union", "unsafe", "use", "using", "val",
    "var", "virtual", "void", "volatile", "when", "where", "while", "with", "yield",
    // 字面量
    "true", "false", "True", "False", "None", "null", "nil", "undefined",
    // Python 特有
    "and", "assert", "def", "del", "except", "lambda", "elif",
)

private val KEYWORD_STYLE = SpanStyle(color = androidx.compose.ui.graphics.Color(0xFFCF222E))
private val STRING_STYLE = SpanStyle(color = androidx.compose.ui.graphics.Color(0xFF0A3069))
private val COMMENT_STYLE = SpanStyle(
    color = androidx.compose.ui.graphics.Color(0xFF6E7781),
    fontStyle = FontStyle.Italic,
)
private val NUMBER_STYLE = SpanStyle(color = androidx.compose.ui.graphics.Color(0xFF0550AE))

/** 使用 # 行注释的扩展名。 */
private val HASH_LANGS = setOf(
    "py", "rb", "sh", "bash", "zsh", "yml", "yaml", "toml", "r", "conf", "ini",
    "pl", "tf", "properties", "gradle", "gitignore", "cfg", "env",
)
/** 使用 -- 行注释的扩展名。 */
private val DASH_LANGS = setOf("sql", "lua", "hs")

// 分词顺序即优先级：注释 → 字符串 → 语言行注释 → 数字 → 单词。分组号 1..5 固定。
private val genericToken = Pattern.compile(
    "(//[^\\n]*|/\\*[\\s\\S]*?\\*/|<!--[\\s\\S]*?-->)" +
        "|(\"\"\"[\\s\\S]*?\"\"\"|'''[\\s\\S]*?'''|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|`(?:\\\\.|[^`\\\\])*`)" +
        "|(#[^\\n]*|--[^\\n]*)" +
        "|(0[xX][0-9a-fA-F_]+|\\b\\d[\\d_]*(?:\\.[\\d_]+)?(?:[eE][+-]?\\d+)?[fFlLuU]?\\b)" +
        "|([A-Za-z_@]\\w*)"
)

/** 把源码转成带高亮 span 的 AnnotatedString。 */
fun highlightCode(code: String, fileName: String): AnnotatedString {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    val hashComment = ext in HASH_LANGS
    val dashComment = ext in DASH_LANGS
    return buildAnnotatedString {
        val m: Matcher = genericToken.matcher(code)
        var last = 0
        while (m.find()) {
            appendRaw(code, last, m.start())
            val style = when {
                m.group(1) != null -> COMMENT_STYLE
                m.group(2) != null -> STRING_STYLE
                m.group(3) != null -> when {
                    m.group(3).startsWith("#") && hashComment -> COMMENT_STYLE
                    m.group(3).startsWith("--") && dashComment -> COMMENT_STYLE
                    else -> null
                }
                m.group(4) != null -> NUMBER_STYLE
                else -> if (m.group(5) in KEYWORDS) KEYWORD_STYLE else null
            }
            if (style != null) withStyle(style) { append(m.group()) } else appendRaw(code, m.start(), m.end())
            last = m.end()
        }
        appendRaw(code, last, code.length)
    }
}

private fun AnnotatedString.Builder.appendRaw(source: String, start: Int, end: Int) {
    if (end > start) append(source, start, end)
}
