package cn.wqwlkj.gitbook.data

import android.content.res.AssetManager
import androidx.compose.ui.graphics.Color
import cn.wqwlkj.gitbook.ui.Accent
import cn.wqwlkj.gitbook.ui.success
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 与 Swift 侧 JSONDecoder 行为对齐：忽略未知字段。 */
val AppJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

/** 随包精选资源，对应 Swift 的 Resources（Bundle Content 目录 → Android assets/Content）。 */
object Resources {
    private lateinit var assets: AssetManager

    fun init(assetManager: AssetManager) {
        assets = assetManager
    }

    fun read(name: String): ByteArray? = runCatching {
        assets.open("Content/$name").use { it.readBytes() }
    }.getOrNull()

    inline fun <reified T : Any> load(name: String): T? =
        read(name)?.let { bytes ->
            runCatching { AppJson.decodeFromString<T>(bytes.decodeToString()) }.getOrNull()
        }
}

@Serializable
data class Account(
    val login: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
) {
    val id: String get() = login.lowercase()
    val profileURL: String get() = "https://github.com/$login"
    val avatar: String get() = avatarUrl ?: "https://github.com/$login.png?size=120"
}

@Serializable
data class Project(
    @SerialName("full_name") val fullName: String,
    val owner: Account? = null,
    val description: String? = null,
    @SerialName("stargazers_count") val stargazersCount: Int? = null,
    @SerialName("forks_count") val forksCount: Int? = null,
    val language: String? = null,
    val license: License? = null,
    val topics: List<String>? = null,
    @SerialName("default_branch") val defaultBranch: String? = null,
    @SerialName("pushed_at") val pushedAt: String? = null,
    @SerialName("has_issues") val hasIssues: Boolean? = null,
    val archived: Boolean? = null,
    @SerialName("private") val `private`: Boolean? = null,
) {
    @Serializable
    data class License(@SerialName("spdx_id") val spdxId: String? = null)

    val id: String get() = fullName.lowercase()
    val name: String get() = fullName.substringAfterLast('/')
    val author: String get() = owner?.login ?: fullName.substringBefore('/')
    val web: String get() = "https://github.com/$fullName"
    val avatar: String get() = owner?.avatarUrl ?: "https://github.com/$author.png?size=100"
    val date: String get() = (pushedAt ?: "").take(10)
    val story: Story? get() = Story.lookup[id]
    val title: String get() = story?.title ?: description?.nonempty ?: name
    val tags: List<String> get() = ((story?.channels ?: emptyList()) + (topics ?: emptyList()).take(6)).distinct()
    val ratio: Double get() = story?.ratio ?: listOf(1.76, 1.59, 1.89, 1.68)[seed % 4]
    val seed: Int get() = id.toByteArray(Charsets.UTF_8).fold(0) { acc, b -> (acc + (b.toInt() and 0xFF)) % 10000 }
    val preview: String?
        get() = if (`private` == true) null else "https://opengraph.githubassets.com/gitbook/$fullName"
    val licenseText: String? get() = license?.spdxId?.takeUnless { it == "NOASSERTION" }

    fun matches(key: String): Boolean =
        (listOf(fullName, title, description ?: "", story?.body ?: "", language ?: "") + tags)
            .joinToString(" ").contains(key, ignoreCase = true)

    companion object {
        /** 接受仓库链接、github.com/owner/repo 或 owner/repo，返回标准化的 owner/repo。 */
        fun parse(input: String): String? {
            var raw = input.trimmed
            if (raw.lowercase().startsWith("github.com/")) raw = "https://" + raw
            if (raw.contains("://")) {
                val uri = runCatching { java.net.URI(raw) }.getOrNull()
                val scheme = uri?.scheme?.lowercase()
                val host = uri?.host?.lowercase()
                if (uri != null && scheme != null && host != null) {
                    if (scheme !in listOf("https", "http")) return null
                    if (host !in listOf("github.com", "www.github.com")) return null
                    if (uri.userInfo != null) return null
                    val parts = (uri.rawPath ?: "").split('/').filter { it.isNotEmpty() }
                    if (parts.size < 2) return null
                    raw = parts.take(2).joinToString("/")
                }
            }
            if (raw.endsWith(".git")) raw = raw.dropLast(4)
            if (!Regex("[a-zA-Z0-9-]{1,39}/[a-zA-Z0-9._-]{1,100}").matches(raw)) return null
            if (raw.endsWith("/..") || raw.endsWith("/.")) return null
            return raw
        }
    }
}

@Serializable
data class Story(
    val project: Project,
    val channels: List<String>,
    val title: String,
    val body: String,
    val images: List<String>,
    val ratio: Double,
) {
    companion object {
        val all: List<Story> by lazy { Resources.load<List<Story>>("catalog.json") ?: emptyList() }
        val lookup: Map<String, Story> by lazy { all.associateBy { it.project.id } }
        val projects: List<Project> by lazy { all.map { it.project } }
        val top: List<Project> by lazy { Resources.load<List<Project>>("top.json") ?: emptyList() }
        val channels = listOf("AI", "效率", "苹果", "设计", "影音", "硬件", "开发", "游戏", "工具", "学习")
        val queries = mapOf(
            "AI" to "topic:ai", "效率" to "topic:productivity", "苹果" to "topic:macos", "设计" to "topic:design",
            "影音" to "topic:video", "硬件" to "topic:hardware", "开发" to "topic:developer-tools",
            "游戏" to "topic:game", "工具" to "topic:tools", "学习" to "topic:education",
        )
    }
}

@Serializable
data class Trend(
    @SerialName("repo_name") val repoName: String,
    val growth: Int,
    val asof: String,
) {
    @Serializable
    data class Page(val data: List<Trend>)

    val id: String get() = repoName.lowercase()

    companion object {
        fun snapshot(days: Int): List<Trend> =
            Resources.load<Trend.Page>("trend$days.json")?.data ?: emptyList()
    }
}

@Serializable
data class RepoFile(
    val name: String,
    val path: String,
    val type: String,
    val size: Int,
    @SerialName("html_url") val htmlUrl: String? = null,
) {
    val id: String get() = path
    val folder: Boolean get() = type == "dir"
    val image: Boolean get() = name.substringAfterLast('.', "").lowercase() in
        setOf("jpg", "png", "jpeg", "webp", "gif")
}

@Serializable
data class Commit(
    val sha: String,
    @SerialName("html_url") val htmlUrl: String,
    val commit: Metadata,
) {
    @Serializable
    data class Metadata(val author: Author? = null, val message: String)

    @Serializable
    data class Author(val name: String, val date: String)

    val id: String get() = sha
}

/** 单个提交详情：commits/{sha} 接口，含改动文件与补丁。 */
@Serializable
data class CommitDetail(
    val sha: String,
    @SerialName("html_url") val htmlUrl: String,
    val commit: Commit.Metadata,
    val stats: Stats? = null,
    val files: List<FileChange> = emptyList(),
) {
    @Serializable
    data class Stats(val additions: Int = 0, val deletions: Int = 0, val total: Int = 0)

    @Serializable
    data class FileChange(
        val filename: String,
        val status: String = "modified",
        val additions: Int = 0,
        val deletions: Int = 0,
        val patch: String? = null,
    )
}

@Serializable
data class Issue(
    val number: Int,
    val comments: Int,
    val title: String,
    val user: Account? = null,
    val body: String? = null,
    val state: String = "open", // open / closed
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("html_url") val htmlUrl: String,
    val pull_request: kotlinx.serialization.json.JsonObject? = null,
    val locked: Boolean = false,
) {
    val id: Int get() = number
    val closed: Boolean get() = state == "closed"
}

/** GitHub 议题搜索（/search/issues）结果项。 */
@Serializable
data class SearchIssue(
    val number: Int,
    val title: String = "",
    val state: String = "open",
    val comments: Int = 0,
    val user: Account? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("repository_url") val repositoryUrl: String? = null,
) {
    /** repository_url 形如 https://api.github.com/repos/owner/repo */
    val repoFull: String
        get() = repositoryUrl?.substringAfter("/repos/", "")?.trim('/') ?: ""

    val project: Project
        get() = Project(fullName = repoFull.ifEmpty { "unknown/unknown" })

    val issue: Issue
        get() = Issue(
            number = number,
            comments = comments,
            title = title,
            user = user,
            state = state,
            createdAt = createdAt,
            htmlUrl = htmlUrl,
        )
}

@Serializable
data class Comment(
    // GitHub 评论的全局 id 已超过 32 位 Int 上限（>21 亿），必须用 Long
    val id: Long,
    val user: Account? = null,
    // GitHub 对被隐藏/最小化的评论会返回 body: null
    val body: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
) {
    val text: String get() = body?.take(14000) ?: "（内容已隐藏）"
}

/** Pull Request：repos/{owner}/{repo}/pulls 接口（列表不带 diff 统计，详情才带）。 */
@Serializable
data class PullRequest(
    val number: Int,
    val title: String = "",
    val state: String = "open", // open / closed
    val merged: Boolean = false,
    val draft: Boolean = false,
    val body: String? = null,
    val comments: Int = 0,
    val additions: Int = 0,
    val deletions: Int = 0,
    @SerialName("changed_files") val changedFiles: Int = 0,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val user: Account? = null,
    val head: Ref? = null,
    val base: Ref? = null,
) {
    @Serializable
    data class Ref(val ref: String = "", val label: String = "")

    val status: String
        get() = when {
            merged -> "已合并"
            draft -> "草稿"
            state == "closed" -> "已关闭"
            else -> "开放中"
        }

    /** 状态用色：开放走全局正向色，已关闭/已合并一律走主题强调色（pop），不写死紫/红。 */
    val statusColor: Color
        get() = when {
            merged || state == "closed" -> Accent.color
            else -> success
        }
}

/** Issue timeline 事件：取 cross-referenced 的关联 Pull Request。 */
@Serializable
data class TimelineEvent(val event: String = "", val source: Source? = null) {
    @Serializable
    data class Source(val issue: LinkedIssue? = null)

    @Serializable
    data class LinkedIssue(
        val number: Int = 0,
        val title: String = "",
        val state: String = "",
        val pull_request: kotlinx.serialization.json.JsonObject? = null,
    )
}

@Serializable
data class Branch(val name: String)

/** GitHub Releases，对应 repos/{owner}/{repo}/releases 接口。 */
@Serializable
data class Release(
    val id: Long,
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    @SerialName("target_commitish") val target: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val assets: List<Asset> = emptyList(),
) {
    @Serializable
    data class Asset(
        val id: Long,
        val name: String,
        val size: Long = 0,
        @SerialName("browser_download_url") val url: String,
        @SerialName("download_count") val downloadCount: Long = 0,
    )

    val title: String get() = name?.nonempty ?: tagName
    val sortTime: String? get() = publishedAt ?: createdAt
}

val String.trimmed: String get() = trim()
val String.nonempty: String? get() = trimmed.ifEmpty { null }

val Int.stars: String
    get() = if (this < 1000) toString() else String.format(java.util.Locale.US, "%.1fk", this / 1000.0)
