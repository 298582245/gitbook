package cn.wqwlkj.gitbook.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** 本机资料，对应 Swift 的 LibraryData。 */
@Serializable
data class LibraryData(
    val liked: List<String> = emptyList(),
    val saved: List<String> = emptyList(),
    val followed: List<String> = emptyList(),
    val history: List<String> = emptyList(),
    val notes: Map<String, String> = emptyMap(),
    val records: Map<String, Project> = emptyMap(),
    val recentQueries: List<String> = emptyList(),
    val channels: List<String> = Story.channels,
    val interests: List<String> = emptyList(),
    val account: Account? = null,
    // null 表示首次同步未完成；空列表是已确认的空列表。
    val githubFollowing: List<Account>? = null,
    val followingUpdated: Long? = null,
    val rememberHistory: Boolean = true,
    /** 自动翻译：把非中文内容自动离线翻译为简体中文。 */
    val autoTranslate: Boolean = true,
    /** 通知关注：通知栏常驻显示每次后台检查的结果。 */
    val watchStatusNotify: Boolean = true,
    /** 后台自动缓存最新内容：定时刷新发现/最新/热榜的本地缓存。 */
    val autoFeedCache: Boolean = true,
    /** 用户自填的 GitHub Personal Access Token：未登录时提升限额到 5000 次/小时。 */
    val personalToken: String? = null,
) {
    val following: List<Account>
        get() {
            val remote = if (account == null) emptyList() else githubFollowing ?: emptyList()
            val seen = mutableSetOf<String>()
            remote.forEach { seen.add(it.id) }
            val local = followed.mapNotNull { name ->
                if (!seen.add(name.lowercase())) return@mapNotNull null
                val repo = records.values.firstOrNull { it.author.lowercase() == name.lowercase() }
                repo?.owner ?: Account(login = repo?.author ?: name)
            }
            return local + remote
        }

    fun followsOnGitHub(name: String): Boolean =
        account != null && githubFollowing?.any { it.id == name.lowercase() } == true

    fun projects(ids: List<String>): List<Project> =
        ids.mapNotNull { records[it] ?: Story.lookup[it]?.project }

    fun follows(project: Project): Boolean = followed.contains(project.author.lowercase())

    fun updated(project: Project): LibraryData =
        if (project.stargazersCount != null || records[project.id] == null)
            copy(records = records + (project.id to project))
        else this

    fun visited(project: Project): LibraryData =
        if (rememberHistory)
            updated(project).copy(
                history = (listOf(project.id) + history).distinct().take(200)
            )
        else this

    fun trimRecords(): LibraryData {
        val keep = (liked + saved + history + notes.keys).toSet()
        return copy(
            records = records.filter { (id, p) -> keep.contains(id) || followed.contains(p.author.lowercase()) }
        )
    }

    fun suggestions(channel: String): List<Project> {
        val pool = Story.projects
        if (channel != "推荐") return pool.filter { it.tags.contains(channel) }
        if (interests.isEmpty()) return pool
        val preferred = pool.filter { !it.tags.intersect(interests.toSet()).isEmpty() }
        return (preferred + pool).distinctBy { it.id }
    }
}

/** 本机资料存储，对应 Swift 的 Library。单例，JSON 落盘在 filesDir/library.json。 */
class Library private constructor() {
    private val file: File by lazy { File(App.context.filesDir, "library.json") }
    private var readFailed = false

    /** 账号切换代际，对应 iOS 的 connectionID；变更后触发关注列表重新同步。 */
    private val generation = MutableStateFlow(0)

    /** 串行化读改写：多个线程同时 edit（如页面打开时记历史 + 凭据失效清账号）并发写同一份临时文件会互相吞掉对方的修改。 */
    private val editLock = Any()

    private val _data = MutableStateFlow(load())
    val data: StateFlow<LibraryData> = _data.asStateFlow()

    private val _failure = MutableStateFlow<String?>(null)
    val failure: StateFlow<String?> = _failure.asStateFlow()

    private fun load(): LibraryData = try {
        if (file.exists()) AppJson.decodeFromString(file.readText()) else LibraryData()
    } catch (_: Exception) {
        readFailed = true
        LibraryData()
    }

    fun observeGeneration(): StateFlow<Int> = generation.asStateFlow()

    @Suppress("MemberVisibilityCanBePrivate")
    fun edit(action: (LibraryData) -> LibraryData): Boolean = synchronized(editLock) {
        if (readFailed) {
            _failure.value = "资料只读，请重新打开应用。"
            return false
        }
        val old = _data.value
        var copy = action(old)
        if (copy.account?.id != old.account?.id) {
            copy = copy.copy(githubFollowing = null, followingUpdated = null)
            generation.value += 1
        }
        copy = copy.trimRecords()
        return try {
            val tmp = File(file.parentFile, "library.json.tmp")
            tmp.writeText(AppJson.encodeToString(LibraryData.serializer(), copy))
            if (file.exists() && !file.delete()) throw java.io.IOException("替换失败")
            if (!tmp.renameTo(file)) throw java.io.IOException("落盘失败")
            _data.value = copy
            true
        } catch (_: Exception) {
            _failure.value = "保存失败，请检查设备剩余空间。"
            false
        }
    }

    private val syncing = AtomicBoolean(false)

    /** 同步 GitHub 关注列表；automatic 时 1 小时内不重复。 */
    suspend fun syncFollowing(automatic: Boolean = false) {
        val d = _data.value
        if (automatic && d.githubFollowing != null && d.followingUpdated != null &&
            System.currentTimeMillis() - d.followingUpdated < 3_600_000
        ) return
        if (d.account == null || !syncing.compareAndSet(false, true)) return
        try {
            val accounts = GitHub.shared.following()
            if (!edit { it.copy(githubFollowing = accounts, followingUpdated = System.currentTimeMillis()) })
                _failure.value = "无法保存 GitHub 关注列表。"
        } catch (e: Exception) {
            _failure.value = e.userMessage
        } finally {
            syncing.set(false)
        }
    }

    fun clearFailure() {
        _failure.value = null
    }

    fun like(p: Project) = edit { d ->
        d.updated(p).let { u ->
            u.copy(liked = if (u.liked.contains(p.id)) u.liked.filter { it != p.id } else listOf(p.id) + u.liked)
        }
    }

    fun save(p: Project) = edit { d ->
        d.updated(p).let { u ->
            u.copy(saved = if (u.saved.contains(p.id)) u.saved.filter { it != p.id } else listOf(p.id) + u.saved)
        }
    }

    fun follow(login: String, project: Project? = null) = edit { d ->
        val key = login.lowercase()
        val base = if (project != null) d.updated(project) else d
        base.copy(followed = if (base.followed.contains(key)) base.followed.filter { it != key } else listOf(key) + base.followed)
    }

    fun follow(p: Project) = follow(p.author, p)

    companion object {
        val shared by lazy { Library() }
    }
}
