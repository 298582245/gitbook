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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.CommitDetail
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.launch

/** 提交详情：提交说明 + 变更统计 + 每个文件的补丁（点开折叠），全内置不用跳浏览器。 */
@Composable
fun CommitScreen(
    project: Project,
    sha: String,
    message: String,
    onBack: () -> Unit,
    openWeb: (String) -> Unit,
) {
    var detail by remember { mutableStateOf<CommitDetail?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    val expanded = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val tbox = remember { TranslationBox() }
    val title = message.lineSequence().firstOrNull().orEmpty().ifEmpty { "(无说明)" }
    val bodyText = message.lineSequence().drop(1).joinToString("\n").trim()

    suspend fun load() {
        failure = null
        loading = true
        try {
            detail = GitHub.shared.get<CommitDetail>("repos/${project.fullName}/commits/$sha")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.userMessage
        } finally {
            loading = false
        }
    }

    LaunchedEffect(sha) { load() }

    Column(Modifier.fillMaxSize().background(mist)) {
        TitleBar("提交详情", onBack = onBack, trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TranslateAction(tbox) { listOf(title, bodyText) }
                Text(
                    "GitHub ↗", fontSize = 13.sp, color = pop,
                    modifier = Modifier
                        .clickable {
                            detail?.let { openWeb(it.htmlUrl) }
                                ?: openWeb("https://github.com/${project.fullName}/commit/$sha")
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        })
        RefreshBox(
            onRefresh = { load() },
            modifier = Modifier.weight(1f),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Column(
                        Modifier.fillMaxWidth().background(paper, RoundedCornerShape(12.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            tbox.tr(title),
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        )
                        if (bodyText.isNotEmpty()) {
                            Text(
                                tbox.tr(bodyText),
                                fontSize = 12.sp, color = secondaryText, lineHeight = 17.sp,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(sha.take(7), fontSize = 12.sp, color = pop, fontFamily = FontFamily.Monospace)
                            detail?.stats?.let {
                                Text(
                                    "  +${it.additions} -${it.deletions}",
                                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF22863A),
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                detail?.commit?.author?.let { "${it.name} · ${it.date.take(10)}" }
                                    ?: project.fullName,
                                fontSize = 12.sp, color = secondaryText,
                            )
                        }
                    }
                }
                if (loading) item {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
                failure?.let { err -> item { ErrorLine(err) { scope.launch { load() } } } }
                items(detail?.files ?: emptyList()) { file ->
                    FileChangeCard(file, expanded.contains(file.filename)) {
                        if (expanded.contains(file.filename)) expanded.remove(file.filename)
                        else expanded.add(file.filename)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileChangeCard(file: CommitDetail.FileChange, expanded: Boolean, onToggle: () -> Unit) {
    Column(
        // 整张卡片都可点（提示文字"点击查看改动内容"也是卡片一部分，点它理应展开）
        Modifier.fillMaxWidth()
            .background(paper, RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                when (file.status) {
                    "added" -> "新增"
                    "removed" -> "删除"
                    "renamed" -> "改名"
                    else -> "修改"
                },
                fontSize = 11.sp, color = paper,
                modifier = Modifier
                    .background(
                        when (file.status) {
                            "added" -> Color(0xFF22863A)
                            "removed" -> Color(0xFFCB2431)
                            "renamed" -> Color(0xFF007AFF)
                            else -> Color(0xFF8B949E)
                        },
                        RoundedCornerShape(4.dp),
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                file.filename, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace, maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            Text(
                "+${file.additions}", fontSize = 11.sp, color = Color(0xFF22863A),
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                " -${file.deletions}", fontSize = 11.sp, color = Color(0xFFCB2431),
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded && file.patch != null) {
            val lines = file.patch.lines()
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF6F8FA), RoundedCornerShape(8.dp))
                    .padding(8.dp),
            ) {
                val shown = lines.take(400)
                shown.forEachIndexed { index, line ->
                    val (bg, fg) = when {
                        line.startsWith("@@") -> Color(0xFFDDF1FF) to Color(0xFF005CC5)
                        line.startsWith("+") -> Color(0xFFE6FFEC) to Color(0xFF22863A)
                        line.startsWith("-") -> Color(0xFFFFEEF0) to Color(0xFFCB2431)
                        else -> Color.Transparent to Color(0xFF24292F)
                    }
                    Text(
                        line.ifEmpty { " " },
                        fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = fg,
                        lineHeight = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(bg),
                    )
                }
                if (lines.size > 400) {
                    Text(
                        "补丁过长，已显示前 400 行（共 ${lines.size} 行），完整内容去 GitHub 看 ↗",
                        fontSize = 11.sp, color = secondaryText,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        } else if (expanded) {
            Text("二进制文件或超长改动，没有可显示的补丁", fontSize = 12.sp, color = secondaryText)
        } else {
            Text("点击查看改动内容", fontSize = 12.sp, color = secondaryText)
        }
    }
}
