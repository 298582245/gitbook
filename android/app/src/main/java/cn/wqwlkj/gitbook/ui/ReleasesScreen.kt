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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.DownloadCenter
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.Release
import cn.wqwlkj.gitbook.data.userMessage

/** 东八区时间显示（与热榜一致）。 */
private fun releaseDate(iso: String?): String {
    if (iso.isNullOrEmpty()) return ""
    return runCatching {
        val parser = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        val date = parser.parse(iso) ?: return ""
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("GMT+08:00")
        }
        fmt.format(date)
    }.getOrDefault("")
}

/** Releases 列表页。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ReleasesScreen(
    project: Project,
    onBack: () -> Unit,
    onPush: (Route) -> Unit,
    openWeb: (String) -> Unit,
) {
    var releases by remember { mutableStateOf<List<Release>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }

    LaunchedEffect(project.id, revision) {
        loading = true
        failure = null
        try {
            releases = GitHub.shared.releases(project.fullName)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.userMessage
        }
        loading = false
    }

    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar("Releases", onBack = onBack)
        RefreshBox(
            onRefresh = { revision += 1 },
            modifier = Modifier.weight(1f),
        ) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                }
                failure != null -> Column {
                    ErrorLine(failure!!) { revision += 1 }
                }
                releases.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("这个仓库还没有 Releases。", fontSize = 14.sp, color = secondaryText)
                }
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
                    items(releases.size) { index ->
                        val release = releases[index]
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                onPush(Route.ReleaseDetail(project, release.tagName))
                            }.padding(horizontal = 17.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "🏷 ${release.tagName}", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                                if (release.prerelease) {
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        "预发布", fontSize = 10.sp, color = pop, fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(pop.copy(alpha = 0.1f))
                                            .padding(horizontal = 5.dp, vertical = 2.dp),
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                Text("›", fontSize = 16.sp, color = Color.Black.copy(alpha = 0.25f))
                            }
                            Text(
                                buildString {
                                    append(release.title)
                                    release.assets.takeIf { it.isNotEmpty() }?.let {
                                        append("  ·  📎 ${it.size}")
                                    }
                                    append("  ·  ")
                                    append(releaseDate(release.sortTime))
                                },
                                fontSize = 12.sp, color = secondaryText, maxLines = 2,
                            )
                        }
                        HorizontalDivider(
                            Modifier.padding(start = 17.dp),
                            color = Color.Black.copy(alpha = 0.06f),
                            thickness = 0.5.dp,
                        )
                    }
                }
            }
        }
        Text(
            "在 GitHub 打开 ↗", fontSize = 12.sp, color = Color(0xFF007AFF),
            modifier = Modifier
                .padding(horizontal = 17.dp, vertical = 8.dp)
                .clickable { openWeb("${project.web}/releases") },
        )
    }
}

/** Release 详情页：顶部 tag 下拉切换 release，正文 + 附件下载。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ReleaseDetailScreen(
    project: Project,
    tag: String,
    onBack: () -> Unit,
    openWeb: (String) -> Unit,
) {
    var releases by remember { mutableStateOf<List<Release>>(emptyList()) }
    var selected by remember { mutableStateOf(tag) }
    var menuOpen by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }

    LaunchedEffect(project.id, revision) {
        loading = true
        failure = null
        try {
            releases = GitHub.shared.releases(project.fullName)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.userMessage
        }
        loading = false
    }

    val release = releases.firstOrNull { it.tagName == selected }
    val body = release?.body.orEmpty()
    val tbox = remember { TranslationBox() }

    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar("Release", onBack = onBack, trailing = {
            if (body.isNotBlank()) TranslateAction(tbox) { listOf(body) }
        })
        // tag 选择器（与源码页分支下拉同款交互）
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
        ) {
            Box {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = releases.size > 1) { menuOpen = true }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Text(
                        "🏷 ${selected.ifEmpty { "—" }}",
                        fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    )
                    if (releases.size > 1) Text("▾", fontSize = 10.sp, color = secondaryText)
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = Color.White,
                ) {
                    releases.forEach { item ->
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (item.tagName == selected) Icon(
                                        Icons.Filled.Check, null,
                                        tint = pop, modifier = Modifier.size(14.dp),
                                    ) else Spacer(Modifier.width(14.dp))
                                    Text(
                                        item.tagName + if (item.prerelease) "（预发布）" else "",
                                        fontSize = 13.sp, maxLines = 1,
                                        fontWeight = if (item.tagName == selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (item.tagName == selected) pop else Color.Unspecified,
                                    )
                                }
                            },
                            onClick = { menuOpen = false; selected = item.tagName },
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                "⤓ 源码 ZIP", fontSize = 12.sp, color = pop,
                modifier = Modifier.clickable {
                    DownloadCenter.zip(project, release?.target ?: selected)
                }.padding(horizontal = 6.dp),
            )
        }

        RefreshBox(
            onRefresh = { revision += 1 },
            modifier = Modifier.weight(1f),
        ) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                }
                failure != null -> Column {
                    ErrorLine(failure!!) { revision += 1 }
                }
                release == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("找不到这个 Tag 的 Release。", fontSize = 14.sp, color = secondaryText)
                }
                else -> LazyColumn(
                    contentPadding = PaddingValues(17.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(release.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            if (release.prerelease) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "预发布", fontSize = 10.sp, color = pop, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(pop.copy(alpha = 0.1f))
                                        .padding(horizontal = 5.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            buildString {
                                append(releaseDate(release.sortTime))
                                release.target?.let { append("  ·  基于 $it") }
                            },
                            fontSize = 12.sp, color = secondaryText,
                        )
                    }
                    if (body.isNotEmpty()) item {
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Text(tbox.tr(body).take(14000), fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                    item {
                        Text(
                            "在 GitHub 打开 ↗", fontSize = 12.sp, color = Color(0xFF007AFF),
                            modifier = Modifier.clickable { openWeb(release.htmlUrl ?: "${project.web}/releases") },
                        )
                    }
                    if (release.assets.isNotEmpty()) {
                        item { HorizontalDivider(color = Color.Black.copy(alpha = 0.08f), thickness = 0.5.dp) }
                        item { Text("附件 ${release.assets.size}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                        items(release.assets.size) { index ->
                            val asset = release.assets[index]
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(asset.name, fontSize = 14.sp, maxLines = 2)
                                    Text(
                                        "${DownloadCenter.bytesText(asset.size)}  ·  ${asset.downloadCount} 次下载",
                                        fontSize = 11.sp, color = secondaryText,
                                    )
                                }
                                Text(
                                    "⤓ 下载", fontSize = 13.sp, color = pop, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clickable {
                                            DownloadCenter.asset(project.fullName, project.name, asset.url, asset.name)
                                            android.widget.Toast.makeText(
                                                cn.wqwlkj.gitbook.data.App.context,
                                                "已加入下载队列，可在「我的 → 下载」查看",
                                                android.widget.Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                            HorizontalDivider(
                                color = Color.Black.copy(alpha = 0.06f), thickness = 0.5.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}
