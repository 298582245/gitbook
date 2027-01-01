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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Comment
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Issue
import cn.wqwlkj.gitbook.data.Library
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.trimmed
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 议题状态标记：开放为绿色空心圆，已关闭为主题色对勾（与 PR 的绿色/红色区分开）。 */
@Composable
private fun IssueStateMark(closed: Boolean) {
    Icon(
        if (closed) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
        contentDescription = if (closed) "已关闭" else "开放",
        tint = if (closed) pop else success,
        modifier = Modifier.size(14.dp),
    )
}

/** 项目讨论区，对应 Discussion.swift 的 Discussion（GitHub Issues 列表）。 */
@Composable
fun Discussion(project: Project, onPush: (Route) -> Unit, openWeb: (String) -> Unit) {
    var issues by remember { mutableStateOf<List<Issue>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val hasIssues = project.hasIssues != false

    LaunchedEffect(project.id, revision) {
        if (!hasIssues) return@LaunchedEffect
        loading = true
        failure = null
        try {
            val page = GitHub.shared.get<List<Issue>>(
                "repos/${project.fullName}/issues",
                mapOf("sort" to "updated", "state" to "open"),
            )
            issues = page.filter { it.pull_request == null }
        } catch (e: Exception) {
            failure = e.userMessage
        }
        loading = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("项目讨论", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text("GitHub Issues", fontSize = 12.sp, color = secondaryText)
            if (hasIssues) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { onPush(Route.IssuesHub(project)) },
                ) {
                    Text("更多", fontSize = 12.sp, color = pop)
                    Icon(Icons.Filled.ChevronRight, null, tint = pop, modifier = Modifier.size(14.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            if (hasIssues) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = "刷新",
                    tint = secondaryText,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(enabled = !loading) { revision += 1 },
                )
            }
        }
        when {
            !hasIssues -> Text("此仓库未开启 Issues。", fontSize = 14.sp, color = secondaryText)
            loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
            failure != null -> ErrorLine(failure!!) { revision += 1 }
            issues.isEmpty() -> Text("最近没有开放的议题。", fontSize = 14.sp, color = secondaryText)
            else -> {
                issues.take(if (expanded) 30 else 4).forEach { issue ->
                    Column(
                        Modifier.fillMaxWidth().clickable { onPush(Route.Thread(project, issue)) },
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(issue.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 3)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            IssueStateMark(issue.closed)
                            Text(
                                buildString {
                                    append("#${issue.number}  ·  ${issue.user?.login ?: "GitHub"}")
                                    issue.createdAt?.takeIf { it.isNotBlank() }?.let {
                                        append("  ·  ${relativeTime(it)}")
                                    }
                                },
                                fontSize = 12.sp, color = secondaryText,
                            )
                            Spacer(Modifier.weight(1f))
                            CommentCount(issue.comments)
                        }
                    }
                    HorizontalDivider(color = hairline, thickness = 0.5.dp)
                }
                if (issues.size > 4) {
                    Text(
                        if (expanded) "收起议题" else "展开更多议题",
                        fontSize = 14.sp, color = ink,
                        modifier = Modifier.clickable { expanded = !expanded },
                    )
                }
            }
        }
    }
}

/** 议题页会话：进议题/PR 详情再返回时保留所选分段、筛选、已加载列表与滚动位置。 */
private class IssuesHubSession {
    var tab by mutableStateOf("议题") // 议题 / Pull Requests
    var filter by mutableStateOf("开放") // 开放 / 已关闭 / 全部
    var issues by mutableStateOf<List<Issue>>(emptyList())
    var pulls by mutableStateOf<List<cn.wqwlkj.gitbook.data.PullRequest>>(emptyList())
    var page by mutableIntStateOf(0)
    var more by mutableStateOf(false)
    var loadedKey: String? = null
    var scrollIndex by mutableIntStateOf(0)
    var scrollOffset by mutableIntStateOf(0)
}

private object IssuesHubSessions {
    private val sessions = mutableMapOf<String, IssuesHubSession>()
    fun of(key: String): IssuesHubSession = sessions.getOrPut(key) { IssuesHubSession() }
}

/** 全部议题 / Pull Requests 双列表页（详情页「更多」进入），支持开放/已关闭/全部筛选与分页加载。 */
@Composable
fun IssuesHubScreen(project: Project, onBack: () -> Unit, onPush: (Route) -> Unit) {
    val scope = rememberCoroutineScope()
    val session = remember(project.id) { IssuesHubSessions.of(project.id) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = session.scrollIndex,
        initialFirstVisibleItemScrollOffset = session.scrollOffset,
    )
    DisposableEffect(Unit) {
        onDispose {
            session.scrollIndex = listState.firstVisibleItemIndex
            session.scrollOffset = listState.firstVisibleItemScrollOffset
        }
    }
    var loading by remember {
        mutableStateOf(session.loadedKey != "${session.tab}|${session.filter}")
    }
    var loadingMore by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var moreFailure by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }

    fun stateParam(): String = when (session.filter) {
        "开放" -> "open"
        "已关闭" -> "closed"
        else -> "all"
    }

    // issues 接口会混入 PR：过滤后如果本页为空且还有下一页，继续往后翻（最多连续 5 页）
    suspend fun fetchIssues(fromPage: Int, state: String): Triple<List<Issue>, Int, Boolean> {
        val out = mutableListOf<Issue>()
        var p = fromPage
        var hasMore = false
        var fetched = 0
        while (true) {
            val raw = GitHub.shared.get<List<Issue>>(
                "repos/${project.fullName}/issues",
                mapOf(
                    "sort" to "updated", "state" to state,
                    "per_page" to "30", "page" to p.toString(),
                ),
            )
            out += raw.filter { it.pull_request == null }
            hasMore = raw.size == 30
            fetched += 1
            if (out.isNotEmpty() || !hasMore || fetched >= 5) break
            p += 1
        }
        return Triple(out, p, hasMore)
    }

    suspend fun load() {
        loading = true
        failure = null
        moreFailure = null
        val activeTab = session.tab
        val activeKey = "$activeTab|${session.filter}"
        try {
            val state = stateParam()
            if (activeTab == "议题") {
                val (batch, lastPage, hasMore) = fetchIssues(1, state)
                session.issues = batch
                session.page = lastPage
                session.more = hasMore
            } else {
                val raw = GitHub.shared.get<List<cn.wqwlkj.gitbook.data.PullRequest>>(
                    "repos/${project.fullName}/pulls",
                    mapOf(
                        "sort" to "updated", "state" to state,
                        "per_page" to "30", "page" to "1",
                    ),
                )
                session.pulls = raw
                session.page = 1
                session.more = raw.size == 30
            }
            session.loadedKey = activeKey
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            session.loadedKey = null
            failure = e.userMessage
        }
        loading = false
    }

    fun loadMore() {
        if (loading || loadingMore || !session.more || failure != null) return
        loadingMore = true
        moreFailure = null
        val state = stateParam()
        val next = session.page + 1
        val currentTab = session.tab
        scope.launch {
            try {
                if (currentTab == "议题") {
                    val (batch, lastPage, hasMore) = fetchIssues(next, state)
                    val seen = session.issues.map { it.number }.toMutableSet()
                    session.issues = session.issues + batch.filter { seen.add(it.number) }
                    session.page = lastPage
                    session.more = hasMore
                } else {
                    val raw = GitHub.shared.get<List<cn.wqwlkj.gitbook.data.PullRequest>>(
                        "repos/${project.fullName}/pulls",
                        mapOf(
                            "sort" to "updated", "state" to state,
                            "per_page" to "30", "page" to next.toString(),
                        ),
                    )
                    val seen = session.pulls.map { it.number }.toMutableSet()
                    session.pulls = session.pulls + raw.filter { seen.add(it.number) }
                    session.page = next
                    session.more = raw.size == 30
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                moreFailure = e.userMessage
            }
            loadingMore = false
        }
    }

    LaunchedEffect(session.tab, session.filter, revision) {
        val key = "${session.tab}|${session.filter}"
        // 从详情返回（同分段同筛选且会话已有数据）：直接沿用列表与滚动位置，不再请求
        if (revision == 0 && session.loadedKey == key) return@LaunchedEffect
        session.scrollIndex = 0
        session.scrollOffset = 0
        // 不能用挂起的 scrollToItem(0)：切筛选时列表处于加载中未挂载，会一直挂起等布局导致 load() 永不执行
        listState.requestScrollToItem(0)
        load()
    }

    // 滚到列表尾部附近自动加载下一页
    val currentMore by rememberUpdatedState(session.more)
    val currentLoading by rememberUpdatedState(loading || loadingMore)
    val currentFailure by rememberUpdatedState(failure != null || moreFailure != null)
    val currentCount by rememberUpdatedState(if (session.tab == "议题") session.issues.size else session.pulls.size)
    LaunchedEffect(listState, session.tab, session.filter, revision) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (currentMore && !currentLoading && !currentFailure &&
                    currentCount > 0 && last >= currentCount - 4
                ) {
                    loadMore()
                }
            }
    }

    val emptyLabel = when (session.filter) {
        "开放" -> "没有开放的"
        "已关闭" -> "没有已关闭的"
        else -> "没有"
    }

    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar("议题 · ${project.name}", onBack = onBack)
        // 与源码/动态页同款胶囊分段
        SegmentRow(listOf("议题", "Pull Requests"), session.tab) { if (session.tab != it) session.tab = it }
        // 与搜索页排序栏同款纯文字筛选，选中为主题强调色
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            listOf("开放", "已关闭", "全部").forEach { option ->
                val active = option == session.filter
                val interaction = remember {
                    androidx.compose.foundation.interaction.MutableInteractionSource()
                }
                Text(
                    option,
                    fontSize = if (active) 14.sp else 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) pop else secondaryText,
                    modifier = Modifier
                        .clickable(interactionSource = interaction, indication = null) {
                            if (!active) session.filter = option
                        }
                        .padding(vertical = 4.dp),
                )
            }
        }
        Box(Modifier.weight(1f)) {
            RefreshBox(
                onRefresh = { load() },
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                    failure != null -> ErrorLine(failure!!) { revision += 1 }
                    session.tab == "议题" && session.issues.isEmpty() -> Text(
                        "${emptyLabel}议题。", fontSize = 14.sp, color = secondaryText,
                        modifier = Modifier.padding(16.dp),
                    )
                    session.tab != "议题" && session.pulls.isEmpty() -> Text(
                        "$emptyLabel Pull Requests。", fontSize = 14.sp, color = secondaryText,
                        modifier = Modifier.padding(16.dp),
                    )
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (session.tab == "议题") {
                            items(count = session.issues.size, key = { session.issues[it].number }) { i ->
                                val issue = session.issues[i]
                                Column(
                                    Modifier.fillMaxWidth().clickable { onPush(Route.Thread(project, issue)) },
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(issue.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 3)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        IssueStateMark(issue.closed)
                                        Text(
                                            buildString {
                                                append("#${issue.number}  ·  ${issue.user?.login ?: "GitHub"}")
                                                issue.createdAt?.takeIf { it.isNotBlank() }?.let { append("  ·  ${relativeTime(it)}") }
                                            },
                                            fontSize = 12.sp, color = secondaryText,
                                        )
                                        Spacer(Modifier.weight(1f))
                                        CommentCount(issue.comments)
                                    }
                                }
                                HorizontalDivider(color = hairline, thickness = 0.5.dp)
                            }
                        } else {
                            items(count = session.pulls.size, key = { session.pulls[it].number }) { i ->
                                val pr = session.pulls[i]
                                Column(
                                    Modifier.fillMaxWidth().clickable { onPush(Route.PullRequest(project, pr.number)) },
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(pr.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 3)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Icon(
                                            Icons.Filled.SwapHoriz,
                                            contentDescription = "Pull Request",
                                            tint = pr.statusColor,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            buildString {
                                                append("#${pr.number}  ·  ${pr.user?.login ?: "GitHub"}")
                                                pr.createdAt?.takeIf { it.isNotBlank() }?.let { append("  ·  ${relativeTime(it)}") }
                                            },
                                            fontSize = 12.sp, color = secondaryText,
                                        )
                                        Spacer(Modifier.weight(1f))
                                        Text(
                                            pr.status, fontSize = 12.sp,
                                            color = pr.statusColor,
                                        )
                                    }
                                }
                                HorizontalDivider(color = hairline, thickness = 0.5.dp)
                            }
                        }
                        item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                when {
                                    loadingMore -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    moreFailure != null -> Text(
                                        "加载失败，点击重试", fontSize = 12.sp, color = pop,
                                        modifier = Modifier.clickable { loadMore() },
                                    )
                                    session.more -> Text(
                                        "加载更多", fontSize = 12.sp, color = pop,
                                        modifier = Modifier.clickable { loadMore() },
                                    )
                                    else -> Text("已经到底了", fontSize = 12.sp, color = secondaryText)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 议题详情与回复，对应 Discussion.swift 的 ThreadPage。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ThreadScreen(
    project: Project,
    issue: Issue,
    onBack: () -> Unit,
    onTodo: (String) -> Unit,
    onPush: (Route) -> Unit = {},
    openWeb: (String) -> Unit,
    onNeedLogin: () -> Unit = {},
) {
    val data by Library.shared.data.collectAsState()
    val scope = rememberCoroutineScope()
    // 通知跳转传入的是合成 Issue（只有编号）；进来后拉取真实议题补全标题/正文/作者
    var live by remember { mutableStateOf(issue) }
    // PR：补拉 pulls/{number} 拿 diff 统计；普通议题：拉 timeline 拿关联 PR
    var pr by remember { mutableStateOf<cn.wqwlkj.gitbook.data.PullRequest?>(null) }
    var linked by remember { mutableStateOf<List<cn.wqwlkj.gitbook.data.TimelineEvent.LinkedIssue>>(emptyList()) }
    var replies by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var sendError by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableIntStateOf(1) }
    var more by remember { mutableStateOf(false) }

    suspend fun loadNow(requested: Int, refresh: Boolean = false) {
        if (loading) return
        loading = true
        loadError = null
        try {
            val batch = GitHub.shared.get<List<Comment>>(
                "repos/${project.fullName}/issues/${issue.number}/comments",
                mapOf("page" to requested.toString()),
            )
            val seen = mutableSetOf<Long>()
            replies = ((if (refresh) emptyList() else replies) + batch).filter { seen.add(it.id) }
            more = batch.size == 30
            page = requested + 1
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("GitBookNet", "加载议题评论失败", e)
            loadError = e.userMessage
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        loadNow(1)
        runCatching {
            live = GitHub.shared.get<Issue>("repos/${project.fullName}/issues/${issue.number}")
        }
        // PR 详情：pulls 接口带 additions/deletions/changed_files/head/base
        if (live.pull_request != null) {
            pr = runCatching {
                GitHub.shared.get<cn.wqwlkj.gitbook.data.PullRequest>(
                    "repos/${project.fullName}/pulls/${issue.number}",
                )
            }.getOrNull()
        } else {
            // 普通议题：timeline 里的 cross-referenced 事件即「关联 PR」
            runCatching {
                linked = GitHub.shared
                    .get<List<cn.wqwlkj.gitbook.data.TimelineEvent>>(
                        "repos/${project.fullName}/issues/${issue.number}/timeline",
                        mapOf("per_page" to "100"),
                    )
                    .filter { it.event == "cross-referenced" }
                    .mapNotNull { it.source?.issue }
                    .filter { it.pull_request != null }
            }
        }
    }

    fun send() {
        sending = true
        sendError = null
        scope.launch {
            try {
                val comment = GitHub.shared.reply(draft.trimmed, issue, project)
                if (replies.none { it.id == comment.id }) replies = replies + comment
                draft = ""
            } catch (e: Exception) {
                sendError = e.userMessage + " 请核对议题后再试，避免重复发送。"
            }
            sending = false
        }
    }

    val tbox = remember { TranslationBox() }
    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar("#${issue.number}", onBack = onBack, trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WatchBell(project.fullName, issue.number, title = live.title, known = live.comments)
                // 顶栏翻译只管标题与正文：评论量大，自动翻译会卡，评论走每条自己的按钮
                TranslateAction(tbox) {
                    buildList {
                        live.title?.takeIf { it.isNotBlank() }?.let(::add)
                        live.body?.takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
        })
        RefreshBox(
            onRefresh = {
                while (loading) kotlinx.coroutines.delay(80)
                loadNow(1, refresh = true)
            },
            modifier = Modifier.weight(1f),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item { Text(tbox.tr(live.title ?: ""), fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
                pr?.let { p ->
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    Icons.Filled.SwapHoriz,
                                    contentDescription = "Pull Request",
                                    tint = p.statusColor,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(p.status, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.statusColor)
                                Text(
                                    "${p.head?.ref ?: ""} → ${p.base?.ref ?: ""}",
                                    fontSize = 12.sp, color = secondaryText,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("+${p.additions}", fontSize = 12.sp, color = success)
                                Text("−${p.deletions}", fontSize = 12.sp, color = pop)
                                Text("${p.changedFiles} 个文件变更", fontSize = 12.sp, color = secondaryText)
                            }
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        live.user?.let { u ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.clickable { onPush(Route.Author(u)) },
                            ) {
                                Box(
                                    Modifier.size(26.dp).clip(CircleShape).background(mist),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Picture(u.avatar, Modifier.fillMaxSize(), limit = 80)
                                }
                                Text(u.login, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = secondaryText)
                            }
                        }
                        live.createdAt?.takeIf { it.isNotBlank() }?.let {
                            Text(relativeTime(it), fontSize = 12.sp, color = secondaryText)
                        }
                    }
                }
                item {
                    val body = live.body ?: ""
                    if (body.isNotBlank()) {
                        // 原文/译文统一按 Markdown 渲染（翻译走行级结构保留）；选中复制由 MarkdownBody 内部处理
                        MarkdownBody(tbox.tr(body), onLink = withUserLinks(onPush, openWeb), repoFull = project.fullName)
                    }
                }
                if (linked.isNotEmpty()) {
                    item { Text("关联的 Pull Requests", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                    items(linked.size) { i ->
                        val x = linked[i]
                        Column(
                            Modifier.fillMaxWidth().clickable { onPush(Route.PullRequest(project, x.number)) },
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(
                                    Icons.Filled.SwapHoriz,
                                    contentDescription = "Pull Request",
                                    tint = if (x.state == "closed") pop else success,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    "#${x.number}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                    color = if (x.state == "closed") pop else success,
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    if (x.state == "closed") "已关闭" else "开放中",
                                    fontSize = 12.sp, color = secondaryText,
                                )
                            }
                            Text(x.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 3)
                        }
                        HorizontalDivider(color = hairline, thickness = 0.5.dp)
                    }
                }
                item {
                    ExternalLink("在 GitHub 打开", onClick = { openWeb(live.htmlUrl) })
                }
                item { HorizontalDivider(color = hairline, thickness = 0.5.dp) }
                item { Text("评论", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                items(replies.size) { index ->
                    val reply = replies[index]
                    val cs = rememberCoroutineScope()
                    val context = androidx.compose.ui.platform.LocalContext.current
                    var commentTr by remember(reply.id) { mutableStateOf<String?>(null) }
                    var trBusy by remember(reply.id) { mutableStateOf(false) }

                    fun translateComment() {
                        if (trBusy) return
                        if (commentTr != null) { commentTr = null; return }
                        val body = reply.text
                        if (body.isBlank() || !cn.wqwlkj.gitbook.data.Translation.needsTranslate(body)) return
                        trBusy = true
                        cs.launch {
                            val result = cn.wqwlkj.gitbook.data.Translation.translate(body)
                            trBusy = false
                            if (result != null) {
                                commentTr = result
                            } else {
                                android.widget.Toast.makeText(
                                    context,
                                    "翻译失败：" + (cn.wqwlkj.gitbook.data.Translation.lastError ?: "未知原因"),
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(mist)
                                    .clickable(enabled = reply.user != null) {
                                        reply.user?.let { onPush(Route.Author(it)) }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Picture(reply.user?.avatar, Modifier.fillMaxSize(), limit = 80)
                            }
                            Text(
                                reply.user?.login ?: "GitHub",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable(enabled = reply.user != null) {
                                    reply.user?.let { onPush(Route.Author(it)) }
                                },
                            )
                            Text(
                                when {
                                    trBusy -> "翻译中"
                                    commentTr != null -> "原文"
                                    else -> "译"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (trBusy) secondaryText else pop,
                                modifier = Modifier.clickable(enabled = !trBusy) { translateComment() },
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                relativeTime(reply.createdAt ?: ""), fontSize = 12.sp, color = secondaryText,
                                modifier = Modifier.clickable { reply.htmlUrl?.let { openWeb(it) } },
                            )
                        }
                        if (reply.text.isNotBlank()) {
                            // 原文/译文统一按 Markdown 渲染（翻译走行级结构保留）；选中复制由 MarkdownBody 内部处理
                            MarkdownBody(commentTr ?: reply.text, onLink = withUserLinks(onPush, openWeb), repoFull = project.fullName)
                        }
                        HorizontalDivider(color = hairline, thickness = 0.5.dp)
                    }
                }
                when {
                    loading -> item {
                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                    loadError != null -> item { ErrorLine(loadError!!) { scope.launch { loadNow(page) } } }
                    more -> item {
                        Text(
                            "加载更多评论", fontSize = 14.sp, color = pop,
                            modifier = Modifier.clickable { scope.launch { loadNow(page) } }.padding(8.dp),
                        )
                    }
                    replies.isEmpty() -> item { Text("还没有评论", fontSize = 14.sp, color = secondaryText) }
                }
            }
        }
        HorizontalDivider(color = hairline, thickness = 0.5.dp)
        when {
            live.locked || project.archived == true -> Text(
                "议题已锁定或仓库已归档", fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center,
            )
            data.account == null -> Text(
                "连接 GitHub 后发表评论", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = pop,
                modifier = Modifier.fillMaxWidth().clickable { onNeedLogin() }.padding(16.dp),
                textAlign = TextAlign.Center,
            )
            else -> Column {
                sendError?.let {
                    Text(it, fontSize = 12.sp, color = pop, modifier = Modifier.padding(horizontal = 16.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("公开回复议题…", fontSize = 14.sp) },
                        modifier = Modifier.weight(1f),
                        maxLines = 4,
                    )
                    Text(
                        "发送", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = if (draft.trimmed.isEmpty() || sending || more || loading) secondaryText else pop,
                        modifier = Modifier
                            .clickable(
                                enabled = draft.trimmed.isNotEmpty() && !sending && !more && !loading,
                            ) { confirm = true }
                            .padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = {
                Text("以 @${data.account?.login ?: ""} 的身份公开回复 ${project.fullName} #${issue.number}？")
            },
            confirmButton = {
                TextButton(onClick = { confirm = false; send() }) { Text("发布到 GitHub") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        )
    }
}
