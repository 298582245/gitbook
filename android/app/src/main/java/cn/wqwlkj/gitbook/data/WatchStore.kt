package cn.wqwlkj.gitbook.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File

/** 通知关注目标：仓库（关注新动态）或议题（关注新评论），持久化到本机。 */
object WatchStore {

    @Serializable
    data class Watch(
        val kind: String,           // "repo" / "issue"
        val repoFull: String,       // owner/repo
        val number: Int = 0,        // 议题编号（仅 issue）
        val title: String = "",     // 展示用
        val known: Int = 0,         // 议题：已通知的评论数
        val lastEvent: String = "", // 仓库：已见过的最新事件 id
        val lastCommit: String = "", // 仓库：已见过的最新提交 sha（动态通知）
    )

    val items = MutableStateFlow<List<Watch>>(emptyList())

    // lazy：类初始化期不触碰 App.context，避免 Worker 先拉起时类被毒化成 NoClassDefFoundError
    private val file: File by lazy { File(App.context.filesDir, "watches.json") }

    init {
        val loaded = runCatching {
            if (file.exists()) AppJson.decodeFromString<List<Watch>>(file.readText()) else emptyList()
        }.getOrNull() ?: emptyList()
        items.value = loaded
    }

    private fun persist() = runCatching { file.writeText(AppJson.encodeToString(items.value)) }

    fun has(repoFull: String, number: Int = 0): Boolean =
        items.value.any { it.repoFull == repoFull && it.number == number }

    fun get(repoFull: String, number: Int = 0): Watch? =
        items.value.firstOrNull { it.repoFull == repoFull && it.number == number }

    /** 开关仓库/议题通知，返回新状态。known/lastEvent 作为初始基线，首轮不轰炸。 */
    fun toggle(repoFull: String, number: Int = 0, title: String = "", known: Int = 0, lastEvent: String = ""): Boolean {
        val existing = get(repoFull, number)
        if (existing != null) {
            items.value = items.value.filterNot { it.repoFull == repoFull && it.number == number }
            persist()
            // 关注清空：立刻撤掉常驻检查状态通知，不等下次轮询
            if (items.value.isEmpty()) runCatching {
                androidx.core.app.NotificationManagerCompat.from(App.context)
                    .cancel(WatchNotify.STATUS_ID)
            }
            return false
        }
        items.value = items.value + Watch(
            kind = if (number == 0) "repo" else "issue",
            repoFull = repoFull, number = number, title = title,
            known = known, lastEvent = lastEvent,
        )
        persist()
        return true
    }

    fun update(watch: Watch) {
        items.value = items.value.map { if (it.repoFull == watch.repoFull && it.number == watch.number) watch else it }
        persist()
    }
}

/** 通知记录：后台推送过的通知留底（系统通知栏清掉也能在「我的 → 通知记录」里看）。 */
object NotifyLog {

    @Serializable
    data class Entry(
        val key: String,
        val repoFull: String,   // 跳转目标 owner/repo
        val number: Int = 0,    // >0 = 议题（含 PR），0 = 仓库级
        val title: String,
        val text: String,
        val time: Long,
        val read: Boolean = false,
        /** 提交通知：直接跳到该提交详情。 */
        val sha: String = "",
        val message: String = "",
        /** 发布通知：直接跳到该 Release 详情。 */
        val tag: String = "",
        /** 直达仓库浏览页指定页签（如「动态」）。 */
        val mode: String = "",
    )

    val entries = MutableStateFlow<List<Entry>>(emptyList())

    private val file: File by lazy { File(App.context.filesDir, "notify_log.json") }

    init {
        val loaded = runCatching {
            if (file.exists()) AppJson.decodeFromString<List<Entry>>(file.readText()) else emptyList()
        }.getOrNull() ?: emptyList()
        entries.value = loaded
    }

    private fun persist() = runCatching { file.writeText(AppJson.encodeToString(entries.value)) }

    /** 留底一条通知，返回是否为新记录（同 key 已通知过返回 false）。 */
    fun record(
        key: String, repoFull: String, number: Int, title: String, text: String,
        sha: String = "", message: String = "", tag: String = "", mode: String = "",
    ): Boolean {
        val existing = entries.value.any { it.key == key }
        if (existing) {
            // commit:/repo: 同 key 表示同一事件，不重复记录；
            // issue: 同 key 表示议题又有新回复，刷新原记录（时间、内容置顶并重新标为未读）
            if (key.startsWith("commit:") || key.startsWith("repo:")) return false
            val list = (listOf(Entry(key, repoFull, number, title, text, System.currentTimeMillis(), false, sha, message, tag, mode)) +
                entries.value.filter { it.key != key })
                .sortedByDescending { it.time }
                .take(100)
            entries.value = list
            persist()
            return false
        }
        val list = (entries.value + Entry(key, repoFull, number, title, text, System.currentTimeMillis(), false, sha, message, tag, mode))
            .sortedByDescending { it.time }
            .take(100)
        entries.value = list
        persist()
        return true
    }

    fun markRead(key: String) {
        if (entries.value.none { it.key == key && !it.read }) return
        entries.value = entries.value.map { if (it.key == key) it.copy(read = true) else it }
        persist()
    }

    fun markAllRead() {
        entries.value = entries.value.map { it.copy(read = true) }
        persist()
    }

    val unreadCount: Int get() = entries.value.count { !it.read }
}
