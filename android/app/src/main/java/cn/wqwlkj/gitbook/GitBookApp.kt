package cn.wqwlkj.gitbook

import android.app.Application

/**
 * Application 入口：进程无论因何拉起（点图标 / WorkManager 后台任务 / 通知点击）都会先执行 onCreate，
 * 保证 App.context 最早就绪 —— 否则 Worker 独立拉起时 WatchStore 等单例类初始化触碰
 * App.context 会炸掉类加载（ExceptionInInitializerError → NoClassDefFoundError → 点通知关注闪退）。
 */
class GitBookApp : Application() {
    override fun onCreate() {
        super.onCreate()
        cn.wqwlkj.gitbook.data.App.context = this
        // 提前加载持久化的主题强调色（Accent 首次访问即从 accent.json 读取）
        runCatching { cn.wqwlkj.gitbook.ui.Accent.color }
    }
}
