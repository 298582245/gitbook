package cn.wqwlkj.gitbook.data

import io.github.yinvoker.foxlet.ExternalModel
import io.github.yinvoker.foxlet.Foxlet
import io.github.yinvoker.foxlet.LanguagePair
import io.github.yinvoker.foxlet.ModelFiles
import io.github.yinvoker.foxlet.Threading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 离线翻译：foxlet-translate（Bergamot/Marian 引擎 + Mozilla Firefox Translations 模型）。
 * 英→中模型随包放在 assets/translation/，首次使用复制到私有目录后按外部模型加载；
 * 翻译全程在本机执行，不联网、不上传文本。模型 MPL-2.0 / 引擎 MIT，许可随包附带。
 */
object Translation {

    private const val MAX_CHARS = 15000
    private const val ASSET_DIR = "translation"
    private val pair = LanguagePair("en", "zh-Hans")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    /** null = 尚未初始化；true = 模型就绪；false = 初始化失败（原因见 lastError）。 */
    val modelState = MutableStateFlow<Boolean?>(null)
    var lastError: String? = null
        private set

    private var foxlet: Foxlet? = null
    private var model: ExternalModel? = null

    /** 是否包含任何中文字符（自动翻译策略：含中文的内容不自动翻，需要时手动点「译」）。 */
    fun containsChinese(text: String): Boolean =
        text.take(4000).any { ch -> ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF }

    /** 文本是否需要翻译（已经基本是中文则跳过）。 */
    fun needsTranslate(text: String): Boolean {
        val sample = text.take(4000)
        if (sample.isBlank()) return false
        var cjk = 0
        var latin = 0
        sample.forEach { ch ->
            when (ch.code) {
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> cjk++
                in 0x41..0x5A, in 0x61..0x7A -> latin++
            }
        }
        return latin > cjk
    }

    /**
     * 翻译为简体中文；失败返回 null（lastError 带原因）。
     * 结构保留策略：先剔除 HTML 标签（<img> 转图片行），再按行翻译——
     * 代码围栏/纯图片/纯链接行原样跳过，行首 #/>/列表 前缀保留，表格逐格处理；
     * 行内经 translateInline 保护链接 URL/行内代码/图片，只把纯文本空隙送引擎。
     */
    suspend fun translate(text: String): String? = withContext(Dispatchers.IO) {
        val source = text.take(MAX_CHARS)
        if (source.isBlank()) return@withContext null
        val client = ensureReady() ?: return@withContext null
        val m = model ?: return@withContext null

        // <img src> 转成独立图片行；其余 HTML 标签剔除（整段/整行丢给 NMT 会把标签和链接搅碎）
        val imgRe = Regex("<img\\b[^>]*?\\bsrc=[\"']([^\"']+)[\"'][^>]*>", RegexOption.IGNORE_CASE)
        val html = imgRe.replace(source) { tag ->
            val src = tag.groupValues[1].trim()
            if (src.isEmpty()) "" else "\n\n![]($src)\n\n"
        }.replace(Regex("<[^>\\n]+>"), "")

        val prefixRe = Regex("^(#{1,6}\\s+|>\\s*|[-*+]\\s+|\\d{1,3}[.)]\\s+)")
        val pureImageRe = Regex("^!\\[[^\\]]*\\]\\([^)\\s]+\\)$")
        val pureLinkRe = Regex("^https?://\\S+$")
        var inFence = false
        val out = mutableListOf<String>()
        for (line in html.lines()) {
            val t = line.trim()
            if (t.startsWith("```") || t.startsWith("~~~")) {
                inFence = !inFence
                out.add(line)
                continue
            }
            if (inFence || t.isEmpty() || !needsTranslate(t) ||
                pureImageRe.matches(t) || pureLinkRe.matches(t)
            ) {
                out.add(line)
                continue
            }
            if (t.startsWith("|")) {
                // 表格行：按 | 拆格逐格翻，分隔行(---)自动因 needsTranslate 跳过
                val cells = mutableListOf<String>()
                var failed = false
                for (cell in t.split("|")) {
                    val c = cell.trim()
                    if (c.isBlank() || !needsTranslate(c)) {
                        cells.add(cell)
                        continue
                    }
                    val r = translateInline(c, client, m)
                    if (r == null) {
                        failed = true
                        break
                    }
                    cells.add(" $r ")
                }
                if (failed) return@withContext null
                out.add(cells.joinToString("|"))
                continue
            }
            val prefix = prefixRe.find(t)?.value ?: ""
            val rest = t.removePrefix(prefix)
            if (rest.isBlank() || !needsTranslate(rest)) {
                out.add(line)
                continue
            }
            out.add(prefix + (translateInline(rest, client, m) ?: return@withContext null))
        }
        out.joinToString("\n")
    }

    /** 行内结构保护：行内代码/图片原样，链接只翻文字保 URL，粗体递归处理内部，纯文本空隙送引擎。 */
    private suspend fun translateInline(s: String, client: Foxlet, m: ExternalModel): String? {
        val spanRe = Regex(
            "(`[^`\\n]+`" +
                "|!\\[[^\\]\\n]*\\]\\([^)\\n\\s]*\\)" +
                "|\\[[^\\]\\n]*\\]\\([^)\\n\\s]*\\)" +
                "|\\*\\*[^*\\n]+?\\*\\*)",
        )
        suspend fun raw(part: String): String? =
            runCatching { client.translator.translate(part, m) }
                .onFailure { lastError = it.userMessage }
                .getOrNull()

        suspend fun plainGap(part: String): String? {
            val core = part.trim()
            if (core.isEmpty() || !needsTranslate(core)) return part
            val lead = part.substringBefore(core)
            val trail = part.substringAfterLast(core)
            val r = raw(core) ?: return null
            return lead + r + trail
        }

        val sb = StringBuilder()
        var last = 0
        for (match in spanRe.findAll(s)) {
            sb.append(plainGap(s.substring(last, match.range.first)) ?: return null)
            val span = match.value
            sb.append(
                when {
                    span.startsWith("`") -> span
                    span.startsWith("![") -> span
                    span.startsWith("[") -> {
                        val text = span.substringAfter('[').substringBefore("](")
                        val url = span.substringAfter("](").removeSuffix(")")
                        val t = if (needsTranslate(text)) raw(text) ?: return null else text
                        "[$t]($url)"
                    }
                    else -> {
                        val inner = span.removeSurrounding("**")
                        "**" + (translateInline(inner, client, m) ?: return null) + "**"
                    }
                },
            )
            last = match.range.last + 1
        }
        sb.append(plainGap(s.substring(last)) ?: return null)
        return sb.toString()
    }

    private suspend fun ensureReady(): Foxlet? {
        if (modelState.value == true) return foxlet
        return mutex.withLock {
            if (modelState.value == true) return@withLock foxlet
            runCatching {
                val client = foxlet ?: Foxlet.create(App.context) {
                    translation { threading = Threading.Fixed(2) }
                }.also { foxlet = it }
                model = ExternalModel(
                    pair,
                    ModelFiles.fromDirectory(materializeAssets()).copy(expectedSha256 = SHA256),
                )
                modelState.value = true
                client
            }.onFailure {
                lastError = it.userMessage
                modelState.value = false
            }.getOrNull()
        }
    }

    /** 模型文件必须位于真实文件系统：把 APK 内置资产复制到私有目录（已就绪则跳过）。 */
    private fun materializeAssets(): File {
        val dir = File(App.context.filesDir, ASSET_DIR)
        if (File(dir, "model.enzh.intgemm.alphas.bin").length() == MODEL_SIZE) return dir
        dir.deleteRecursively()
        dir.mkdirs()
        val names = App.context.assets.list(ASSET_DIR) ?: emptyArray()
        for (name in names) {
            App.context.assets.open("$ASSET_DIR/$name").use { input ->
                File(dir, name).outputStream().use { output -> input.copyTo(output, 1 shl 16) }
            }
        }
        return dir
    }

    /** Mozilla 官方发布的模型哈希（assets/translation/model.json），可信发布者校验。 */
    private val SHA256 = mapOf(
        "model.enzh.intgemm.alphas.bin" to "4e5accc141373565ddc8fa1565bceaa8d0c3482a82cab8131c719ebcc6c2157c",
        "lex.50.50.enzh.s2t.bin" to "4a5e5827788060f1d718a8132b69440929387514a045796e9b77f935db68c055",
        "srcvocab.enzh.spm" to "bd9b65504acc6d9726dd281f7defc2adb7c2c22d0688fe2f84697de25197c8c5",
        "trgvocab.enzh.spm" to "aded6993c36e440284d11cec3f6b8aef9c0e43188a772d80be342a713adf223d",
    )

    private const val MODEL_SIZE = 43849787L
}
