package cn.wqwlkj.gitbook.data

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 关注作者的公开项目流，对应 Swift 的 FollowingProjects：
 * 按小批量 user: 查询分页，避免大关注列表一次耗光搜索额度。
 */
class FollowingProjects(
    private val fetch: suspend (String) -> List<Project> = { query ->
        GitHub.shared.search(query, sort = "updated")
    },
) {
    var names: List<String> = emptyList()
        private set
    val items = MutableStateFlow<List<Project>>(emptyList())
    val loading = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    private var cursor = 0
    private var revision = 0
    private var retryFrom = 0
    private var updated = 0L

    val hasMore: Boolean get() = cursor < names.size
    val expired: Boolean
        get() = updated > 0 && System.currentTimeMillis() - updated > 300_000
    val hasLoaded: Boolean get() = cursor > 0 || error.value != null

    suspend fun reload(authors: List<String>) {
        revision += 1
        if (names != authors) {
            val allowed = authors.map { it.lowercase() }.toSet()
            items.value = items.value.filter { allowed.contains(it.author.lowercase()) }
            names = authors
            cursor = 0
        }
        loading.value = false
        error.value = null
        if (authors.isNotEmpty()) load(from = 0)
    }

    suspend fun next() {
        if (hasMore && !loading.value) load(from = cursor)
    }

    suspend fun retry() {
        if (!loading.value && error.value != null) load(from = retryFrom)
    }

    private suspend fun load(from: Int) {
        val id = revision
        loading.value = true
        error.value = null
        try {
            var length = 0
            val batch = mutableListOf<String>()
            for (name in names.drop(from).take(20)) {
                length += name.toByteArray(Charsets.UTF_8).size + 6
                if (length > 480 && batch.isNotEmpty()) break
                batch.add(name)
            }
            val query = batch.joinToString(" ") { "user:$it" }
            val result = fetch(query)
            if (id != revision) return
            val allowed = batch.map { it.lowercase() }.toSet()
            val publicRepos = result.filter { allowed.contains(it.author.lowercase()) && it.`private` != true }
            if (from == 0 && publicRepos.isEmpty() && cursor > 0 && items.value.isNotEmpty()) return
            val ordered = publicRepos.sortedByDescending { it.pushedAt ?: "" }
            if (ordered.isNotEmpty()) {
                items.value = ((if (from == 0) emptyList() else items.value) + ordered).distinctBy { it.id }
            }
            if (from == 0) updated = System.currentTimeMillis()
            cursor = from + batch.size
        } catch (e: Exception) {
            if (id != revision) return
            retryFrom = from
            error.value = e.userMessage
        } finally {
            if (id == revision) loading.value = false
        }
    }
}
