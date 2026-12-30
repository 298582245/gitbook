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

/** 下载中心：下载过的文件与整仓 ZIP，含进行中的进度条与速度；历史保存到本机。 */
@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val tasks by DownloadCenter.tasks.collectAsState()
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
                items(tasks.size, key = { tasks[it].key }) { index ->
                    val task = tasks[index]
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(paper)
                            .clickable(enabled = task.state != DownloadCenter.State.RUNNING) {
                                when (task.state) {
                                    DownloadCenter.State.FAILED -> DownloadCenter.retry(task)
                                    DownloadCenter.State.DONE -> {
                                        if (!cn.wqwlkj.gitbook.data.Downloads.openFolder(context, task.repo)) {
                                            android.widget.Toast.makeText(
                                                context, "没有找到可用的文件管理器", android.widget.Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    }
                                    else -> {}
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(task.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${task.repo} · ${task.kind}", fontSize = 12.sp, color = secondaryText)
                            Spacer(Modifier.weight(1f))
                            when (task.state) {
                                DownloadCenter.State.RUNNING -> {
                                    val done = task.total > 0 && task.downloaded >= task.total
                                    Text(
                                        when {
                                            done -> "写入文件中…"
                                            task.total > 0 -> "${DownloadCenter.bytesText(task.downloaded)} / ${DownloadCenter.bytesText(task.total)}"
                                            else -> DownloadCenter.bytesText(task.downloaded)
                                        },
                                        fontSize = 12.sp, color = secondaryText,
                                    )
                                    if (task.speed > 0) Text(
                                        " · ${DownloadCenter.bytesText(task.speed)}/s",
                                        fontSize = 12.sp, color = secondaryText,
                                    )
                                }
                                DownloadCenter.State.DONE -> Text(
                                    "已完成 · ${DownloadCenter.bytesText(task.downloaded)}",
                                    fontSize = 12.sp, color = Color(0xFF34C759),
                                )
                                DownloadCenter.State.FAILED -> Text(
                                    task.error ?: "下载失败", fontSize = 12.sp, color = pop, maxLines = 2,
                                )
                            }
                        }
                        if (task.state == DownloadCenter.State.RUNNING && task.total > 0) {
                            LinearProgressIndicator(
                                progress = {
                                    (task.downloaded.toFloat() / task.total).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                                color = pop,
                                trackColor = Color.Black.copy(alpha = 0.08f),
                            )
                        } else if (task.state == DownloadCenter.State.RUNNING) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                                color = pop,
                                trackColor = Color.Black.copy(alpha = 0.08f),
                            )
                        }
                    }
                }
            }
            Text(
                "保存路径在 Downloads/GitBook/<repo>，点击已完成项可打开所在目录",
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
