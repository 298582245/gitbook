package cn.wqwlkj.gitbook.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.TimeUnit

/** 通知渠道与发通知。 */
object WatchNotify {
    // MIUI 会把 IMPORTANCE_DEFAULT 及以下的关注通知归进「不重要通知」折叠（日志：notification blocked by assistant request），
    // 通知栏看不到、但 NotifyLog 有记录。改用 HIGH 新渠道（渠道重要性创建后不可改），旧渠道顺手删掉
    const val CHANNEL = "watch_high"
    const val STATUS_CHANNEL = "watch_status2"
    const val STATUS_ID = 0x67620001

    /** 本次检查实际发出的通知数（WatchWorker 汇总到常驻状态通知用）。 */
    var dispatched = 0

    fun ensure(context: Context) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        if (manager?.getNotificationChannel(CHANNEL) == null) {
            val channel = android.app.NotificationChannel(
                CHANNEL, "关注通知",
                android.app.NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "关注的仓库与议题有新动态时提醒"
                enableVibration(true)
            }
            manager?.createNotificationChannel(channel)
        }
        runCatching { manager?.deleteNotificationChannel("watch") }
    }

    /** 撤掉常驻状态通知（关闭开关/没有关注目标时）。 */
    fun cancelStatus(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(STATUS_ID) }
    }

    /** 常驻状态通知：每次后台检查完更新「本次检查x个，通知x个，下次时:分」，一眼看出轮询还活着没有。 */
    fun showStatus(context: Context, checked: Int, notified: Int, nextAt: Long?) {
        // 设置里关掉常驻通知后不再展示，并顺手清掉已有的
        if (!Library.shared.data.value.watchStatusNotify) {
            cancelStatus(context)
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        if (manager?.getNotificationChannel(STATUS_CHANNEL) == null) {
            // 用 IMPORTANCE_DEFAULT 而不是 LOW：MIUI 会把 LOW 的静音通知折叠/藏进「不重要通知」；
            // 渠道本身无声音无震动，普通通知区直接可见，带常驻标记
            val channel = android.app.NotificationChannel(
                STATUS_CHANNEL, "后台检查状态",
                android.app.NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "显示每次后台检查的结果，确认定时轮询存活"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
            }
            manager?.createNotificationChannel(channel)
        }
        runCatching { manager?.deleteNotificationChannel("watch_status") } // 清掉旧的 LOW 渠道
        val next = nextAt?.takeIf { it > System.currentTimeMillis() }?.let {
            java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(it))
        } ?: "--:--"
        val intent = Intent(context, cn.wqwlkj.gitbook.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context, STATUS_ID, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, STATUS_CHANNEL)
            .setSmallIcon(cn.wqwlkj.gitbook.R.drawable.ic_notify)
            .setContentTitle("GitBook 后台检查")
            .setContentText("本次检查 ${checked} 个，通知 ${notified} 个，下次 $next")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(pending)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(STATUS_ID, notification) }
    }

    fun post(
        context: Context, key: String, title: String, text: String,
        repoFull: String = "", number: Int = 0,
        sha: String = "", message: String = "", tag: String = "",
        mode: String = "",
    ) {
        // 无论如何先留底：系统通知被清了，App 内通知记录还在
        if (repoFull.isNotEmpty()) {
            val fresh = NotifyLog.record(key, repoFull, number, title, text, sha, message, tag, mode)
            // commit:/repo: 的 key 带唯一提交 sha / 事件 id，已通知过的同一事件不再弹第二次；
            // issue: 的 key 只有仓库+编号（每条新评论复用同一 key），不按 key 拦截
            if (!fresh && (key.startsWith("commit:") || key.startsWith("repo:"))) return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        ensure(context)
        val intent = Intent(context, cn.wqwlkj.gitbook.MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("gitbook_key", key)
            putExtra("gitbook_repo", repoFull)
            putExtra("gitbook_number", number)
            putExtra("gitbook_title", title)
            putExtra("gitbook_sha", sha)
            putExtra("gitbook_message", message)
            putExtra("gitbook_tag", tag)
            putExtra("gitbook_mode", mode)
        }
        val pending = PendingIntent.getActivity(
            context, key.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(cn.wqwlkj.gitbook.R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        val ok = runCatching { NotificationManagerCompat.from(context).notify(key.hashCode(), notification) }.isSuccess
        if (ok) dispatched += 1
    }
}

/** 后台轮询：关注的议题评论数变化 + 关注仓库的公开事件流（issues/releases/comments/PR）。 */
class WatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // 启动时 ensure 会 CANCEL_AND_REENQUEUE 立即重排，旧任务若正卡在网络请求上不会及时取消，
        // 两个实例并发检查会重复通知；进程内只允许一个在跑
        if (!running.compareAndSet(false, true)) return Result.success()
        try {
            return check()
        } finally {
            running.set(false)
        }
    }

    private suspend fun check(): Result {
        val watches = WatchStore.items.value
        val context = applicationContext
        WatchNotify.dispatched = 0
        if (watches.isEmpty()) {
            // 没有关注目标：不展示状态通知，也不空跑
            NotificationManagerCompat.from(context).cancel(WatchNotify.STATUS_ID)
            return Result.success()
        }
        for (watch in watches) {
            try {
                when (watch.kind) {
                    "issue" -> checkIssue(context, watch)
                    else -> {
                        // 动态（新提交）失败不影响事件流检测
                        runCatching { checkCommits(context, watch) }
                        // 关键：checkCommits 已把 lastCommit 推进到新提交；这里必须重新取最新记录再更新事件流，
                        // 否则用循环开头的旧快照 copy(lastEvent) 会把 lastCommit 覆盖回旧值，下一轮同一提交重复通知
                        val latest = WatchStore.get(watch.repoFull, watch.number) ?: watch
                        checkRepo(context, latest)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // 单个目标失败不影响其他（匿名限额 60/小时，一般只是暂时跳过）
            }
        }
        // 常驻状态通知：本次检查结果 + 下次预计时间（本次结束 + 15 分钟；WorkManager 的 nextScheduleTimeMillis 在运行中取到的值不可靠）
        val next = System.currentTimeMillis() + 15 * 60_000L
        WatchNotify.showStatus(context, watches.size, WatchNotify.dispatched, next)
        return Result.success()
    }

    /** 议题：评论数比上次多 → 通知并带上最新一条评论预览。 */
    private suspend fun checkIssue(context: Context, watch: WatchStore.Watch) {
        val issue = GitHub.shared.get<Issue>("repos/${watch.repoFull}/issues/${watch.number}")
        if (issue.comments <= watch.known) return
        val delta = issue.comments - watch.known
        // 一次多出新回复：只发一条合并通知，正文里按时间顺序列出最近几条回复预览
        val previews = runCatching {
            GitHub.shared.get<List<Comment>>(
                "repos/${watch.repoFull}/issues/${watch.number}/comments",
                mapOf(
                    "per_page" to delta.coerceIn(1, 3).toString(),
                    "sort" to "created", "direction" to "desc",
                ),
            ).mapNotNull { c ->
                val who = c.user?.login
                val body = c.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(100) ?: return@mapNotNull null
                if (who != null) "$who：$body" else body
            }.reversed()
        }.getOrNull().orEmpty()
        val header = "${watch.repoFull}#${watch.number}"
        val bodyText = when {
            previews.isEmpty() -> header
            delta > previews.size -> "$header\n（共 $delta 条新回复，显示最近 ${previews.size} 条）\n" + previews.joinToString("\n")
            else -> "$header\n" + previews.joinToString("\n")
        }
        WatchNotify.post(
            context,
            key = "issue:${watch.repoFull}#${watch.number}",
            title = "${watch.title}有 $delta 条新评论",
            text = bodyText.take(500),
            repoFull = watch.repoFull,
            number = watch.number,
        )
        WatchStore.update(watch.copy(known = issue.comments))
    }

    /** 动态：默认分支有新提交 → 按提交逐条通知（与仓库页「动态」同源 /commits）。 */
    private suspend fun checkCommits(context: Context, watch: WatchStore.Watch) {
        val commits: List<Commit> = GitHub.shared.get(
            "repos/${watch.repoFull}/commits", mapOf("per_page" to "20"),
        )
        if (commits.isEmpty()) return
        val newest = commits.first().sha
        if (watch.lastCommit.isEmpty()) {
            // 首轮只记基线
            WatchStore.update(watch.copy(lastCommit = newest))
            return
        }
        if (newest == watch.lastCommit) return
        val fresh = commits.takeWhile { it.sha != watch.lastCommit }
        if (fresh.size == 1) {
            val commit = fresh.first()
            val message = commit.commit.message.lineSequence().firstOrNull() ?: "新提交"
            val who = commit.commit.author?.name ?: "作者"
            WatchNotify.post(
                context, key = "commit:${watch.repoFull}:${commit.sha}",
                title = watch.title, text = "$who 提交：$message".take(180),
                repoFull = watch.repoFull, number = 0,
                sha = commit.sha, message = message,
            )
        } else {
            // 一次拿到多条新提交（比如合并分支）：只发一条汇总，点击直接进仓库「动态」页
            WatchNotify.post(
                context, key = "commit:${watch.repoFull}:${newest}:batch",
                title = watch.title,
                text = "有 ${fresh.size}${if (fresh.size >= 20) "+" else ""} 条新提交，点击查看动态",
                repoFull = watch.repoFull, number = 0,
                mode = "动态",
            )
        }
        WatchStore.update(watch.copy(lastCommit = newest))
    }

    /** 仓库：公开事件流只筛 Release（提交走 checkCommits，issue/PR 想看就在议题页单独订阅）。 */
    private suspend fun checkRepo(context: Context, watch: WatchStore.Watch) {
        val events: List<Event> = GitHub.shared.get(
            "repos/${watch.repoFull}/events", mapOf("per_page" to "30"),
        )
        if (events.isEmpty()) return
        val newestId = events.maxOf { it.id.toLongOrNull() ?: 0L }
        if (watch.lastEvent.isEmpty()) {
            // 首轮只记基线，不轰炸
            WatchStore.update(watch.copy(lastEvent = newestId.toString()))
            return
        }
        val last = watch.lastEvent.toLongOrNull() ?: 0L
        val fresh = events
            .filter { (it.id.toLongOrNull() ?: 0L) > last }
            .filter { it.type in INTERESTING }
            .sortedBy { it.id.toLongOrNull() ?: 0L }
        for (event in fresh.take(3)) {
            val tag = if (event.type == "ReleaseEvent") event.releaseTag() else ""
            WatchNotify.post(
                context, key = "repo:${watch.repoFull}:${event.id}",
                title = watch.title, text = event.describe(watch.repoFull),
                repoFull = watch.repoFull, number = event.issueNumber(),
                tag = tag,
            )
        }
        if (fresh.size > 3) {
            WatchNotify.post(
                context, key = "repo:${watch.repoFull}:${newestId}:more",
                title = watch.title, text = "还有 ${fresh.size - 3} 条新动态，点开 App 查看",
                repoFull = watch.repoFull,
            )
        }
        WatchStore.update(watch.copy(lastEvent = newestId.toString()))
    }

    companion object {
        private val INTERESTING = setOf("ReleaseEvent")
        private const val NAME = "gitbook-watch"
        private val running = java.util.concurrent.atomic.AtomicBoolean(false)

        /**
         * 每 15 分钟后台检查一次（系统允许的最短周期），网络可用时执行。
         * App 每次启动都会调用：重装/强行停止/被系统清理后系统 Job 会丢，而 WorkManager 数据库还记着任务存在，
         * 旧策略 KEEP 会跳过导致永远不跑——这里直接用 JobScheduler.allPendingJobs 查系统里任务还在不在：
         * 不在就无视节流立刻 CANCEL_AND_REENQUEUE 重新排上（并立即跑一次检查）；
         * 还在则 15 分钟内不重复重置（避免频繁开 App 反复请求 API）。没有关注目标时不排队。
         */
        fun ensure(context: Context = App.context) {
            val app = context.applicationContext
            if (WatchStore.items.value.isEmpty()) return
            val pending = runCatching {
                app.getSystemService(android.app.job.JobScheduler::class.java)
                    ?.allPendingJobs
                    ?.any { it.service?.className == "androidx.work.impl.background.systemjob.SystemJobService" }
            }.getOrNull() ?: true
            val prefs = app.getSharedPreferences("watch_worker", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (pending && now - prefs.getLong("last_ensure", 0L) < 15 * 60_000L) return
            prefs.edit().putLong("last_ensure", now).apply()
            val request = PeriodicWorkRequestBuilder<WatchWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(
                NAME, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request,
            )
        }
    }
}

@Serializable
private data class Event(
    val id: String,
    val type: String,
    val actor: Account? = null,
    val payload: JsonObject? = null,
)

private fun Event.releaseTag(): String = runCatching {
    payload?.get("release")?.jsonObject?.get("tag_name")?.jsonPrimitive?.content ?: ""
}.getOrDefault("")

/** 从 payload 里手工挑字段（不同事件 payload 结构不同，宽松解析）。 */
private fun Event.issueNumber(): Int = runCatching {
    payload?.get("issue")?.jsonObject?.get("number")?.jsonPrimitive?.content?.toIntOrNull()
        ?: payload?.get("pull_request")?.jsonObject?.get("number")?.jsonPrimitive?.content?.toIntOrNull()
        ?: 0
}.getOrDefault(0)

private fun Event.describe(repoFull: String): String {
    val who = actor?.login ?: "有人"
    val payload = payload ?: return "$who 在 $repoFull 有新动态"
    fun field(vararg path: String): String? = runCatching {
        var node = payload
        path.forEachIndexed { index, key ->
            val value = node[key]
            if (index == path.lastIndex) return value?.jsonPrimitive?.content
            node = value?.jsonObject ?: return null
        }
        null
    }.getOrNull()
    return when (type) {
        "IssuesEvent" -> "$who ${field("action") ?: "更新"}了议题：${field("issue", "title")?.take(60)}"
        "IssueCommentEvent" -> "$who 评论了议题：${field("issue", "title")?.take(60)}"
        "PullRequestEvent" -> "$who ${field("action") ?: "更新"}了 PR：${field("pull_request", "title")?.take(60)}"
        "ReleaseEvent" -> "$who 发布了新版本：${field("release", "tag_name")}"
        else -> "$who 在 $repoFull 有新动态"
    }
}
