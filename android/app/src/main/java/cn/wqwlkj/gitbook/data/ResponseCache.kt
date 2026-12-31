package cn.wqwlkj.gitbook.data

import android.graphics.BitmapFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object FetchPolicy {
    enum class Mode { NORMAL, MANUAL, CACHED, OPTIONAL }

    // Swift 用 @TaskLocal 保证并发隔离；Kotlin 侧先做成全局默认值，UI 层调用时显式传 mode。
    var mode: Mode = Mode.NORMAL

    /** 各接口的缓存有效期（秒），与 iOS 完全一致。 */
    fun lifetime(path: String, query: Map<String, String>): Long {
        if (path == "search/repositories") {
            val q = query["q"] ?: ""
            if (q.contains("created:>") || q.startsWith("stars:>100 ")) return 180
            if (q.startsWith("stars:>10000 ")) return 7200
            if (q.contains("user:")) return if (q.split("user:").size > 2) 300 else 1800
            if (q.contains("stars:>500 archived:false")) return if (q.startsWith("topic:")) 900 else 1800
            return 600
        }
        if (path == "user/following") return 3600
        if (path.startsWith("user/starred")) return 600
        if (path.contains("/issues")) return 120
        if (path.contains("/contents") || path.endsWith("/readme")) return 21600
        if (path.endsWith("/commits")) return 300
        return 1800
    }
}

class CacheReport {
    var bytes = 0
    var requests = 0
    var hits = 0
    var merged = 0
    var unchanged = 0
    var throttled = 0
    var stale = 0
    var search: Int? = null
    var core: Int? = null
}

/** GitHub 请求额度预算（search 与 core 分开），对应 Swift 的 RateBudget。 */
class RateBudget {
    var left: Int? = null
    var reset = 0L
    var blocked = 0L

    fun observe(response: Http.Wire, now: Long, secondary: Boolean) {
        fun header(name: String) = response.headers[name]
        header("x-ratelimit-remaining")?.toIntOrNull()?.let { remaining ->
            val time = header("x-ratelimit-reset")?.toDoubleOrNull()?.let { (it * 1000).toLong() }
                ?: (now + 60_000)
            if (time > reset || reset <= now) {
                left = remaining
                reset = time
            } else if (time == reset) {
                left = minOf(left ?: remaining, remaining)
            }
            if (remaining == 0) blocked = maxOf(blocked, time)
        }
        if (secondary || response.code == 429 || header("retry-after") != null) {
            val delay = header("retry-after")?.toDoubleOrNull()
            if (delay != null) {
                blocked = maxOf(blocked, now + (maxOf(1.0, delay) * 1000).toLong())
            } else if (blocked <= now) {
                blocked = now + 60_000
            }
        }
    }

    fun remaining(now: Long): Int? = if (now < reset) left else null
    fun wait(now: Long): Int = maxOf(0, ((blocked - now + 999) / 1000).toInt())
}

/** 缓存回退提示，UI 层观察 text 即可（替代 iOS 的 @Observable CacheNotice）。 */
object CacheNotice {
    val text = MutableStateFlow<String?>(null)
    private var last = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun display(message: String) {
        val now = System.currentTimeMillis()
        if (now - last <= 15_000) return
        last = now
        text.value = message
        scope.launch {
            delay(4_000)
            if (text.value == message) text.value = null
        }
    }
}

/**
 * 磁盘 + 内存响应缓存，带 ETag / Last-Modified 条件校验、请求合并与额度预算，
 * 逻辑与 Swift 的 actor ResponseCache 一一对应。
 */
class ResponseCache(
    private val folder: File? = null,
    private val capacity: Int = 50_000_000,
    private val memory: Int = 15_000_000,
) {
    enum class Kind { API, IMAGE, TREND }

    @Serializable
    class Entry(
        @Serializable(with = ByteArrayBase64::class) val data: ByteArray,
        val status: Int,
        var date: Long,
        val etag: String? = null,
        val modified: String? = null,
    )

    class Flight(val id: UUID, val task: CompletableDeferred<Http.Wire>)

    private val stateLock = Any()
    private val inMemory = HashMap<String, Entry>()
    private var memoryBytes = 0
    private val order = ArrayDeque<String>()
    private val flights = ConcurrentHashMap<String, Flight>()
    private val budgets = HashMap<String, RateBudget>()
    private val stats = CacheReport()
    private val sizes = HashMap<String, Int>()
    private val stamp = HashMap<String, Long>()
    private var scanned = false
    private var secondaryUntil = 0L
    private val flightScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---- 状态操作，均在 stateLock 内调用 ----

    private fun indexFiles() {
        val dir = folder ?: return
        if (scanned) return
        dir.mkdirs()
        dir.listFiles { file -> file.extension == "cache" }?.forEach { file ->
            val key = file.nameWithoutExtension
            sizes[key] = file.length().toInt()
            stamp[key] = file.lastModified()
        }
        scanned = true
    }

    private fun remember(entry: Entry, key: String) {
        if (memory <= 0 || entry.data.size > memory) return
        inMemory[key]?.let { old -> memoryBytes -= old.data.size }
        order.remove(key)
        order.addLast(key)
        inMemory[key] = entry
        memoryBytes += entry.data.size
        while (memoryBytes > memory || order.size > 600) {
            val victim = order.removeFirst()
            memoryBytes -= inMemory.remove(victim)?.data?.size ?: 0
        }
    }

    private fun remove(key: String) {
        memoryBytes -= inMemory.remove(key)?.data?.size ?: 0
        order.remove(key)
        sizes.remove(key)
        stamp.remove(key)
        folder?.let { File(it, "$key.cache").delete() }
    }

    private fun store(entry: Entry, key: String) {
        remember(entry, key)
        val dir = folder ?: return
        if (entry.data.size > capacity) return
        indexFiles()
        // iOS 侧缓存可能被系统清掉，写入失败也不影响本次响应
        runCatching {
            val file = File(dir, "$key.cache")
            val bytes = AppJson.encodeToString(Entry.serializer(), entry).encodeToByteArray()
            file.writeBytes(bytes)
            sizes[key] = bytes.size
            stamp[key] = System.currentTimeMillis()
            var total = sizes.values.sum()
            if (total > capacity) {
                for ((victim, _) in stamp.entries.sortedBy { it.value }) {
                    if (total <= capacity) break
                    total -= sizes[victim] ?: 0
                    remove(victim)
                }
            }
        }
    }

    private fun entry(key: String): Entry? {
        inMemory[key]?.let { cached ->
            remember(cached, key)
            stamp[key] = System.currentTimeMillis()
            return cached
        }
        val dir = folder ?: return null
        indexFiles()
        if (key !in sizes) return null
        val data = runCatching { File(dir, "$key.cache").readBytes() }.getOrNull()
            ?: run { remove(key); return null }
        val decoded = runCatching {
            AppJson.decodeFromString(Entry.serializer(), data.decodeToString())
        }.getOrNull() ?: run { remove(key); return null }
        stamp[key] = System.currentTimeMillis()
        remember(decoded, key)
        return decoded
    }

    fun report(): CacheReport = synchronized(stateLock) {
        indexFiles()
        stats.bytes = sizes.values.sum()
        val now = System.currentTimeMillis()
        stats.search = budgets["search"]?.remaining(now)
        stats.core = budgets["core"]?.remaining(now)
        stats
    }

    fun clear(accountChanged: Boolean = false) {
        synchronized(stateLock) {
            for (flight in flights.values) flight.task.cancel()
            flights.clear()
            inMemory.clear()
            memoryBytes = 0
            order.clear()
            folder?.deleteRecursively()
            scanned = false
            sizes.clear()
            stamp.clear()
            if (accountChanged) {
                budgets.clear()
                secondaryUntil = 0
                stats.bytes = 0; stats.requests = 0; stats.hits = 0; stats.merged = 0
                stats.unchanged = 0; stats.throttled = 0; stats.stale = 0
                stats.search = null; stats.core = null
            }
        }
    }

    /** 令牌变更后调用：匿名期额度耗尽留下的封锁不再影响带令牌的请求。 */
    fun resetBudgets() {
        synchronized(stateLock) {
            budgets.clear()
            secondaryUntil = 0
        }
    }

    fun invalidate(prefix: String) {
        synchronized(stateLock) {
            val keys = (inMemory.keys + sizes.keys + flights.keys).filter { it.startsWith(prefix) }
            for (key in keys) {
                flights.remove(key)?.task?.cancel()
                remove(key)
            }
        }
    }

    private fun fallback(cached: Entry, kind: Kind, wait: Int = 0): Pair<ByteArray, Int> {
        synchronized(stateLock) { stats.stale += 1 }
        if (this === api && kind != Kind.IMAGE && FetchPolicy.mode != FetchPolicy.Mode.OPTIONAL) {
            val text = if (wait > 0) "正在显示缓存，约 $wait 秒后可刷新" else "暂时无法更新，正在显示缓存"
            CacheNotice.display(text)
        }
        return cached.data to cached.status
    }

    private fun limited(seconds: Int): ServiceError {
        val delay = if (seconds > 90) "约 ${(seconds + 59) / 60} 分钟" else "${maxOf(1, seconds)} 秒"
        return ServiceError("GitHub 请求额度暂时受限，$delay 后可重试。")
    }

    suspend fun load(
        request: Http.Request,
        exec: suspend (Http.Request) -> Http.Wire,
        scope: String,
        ttl: Long,
        kind: Kind = Kind.API,
        group: String = "read-",
        allow404: Boolean = false,
        mode: FetchPolicy.Mode = FetchPolicy.mode,
    ): Pair<ByteArray, Int> {
        val isRead = request.method == "GET" && ttl > 0
        val bucket = if (request.url.contains("://api.github.com/search/repositories")) "search" else "core"
        val identity = scope + "|" + request.url + "|" + (request.headers["Accept"] ?: "")
        val key = group + (if (isRead) hash(identity) else UUID.randomUUID().toString())
        val time = System.currentTimeMillis()
        val old = if (isRead) synchronized(stateLock) { entry(key) } else null
        val age = old?.let { time - it.date } ?: Long.MAX_VALUE
        if (old != null && (mode == FetchPolicy.Mode.CACHED ||
                (mode != FetchPolicy.Mode.MANUAL && age in 0 until ttl * 1000))
        ) {
            synchronized(stateLock) { stats.hits += 1 }
            return old.data to old.status
        }
        if (mode == FetchPolicy.Mode.CACHED) throw IOException("缓存模式且无有效缓存")
        kotlinx.coroutines.currentCoroutineContext().ensureActive()

        val flight: Flight = synchronized(stateLock) {
            flights[key] ?: run {
                if (kind == Kind.API) {
                    val budget = budgets.getOrPut(bucket) { RateBudget() }
                    val wait = maxOf(
                        budget.wait(time),
                        ((secondaryUntil - time + 999) / 1000).toInt()
                    )
                    val left = budget.remaining(time) ?: Int.MAX_VALUE
                    val reduce = mode == FetchPolicy.Mode.OPTIONAL &&
                        left <= (if (bucket == "search") 14 else 50)
                    val conserve = mode == FetchPolicy.Mode.NORMAL &&
                        left <= (if (bucket == "search") 5 else 15)
                    if (isRead && old != null && mode != FetchPolicy.Mode.MANUAL &&
                        (wait > 0 || reduce || conserve)
                    ) {
                        return fallback(old, kind, wait)
                    }
                    if (wait > 0 || reduce) {
                        stats.throttled += 1
                        throw limited(
                            maxOf(wait, ((budget.reset - time + 999) / 1000).toInt())
                        )
                    }
                }
                // 条件校验头：ETag 优先，其次 Last-Modified
                val outbound = Http.Request(
                    url = request.url,
                    method = request.method,
                    headers = buildMap {
                        putAll(request.headers)
                        old?.etag?.let { put("If-None-Match", it) }
                            ?: old?.modified?.let { put("If-Modified-Since", it) }
                    },
                    body = request.body,
                    connectTimeout = request.connectTimeout,
                    readTimeout = request.readTimeout,
                )
                stats.requests += 1
                val created = Flight(UUID.randomUUID(), CompletableDeferred())
                flights[key] = created
                flightScope.launch {
                    try {
                        created.task.complete(exec(outbound))
                    } catch (error: Throwable) {
                        created.task.completeExceptionally(error)
                    }
                }
                created
            }
        }
        try {
            val result = flight.task.await()
            if (flight.task.isCancelled) throw kotlinx.coroutines.CancellationException("请求已取消")
            val first = synchronized(stateLock) { flights[key]?.id == flight.id }
            val code = result.code
            val now = System.currentTimeMillis()
            fun header(name: String) = result.headers[name]
            if (code >= 400) {
                android.util.Log.e(
                    "GitBookNet",
                    "HTTP $code ${request.url} " +
                        "accepted=${header("x-accepted-github-permissions")} " +
                        "scopes=${header("x-oauth-scopes")} " +
                        "remaining=${header("x-ratelimit-remaining")}",
                )
            }
            if (kind == Kind.API) {
                val resource = header("x-ratelimit-resource") ?: bucket
                val bodyText = String(result.data, 0, minOf(2048, result.data.size), Charsets.UTF_8)
                val secondary = (code == 403 || code == 429) &&
                    header("x-ratelimit-remaining") != "0" &&
                    (code == 429 || header("retry-after") != null ||
                        bodyText.contains("rate limit", ignoreCase = true))
                if (first) {
                    synchronized(stateLock) {
                        budgets.getOrPut(resource) { RateBudget() }.observe(result, now, secondary)
                        if (secondary) {
                            secondaryUntil = maxOf(
                                secondaryUntil,
                                budgets[resource]?.blocked ?: (now + 60_000)
                            )
                        }
                    }
                }
                if (code == 429 || (code == 403 && (secondary || header("x-ratelimit-remaining") == "0"))) {
                    if (first) synchronized(stateLock) { stats.throttled += 1 }
                    val waitSeconds = synchronized(stateLock) { budgets[resource]?.wait(now) } ?: 60
                    if (old != null && mode != FetchPolicy.Mode.MANUAL) {
                        return fallback(old, kind, waitSeconds)
                    }
                    throw limited(waitSeconds)
                }
            }
            if (code == 304 && old != null) {
                if (first) synchronized(stateLock) {
                    old.date = now
                    store(old, key)
                    stats.unchanged += 1
                }
                return old.data to old.status
            }
            if (old != null && mode != FetchPolicy.Mode.MANUAL && (code >= 500 || code == 408)) {
                return fallback(old, kind)
            }
            val ok = code in 200..299 || (allow404 && code == 404)
            if (first && isRead && ok) {
                val noStore = header("Cache-Control")?.lowercase()?.contains("no-store") == true
                val raw = request.headers["Accept"]?.contains("raw") == true
                val valid = when {
                    kind == Kind.IMAGE -> result.data.size < 18_000_000 && isImage(result.data)
                    code == 204 || code == 404 || raw -> true
                    else -> isValidJson(result.data)
                }
                synchronized(stateLock) {
                    if (noStore) {
                        remove(key)
                    } else if (valid) {
                        store(
                            Entry(result.data, code, now, header("etag"), header("last-modified")),
                            key
                        )
                    }
                }
            } else if (first && isRead && (code == 401 || code == 403 || code == 404)) {
                synchronized(stateLock) { remove(key) }
            }
            return result.data to code
        } catch (error: kotlin.coroutines.cancellation.CancellationException) {
            throw error
        } catch (error: IOException) {
            if (mode != FetchPolicy.Mode.MANUAL && old != null) return fallback(old, kind)
            throw error
        } finally {
            synchronized(stateLock) { if (flights[key]?.id == flight.id) flights.remove(key) }
        }
    }

    private fun isImage(data: ByteArray): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        return options.outWidth > 0
    }

    private fun isValidJson(data: ByteArray): Boolean =
        runCatching { AppJson.parseToJsonElement(data.decodeToString()) }.isSuccess

    companion object {
        val api: ResponseCache by lazy {
            ResponseCache(File(App.context.cacheDir, "GitBook/api"), 50_000_000)
        }
        val images: ResponseCache by lazy {
            ResponseCache(File(App.context.cacheDir, "GitBook/images"), 200_000_000, memory = 0)
        }

        fun hash(string: String): String =
            MessageDigest.getInstance("SHA-256").digest(string.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        /** 缓存按仓库/星标/议题分组的 key 前缀，用于失效清理。 */
        fun group(path: String): String {
            if (path == "user/starred") return "starlist-"
            if (path.startsWith("user/starred/")) return "star-" + hash(path.drop(13).lowercase()) + "-"
            val parts = path.split('/').filter { it.isNotEmpty() }
            if (parts.firstOrNull() == "repos" && parts.size >= 3) {
                val repo = hash(parts[1].lowercase() + "/" + parts[2].lowercase())
                if (parts.size == 3) return "repo-$repo-"
                if (parts[3] == "issues") return "issues-$repo-"
                return "files-$repo-"
            }
            return "read-"
        }
    }
}

/** 缓存条目落盘时把二进制存成 Base64，避免数字数组膨胀。 */
object ByteArrayBase64 : KSerializer<ByteArray> {
    override val descriptor = PrimitiveSerialDescriptor("ByteArrayBase64", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: ByteArray) =
        encoder.encodeString(Base64.getEncoder().encodeToString(value))
    override fun deserialize(decoder: Decoder): ByteArray =
        Base64.getDecoder().decode(decoder.decodeString())
}
