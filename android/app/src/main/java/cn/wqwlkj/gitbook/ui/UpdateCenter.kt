package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.AppJson
import cn.wqwlkj.gitbook.data.DownloadCenter
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Release
import cn.wqwlkj.gitbook.data.Updater
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 仓库根目录 update.json：低于 minVersionCode 的安装必须强制更新。 */
@kotlinx.serialization.Serializable
data class UpdatePolicy(val minVersionCode: Int = 0, val forceNotes: String? = null)

@kotlinx.serialization.Serializable
private data class GhFile(val content: String? = null)

/**
 * 更新检查全局状态：启动自动检查 + 设置页手动检查共用同一弹窗。
 * 当前 versionCode 低于 update.json 的 minVersionCode 时弹不可关闭的强制更新。
 */
object AppUpdate {
    var visible by mutableStateOf(false)
    var force by mutableStateOf(false)
    var checking by mutableStateOf(false)
    var release by mutableStateOf<Release?>(null)
    var notice by mutableStateOf<String?>(null)
    var taskKey by mutableStateOf<String?>(null)
    var forceNotes by mutableStateOf<String?>(null)

    /** 最近一次检查是否失败（用于在弹窗里给出「浏览器打开下载页」的降级入口）。 */
    var failed by mutableStateOf(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun fetchPolicy(connectTimeout: Int = 16_000, readTimeout: Int = 36_000): UpdatePolicy {
        val file = GitHub.shared.get<GhFile>(
            "repos/${Updater.REPO}/contents/update.json",
            connectTimeout = connectTimeout, readTimeout = readTimeout,
        )
        val json = android.util.Base64.decode(
            file.content.orEmpty().replace("\n", ""),
            android.util.Base64.DEFAULT,
        ).decodeToString()
        return AppJson.decodeFromString<UpdatePolicy>(json)
    }

    /** 启动自动检查：静默执行，只有发现新版本或触发强制更新才弹窗。 */
    fun autoCheck() {
        scope.launch { run(manual = false) }
    }

    /** 设置页手动检查：弹窗内展示检查中 / 已是最新等反馈。 */
    fun manualCheck() {
        visible = true
        scope.launch { run(manual = true) }
    }

    private suspend fun run(manual: Boolean) {
        checking = true
        notice = null
        failed = false
        if (manual) release = null
        // 检查更新期间整体走 MANUAL 模式绕过响应缓存（策略文件与 Release 都要拿到最新）
        val savedMode = cn.wqwlkj.gitbook.data.FetchPolicy.mode
        cn.wqwlkj.gitbook.data.FetchPolicy.mode = cn.wqwlkj.gitbook.data.FetchPolicy.Mode.MANUAL
        try {
            // 策略文件拉取失败：先退回只读缓存里的策略（避免网络差时漏掉强制更新），都没有再按 0 处理
            val policy = runCatching { fetchPolicy(6_000, 10_000) }.getOrNull()
                ?: runCatching {
                    cn.wqwlkj.gitbook.data.FetchPolicy.mode = cn.wqwlkj.gitbook.data.FetchPolicy.Mode.CACHED
                    try {
                        fetchPolicy()
                    } finally {
                        cn.wqwlkj.gitbook.data.FetchPolicy.mode = cn.wqwlkj.gitbook.data.FetchPolicy.Mode.MANUAL
                    }
                }.getOrNull()
            val minCode = policy?.minVersionCode ?: 0
            forceNotes = policy?.forceNotes
            val outcome = Updater.latest()
            checking = false
            val r = outcome.getOrNull()
            if (r == null) {
                failed = true
                val reason = outcome.exceptionOrNull()?.let {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    it.userMessage
                } ?: "无法连接 GitHub"
                if (Updater.currentVersionCode() < minCode) {
                    // 强制更新场景下网络失败也要给出可操作的弹窗
                    force = true
                    visible = true
                    notice = "检查失败：$reason 可稍后重试，或在浏览器打开下载页手动下载。"
                } else if (manual) {
                    notice = "检查失败：$reason 可稍后重试，或在浏览器打开下载页手动下载。"
                }
                return
            }
            force = Updater.currentVersionCode() < minCode
            if (force || Updater.isNewer(r.tagName)) {
                release = r
                visible = true
            } else if (manual) {
                release = null
                notice = "已是最新版本（v${Updater.currentVersion()}）。"
            } else {
                release = null
            }
        } finally {
            cn.wqwlkj.gitbook.data.FetchPolicy.mode = savedMode
        }
    }
}

/** 更新弹窗：非强制时可关闭、可后台下载；强制更新时只能下载/安装/重试。 */
@Composable
fun UpdateDialog() {
    if (!AppUpdate.visible) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val force = AppUpdate.force
    val release = AppUpdate.release
    val task = AppUpdate.taskKey?.let { key ->
        DownloadCenter.tasks.collectAsState().value.firstOrNull { it.key == key }
    }
    // 发布说明是 Markdown：走统一渲染器（标题/列表/粗体/代码/链接/表格都支持）
    val openLink: (String) -> Unit = { url ->
        if (url.startsWith("http")) runCatching {
            context.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
    AlertDialog(
        onDismissRequest = {
            if (!force && task?.state != DownloadCenter.State.RUNNING) AppUpdate.visible = false
        },
        title = {
            Text(
                if (force) "需要更新后才能继续使用"
                else release?.let { "发现新版本 ${it.tagName}" } ?: "检查更新",
            )
        },
        text = {
            // 发布说明长时弹窗限高约 0.65 屏：只有说明区滚动，下载进度固定在底部不随内容滚走
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.heightIn(
                    max = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * 0.65f,
                ),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                ) {
                    if (force) {
                        val notes = AppUpdate.forceNotes
                        if (notes.isNullOrBlank()) {
                            Text("当前版本过低，必须更新到最新版才能继续使用。", fontSize = 14.sp)
                        } else {
                            MarkdownBody(notes, onLink = openLink)
                        }
                    }
                    if (AppUpdate.checking) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("  正在检查…", fontSize = 13.sp, color = secondaryText)
                        }
                    }
                    release?.body?.takeIf { it.isNotBlank() }?.let {
                        MarkdownBody(it, onLink = openLink)
                    }
                    AppUpdate.notice?.let { Text(it, fontSize = 13.sp) }
                }
                task?.let { t ->
                    when (t.state) {
                        DownloadCenter.State.RUNNING -> Text(
                            "下载中 ${(t.downloaded * 100 / maxOf(t.total, 1))}% · " +
                                DownloadCenter.bytesText(t.speed) + "/s",
                            fontSize = 13.sp, color = secondaryText,
                        )
                        DownloadCenter.State.PAUSED -> Text(
                            "已暂停 · 已下载 ${DownloadCenter.bytesText(t.downloaded)}",
                            fontSize = 13.sp, color = secondaryText,
                        )
                        DownloadCenter.State.DONE -> Text(
                            "下载完成：${t.title}", fontSize = 13.sp, color = pop,
                        )
                        DownloadCenter.State.FAILED -> Text(
                            "下载失败：${t.error}", fontSize = 13.sp, color = pop,
                        )
                        DownloadCenter.State.UNPACKING -> Text(
                            t.info ?: "处理中…", fontSize = 13.sp, color = secondaryText,
                        )
                    }
                }
            }
        },
        confirmButton = {
            when {
                task?.state == DownloadCenter.State.DONE -> TextButton(
                    onClick = {
                        val t = task
                        if (t != null) {
                            val uri = Updater.downloadedApkUri(t.title)
                            when {
                                uri == null ->
                                    AppUpdate.notice = "找不到已下载的 APK，请到「下载 → GitBook」手动安装。"
                                Updater.install(context, uri) -> AppUpdate.notice = null
                                else -> AppUpdate.notice =
                                    "已在系统页面允许「安装未知应用」后，重新点击「立即安装」。"
                            }
                        }
                    },
                ) { Text("立即安装", color = pop) }
                task?.state == DownloadCenter.State.RUNNING -> TextButton(
                    onClick = { AppUpdate.visible = false },
                    enabled = !force,
                ) { Text("后台下载") }
                task?.state == DownloadCenter.State.PAUSED -> TextButton(
                    onClick = { task?.let { DownloadCenter.retry(it) } },
                ) { Text("继续下载", color = pop) }
                release != null -> TextButton(
                    onClick = {
                        val asset = release?.let { Updater.apkAsset(it) }
                        if (asset == null) {
                            AppUpdate.notice = "该 Release 没有 APK 附件，请到 GitHub 手动下载。"
                        } else {
                            Updater.download(asset)
                            AppUpdate.taskKey = "asset:${Updater.REPO.lowercase()}:${asset.name}"
                        }
                    },
                ) { Text("下载更新", color = pop) }
                AppUpdate.failed && release == null -> TextButton(
                    onClick = {
                        openLink(Updater.RELEASES_PAGE)
                        if (!force) AppUpdate.visible = false
                    },
                ) { Text("浏览器打开下载页", color = pop) }
                force -> TextButton(onClick = { AppUpdate.manualCheck() }) { Text("重试") }
                else -> TextButton(onClick = { AppUpdate.visible = false }) { Text("关闭") }
            }
        },
        dismissButton = {
            when {
                task?.state == DownloadCenter.State.FAILED ->
                    TextButton(onClick = { task?.let { DownloadCenter.retry(it) } }) { Text("重试") }
                task?.state == DownloadCenter.State.PAUSED ->
                    TextButton(onClick = { task?.let { DownloadCenter.retry(it) } }) { Text("继续") }
                AppUpdate.failed && release == null ->
                    TextButton(onClick = { AppUpdate.manualCheck() }) { Text("重试") }
                else -> {}
            }
        },
    )
}
