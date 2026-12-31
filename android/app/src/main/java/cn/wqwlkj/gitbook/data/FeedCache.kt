package cn.wqwlkj.gitbook.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 发现/最新/热榜的一次成功结果快照。 */
@Serializable
data class FeedSnapshot(val projects: List<Project> = emptyList(), val at: Long = 0L)

@Serializable
private data class FeedCacheFile(val entries: Map<String, FeedSnapshot> = emptyMap())

/**
 * 发现、最新、热榜的最新内容缓存：联网成功即落盘，获取失败时优先显示最近一次成功内容，
 * 只有完全没有缓存时才回退随包精选（2026-12 内置快照）。
 * 后台由 FeedCacheWorker 定时刷新（设置「自动缓存最新内容」，默认开启）。
 */
object FeedCache {
    private const val MAX_KEYS = 12
    private const val MAX_ITEMS = 72
    const val KEY_DISCOVER = "发现|推荐"
    const val KEY_LATEST = "最新|推荐"
    const val KEY_RANK_LATEST = "热榜|最新"

    private val file by lazy { File(App.context.filesDir, "feed_cache.json") }
    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor()
    private var entries: MutableMap<String, FeedSnapshot>? = null

    fun key(mode: String, topic: String): String = "$mode|$topic"

    private fun load(): MutableMap<String, FeedSnapshot> {
        entries?.let { return it }
        val map = runCatching {
            if (file.exists()) {
                AppJson.decodeFromString(FeedCacheFile.serializer(), file.readText()).entries.toMutableMap()
            } else {
                mutableMapOf()
            }
        }.getOrDefault(mutableMapOf())
        entries = map
        return map
    }

    fun get(key: String): FeedSnapshot? = synchronized(lock) {
        load()[key]?.takeIf { it.projects.isNotEmpty() }
    }

    fun put(key: String, projects: List<Project>) {
        if (projects.isEmpty()) return
        synchronized(lock) {
            val map = load()
            map.remove(key)
            map[key] = FeedSnapshot(projects.take(MAX_ITEMS), System.currentTimeMillis())
            // 超出保留数量时淘汰最久未更新的 key
            while (map.size > MAX_KEYS) {
                val oldest = map.entries.minByOrNull { it.value.at }?.key ?: break
                map.remove(oldest)
            }
            val snapshot = map.toMap()
            writer.execute {
                runCatching {
                    file.writeText(AppJson.encodeToString(FeedCacheFile.serializer(), FeedCacheFile(snapshot)))
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            entries = mutableMapOf()
            writer.execute { runCatching { file.delete() } }
        }
    }

    /** 后台刷新发现（推荐）、最新（推荐）与热榜最新；关闭「自动缓存最新内容」时不执行。 */
    suspend fun refresh() {
        if (!Library.shared.data.value.autoFeedCache) return
        val since = LocalDate.now().minusDays(30)
        refreshOne(KEY_DISCOVER, "stars:>500 archived:false", "stars", 1, 24)
        refreshOne(KEY_LATEST, "created:>=$since stars:>10 archived:false", "updated", 1, 24)
        refreshOne(KEY_RANK_LATEST, "stars:>500 archived:false", "updated", 1, 30)
        flush()
    }

    /** 等待异步落盘完成（后台 Worker 返回后进程可能被回收，刷新完先落盘）。 */
    fun flush() {
        runCatching { writer.submit {}.get(3, TimeUnit.SECONDS) }
    }

    private suspend fun refreshOne(key: String, query: String, sort: String, page: Int, size: Int) {
        try {
            val list = GitHub.shared.search(query, sort = sort, page = page, size = size)
            if (list.isNotEmpty()) put(key, list)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 网络失败/限额：保留已有缓存
        }
    }
}

/** 后台定时刷新内容缓存：默认每 3 小时一次（网络可用时），设置里可关闭。 */
class FeedCacheWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!Library.shared.data.value.autoFeedCache) return Result.success()
        FeedCache.refresh()
        return Result.success()
    }

    companion object {
        private const val NAME = "gitbook-feed-cache"

        /** App 启动与开关打开时调用：开关关闭则取消任务；30 分钟内不重复重排，避免频繁触发。 */
        fun ensure(context: Context = App.context, force: Boolean = false) {
            val app = context.applicationContext
            val wm = WorkManager.getInstance(app)
            if (!Library.shared.data.value.autoFeedCache) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val prefs = app.getSharedPreferences("feed_cache_worker", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (!force && now - prefs.getLong("last_ensure", 0L) < 30 * 60_000L) return
            prefs.edit().putLong("last_ensure", now).apply()
            val request = PeriodicWorkRequestBuilder<FeedCacheWorker>(3, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
        }

        fun cancel(context: Context = App.context) {
            runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(NAME) }
        }
    }
}
