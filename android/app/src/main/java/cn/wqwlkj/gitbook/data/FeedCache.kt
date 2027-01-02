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

/** 热榜涨星榜/总榜（ClickHouse）的一次成功结果快照。 */
@Serializable
data class TrendSnapshot(val trends: List<Trend> = emptyList(), val at: Long = 0L)

@Serializable
private data class FeedCacheFile(
    val entries: Map<String, FeedSnapshot> = emptyMap(),
    val trends: Map<String, TrendSnapshot> = emptyMap(),
)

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
    const val KEY_RANK_TOTAL = "热榜|总榜"
    fun rankDaysKey(days: Int): String = "热榜|${days}天"

    private val file by lazy { File(App.context.filesDir, "feed_cache.json") }
    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor()
    private var loaded = false
    private val entries = mutableMapOf<String, FeedSnapshot>()
    private val trends = mutableMapOf<String, TrendSnapshot>()

    fun key(mode: String, topic: String): String = "$mode|$topic"

    private fun load() {
        if (loaded) return
        loaded = true
        val data = runCatching {
            if (file.exists()) {
                AppJson.decodeFromString(FeedCacheFile.serializer(), file.readText())
            } else {
                FeedCacheFile()
            }
        }.getOrNull() ?: FeedCacheFile()
        entries.putAll(data.entries)
        trends.putAll(data.trends)
    }

    private fun persist() {
        val snapshot = FeedCacheFile(entries.toMap(), trends.toMap())
        writer.execute {
            runCatching {
                file.writeText(AppJson.encodeToString(FeedCacheFile.serializer(), snapshot))
            }
        }
    }

    fun get(key: String): FeedSnapshot? = synchronized(lock) {
        load()
        entries[key]?.takeIf { it.projects.isNotEmpty() }
    }

    fun put(key: String, projects: List<Project>) {
        if (projects.isEmpty()) return
        synchronized(lock) {
            load()
            entries.remove(key)
            entries[key] = FeedSnapshot(projects.take(MAX_ITEMS), System.currentTimeMillis())
            // 超出保留数量时淘汰最久未更新的 key
            while (entries.size > MAX_KEYS) {
                val oldest = entries.entries.minByOrNull { it.value.at }?.key ?: break
                entries.remove(oldest)
            }
            persist()
        }
    }

    fun getTrends(key: String): TrendSnapshot? = synchronized(lock) {
        load()
        trends[key]?.takeIf { it.trends.isNotEmpty() }
    }

    fun putTrends(key: String, list: List<Trend>) {
        if (list.isEmpty()) return
        synchronized(lock) {
            load()
            trends.remove(key)
            trends[key] = TrendSnapshot(list.take(MAX_ITEMS), System.currentTimeMillis())
            while (trends.size > MAX_KEYS) {
                val oldest = trends.entries.minByOrNull { it.value.at }?.key ?: break
                trends.remove(oldest)
            }
            persist()
        }
    }

    fun clear() {
        synchronized(lock) {
            loaded = true
            entries.clear()
            trends.clear()
            writer.execute { runCatching { file.delete() } }
        }
    }

    /** 后台刷新发现（推荐）、最新（推荐）、热榜最新与涨星榜/总榜；关闭「自动缓存最新内容」时不执行。 */
    suspend fun refresh() {
        if (!Library.shared.data.value.autoFeedCache) return
        val since = LocalDate.now().minusDays(30)
        refreshOne(KEY_DISCOVER, "stars:>500 archived:false", "stars", 1, 24)
        refreshOne(KEY_LATEST, "created:>=$since stars:>10 archived:false", "updated", 1, 24)
        refreshOne(KEY_RANK_LATEST, "stars:>500 archived:false", "updated", 1, 30)
        refreshTrend(KEY_RANK_TOTAL) { GitHub.shared.total() }
        for (days in listOf(1, 3, 7)) {
            refreshTrend(rankDaysKey(days)) { GitHub.shared.trend(days) }
        }
        flush()
    }

    private suspend fun refreshTrend(key: String, fetch: suspend () -> List<Trend>) {
        try {
            val list = fetch()
            if (list.isNotEmpty()) putTrends(key, list)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 网络失败/限额：保留已有缓存
        }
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

        /** App 启动与开关打开时调用：已排队时只更新配置，不重置 3 小时周期。 */
        fun ensure(context: Context = App.context) {
            val app = context.applicationContext
            val wm = WorkManager.getInstance(app)
            if (!Library.shared.data.value.autoFeedCache) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<FeedCacheWorker>(3, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun cancel(context: Context = App.context) {
            runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(NAME) }
        }
    }
}
