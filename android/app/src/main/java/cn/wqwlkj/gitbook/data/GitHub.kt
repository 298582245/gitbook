package cn.wqwlkj.gitbook.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.serializer
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID

/**
 * GitHub 请求服务，对应 Swift 的 actor GitHub。
 * Swift 的 actor 串行隔离在 Kotlin 用 stateLock 保护可变状态；并发刷新用共享 Deferred 合并。
 */
class GitHub private constructor() {
    companion object {
        val shared by lazy { GitHub() }
    }

    private val stateLock = Any()
    private val cache = ResponseCache.api
    private val oauth = GitHubOAuth.live
    private val save: (GitHubCredential?) -> Unit = { Vault.set(it) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 仓库摘要短缓存：30 分钟内复用，避免重复拉详情。 */
    private val summaries = HashMap<String, Pair<Project, Long>>()

    private var credential: GitHubCredential?
    private var refreshTask: Deferred<GitHubCredential>? = null
    private var sessionID = UUID.randomUUID()

    init {
        credential = Vault.load()
    }

    private fun remember(projects: List<Project>) {
        synchronized(stateLock) {
            if (summaries.size > 600) summaries.clear()
            val now = System.currentTimeMillis()
            for (repo in projects) {
                if (repo.`private` != true) summaries[repo.id] = repo to now
            }
        }
    }

    fun recent(id: String): Project? = synchronized(stateLock) {
        val (repo, date) = summaries[id.lowercase()] ?: return@synchronized null
        if (System.currentTimeMillis() - date < 1800_000) repo else null
    }

    suspend fun clearCache() {
        synchronized(stateLock) { summaries.clear() }
        cache.clear()
    }

    /** 用户自填的 Personal Access Token：未登录 OAuth 时作为限流兜底。 */
    private fun personalToken(): String? =
        Library.shared.data.value.personalToken?.trim()?.takeIf { it.isNotEmpty() }

    /** 令牌设置/移除后立即生效：重置额度预算（匿名 60 次/小时耗尽的封锁会被新令牌继承）。 */
    fun resetRateLimits() {
        cache.resetBudgets()
    }

    /** 下载等直连场景取可用令牌：OAuth 过期不抛错，回退到 PAT。 */
    suspend fun authValue(): String? = runCatching { accessToken() }.getOrNull() ?: personalToken()

    /** 是否还持有登录凭据（用于启动时校正残留的账号态）。 */
    fun hasCredential(): Boolean = synchronized(stateLock) { credential != null }

    /** 需要登录的操作（标星/评论）先用这个校验：凭据被清但账号态还残留时顺手清掉，提示重新授权。 */
    private suspend fun requireCredential() {
        if (synchronized(stateLock) { credential } != null) return
        val stale = Library.shared.data.value.account != null
        if (stale) runCatching { Library.shared.edit { it.copy(account = null) } }
        throw ServiceError(
            if (stale) "GitHub 授权已失效，请在「我的」中重新授权。" else "请先连接 GitHub。"
        )
    }

    /** 凭据失效（被撤销/无法刷新）：清本机凭据与账号态，之后请求自动降级为 PAT 或匿名。 */
    private suspend fun dropCredential() {
        replaceCredential(null)
        runCatching { Library.shared.edit { it.copy(account = null) } }
    }

    /** GitHub 会轮换 refresh token，并发请求必须共享同一次刷新。 */
    private suspend fun accessToken(): String? {        val current = synchronized(stateLock) { credential } ?: return null
        val expiry = current.expiration
        if (expiry == null || expiry - System.currentTimeMillis() >= 60_000) return current.accessToken
        val refresh = current.refreshToken
            ?: run { dropCredential(); return null }
        val id = synchronized(stateLock) { sessionID }
        val fresh: Deferred<GitHubCredential> = synchronized(stateLock) {
            refreshTask ?: run {
                val task = scope.async {
                    var renewed = oauth.refresh(refresh, web = current.webGrant == true)
                    renewed = renewed.copy(cacheScope = current.cacheScope ?: UUID.randomUUID().toString())
                    if (synchronized(stateLock) { sessionID != id }) throw kotlinx.coroutines.CancellationException("会话已更换")
                    withContext(Dispatchers.IO) { save(renewed) }
                    synchronized(stateLock) { credential = renewed }
                    renewed
                }
                refreshTask = task
                task
            }
        }
        return try {
            val result = fresh.await()
            if (synchronized(stateLock) { sessionID != id }) {
                throw kotlinx.coroutines.CancellationException("会话已更换")
            }
            result.accessToken
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: IOException) {
            // 网络故障不丢凭据，稍后可再试
            throw e
        } catch (e: ServiceError) {
            // GitHub 5xx/429/超时等临时故障也不丢凭据
            if (e.temporary) throw e
            // 刷新被拒（授权已被撤销、refresh token 失效等）：清凭据降级，等待用户重新登录
            dropCredential()
            null
        } catch (e: Exception) {
            // 刷新被拒（授权已被撤销等）：清凭据降级为匿名浏览，等待用户重新登录
            dropCredential()
            null
        } finally {
            synchronized(stateLock) {
                if (sessionID == id && refreshTask === fresh) refreshTask = null
            }
        }
    }

    private suspend fun request(
        path: String,
        query: Map<String, String> = emptyMap(),
        method: String = "GET",
        body: ByteArray? = null,
        raw: Boolean = false,
        allow404: Boolean = false,
        credentialOverride: String? = null,
        version: String? = null,
        connectTimeout: Int = 16_000,
        readTimeout: Int = 36_000,
    ): Pair<ByteArray, Int> {
        // URLEncoder 的空格输出 "+"，统一改成 %20；字面 "+" 会被编码成 %2B，与 iOS 行为一致
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
        val encodedQuery = query.entries.sortedBy { it.key }.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        val url = "https://api.github.com/$path" + if (encodedQuery.isEmpty()) "" else "?$encodedQuery"
        val headers = mutableMapOf(
            "User-Agent" to "GitBook-Android",
            "Accept" to if (raw) "application/vnd.github.raw+json" else "application/vnd.github+json",
        )
        val identity0 = synchronized(stateLock) { sessionID }
        val key = when {
            credentialOverride != null -> credentialOverride
            FetchPolicy.mode == FetchPolicy.Mode.CACHED ->
                synchronized(stateLock) { credential?.accessToken ?: personalToken() }
            else -> accessToken() ?: personalToken()
        }
        // 刷新失败触发 dropCredential 会更换 sessionID；这是本请求自己的降级，不算「会话被换」，
        // 应以匿名/PAT 继续请求，而不是被当成旧会话取消掉
        val identity = synchronized(stateLock) {
            if (credential == null && sessionID != identity0) sessionID else identity0
        }
        if (synchronized(stateLock) { identity != sessionID }) {
            throw kotlinx.coroutines.CancellationException("会话已更换")
        }
        if (key != null) headers["Authorization"] = "Bearer $key"
        if (body != null) headers["Content-Type"] = "application/json"
        val httpRequest = Http.Request(url, method, headers, body, connectTimeout, readTimeout)
        val data: ByteArray
        val code: Int
        if (credentialOverride != null) {
            // 新授权一律直接请求验证，绝不复用其他登录的资料与额度
            val result = Http.send(httpRequest)
            data = result.data
            code = result.code
        } else {
            val scopeKey = synchronized(stateLock) { credential?.cacheScope }
                ?: key?.let { ResponseCache.hash(it) }
                ?: "guest"
            val (resultData, resultCode) = cache.load(
                httpRequest, Http::send,
                scope = scopeKey + "|" + (version ?: ""),
                ttl = FetchPolicy.lifetime(path, query),
                group = ResponseCache.group(path),
                allow404 = allow404,
            )
            data = resultData
            code = resultCode
        }
        if (synchronized(stateLock) { identity != sessionID }) {
            throw kotlinx.coroutines.CancellationException("会话已更换")
        }
        currentCoroutineContext().ensureActive()
        if (code >= 400) {
            android.util.Log.e(
                "GitBookNet",
                "HTTP $code $url auth=${headers.containsKey("Authorization")} " +
                    "token=${synchronized(stateLock) { credential != null }} body=${data.decodeToString().take(240)}",
            )
        }
        return when {
            code in 200..299 -> data to code
            code == 404 && allow404 -> data to code
            code == 404 -> throw ServiceError("找不到内容，可能已移除或没有访问权限。")
            // 令牌已被撤销/失效：清凭据并降级（PAT 或匿名）重试一次，页面继续有数据
            code == 401 && credentialOverride == null &&
                synchronized(stateLock) { credential != null } -> {
                dropCredential()
                request(
                    path, query, method, body, raw, allow404, null, version,
                    connectTimeout, readTimeout,
                )
            }
            code == 401 -> throw ServiceError("GitHub 授权已失效，请在「我的」中重新授权。")
            code == 429 -> throw ServiceError("已达到 GitHub 请求上限，请稍后再试或连接账号。")
            code == 403 -> throw ServiceError("GitHub 拒绝了请求，请检查账号权限或稍后重试。")
            code == 422 -> throw ServiceError("GitHub 无法处理此次请求，请检查输入。")
            else -> throw ServiceError("GitHub 暂时不可用（$code）。", temporary = code >= 500 || code == 408)
        }
    }

    suspend fun <T> get(
        path: String,
        query: Map<String, String> = emptyMap(),
        serializer: KSerializer<T>,
        connectTimeout: Int = 16_000,
        readTimeout: Int = 36_000,
    ): T {
        val (data, _) = request(path, query, connectTimeout = connectTimeout, readTimeout = readTimeout)
        return AppJson.decodeFromString(serializer, data.decodeToString())
    }

    suspend inline fun <reified T> get(
        path: String,
        query: Map<String, String> = emptyMap(),
        connectTimeout: Int = 16_000,
        readTimeout: Int = 36_000,
    ): T = get(path, query, serializer<T>(), connectTimeout, readTimeout)

    suspend fun connect(value: GitHubCredential): Account {
        val id = synchronized(stateLock) { sessionID }
        val (data, _) = request("user", credentialOverride = value.accessToken)
        val account = AppJson.decodeFromString(Account.serializer(), data.decodeToString())
        currentCoroutineContext().ensureActive()
        if (synchronized(stateLock) { sessionID != id }) {
            throw kotlinx.coroutines.CancellationException("会话已更换")
        }
        val grant = value.copy(cacheScope = UUID.randomUUID().toString())
        replaceCredential(grant)
        return account
    }

    suspend fun disconnect() {
        replaceCredential(null)
    }

    private suspend fun replaceCredential(newValue: GitHubCredential?) {
        withContext(Dispatchers.IO) { save(newValue) }
        synchronized(stateLock) {
            sessionID = UUID.randomUUID()
            refreshTask?.cancel()
            refreshTask = null
            credential = newValue
            summaries.clear()
        }
        cache.clear(accountChanged = true)
    }

    suspend fun search(query: String, sort: String = "", page: Int = 1, size: Int = 24): List<Project> {
        val args = buildMap {
            put("q", "$query is:public")
            put("per_page", size.toString())
            put("page", page.toString())
            if (sort.isNotEmpty()) put("sort", sort)
        }
        val result = get("search/repositories", args, Results.serializer())
        if (FetchPolicy.mode != FetchPolicy.Mode.CACHED) remember(result.items)
        return result.items
    }

    /** 搜索用户（/search/users）。 */
    suspend fun searchUsers(query: String, page: Int = 1, size: Int = 24): List<Account> {
        val args = mapOf(
            "q" to query,
            "per_page" to size.toString(),
            "page" to page.toString(),
        )
        return get("search/users", args, UserResults.serializer()).items
    }

    /** 搜索议题（/search/issues，限定 type:issue 排除 PR）。 */
    suspend fun searchIssues(query: String, page: Int = 1, size: Int = 24): List<SearchIssue> {
        val args = mapOf(
            "q" to "$query type:issue",
            "per_page" to size.toString(),
            "page" to page.toString(),
        )
        return get("search/issues", args, IssueResults.serializer()).items
    }

    suspend fun following(): List<Account> {
        if (synchronized(stateLock) { credential } == null) {
            throw ServiceError("请重新授权 GitHub 以同步关注。")
        }
        val id = synchronized(stateLock) { sessionID }
        var page = 1
        val accounts = mutableListOf<Account>()
        val seen = mutableSetOf<String>()
        while (true) {
            currentCoroutineContext().ensureActive()
            val batch: List<Account> = get("user/following", mapOf("per_page" to "100", "page" to page.toString()))
            if (synchronized(stateLock) { sessionID != id }) {
                throw kotlinx.coroutines.CancellationException("会话已更换")
            }
            val fresh = batch.filter { seen.add(it.id) }
            accounts.addAll(fresh)
            if (batch.size != 100) return accounts
            if (fresh.isEmpty()) throw ServiceError("关注列表未能完整加载，请稍后重试。")
            page += 1
        }
    }

    suspend fun repo(slug: String): Project {
        val name = Project.parse(slug)
            ?: throw ServiceError("请输入 GitHub 仓库链接或 作者/仓库名。")
        val value = get<Project>("repos/$name")
        val cached = synchronized(stateLock) { summaries[value.id] }
        if (cached != null && cached.first.pushedAt != value.pushedAt) {
            cache.invalidate("files-" + ResponseCache.hash(value.id) + "-")
        }
        remember(listOf(value))
        return value
    }

    suspend fun star(project: Project, change: Boolean? = null): Boolean {
        requireCredential()
        val method = change?.let { if (it) "PUT" else "DELETE" } ?: "GET"
        val (_, code) = request(
            "user/starred/${project.fullName}",
            method = method,
            body = if (change == true) ByteArray(0) else null,
            allow404 = change == null,
        )
        if (change != null) {
            val digest = ResponseCache.hash(project.id)
            synchronized(stateLock) { summaries.remove(project.id) }
            cache.invalidate("star-$digest-")
            cache.invalidate("repo-$digest-")
            cache.invalidate("starlist-")
        }
        return change ?: (code == 204)
    }

    suspend fun reply(text: String, issue: Issue, project: Project): Comment {
        requireCredential()
        val (result, _) = request(
            "repos/${project.fullName}/issues/${issue.number}/comments",
            method = "POST",
            body = AppJson.encodeToString(mapOf("body" to text)).encodeToByteArray(),
        )
        cache.invalidate("issues-" + ResponseCache.hash(project.id) + "-")
        return AppJson.decodeFromString(Comment.serializer(), result.decodeToString())
    }

    suspend fun file(project: Project, path: String? = null): ByteArray {
        val suffix = path?.let { "contents/$it" } ?: "readme"
        return request("repos/${project.fullName}/$suffix", raw = true, version = project.pushedAt).first
    }

    /** 单个文件/文件夹最近一次提交（源码列表显示提交时间用）。 */
    suspend fun lastCommit(repo: String, path: String, branch: String? = null): Commit? {
        val query = buildMap {
            put("path", path)
            put("per_page", "1")
            if (!branch.isNullOrEmpty()) put("sha", branch)
        }
        return get<List<Commit>>("repos/$repo/commits", query).firstOrNull()
    }

    /** 仓库全部分支（默认分支排在最前）。 */
    suspend fun branches(repo: String): List<String> {
        val value = get<List<Branch>>("repos/$repo/branches", mapOf("per_page" to "100"))
        return value.map { it.name }
    }

    /** 仓库 Releases（按发布时间倒序，draft 仅授权用户可见）。 */
    suspend fun releases(repo: String, size: Int = 100): List<Release> =
        get("repos/$repo/releases", mapOf("per_page" to size.toString()))

    suspend fun trend(days: Int): List<Trend> {
        if (days !in listOf(1, 3, 7)) throw ServiceError("时间范围无效。")
        val sql = """
            WITH (SELECT max(created_at) FROM github_events WHERE event_type='WatchEvent') AS cutoff
            SELECT repo_name, toUInt32(count()) AS growth,toString(cutoff) AS asof FROM github_events
            WHERE event_type='WatchEvent' AND created_at > cutoff - INTERVAL $days DAY
            GROUP BY repo_name ORDER BY growth DESC, repo_name LIMIT 30 FORMAT JSON
        """.trimIndent()
        val url = "https://play.clickhouse.com/?user=play&query=" +
            URLEncoder.encode(sql, "UTF-8")
        val (data, status) = cache.load(
            Http.Request(url),
            Http::send,
            scope = "trend",
            ttl = if (days == 1) 900 else 1800,
            kind = ResponseCache.Kind.TREND,
        )
        if (status != 200) throw ServiceError("暂时无法获取涨星统计。")
        val result = AppJson.decodeFromString(Trend.Page.serializer(), data.decodeToString()).data
        if (result.isEmpty()) throw ServiceError("暂无统计。")
        return result.filter { Project.parse(it.repoName) != null }
    }

    /** 实时总榜：ClickHouse 全量 WatchEvent 累计排序（数据集有数天延迟，官方安卓版同源）。 */
    suspend fun total(): List<Trend> {
        val sql = """
            WITH (SELECT max(created_at) FROM github_events WHERE event_type='WatchEvent') AS cutoff
            SELECT repo_name, toUInt32(count()) AS growth,toString(cutoff) AS asof FROM github_events
            WHERE event_type='WatchEvent'
            GROUP BY repo_name ORDER BY growth DESC, repo_name LIMIT 30 FORMAT JSON
        """.trimIndent()
        val url = "https://play.clickhouse.com/?user=play&query=" +
            URLEncoder.encode(sql, "UTF-8")
        val (data, status) = cache.load(
            Http.Request(url),
            Http::send,
            scope = "trend",
            ttl = 3600,
            kind = ResponseCache.Kind.TREND,
        )
        if (status != 200) throw ServiceError("暂时无法获取总榜。")
        val result = AppJson.decodeFromString(Trend.Page.serializer(), data.decodeToString()).data
        if (result.isEmpty()) throw ServiceError("暂无统计。")
        return result.filter { Project.parse(it.repoName) != null }
    }
}

@kotlinx.serialization.Serializable
private data class Results(val items: List<Project>)

@kotlinx.serialization.Serializable
private data class UserResults(val items: List<Account>)

@kotlinx.serialization.Serializable
private data class IssueResults(val items: List<SearchIssue>)
