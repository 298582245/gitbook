package cn.wqwlkj.gitbook.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.util.concurrent.atomic.AtomicLong

/** 登录状态机，对应 Swift 的 GitHubSignIn（MainActor → Compose 状态 + 单协程任务）。 */
class GitHubSignIn(
    private val oauth: GitHubOAuth = GitHubOAuth.live,
    private val verify: suspend (GitHubCredential) -> Account = { GitHub.shared.connect(it) },
) {
    enum class Phase { IDLE, WEB, EXCHANGING, REQUESTING, CODE, VERIFYING, RETRY_VERIFICATION, CONNECTED }

    data class State(
        val phase: Phase = Phase.IDLE,
        val challenge: GitHubOAuth.Challenge? = null,
        val message: String? = null,
        val copied: Boolean = false,
        val opened: Boolean = false,
        val offline: Boolean = false,
    )

    var state by mutableStateOf(State())
        private set
    /** AccountPage 依据前后台暂停轮询，对应 Swift 的 inBackground。 */
    var inBackground: Boolean = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null
    private val generation = AtomicLong(0)
    private var pending: GitHubCredential? = null

    private fun update(transform: (State) -> State) {
        state = transform(state)
    }

    // MARK: 网页登录（Custom Tabs / 系统浏览器 + deep link 回调）

    fun startWeb(library: Library) {
        cancel()
        val id = generation.incrementAndGet()
        update { it.copy(phase = Phase.WEB, message = null) }
        work = scope.launch {
            try {
                val session = oauth.webSession()
                // 打开系统浏览器等待授权，deep link 回调经 MainActivity 送达
                val url = awaitCallback(session.url)
                if (generation.get() != id) return@launch
                update { it.copy(phase = Phase.EXCHANGING) }
                val grant = oauth.exchange(url, session)
                if (generation.get() != id) return@launch
                pending = grant
                update { it.copy(phase = Phase.VERIFYING) }
                verifyPending(library, id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation.get() != id) return@launch
                cancel()
                update { it.copy(message = e.userMessage) }
            }
        }
    }

    // MARK: 设备授权

    fun start(library: Library) {
        cancel()
        val id = generation.incrementAndGet()
        update { it.copy(phase = Phase.REQUESTING, message = null) }
        work = scope.launch {
            try {
                val code = oauth.begin()
                if (generation.get() != id) return@launch
                update { it.copy(phase = Phase.CODE, challenge = code) }
                val grant = oauth.authorize(
                    code,
                    isBackground = { inBackground },
                    connectionChanged = { online ->
                        if (generation.get() == id) update { it.copy(offline = !online) }
                    },
                )
                if (generation.get() != id) return@launch
                pending = grant
                update { it.copy(phase = Phase.VERIFYING, challenge = null) }
                verifyPending(library, id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation.get() != id) return@launch
                val requesting = state.phase == Phase.REQUESTING
                cancel()
                update {
                    it.copy(
                        message = if (requesting && e.temporaryLoginFailure)
                            "暂时无法从 GitHub 获取授权码，请检查网络后再试。" else e.userMessage
                    )
                }
            }
        }
    }

    /** 复制授权码；andOpen 时跳转 GitHub 设备验证页（浏览器关闭与否不代表结果，以轮询为准）。 */
    fun copyCode(andOpen: Boolean) {
        val code = state.challenge ?: return
        if (state.phase != Phase.CODE || code.expiration <= System.currentTimeMillis()) return
        val context = App.context
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(
            ClipData.newPlainText("GitHub 授权码", code.userCode)
        )
        update { it.copy(copied = true, message = null) }
        if (!andOpen) return
        openBrowser(GitHubOAuth.VERIFICATION_URL)
        update { it.copy(opened = true) }
    }

    fun retryVerification(library: Library) {
        if (state.phase != Phase.RETRY_VERIFICATION || pending == null) return
        val id = generation.get()
        update { it.copy(phase = Phase.VERIFYING) }
        work = scope.launch { verifyPending(library, id) }
    }

    private suspend fun verifyPending(library: Library, id: Long) {
        val grant = pending ?: return
        if (generation.get() != id) return
        update { it.copy(message = null) }
        for (attempt in 0..2) {
            try {
                if (attempt > 0) oauth.wait(attempt * 2)
                val account = verify(grant)
                if (generation.get() != id) return
                val same = library.data.value.account == account
                if (!library.edit { it.copy(account = account) }) {
                    runCatching { GitHub.shared.disconnect() }
                    if (generation.get() != id) return
                    pending = grant
                    update {
                        it.copy(
                            phase = Phase.RETRY_VERIFICATION,
                            message = "GitHub 已授权，但未能保存账号。请检查本机存储后重试。",
                        )
                    }
                    return
                }
                if (same) scope.launch { library.syncFollowing() }
                pending = null
                update { it.copy(phase = Phase.CONNECTED, message = null) }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation.get() != id) return
                if (e.temporaryLoginFailure && attempt < 2) {
                    update { it.copy(message = "GitHub 已授权，正在重试读取账号…") }
                    continue
                }
                pending = grant
                update {
                    it.copy(
                        phase = Phase.RETRY_VERIFICATION,
                        message = if (e.temporaryLoginFailure)
                            "GitHub 已授权，但暂时无法读取账号。网络恢复后可直接重试，无需再次授权。"
                        else "GitHub 已授权，读取账号时遇到问题。${e.userMessage}",
                    )
                }
                return
            }
        }
    }

    fun cancel() {
        generation.incrementAndGet()
        work?.cancel()
        work = null
        pendingCallback?.cancel()
        pending = null
        state = State()
    }

    // MARK: deep link 回调管道

    private var pendingCallback: kotlinx.coroutines.CancellableContinuation<String>? = null

    /** 打开浏览器完成授权（经 BrowserOpener 尊重用户选择的浏览器）。 */
    private fun openBrowser(url: String) {
        BrowserOpener.open(url)
    }

    private suspend fun awaitCallback(url: String): String = suspendCancellableCoroutine { cont ->
        try {
            openBrowser(url)
        } catch (e: Exception) {
            cont.cancel(ServiceError("无法打开浏览器完成 GitHub 登录。"))
            return@suspendCancellableCoroutine
        }
        pendingCallback = cont
        cont.invokeOnCancellation { if (pendingCallback === cont) pendingCallback = null }
    }

    companion object {
        val shared = GitHubSignIn()

        /** MainActivity 把 cn.wqwlkj.gitbook://oauth/callback 转发到这里。 */
        fun onCallback(url: String) {
            val cont = shared.pendingCallback
            shared.pendingCallback = null
            cont?.resume(url) {}
        }
    }
}
