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

    /** 翻译为简体中文；失败返回 null（lastError 带原因）。 */
    suspend fun translate(text: String): String? = withContext(Dispatchers.IO) {
        val body = text.take(MAX_CHARS)
        if (body.isBlank()) return@withContext null
        val client = ensureReady() ?: return@withContext null
        val m = model ?: return@withContext null
        runCatching { client.translator.translate(body, m) }
            .onFailure { lastError = it.userMessage }
            .getOrNull()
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
