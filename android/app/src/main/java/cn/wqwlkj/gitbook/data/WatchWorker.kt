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
    const val CHANNEL = "watch"

    fun ensure(context: Context) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        if (manager?.getNotificationChannel(CHANNEL) == null) {
            val channel = android.app.NotificationChannel(
                CHANNEL, "关注通知",
                android.app.NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "关注的仓库与议题有新动态时提醒" }
            manager?.createNotificationChannel(channel)
        }
    }

    fun post(context: Context, key: String, title: String, text: String, repoFull: String = "", number: Int = 0) {
        // 无论如何先留底：系统通知被清了，App 内通知记录还在
        if (repoFull.isNotEmpty()) NotifyLog.record(key, repoFull, number, title, text)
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
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(key.hashCode(), notification) }
    }
}

/** 后台轮询：关注的议题评论数变化 + 关注仓库的公开事件流（issues/releases/comments/PR）。 */
class WatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val watches = WatchStore.items.value
        val context = applicationContext
        for (watch in watches) {
            try {
                when (watch.kind) {
                    "issue" -> checkIssue(context, watch)
                    else -> {
                        // 动态（新提交）失败不影响事件流检测
                        runCatching { checkCommits(context, watch) }
                        checkRepo(context, watch)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // 单个目标失败不影响其他（匿名限额 60/小时，一般只是暂时跳过）
            }
        }
        return Result.success()
    }

    /** 议题：评论数比上次多 → 通知并带上最新一条评论预览。 */
    private suspend fun checkIssue(context: Context, watch: WatchStore.Watch) {
        val issue = GitHub.shared.get<Issue>("repos/${watch.repoFull}/issues/${watch.number}")
        if (issue.comments <= watch.known) return
        val delta = issue.comments - watch.known
        val preview = runCatching {
            GitHub.shared.get<List<Comment>>(
                "repos/${watch.repoFull}/issues/${watch.number}/comments",
                mapOf("per_page" to "1", "sort" to "created", "direction" to "desc"),
            ).firstOrNull()?.text?.take(120)
        }.getOrNull()
        WatchNotify.post(
            context,
            key = "issue:${watch.repoFull}#${watch.number}",
            title = "${watch.title}有 $delta 条新评论",
            text = preview?.let { "${watch.repoFull}#${watch.number}\n$it" } ?: "${watch.repoFull}#${watch.number}",
            repoFull = watch.repoFull,
            number = watch.number,
        )
        WatchStore.update(watch.copy(known = issue.comments))
    }

    /** 动态：默认分支有新提交 → 按提交逐条通知（与仓库页「动态」同源 /commits）。 */
    private suspend fun checkCommits(context: Context, watch: WatchStore.Watch) {
        val commits: List<Commit> = GitHub.shared.get(
            "repos/${watch.repoFull}/commits", mapOf("per_page" to "8"),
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
        for (commit in fresh.take(3)) {
            val message = commit.commit.message.lineSequence().firstOrNull() ?: "新提交"
            val who = commit.commit.author?.name ?: "作者"
            WatchNotify.post(
                context, key = "commit:${watch.repoFull}:${commit.sha}",
                title = watch.title, text = "$who 提交：$message".take(180),
                repoFull = watch.repoFull, number = 0,
            )
        }
        if (fresh.size > 3) {
            WatchNotify.post(
                context, key = "commit:${watch.repoFull}:${newest}:more",
                title = watch.title, text = "还有 ${fresh.size - 3} 条新提交，点开 App 查看",
                repoFull = watch.repoFull,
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
            WatchNotify.post(
                context, key = "repo:${watch.repoFull}:${event.id}",
                title = watch.title, text = event.describe(watch.repoFull),
                repoFull = watch.repoFull, number = event.issueNumber(),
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

        /** 每 15 分钟后台检查一次（系统允许的最短周期），网络可用时执行。 */
        fun ensure(context: Context = App.context) {
            val request = PeriodicWorkRequestBuilder<WatchWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "gitbook-watch", ExistingPeriodicWorkPolicy.KEEP, request,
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
