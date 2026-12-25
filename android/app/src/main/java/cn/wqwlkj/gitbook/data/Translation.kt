package cn.wqwlkj.gitbook.data

import android.content.Context
import android.content.Intent
import android.icu.util.ULocale
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.function.Consumer
import kotlin.coroutines.resume

/**
 * 翻译，对齐官方安卓版的方案：优先系统设备端翻译（API 33+ 的 TranslationManager），
 * 低版本或失败时把文本交给系统里注册 PROCESS_TEXT 的翻译工具（Google 翻译、MIUI 翻译等）。
 */
object Translation {

    private const val MAX_CHARS = 15000

    /** 应用内设备端翻译仅在 API 33+ 公开；低版本直接走外部工具。 */
    fun inAppSupported(): Boolean = Build.VERSION.SDK_INT >= 33

    /** 设备端翻译；不可用或失败返回 null，由调用方降级为外部工具。 */
    suspend fun onDevice(context: Context, text: String): String? {
        if (Build.VERSION.SDK_INT < 33) return null
        return runCatching { OnDevice.translate(context, text.take(MAX_CHARS)) }.getOrNull()
    }

    /** 交给注册了 ACTION_PROCESS_TEXT 的翻译工具处理，返回 false 表示手机上没有可用工具。 */
    fun openExternal(context: Context, text: String): Boolean {
        val intent = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, text.take(MAX_CHARS))
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        }
        if (context.packageManager.resolveActivity(intent, 0) == null) return false
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }
}

/** API 33+ 系统设备端翻译（作者安卓版同款 android.view.translation）。 */
@RequiresApi(33)
private object OnDevice {

    private fun spec(tag: String) = android.view.translation.TranslationSpec(
        ULocale(tag), android.view.translation.TranslationSpec.DATA_FORMAT_TEXT,
    )

    suspend fun translate(context: Context, text: String): String? = withContext(Dispatchers.Main) {
        val manager = context.getSystemService(android.view.translation.TranslationManager::class.java)
            ?: return@withContext null
        val target = java.util.Locale.getDefault().toLanguageTag().ifBlank { "zh" }
        val translationContext = android.view.translation.TranslationContext.Builder(
            spec("en"), spec(target),
        ).build()

        // 申请 Translator（首次可能触发语言包下载）
        val translator: android.view.translation.Translator = withTimeoutOrNull(8000) {
            suspendCancellableCoroutine<android.view.translation.Translator?> { cont ->
                runCatching {
                    manager.createOnDeviceTranslator(
                        translationContext, context.mainExecutor,
                        Consumer<android.view.translation.Translator> { value -> cont.resume(value) },
                    )
                }.onFailure { cont.resume(null) }
            }
        } ?: return@withContext null

        try {
            withTimeoutOrNull(20000) {
                suspendCancellableCoroutine<String?> { cont ->
                    val signal = CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    var done = false
                    translator.translate(
                        android.view.translation.TranslationRequest.Builder()
                            .setTranslationRequestValues(
                                listOf(android.view.translation.TranslationRequestValue.forText(text))
                            )
                            .build(),
                        signal, context.mainExecutor,
                        Consumer<android.view.translation.TranslationResponse> { response ->
                            if (done) return@Consumer
                            done = true
                            val out = if (
                                response.translationStatus ==
                                android.view.translation.TranslationResponse.TRANSLATION_STATUS_SUCCESS
                            ) {
                                response.translationResponseValues.get(0)?.text?.toString()
                            } else null
                            cont.resume(out)
                        },
                    )
                }
            }
        } finally {
            runCatching { translator.destroy() }
        }
    }
}
