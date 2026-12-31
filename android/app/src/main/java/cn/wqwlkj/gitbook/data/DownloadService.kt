package cn.wqwlkj.gitbook.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * 下载前台服务：通过通知栏常驻进度把进程保活，切后台/系统回收内存时大文件下载不中断。
 * 实际传输由 DownloadCenter 的协程执行，服务只负责前台状态与进度通知。
 */
class DownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFY_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    /** Android 15 起 dataSync 前台服务有总时长限制：超时主动收尾，剩余任务保留断点可继续。 */
    override fun onTimeout(startId: Int, fgstype: Int) {
        stopSelf()
    }

    companion object {
        const val CHANNEL = "download_progress"
        const val NOTIFY_ID = 0x67620003

        @Volatile
        private var running = false

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL) == null) {
                val channel = NotificationChannel(
                    CHANNEL, "下载进度",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "下载文件与解压时显示进度，保证后台不中断"
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                }
                manager.createNotificationChannel(channel)
            }
        }

        private fun activeTasks(): List<DownloadCenter.Task> =
            DownloadCenter.tasks.value.filter {
                it.state == DownloadCenter.State.RUNNING || it.state == DownloadCenter.State.UNPACKING
            }

        private fun buildNotification(context: Context): android.app.Notification {
            val all = activeTasks()
            val running = all.filter { it.state == DownloadCenter.State.RUNNING }
            val unpacking = all.filter { it.state == DownloadCenter.State.UNPACKING }
            val done = running.sumOf { it.downloaded }
            val total = running.sumOf { if (it.total > 0) it.total else it.downloaded }
            val percent = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
            val title: String
            val text: String
            when {
                running.size == 1 -> {
                    val t = running.first()
                    title = "正在下载 ${t.title}"
                    text = if (t.total > 0) {
                        "${DownloadCenter.bytesText(t.downloaded)} / ${DownloadCenter.bytesText(t.total)} · $percent%"
                    } else {
                        DownloadCenter.bytesText(t.downloaded)
                    }
                }
                running.size > 1 -> {
                    title = "正在下载 ${running.size} 个文件"
                    text = if (total > 0) "$percent% · ${DownloadCenter.bytesText(done)}" else "${DownloadCenter.bytesText(done)}"
                }
                else -> {
                    val t = unpacking.firstOrNull()
                    title = if (t != null) "正在解压 ${t.title}" else "下载"
                    text = t?.info ?: "处理中…"
                }
            }
            val intent = Intent(context, cn.wqwlkj.gitbook.MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pending = PendingIntent.getActivity(
                context, NOTIFY_ID, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(cn.wqwlkj.gitbook.R.drawable.ic_notify)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setContentIntent(pending)
                .apply {
                    if (running.isNotEmpty()) {
                        if (total > 0) setProgress(100, percent, false) else setProgress(0, 0, true)
                    } else {
                        setProgress(0, 0, true)
                    }
                }
                .build()
        }

        fun start(context: Context) {
            ensureChannel(context)
            runCatching { context.startForegroundService(Intent(context, DownloadService::class.java)) }
            updateNotification(context, force = true)
        }

        /** 任务状态变化后刷新通知；没有进行中任务时停掉前台服务并撤掉通知。 */
        fun refreshOrStop(context: Context) {
            val active = activeTasks()
            if (active.isEmpty()) {
                stop(context)
                return
            }
            ensureChannel(context)
            if (!running) {
                runCatching { context.startForegroundService(Intent(context, DownloadService::class.java)) }
            }
            updateNotification(context, force = true)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, DownloadService::class.java)) }
            runCatching { NotificationManagerCompat.from(context).cancel(NOTIFY_ID) }
        }

        fun updateNotification(context: Context, force: Boolean = false) {
            if (activeTasks().isEmpty()) return
            val now = System.currentTimeMillis()
            if (!force && now - lastUpdate < 500) return
            lastUpdate = now
            runCatching { NotificationManagerCompat.from(context).notify(NOTIFY_ID, buildNotification(context)) }
        }

        @Volatile
        private var lastUpdate = 0L
    }
}
