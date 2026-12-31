package cn.wqwlkj.gitbook.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * 下载中心：单文件 / Release 附件 / 整仓 ZIP 的队列、进度与速度，供「我的 → 下载」展示。
 * - 先写应用私有临时文件（files/downloads/<hash>.part），支持 HTTP Range 断点续传；
 * - 下载期间由 DownloadService 以前台服务保活（通知栏显示进度），切后台或进程被回收后进度不丢；
 * - 完成后再流式拷入系统下载目录 Downloads/GitBook/<repo>/；历史与已下载字节数落盘。
 */
object DownloadCenter {

    enum class State { RUNNING, PAUSED, DONE, FAILED, UNPACKING }

    data class Task(
        val key: String,
        val repo: String,          // 项目名（展示 + 下载子目录）
        val repoFull: String,      // owner/repo，重试用
        val title: String,         // 文件名
        val kind: String,          // "文件" / "附件" / "ZIP"
        val path: String? = null,  // 文件在仓库中的路径 / 附件完整 URL
        val branch: String? = null,
        var downloaded: Long = 0,
        var total: Long = -1,      // -1 = 未知大小
        var state: State = State.RUNNING,
        var speed: Long = 0,       // 字节/秒
        var error: String? = null,
        var unpacked: Boolean = false,
        var info: String? = null,  // 临时状态文字（解压进度 / 解压结果）
        val createdAt: Long = System.currentTimeMillis(),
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
        val state: Int = 0,        // 0=进行中(重启后视为中断/暂停) 1=完成 2=失败 3=暂停
        val error: String? = null,
        val unpacked: Boolean = false,
        val createdAt: Long = 0L,
    )

    val tasks = MutableStateFlow<List<Task>>(emptyList())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val ioLock = Any()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val connections = ConcurrentHashMap<String, HttpURLConnection>()
    private val lastPersist = ConcurrentHashMap<String, Long>()
    private val lastNotify = java.util.concurrent.atomic.AtomicLong(0)
    private val file: File by lazy { File(App.context.filesDir, "download_history.json") }
    private val partDir: File by lazy { File(App.context.filesDir, "downloads").apply { mkdirs() } }

    init {
        restore()
    }

    private fun partFile(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return File(partDir, digest.joinToString("") { "%02x".format(it) } + ".part")
    }

    private fun restore() {
        val restored = runCatching {
            if (!file.exists()) null
            else AppJson.decodeFromString<List<Saved>>(file.readText()).map { saved ->
                val part = partFile(saved.key)
                val onDisk = if (part.exists()) part.length() else 0L
                val base = saved.toTask()
                when (base.state) {
                    State.RUNNING -> base.copy(
                        state = State.PAUSED,
                        downloaded = onDisk,
                        speed = 0,
                        error = "下载已中断，点击继续（可断点续传）",
                    )
                    State.PAUSED -> base.copy(downloaded = onDisk, speed = 0)
                    else -> base.copy(speed = 0)
                }
            }
        }.getOrNull() ?: emptyList()
        tasks.value = restored
        // 清理没有对应未完成任务的临时文件
        val keep = restored.filter { it.state == State.PAUSED || it.state == State.FAILED }
            .map { partFile(it.key).name }.toSet()
        runCatching {
            partDir.listFiles()?.forEach { f -> if (f.name !in keep) f.delete() }
        }
    }

    private fun Saved.toTask() = Task(
        key = key, repo = repo, repoFull = repoFull, title = title, kind = kind,
        path = path, branch = branch, downloaded = downloaded, total = total,
        state = when (state) {
            1 -> State.DONE
            2 -> State.FAILED
            3 -> State.PAUSED
            else -> State.RUNNING
        },
        error = error,
        unpacked = unpacked,
        createdAt = createdAt,
    )

    private fun persist() {
        val snapshot = synchronized(lock) { tasks.value }
        val list = snapshot.map {
            Saved(
                it.key, it.repo, it.repoFull, it.title, it.kind, it.path, it.branch,
                it.downloaded, it.total,
                when (it.state) {
                    State.DONE -> 1
                    State.FAILED -> 2
                    State.PAUSED -> 3
                    else -> 0
                },
                it.error,
                it.unpacked,
                it.createdAt,
            )
        }
        synchronized(ioLock) {
            runCatching {
                val tmp = File(file.parentFile, "download_history.json.tmp")
                tmp.writeText(AppJson.encodeToString<List<Saved>>(list))
                if (file.exists()) file.delete()
                tmp.renameTo(file)
            }
        }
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

    private fun stateOf(key: String): State? = synchronized(lock) {
        tasks.value.firstOrNull { it.key == key }?.state
    }

    private fun finish(
        key: String,
        state: State,
        error: String?,
        downloaded: Long? = null,
        total: Long? = null,
    ) {
        update(key) {
            it.state = state
            it.speed = 0
            it.error = error
            if (downloaded != null) it.downloaded = downloaded
            if (total != null) it.total = total
        }
        persist()
    }

    private fun maybePersist(key: String, now: Long) {
        val last = lastPersist[key] ?: 0L
        if (now - last >= 1500) {
            lastPersist[key] = now
            persist()
        }
    }

    private fun notifyProgress() {
        val now = System.currentTimeMillis()
        if (now - lastNotify.get() < 500) return
        lastNotify.set(now)
        DownloadService.updateNotification(App.context)
    }

    fun bytesText(size: Long): String = when {
        size >= 1_048_576 -> String.format(java.util.Locale.US, "%.1f MB", size / 1048576.0)
        size >= 1024 -> String.format(java.util.Locale.US, "%.1f KB", size / 1024.0)
        else -> "$size B"
    }

    /** 单文件：走 contents raw 接口流式下载，带鉴权（OAuth 或 PAT 兜底）。 */
    fun file(project: Project, path: String, name: String, branch: String?) =
        startFile(project.fullName, project.name, path, name, branch)

    /** Release 附件：直接下载 browser_download_url（免鉴权）。path 字段存完整 URL 供重试。 */
    fun asset(repoFull: String, repo: String, url: String, name: String) =
        startAsset(repoFull, repo, url, name)

    /** 整仓 ZIP：走 codeload（免鉴权，不占 API 限额）。 */
    fun zip(project: Project, branch: String?) =
        startZip(project.fullName, project.name, branch ?: project.defaultBranch ?: "main")

    /** 暂停：保留临时文件与已下载字节，后续可继续断点续传。 */
    fun pause(task: Task) {
        val key = task.key
        update(key) {
            it.state = State.PAUSED
            it.speed = 0
            it.error = null
        }
        jobs[key]?.cancel()
        connections.remove(key)?.let { runCatching { it.disconnect() } }
        persist()
        DownloadService.refreshOrStop(App.context)
    }

    /** 继续/重试：按原参数重新发起，临时文件还在时从断点续传。 */
    fun retry(task: Task) {
        when (task.kind) {
            "文件" -> startFile(task.repoFull, task.repo, task.path ?: "", task.title, task.branch)
            "附件" -> startAsset(task.repoFull, task.repo, task.path ?: "", task.title)
            else -> startZip(task.repoFull, task.repo, task.branch ?: "main")
        }
    }

    /** 取消：停止下载并删除记录与临时文件。 */
    fun cancel(task: Task) {
        val key = task.key
        jobs.remove(key)?.cancel()
        connections.remove(key)?.let { runCatching { it.disconnect() } }
        synchronized(lock) {
            tasks.value = tasks.value.filterNot { it.key == key }
        }
        runCatching { partFile(key).delete() }
        persist()
        DownloadService.refreshOrStop(App.context)
    }

    /** 已完成 ZIP 解压到 Downloads/GitBook/<repo>/<zip名>/ 下。 */
    fun unzip(task: Task) {
        if (task.kind != "ZIP" || task.state != State.DONE || task.unpacked) return
        update(task.key) {
            it.state = State.UNPACKING
            it.error = null
            it.info = "准备解压…"
        }
        scope.launch {
            var failure: String? = null
            try {
                val base = task.title.removeSuffix(".zip").ifBlank { "repo" }
                val raw = Downloads.openStream(task.repo, task.title)
                    ?: throw ServiceError("找不到已下载的压缩包，请重新下载。")
                var count = 0
                var lastUpdate = 0L
                raw.use { stream ->
                    ZipInputStream(stream.buffered()).use { zip ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val entry = zip.nextEntry ?: break
                            val path = entry.name.replace('\\', '/')
                            if (entry.isDirectory || path.endsWith("/")) continue
                            // 防 Zip Slip：去掉 .. 与绝对路径
                            val segments = path.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
                            if (segments.isEmpty()) continue
                            val fileName = segments.last()
                            val subdir = (listOf(task.repo, base) + segments.dropLast(1)).joinToString("/")
                            val ok = Downloads.writeEntry(subdir, fileName, Downloads.mime(fileName), zip)
                            if (!ok) throw ServiceError("解压时写入文件失败，请检查存储空间。")
                            count += 1
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate >= 300) {
                                update(task.key) { it.info = "解压中，已解压 $count 个文件…" }
                                lastUpdate = now
                            }
                        }
                    }
                }
                update(task.key) {
                    it.state = State.DONE
                    it.unpacked = true
                    it.info = "已解压 $count 个文件到 Downloads/GitBook/${task.repo}/$base"
                }
                failure = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e.userMessage
            } finally {
                if (failure != null || stateOf(task.key) == State.UNPACKING) {
                    update(task.key) {
                        it.state = State.DONE
                        if (failure != null) it.info = "解压失败：$failure"
                    }
                }
                persist()
            }
        }
    }

    /** 清空列表并停止进行中的下载（同时删除临时文件）。 */
    fun clear() {
        synchronized(lock) { tasks.value = emptyList() }
        jobs.values.forEach { runCatching { it.cancel() } }
        jobs.clear()
        connections.values.forEach { runCatching { it.disconnect() } }
        connections.clear()
        runCatching { partDir.listFiles()?.forEach { it.delete() } }
        runCatching { file.delete() }
        DownloadService.stop(App.context)
    }

    private fun startFile(repoFull: String, repo: String, path: String, name: String, branch: String?) {
        val key = "file:${repoFull.lowercase()}:$path"
        if (stateOf(key) == State.RUNNING) return
        start(Task(key, repo, repoFull, name, "文件", path = path, branch = branch)) {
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
            runTransfer(key, Http.Request(url, headers = headers), repo, name, Downloads.mime(name))
        }
    }

    private fun startAsset(repoFull: String, repo: String, url: String, name: String) {
        val key = "asset:${repoFull.lowercase()}:$name"
        if (stateOf(key) == State.RUNNING) return
        start(Task(key, repo, repoFull, name, "附件", path = url)) {
            runTransfer(
                key,
                Http.Request(url, headers = mapOf("User-Agent" to "GitBook-Android")),
                repo, name, Downloads.mime(name),
            )
        }
    }

    private fun startZip(repoFull: String, repo: String, ref: String) {
        val key = "zip:${repoFull.lowercase()}:$ref"
        if (stateOf(key) == State.RUNNING) return
        val name = "${repo}-$ref.zip"
        start(Task(key, repo, repoFull, name, "ZIP", branch = ref)) {
            val url = "https://codeload.github.com/$repoFull/zip/refs/heads/$ref"
            runTransfer(
                key,
                Http.Request(url, headers = mapOf("User-Agent" to "GitBook-Android")),
                repo, name, "application/zip",
            )
        }
    }

    private fun start(task: Task, work: suspend () -> Unit) {
        val key = task.key
        val part = partFile(key)
        val resumeFrom = if (part.exists()) part.length() else 0L
        upsert(
            task.copy(
                downloaded = resumeFrom,
                total = -1,
                state = State.RUNNING,
                speed = 0,
                error = null,
                info = null,
                unpacked = false,
            ),
        )
        DownloadService.start(App.context)
        jobs[key] = scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (stateOf(key) == State.RUNNING) finish(key, State.FAILED, e.userMessage)
            } finally {
                jobs.remove(key)
                connections.remove(key)
                if (stateOf(key) == State.PAUSED) {
                    update(key) {
                        it.speed = 0
                        it.downloaded = if (part.exists()) part.length() else it.downloaded
                    }
                }
                persist()
                DownloadService.refreshOrStop(App.context)
            }
        }
    }

    /**
     * 真流式下载：支持重定向（跨主机时丢弃 Authorization，如 Release 附件跳 S3）与 Range 断点续传；
     * 先写临时文件，成功后拷入系统下载目录再删临时文件。
     */
    private suspend fun runTransfer(key: String, request: Http.Request, subdir: String, name: String, mime: String) {
        val part = partFile(key)
        part.parentFile?.mkdirs()
        var offset = if (part.exists()) part.length() else 0L
        var url = request.url
        val headers = request.headers.toMutableMap()
        var redirects = 0
        var connection: HttpURLConnection
        var appendMode: Boolean
        while (true) {
            currentCoroutineContext().ensureActive()
            val c = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 16_000
                readTimeout = 30_000
                for ((k, v) in headers) setRequestProperty(k, v)
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
            }
            connections[key] = c
            val code = c.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                if (location.isNullOrBlank() || ++redirects > 6) throw ServiceError("下载地址跳转异常。")
                val next = URL(URL(url), location).toString()
                val oldHost = runCatching { URL(url).host }.getOrNull()
                val nextHost = runCatching { URL(next).host }.getOrNull()
                if (oldHost != null && nextHost != null && !oldHost.equals(nextHost, ignoreCase = true)) {
                    headers.remove("Authorization")
                }
                url = next
                continue
            }
            if (code !in 200..299) {
                c.disconnect()
                throw ServiceError("下载失败（$code）。")
            }
            connection = c
            appendMode = code == 206 && offset > 0
            if (code == 200 && offset > 0) offset = 0
            break
        }
        try {
            val length = connection.contentLengthLong
            val total = when {
                appendMode -> if (length > 0) offset + length else -1L
                length > 0 -> length
                else -> -1L
            }
            update(key) {
                it.total = total
                it.downloaded = offset
            }
            var written = offset
            var lastEmit = System.currentTimeMillis()
            var lastBytes = written
            var lastTime = lastEmit
            val buffer = ByteArray(64 * 1024)
            connection.inputStream.use { input ->
                FileOutputStream(part, appendMode).use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n <= 0) break
                        out.write(buffer, 0, n)
                        written += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 300) {
                            val dt = now - lastTime
                            val speed = if (dt > 0) (written - lastBytes) * 1000 / dt else 0
                            update(key) {
                                it.downloaded = written
                                it.speed = speed
                            }
                            lastBytes = written
                            lastTime = now
                            lastEmit = now
                            maybePersist(key, now)
                            notifyProgress()
                        }
                    }
                }
            }
            if (!part.exists()) throw ServiceError("下载临时文件丢失。")
            val ok = FileInputStream(part).use { Downloads.saveFromStream(subdir, name, mime, it) }
            if (!ok) throw ServiceError("保存到下载目录失败。")
            runCatching { part.delete() }
            finish(
                key, State.DONE, null,
                downloaded = written,
                total = if (total > 0) total else written,
            )
        } finally {
            connection.disconnect()
            connections.remove(key)
        }
    }
}
