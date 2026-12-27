package cn.wqwlkj.gitbook.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** 下载中心：单文件 / 整仓 ZIP 的队列、进度与速度，供「我的 → 下载」展示；历史持久化到本机。 */
object DownloadCenter {

    enum class State { RUNNING, DONE, FAILED }

    data class Task(
        val key: String,
        val repo: String,          // 项目名（展示 + 下载子目录）
        val repoFull: String,      // owner/repo，重试用
        val title: String,         // 文件名
        val kind: String,          // "文件" / "ZIP"
        val path: String? = null,  // 文件在仓库中的路径，重试用
        val branch: String? = null,
        var downloaded: Long = 0,
        var total: Long = -1,      // -1 = 未知大小
        var state: State = State.RUNNING,
        var speed: Long = 0,       // 字节/秒
        var error: String? = null,
    )

    @Serializable
    private data class Saved(
        val key: String,
        val repo: String,
        val repoFull: String,
        val title: String,
        val kind: String,
        val path: String? = null,
        val branch: String? = null,
        val downloaded: Long = 0,
        val total: Long = -1,
        val state: Int = 0,        // 0=进行中(重启后视为中断) 1=完成 2=失败
        val error: String? = null,
    )

    val tasks = MutableStateFlow<List<Task>>(emptyList())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val file: File by lazy { File(App.context.filesDir, "download_history.json") }

    init {
        // 启动时恢复历史；上次进行中的任务标记为中断，点击可重试
        val restored = runCatching {
            if (!file.exists()) null
            else AppJson.decodeFromString<List<Saved>>(file.readText()).map { saved ->
                val task = saved.toTask()
                if (task.state == State.RUNNING) task.copy(state = State.FAILED, error = "下载被中断，点击重试")
                else task
            }
        }.getOrNull() ?: emptyList()
        tasks.value = restored
    }

    private fun Saved.toTask() = Task(
        key = key, repo = repo, repoFull = repoFull, title = title, kind = kind,
        path = path, branch = branch, downloaded = downloaded, total = total,
        state = when (state) { 1 -> State.DONE; 2 -> State.FAILED; else -> State.RUNNING },
        error = error,
    )

    private fun persist() {
        val snapshot = synchronized(lock) { tasks.value }
        val list = snapshot.map {
            Saved(
                it.key, it.repo, it.repoFull, it.title, it.kind, it.path, it.branch,
                it.downloaded, it.total,
                when (it.state) { State.DONE -> 1; State.FAILED -> 2; else -> 0 },
                it.error,
            )
        }
        runCatching { file.writeText(AppJson.encodeToString<List<Saved>>(list)) }
    }

    private fun upsert(task: Task) {
        synchronized(lock) {
            tasks.value = tasks.value.filterNot { it.key == task.key } + task
        }
        persist()
    }

    private fun update(key: String, block: (Task) -> Unit) {
        synchronized(lock) {
            tasks.value = tasks.value.map {
                if (it.key == key) {
                    // 必须 copy 出新实例：原地改字段会让新旧列表相等，StateFlow 不发射、页面不刷新
                    val fresh = it.copy()
                    block(fresh)
                    fresh
                } else it
            }
        }
    }

    private fun finish(key: String, state: State, error: String?) {
        update(key) {
            it.state = state
            it.speed = 0
            it.error = error
        }
        persist()
    }

    private fun running(key: String): Boolean = synchronized(lock) {
        tasks.value.any { it.key == key && it.state == State.RUNNING }
    }

    /** 清空列表并停止进行中的下载。 */
    fun clear() {
        synchronized(lock) { tasks.value = emptyList() }
        jobs.values.forEach { runCatching { it.cancel() } }
        jobs.clear()
        runCatching { file.delete() }
    }

    fun bytesText(size: Long): String = when {
        size >= 1_048_576 -> String.format(java.util.Locale.US, "%.1f MB", size / 1048576.0)
        size >= 1024 -> String.format(java.util.Locale.US, "%.1f KB", size / 1024.0)
        else -> "$size B"
    }

    /** 单文件：走 contents raw 接口流式写盘，带鉴权（OAuth 或 PAT 兜底）。 */
    fun file(project: Project, path: String, name: String, branch: String?) =
        startFile(project.fullName, project.name, path, name, branch)

    /** Release 附件：直接流式下载 browser_download_url（免鉴权）。path 字段存完整 URL 供重试。 */
    fun asset(repoFull: String, repo: String, url: String, name: String) =
        startAsset(repoFull, repo, url, name)

    /** 整仓 ZIP：走 codeload（免鉴权，不占 API 限额）。 */
    fun zip(project: Project, branch: String?) =
        startZip(project.fullName, project.name, branch ?: project.defaultBranch ?: "main")

    /** 失败记录点击重试（用任务里保存的原始参数，无需 Project 对象）。 */
    fun retry(task: Task) {
        when (task.kind) {
            "文件" -> startFile(task.repoFull, task.repo, task.path ?: "", task.title, task.branch)
            "附件" -> startAsset(task.repoFull, task.repo, task.path ?: "", task.title)
            else -> startZip(task.repoFull, task.repo, task.branch ?: "main")
        }
    }

    private fun startFile(repoFull: String, repo: String, path: String, name: String, branch: String?) {
        val key = "file:${repoFull.lowercase()}:$path"
        if (running(key)) return
        val task = Task(key, repo, repoFull, name, "文件", path = path, branch = branch)
        upsert(task)
        jobs[key] = scope.launch {
            try {
                val encoded = path.split('/').joinToString("/") { segment ->
                    java.net.URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
                }
                val url = "https://api.github.com/repos/$repoFull/contents/$encoded" +
                    (branch?.let { "?ref=$it" } ?: "")
                val headers = mutableMapOf(
                    "User-Agent" to "GitBook-Android",
                    "Accept" to "application/vnd.github.raw",
                )
                GitHub.shared.authValue()?.let { headers["Authorization"] = "Bearer $it" }
                val ok = Downloads.stream(
                    Http.Request(url, headers = headers),
                    subdir = repo,
                    name = name,
                    mime = Downloads.mime(name),
                ) { read, total, speed ->
                    update(key) {
                        it.downloaded = read; it.total = total; it.speed = speed
                    }
                }
                finish(key, if (ok) State.DONE else State.FAILED, if (ok) null else "保存到下载目录失败。")
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 清空等主动取消：不留记录
            } catch (e: Exception) {
                finish(key, State.FAILED, e.userMessage)
            }
            jobs.remove(key)
        }
    }

    private fun startAsset(repoFull: String, repo: String, url: String, name: String) {
        val key = "asset:${repoFull.lowercase()}:$name"
        if (running(key)) return
        val task = Task(key, repo, repoFull, name, "附件", path = url)
        upsert(task)
        jobs[key] = scope.launch {
            try {
                val ok = Downloads.stream(
                    Http.Request(url, headers = mapOf("User-Agent" to "GitBook-Android")),
                    subdir = repo,
                    name = name,
                    mime = Downloads.mime(name),
                ) { read, total, speed ->
                    update(key) {
                        it.downloaded = read; it.total = total; it.speed = speed
                    }
                }
                finish(key, if (ok) State.DONE else State.FAILED, if (ok) null else "下载附件失败。")
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 清空等主动取消：不留记录
            } catch (e: Exception) {
                finish(key, State.FAILED, e.userMessage)
            }
            jobs.remove(key)
        }
    }

    private fun startZip(repoFull: String, repo: String, ref: String) {
        val key = "zip:${repoFull.lowercase()}:$ref"
        if (running(key)) return
        val name = "${repo}-$ref.zip"
        val task = Task(key, repo, repoFull, name, "ZIP", branch = ref)
        upsert(task)
        jobs[key] = scope.launch {
            try {
                val url = "https://codeload.github.com/$repoFull/zip/refs/heads/$ref"
                val ok = Downloads.stream(
                    Http.Request(url, headers = mapOf("User-Agent" to "GitBook-Android")),
                    subdir = repo,
                    name = name,
                    mime = "application/zip",
                ) { read, total, speed ->
                    update(key) {
                        it.downloaded = read; it.total = total; it.speed = speed
                    }
                }
                finish(key, if (ok) State.DONE else State.FAILED, if (ok) null else "下载整仓 ZIP 失败。")
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 清空等主动取消：不留记录
            } catch (e: Exception) {
                finish(key, State.FAILED, e.userMessage)
            }
            jobs.remove(key)
        }
    }
}
