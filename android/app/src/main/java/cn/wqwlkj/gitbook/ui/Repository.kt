package cn.wqwlkj.gitbook.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import kotlinx.coroutines.launch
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Account
import cn.wqwlkj.gitbook.data.Commit
import cn.wqwlkj.gitbook.data.DownloadCenter
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.RepoFile
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 仓库浏览页，对应 Repository.swift 的 RepositoryPage（README / 源码 / 动态 三段）。 */
@Composable
fun RepoScreen(project: Project, initial: String, onBack: () -> Unit, onPush: (Route) -> Unit, openWeb: (String) -> Unit) {
    // 状态放会话对象：推入子文件页再返回，仍停留在离开时的页签/分支/列表位置
    var mode by remember { mutableStateOf(RepoSession.modes[project.id] ?: initial) }
    androidx.compose.runtime.SideEffect { RepoSession.modes[project.id] = mode }
    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar(project.name, onBack = onBack)
        SegmentRow(listOf("README", "源码", "动态"), mode) { mode = it }
        Box(Modifier.weight(1f)) {
            when (mode) {
                "源码" -> FileListContent(project, path = "", initialBranch = null, onPush = onPush)
                "动态" -> CommitsContent(project, onPush = onPush)
                else -> FileReaderContent(project, file = null, branch = null, onPush = onPush, openWeb = openWeb)
            }
        }
    }
}

/** 子路径页：文件夹继续浏览，文件进入阅读。 */
@Composable
fun RepoFileScreen(
    project: Project,
    file: RepoFile,
    branch: String?,
    onBack: () -> Unit,
    onPush: (Route) -> Unit,
    openWeb: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar(file.name, onBack = onBack)
        Box(Modifier.weight(1f)) {
            if (file.folder) {
                FileListContent(project, path = file.path, initialBranch = branch, onPush = onPush)
            } else {
                FileReaderContent(project, file = file, branch = branch, onPush = onPush, openWeb = openWeb)
            }
        }
    }
}

/** 文件列表，对应 FileList；支持切换分支与下载整仓 ZIP。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun FileListContent(
    project: Project,
    path: String,
    initialBranch: String?,
    onPush: (Route) -> Unit,
) {
    var files by remember { mutableStateOf<List<RepoFile>>(emptyList()) }
    var dates by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var term by remember { mutableStateOf("") }
    var branch by remember {
        mutableStateOf(
            RepoSession.branches[project.id] ?: initialBranch ?: project.defaultBranch ?: ""
        )
    }
    androidx.compose.runtime.SideEffect { RepoSession.branches[project.id] = branch }
    var branchNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var branchMenu by remember { mutableStateOf(false) }
    var zipHint by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    suspend fun loadFiles() {
        message = null
        loading = true
        try {
            val query = if (branch.isEmpty()) emptyMap() else mapOf("ref" to branch)
            val result = GitHub.shared.get<List<RepoFile>>(
                "repos/${project.fullName}/contents" + (if (path.isEmpty()) "" else "/$path"),
                query,
            )
            files = result.sortedWith(
                compareByDescending<RepoFile> { it.folder }
                    .thenBy { it.name.lowercase() }
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            message = e.userMessage
        } finally {
            loading = false
        }
    }

    LaunchedEffect(path, branch) { loadFiles() }

    LaunchedEffect(project.id) {
        branchNames = runCatching { GitHub.shared.branches(project.fullName) }.getOrDefault(emptyList())
    }

    // 逐个取每个文件/文件夹的最近提交时间（commits?path=，有响应缓存；顺序请求避免并发风暴）
    LaunchedEffect(files, branch) {
        dates = emptyMap()
        val map = mutableMapOf<String, String>()
        for (file in files.take(200)) {
            currentCoroutineContext().ensureActive()
            val day = runCatching {
                GitHub.shared.lastCommit(project.fullName, file.path, branch)
                    ?.commit?.author?.date?.take(10)
            }.getOrNull()
            if (day != null) {
                map[file.path] = day
                dates = map.toMap()
            }
        }
    }

    fun downloadZip() {
        DownloadCenter.zip(project, branch.ifEmpty { null })
        zipHint = "已加入下载，可在「我的 → 下载」查看进度"
    }

    val shown = if (term.isEmpty()) files else files.filter { it.name.lowercase().contains(term.lowercase()) }

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Box {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = branchNames.size > 1) { branchMenu = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Filled.CallSplit, null, tint = secondaryText, modifier = Modifier.size(14.dp))
                    Text(
                        branch.ifEmpty { project.defaultBranch ?: "HEAD" },
                        fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    )
                    if (branchNames.size > 1) Icon(
                        Icons.Filled.ExpandMore, null,
                        tint = secondaryText, modifier = Modifier.size(16.dp),
                    )
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = branchMenu,
                    onDismissRequest = { branchMenu = false },
                ) {
                    branchNames.forEach { name ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (name == branch) Icon(
                                        Icons.Filled.Check, null, tint = pop, modifier = Modifier.size(14.dp),
                                    ) else Spacer(Modifier.width(14.dp))
                                    Text(name, fontSize = 13.sp, maxLines = 1)
                                }
                            },
                            onClick = { branchMenu = false; branch = name },
                        )
                    }
                }
            }
            Text(
                "/" + path, fontSize = 12.sp, color = secondaryText, maxLines = 1,
                modifier = Modifier.padding(start = 8.dp).weight(1f),
            )
            IconAction(
                Icons.Filled.Download, "ZIP", { downloadZip() },
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Text("${shown.size} 项", fontSize = 12.sp, color = secondaryText)
        }
        zipHint?.let {
            Text(
                it, fontSize = 11.sp, color = secondaryText,
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 4.dp),
            )
        }
        if (files.size >= 8) {
            androidx.compose.material3.OutlinedTextField(
                value = term,
                onValueChange = { term = it },
                placeholder = { Text("筛选本层文件", fontSize = 14.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
            )
        }
        Box(Modifier.weight(1f)) {
            RefreshBox(
                onRefresh = { loadFiles() },
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    message != null -> Column {
                        ErrorLine(message!!) { scope.launch { loadFiles() } }
                    }
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                    shown.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("未找到文件", fontSize = 14.sp, color = secondaryText)
                    }
                    else -> {
                        val listKey = "${project.id}:${path}"
                        val listState = androidx.compose.foundation.lazy.rememberLazyListState(
                            initialFirstVisibleItemIndex = RepoSession.scrolls[listKey] ?: 0,
                        )
                        androidx.compose.runtime.SideEffect {
                            RepoSession.scrolls[listKey] = listState.firstVisibleItemIndex
                        }
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(bottom = 20.dp),
                        ) {
                        items(shown.size) { index ->
                            val file = shown[index]
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPush(Route.RepoFile(project, file, branch)) }
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                            ) {
                                if (file.folder) {
                                    Icon(Icons.Outlined.Folder, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                                } else {
                                    FileLangBadge(file.name, file.image)
                                }
                                Text(file.name, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f))
                                Text(dates[file.path] ?: "", fontSize = 11.sp, color = secondaryText)
                                if (!file.folder) {
                                    Text(
                                        formatBytes(file.size),
                                        fontSize = 11.sp, color = secondaryText,
                                        modifier = Modifier.padding(start = 8.dp),
                                    )
                                }
                            }
                            HorizontalDivider(
                                Modifier.padding(start = 20.dp),
                                color = hairline,
                                thickness = 0.5.dp,
                            )
                        }
                        }
                    }
                }
            }
        }
    }
}

/** 文件阅读，对应 FileReader：README 渲染 / 文本 / 图片，大小限制与截断照搬；单文件下载走下载中心。 */
@Composable
private fun FileReaderContent(project: Project, file: RepoFile?, branch: String?, onPush: (Route) -> Unit, openWeb: (String) -> Unit) {
    var content by remember { mutableStateOf("") }
    val tbox = remember { TranslationBox() }
    var image by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var source by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val markdown = file == null || file.name.lowercase().endsWith(".md")
    val taskList by cn.wqwlkj.gitbook.data.DownloadCenter.tasks.collectAsState()
    val task = file?.let { target -> taskList.firstOrNull { it.key == "file:${project.id}:${target.path}" } }

    fun download() {
        val target = file ?: return
        cn.wqwlkj.gitbook.data.DownloadCenter.file(project, target.path, target.name, branch)
    }

    LaunchedEffect(file?.path, revision) {
        message = null
        loading = true
        image = null
        content = ""
        if (file != null && file.size > (if (file.image) 8_000_000 else 400_000)) {
            message = "文件较大，请在 GitHub 查看。"
            loading = false
            return@LaunchedEffect
        }
        try {
            val data = GitHub.shared.file(project, path = file?.path)
            if (file?.image == true) {
                image = BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
                if (image == null) message = "暂不支持此文件的预览，请在 GitHub 查看。"
            } else {
                val string = String(data).let { if (it.contains('\u0000')) null else it }
                if (string == null) {
                    message = "暂不支持此文件的预览，请在 GitHub 查看。"
                } else {
                    content = string.take(200_000)
                    if (string.length > content.length) content += "\n\n… 已截断，完整内容请在 GitHub 查看。"
                }
            }
        } catch (e: Exception) {
            message = e.userMessage
        }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(44.dp),
        ) {
            if (content.isNotEmpty() && markdown) {
                Text(
                    if (source) "阅读" else "原文", fontSize = 14.sp, color = pop,
                    modifier = Modifier.clickable { source = !source },
                )
            }
            Spacer(Modifier.weight(1f))
            if (image == null && content.isNotEmpty()) {
                // 源码里打开的文件不自动翻译（代码/文本/README 原文皆如此），需要时手动点「译」
                TranslateAction(tbox, auto = false) { listOf(content) }
            }
            if (image == null && content.isNotEmpty()) {
                // 文本一键全选复制
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                val ctx = androidx.compose.ui.platform.LocalContext.current
                Text(
                    "复制", fontSize = 14.sp, color = pop,
                    modifier = Modifier.clickable {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(content))
                        android.widget.Toast.makeText(ctx, "已复制全部内容", android.widget.Toast.LENGTH_SHORT).show()
                    },
                )
                Spacer(Modifier.width(12.dp))
            }
            if (file != null) {
                val current = task
                val running = current?.state == cn.wqwlkj.gitbook.data.DownloadCenter.State.RUNNING
                Text(
                    when {
                        running && current != null && current.total > 0 ->
                            "${(current.downloaded * 100 / current.total).coerceIn(0, 100)}%"
                        running -> "下载中…"
                        current?.state == cn.wqwlkj.gitbook.data.DownloadCenter.State.PAUSED -> "继续下载"
                        current?.state == cn.wqwlkj.gitbook.data.DownloadCenter.State.DONE -> "已保存"
                        current?.state == cn.wqwlkj.gitbook.data.DownloadCenter.State.FAILED -> "重试"
                        else -> "下载"
                    },
                    fontSize = 14.sp,
                    color = when (current?.state) {
                        cn.wqwlkj.gitbook.data.DownloadCenter.State.FAILED -> pop
                        cn.wqwlkj.gitbook.data.DownloadCenter.State.DONE -> success
                        cn.wqwlkj.gitbook.data.DownloadCenter.State.RUNNING -> secondaryText
                        else -> pop
                    },
                    modifier = Modifier.clickable { download() },
                )
                Spacer(Modifier.width(12.dp))
            }
            ExternalLink(
                "GitHub",
                onClick = {
                    openWeb(
                        file?.htmlUrl
                            ?: "${project.web}/blob/${project.defaultBranch ?: "HEAD"}/README.md"
                    )
                },
                color = secondaryText,
                fontSize = 14.sp,
            )
        }
        HorizontalDivider(color = hairline, thickness = 0.5.dp)
        Box(Modifier.weight(1f)) {
            when {
                message != null -> Column(Modifier.fillMaxSize()) {
                    ErrorLine(message!!) { revision += 1 }
                }
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                }
                image != null -> Box(Modifier.fillMaxSize().background(mist), contentAlignment = Alignment.Center) {
                    androidx.compose.foundation.Image(
                        bitmap = image!!,
                        contentDescription = file?.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    )
                }
                content.isNotEmpty() && markdown && !source -> Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                ) {
                    val mdBranch = branch ?: project.defaultBranch ?: "HEAD"
                    val rawBase = "https://raw.githubusercontent.com/${project.fullName}/$mdBranch/"
                    val pageBase = "https://github.com/${project.fullName}/blob/$mdBranch/"
                    val openMdLink: (String) -> Unit = { url ->
                        val pathUrl = url.substringBefore('#')
                        if (!url.startsWith("#") && pathUrl.startsWith(pageBase) &&
                            pathUrl.endsWith(".md", ignoreCase = true)
                        ) {
                            // 仓库内相对 .md 链接（如语言切换 README.en.md、docs/guide.md#锚点）在 App 内打开
                            val path = pathUrl.removePrefix(pageBase)
                            if (path.isNotBlank()) {
                                onPush(
                                    Route.RepoFile(
                                        project,
                                        RepoFile(name = path.substringAfterLast('/'), path = path, type = "file", size = 0),
                                        mdBranch,
                                    ),
                                )
                            }
                        } else if (!url.startsWith("#")) {
                            withUserLinks(onPush, openWeb)(url)
                        }
                    }
                    MarkdownBody(
                        tbox.tr(content),
                        onLink = openMdLink,
                        imageBase = rawBase,
                        repoFull = project.fullName,
                    )
                }
                else -> Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .background(mist)
                        .padding(16.dp),
                ) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        val shown = tbox.tr(content)
                        Text(
                            androidx.compose.runtime.remember(shown, file?.name) {
                                highlightCode(shown, file?.name ?: "")
                            },
                            fontSize = 13.sp, lineHeight = 19.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
    }
}

/** 最近提交，对应 Commits。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CommitsContent(project: Project, onPush: (Route) -> Unit) {
    var values by remember { mutableStateOf<List<Commit>>(emptyList()) }
    var failure by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // 分支状态与源码页共用 RepoSession.branches：源码里切了分支，动态跟着切
    var branch by remember { mutableStateOf(RepoSession.branches[project.id] ?: "") }
    androidx.compose.runtime.SideEffect { RepoSession.branches[project.id] = branch }
    var branchNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var branchMenu by remember { mutableStateOf(false) }

    suspend fun loadCommits() {
        failure = null
        loading = true
        try {
            val query = if (branch.isEmpty()) emptyMap() else mapOf("sha" to branch)
            values = GitHub.shared.get<List<Commit>>("repos/${project.fullName}/commits", query)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.userMessage
        } finally {
            loading = false
        }
    }

    LaunchedEffect(branch) { loadCommits() }
    LaunchedEffect(Unit) {
        if (branchNames.isEmpty()) {
            branchNames = runCatching { GitHub.shared.branches(project.fullName) }.getOrDefault(emptyList())
        }
    }

    RefreshBox(
        onRefresh = { loadCommits() },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize().background(mist), contentPadding = PaddingValues(16.dp)) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                ) {
                    // 分支选择器放左侧，与源码页同侧
                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(enabled = branchNames.size > 1) { branchMenu = true }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Filled.CallSplit, null, tint = secondaryText, modifier = Modifier.size(14.dp))
                            Text(
                                branch.ifEmpty { project.defaultBranch ?: "HEAD" },
                                fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            )
                            if (branchNames.size > 1) Icon(
                                Icons.Filled.ExpandMore, null,
                                tint = secondaryText, modifier = Modifier.size(16.dp),
                            )
                        }
                        androidx.compose.material3.DropdownMenu(
                            expanded = branchMenu,
                            onDismissRequest = { branchMenu = false },
                        ) {
                            branchNames.forEach { name ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            if (name == branch) Icon(
                                                Icons.Filled.Check, null, tint = pop, modifier = Modifier.size(14.dp),
                                            ) else Spacer(Modifier.width(14.dp))
                                            Text(name, fontSize = 13.sp, maxLines = 1)
                                        }
                                    },
                                    onClick = { branchMenu = false; branch = name },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "最近提交", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = secondaryText,
                    )
                }
            }
            failure?.let { err -> item { ErrorLine(err) { scope.launch { loadCommits() } } } }
            items(values.size) { index ->
                val entry = values[index]
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .background(paper, RoundedCornerShape(16.dp))
                        .clickable { onPush(Route.CommitDetail(project, entry.sha, entry.commit.message)) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        entry.commit.message.lineSequence().firstOrNull() ?: "",
                        fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 4,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // 昵称限宽省略：超长不把时间和 sha 挤出去
                        Text(
                            entry.commit.author?.name ?: "GitHub",
                            fontSize = 12.sp, color = pop,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            relativeTime(entry.commit.author?.date ?: ""),
                            fontSize = 12.sp, color = secondaryText,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                        Spacer(Modifier.weight(1f))
                        Text(entry.sha.take(7), fontSize = 12.sp, color = pop, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

private fun formatBytes(size: Int): String = when {
    size >= 1_048_576 -> String.format(java.util.Locale.US, "%.1f MB", size / 1048576.0)
    size >= 1024 -> String.format(java.util.Locale.US, "%.1f KB", size / 1024.0)
    else -> "$size B"
}

/** 语言徽标：按扩展名映射语言缩写与配色（取 GitHub Linguist 语言色）。 */
private data class LangStyle(val label: String, val color: Long)

private fun langStyle(name: String): LangStyle? = when (
    name.substringAfterLast('.', "").lowercase()
) {
    "py", "pyw" -> LangStyle("PY", 0xFF3572A5)
    "java" -> LangStyle("JAVA", 0xFFB07219)
    "js", "mjs", "cjs" -> LangStyle("JS", 0xFFF1E05A)
    "ts", "tsx", "mts" -> LangStyle("TS", 0xFF3178C6)
    "go" -> LangStyle("GO", 0xFF00ADD8)
    "vue" -> LangStyle("VUE", 0xFF41B883)
    "html", "htm" -> LangStyle("HTML", 0xFFE34C26)
    "css" -> LangStyle("CSS", 0xFF563D7C)
    "scss", "sass", "less" -> LangStyle("SCSS", 0xFFC6538C)
    "json" -> LangStyle("{}", 0xFFCBCB41)
    "yaml", "yml" -> LangStyle("YML", 0xFFCB171E)
    "xml" -> LangStyle("XML", 0xFF0060AC)
    "toml" -> LangStyle("TOML", 0xFF9C4221)
    "txt", "text" -> LangStyle("TXT", 0xFF8B949E)
    "md", "markdown" -> LangStyle("MD", 0xFF083FA1)
    "c", "h" -> LangStyle("C", 0xFF555555)
    "cpp", "cc", "cxx", "hpp", "hh" -> LangStyle("C++", 0xFFF34B7D)
    "cs" -> LangStyle("C#", 0xFF178600)
    "m" -> LangStyle("OBJ-C", 0xFF438EFF)
    "rs" -> LangStyle("RS", 0xFFDEA584)
    "swift" -> LangStyle("SWIFT", 0xFFF05138)
    "kt", "kts" -> LangStyle("KT", 0xFFA97BFF)
    "dart" -> LangStyle("DART", 0xFF00B4AB)
    "php" -> LangStyle("PHP", 0xFF4F5D95)
    "rb" -> LangStyle("RB", 0xFF701516)
    "sh", "bash", "zsh", "fish" -> LangStyle("SH", 0xFF89E051)
    "ps1" -> LangStyle("PS", 0xFF012456)
    "lua" -> LangStyle("LUA", 0xFF000080)
    "sql" -> LangStyle("SQL", 0xFFE38C00)
    "r" -> LangStyle("R", 0xFF198CE7)
    "scala" -> LangStyle("SCALA", 0xFFC22F40)
    "gradle" -> LangStyle("GRADLE", 0xFF02303A)
    "lock" -> LangStyle("LOCK", 0xFF8B949E)
    "gitignore", "gitattributes" -> LangStyle("GIT", 0xFFF14E32)
    "zip", "gz", "tgz", "tar", "rar", "7z" -> LangStyle("ZIP", 0xFFAFB42B)
    "pdf" -> LangStyle("PDF", 0xFFD93025)
    "apk" -> LangStyle("APK", 0xFF3DDC84)
    "exe", "msi", "dmg", "pkg", "deb", "rpm", "appimage" -> LangStyle("BIN", 0xFF6E7781)
    else -> null
}

@Composable
private fun FileLangBadge(name: String, image: Boolean) {
    if (image) {
        Icon(Icons.Outlined.Image, null, tint = secondaryText, modifier = Modifier.size(18.dp))
        return
    }
    val style = langStyle(name)
    if (style == null) {
        Icon(Icons.Outlined.Description, null, tint = secondaryText, modifier = Modifier.size(18.dp))
        return
    }
    // 浅色底配深字、深色底配白字
    val c = Color(style.color)
    val bright = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue > 0.65f
    Box(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(c)
            .widthIn(min = 32.dp)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            style.label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (bright) ink else paper,
            maxLines = 1,
        )
    }
}

/** 仓库浏览会话：推入子页面再返回时，页签/分支/文件列表位置保持离开时的样子。 */
object RepoSession {
    /** repoId → 当前页签（README/源码/动态） */
    val modes = androidx.compose.runtime.mutableStateMapOf<String, String>()
    /** repoId → 当前分支（源码页与动态页共用：任一处切换，两处同步） */
    val branches = androidx.compose.runtime.mutableStateMapOf<String, String>()
    /** "repoId:path" → 文件列表首个可见项 */
    val scrolls = androidx.compose.runtime.mutableStateMapOf<String, Int>()
}
