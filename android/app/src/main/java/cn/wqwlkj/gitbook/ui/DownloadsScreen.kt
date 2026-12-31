package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.DownloadCenter

/** 下载时间：当年显示 MM-dd HH:mm，跨年显示完整日期；没有记录时间（旧版本任务）返回空串。 */
private fun downloadDate(time: Long): String {
    if (time <= 0L) return ""
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = time }
    val pattern = if (now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR)) {
        "MM-dd HH:mm"
    } else {
        "yyyy-MM-dd HH:mm"
    }
    return java.text.SimpleDateFormat(pattern, java.util.Locale.US).format(java.util.Date(time))
}

/** 下载卡片右上角的小文字操作按钮。 */
@Composable
private fun RowAction(label: String, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = pop,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** 下载中心：下载过的文件与整仓 ZIP，含进行中的进度条与速度；历史保存到本机。 */
@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val tasks by DownloadCenter.tasks.collectAsState()
    // 列表按创建时间从新到旧展示（内部仍按创建顺序追加，展示时反转）
    val ordered = tasks.asReversed()
    var confirmClear by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    Column(Modifier.fillMaxSize().background(mist)) {
        TitleBar("下载", onBack = onBack, trailing = {
            if (tasks.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.clickable { confirmClear = true }.padding(horizontal = 6.dp),
                ) {
                    Icon(
                        Icons.Filled.Delete, null,
                        tint = pop, modifier = Modifier.size(15.dp),
                    )
                    Text("清空", fontSize = 14.sp, color = pop)
                }
            }
        })
        if (tasks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "还没有下载记录\n在详情页的源码里可以下载文件和整仓 ZIP",
                    fontSize = 14.sp, color = secondaryText, textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(15.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(ordered.size, key = { ordered[it].key }) { index ->
                    val task = ordered[index]
                    val isApk = task.title.endsWith(".apk", ignoreCase = true)
                    fun openTask() {
                        if (!cn.wqwlkj.gitbook.data.Downloads.openFile(context, task.repo, task.title)) {
                            android.widget.Toast.makeText(
                                context, "没有找到可用的文件管理器", android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(paper)
                            .clickable(
                                enabled = task.state == DownloadCenter.State.PAUSED ||
                                    task.state == DownloadCenter.State.FAILED ||
                                    task.state == DownloadCenter.State.DONE,
                            ) {
                                when (task.state) {
                                    DownloadCenter.State.PAUSED,
                                    DownloadCenter.State.FAILED -> DownloadCenter.retry(task)
                                    DownloadCenter.State.DONE -> openTask()
                                    else -> {}
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                task.title, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, modifier = Modifier.weight(1f),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                when (task.state) {
                                    DownloadCenter.State.RUNNING -> {
                                        RowAction("暂停") { DownloadCenter.pause(task) }
                                        RowAction("取消") { DownloadCenter.cancel(task) }
                                    }
                                    DownloadCenter.State.PAUSED -> {
                                        RowAction("继续") { DownloadCenter.retry(task) }
                                        RowAction("取消") { DownloadCenter.cancel(task) }
                                    }
                                    DownloadCenter.State.FAILED -> {
                                        RowAction("重试") { DownloadCenter.retry(task) }
                                        RowAction("删除") { DownloadCenter.cancel(task) }
                                    }
                                    DownloadCenter.State.DONE -> {
                                        if (isApk) {
                                            RowAction("安装") {
                                                if (!cn.wqwlkj.gitbook.data.Downloads.installApk(context, task.repo, task.title)) {
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        "无法安装：请在系统设置里允许安装未知应用后再试，或确认文件仍在 Downloads/GitBook 中",
                                                        android.widget.Toast.LENGTH_LONG,
                                                    ).show()
                                                }
                                            }
                                        }
                                        if (task.kind == "ZIP" && !task.unpacked) {
                                            RowAction("解压") { DownloadCenter.unzip(task) }
                                        }
                                        RowAction("打开") { openTask() }
                                    }
                                    DownloadCenter.State.UNPACKING -> {}
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val date = downloadDate(task.createdAt)
                            Text(
                                "${task.repo} · ${task.kind}" + if (date.isNotEmpty()) " · $date" else "",
                                fontSize = 12.sp, color = secondaryText,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.size(6.dp))
                            when (task.state) {
                                DownloadCenter.State.RUNNING -> {
                                    val done = task.total > 0 && task.downloaded >= task.total
                                    val size = when {
                                        done -> "写入文件中…"
                                        task.total > 0 -> "${DownloadCenter.bytesText(task.downloaded)} / ${DownloadCenter.bytesText(task.total)}"
                                        else -> DownloadCenter.bytesText(task.downloaded)
                                    }
                                    val speed = if (task.speed > 0) " · ${DownloadCenter.bytesText(task.speed)}/s" else ""
                                    // 进度与速度合并成一个不换行的文本，优先占用右侧空间，避免 1000+ KB/s 时被挤成两行
                                    Text(
                                        size + speed,
                                        fontSize = 12.sp, color = secondaryText,
                                        maxLines = 1, softWrap = false,
                                    )
                                }
                                DownloadCenter.State.PAUSED -> Text(
                                    if (task.total > 0) {
                                        "已暂停 · ${DownloadCenter.bytesText(task.downloaded)} / ${DownloadCenter.bytesText(task.total)}"
                                    } else {
                                        "已暂停 · ${DownloadCenter.bytesText(task.downloaded)}"
                                    },
                                    fontSize = 12.sp, color = secondaryText,
                                )
                                DownloadCenter.State.DONE -> Text(
                                    "已完成 · ${DownloadCenter.bytesText(task.downloaded)}",
                                    fontSize = 12.sp, color = success,
                                )
                                DownloadCenter.State.FAILED -> Text(
                                    task.error ?: "下载失败", fontSize = 12.sp, color = pop, maxLines = 2,
                                )
                                DownloadCenter.State.UNPACKING -> Text(
                                    task.info ?: "解压中…", fontSize = 12.sp, color = secondaryText,
                                )
                            }
                        }
                        if ((task.state == DownloadCenter.State.RUNNING || task.state == DownloadCenter.State.PAUSED) && task.total > 0) {
                            LinearProgressIndicator(
                                progress = {
                                    (task.downloaded.toFloat() / task.total).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                                color = if (task.state == DownloadCenter.State.PAUSED) secondaryText else pop,
                                trackColor = Color.Black.copy(alpha = 0.08f),
                            )
                        } else if (task.state == DownloadCenter.State.RUNNING || task.state == DownloadCenter.State.UNPACKING) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                                color = pop,
                                trackColor = Color.Black.copy(alpha = 0.08f),
                            )
                        }
                        task.info?.takeIf {
                            it.isNotBlank() && (task.state == DownloadCenter.State.UNPACKING || task.state == DownloadCenter.State.DONE)
                        }?.let {
                            Text(it, fontSize = 12.sp, color = secondaryText)
                        }
                    }
                }
            }
            Text(
                "保存路径在 Downloads/GitBook/<repo>",
                fontSize = 12.sp, color = secondaryText,
                modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                textAlign = TextAlign.Center,
            )
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空全部下载记录？") },
            text = { Text("已保存到手机 Downloads/GitBook 目录里的文件不会被删除，只清除这里的列表。") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; DownloadCenter.clear() }) {
                    Text("清空", color = pop)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }
}
