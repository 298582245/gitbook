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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.TextFieldDefaults
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Library
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.Story
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val searchLanguages = listOf(
    "全部语言", "Swift", "Python", "TypeScript", "JavaScript", "Dart", "Go", "Rust", "Java", "Kotlin", "C", "C++",
)
private val searchSorts = listOf("综合", "最多 Star", "最近更新")
private val searchTypes = listOf("仓库", "用户", "议题")
private val searchHot = listOf(
    "AI Agent", "MCP", "LocalSend", "Excalidraw", "Rust", "SwiftUI", "自托管", "Kubernetes", "Obsidian",
)

private fun sortParam(sort: String): String = when (sort) {
    "最多 Star" -> "stars"
    "最近更新" -> "updated"
    else -> ""
}

/**
 * 搜索会话：状态放在对象里跨组合存活。
 * 推入详情页会卸载 SearchScreen 的组合，remember 会丢状态导致返回后回到输入页；
 * 会话对象保住关键词/类型/结果/滚动位置，返回时仍在结果列表。
 */
object SearchSession {
    val input = mutableStateOf("")
    val selection = mutableStateOf("")
    val type = mutableStateOf("仓库") // 仓库 / 用户 / 议题
    val sort = mutableStateOf("综合")
    val language = mutableStateOf("全部语言")
    val results = mutableStateOf<List<Project>>(emptyList())
    val users = mutableStateOf<List<cn.wqwlkj.gitbook.data.Account>>(emptyList())
    val issues = mutableStateOf<List<cn.wqwlkj.gitbook.data.SearchIssue>>(emptyList())
    val page = mutableIntStateOf(0)
    val more = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    /** 当前 results 对应的查询条件，防止返回重组时自动重查清空列表。 */
    val queriedKey = mutableStateOf<String?>(null)
    val scrollIndex = mutableIntStateOf(0)

    fun reset() {
        input.value = ""
        selection.value = ""
        type.value = "仓库"
        sort.value = "综合"
        language.value = "全部语言"
        results.value = emptyList()
        users.value = emptyList()
        issues.value = emptyList()
        page.intValue = 0
        more.value = false
        error.value = null
        queriedKey.value = null
        scrollIndex.intValue = 0
    }

    fun queryKey(type: String, selection: String, sort: String, language: String) =
        "$type\u0001$selection\u0001$sort\u0001$language"
}

/**
 * 搜索页，对应 Swift 的 SearchPage：搜索框 + 历史与推荐提示 + 排序/语言筛选 + 结果瀑布流翻页。
 * 本地精选命中的项目与联网结果合并去重展示。
 */
@Composable
fun SearchScreen(initial: String, onBack: () -> Unit, onPush: (Route) -> Unit) {
    val data by Library.shared.data.collectAsState()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val requester = remember { FocusRequester() }

    // 状态委托给 SearchSession：进详情页返回后仍在结果列表
    var input by SearchSession.input
    var selection by SearchSession.selection
    var type by SearchSession.type
    var sort by SearchSession.sort
    var language by SearchSession.language

    var results by SearchSession.results
    var users by SearchSession.users
    var issues by SearchSession.issues
    var page by SearchSession.page
    var more by SearchSession.more
    var loading by remember { mutableStateOf(false) }
    var error by SearchSession.error
    var revision by remember { mutableIntStateOf(0) }
    var suggestionRepos by remember { mutableStateOf<List<Project>>(emptyList()) }
    var suggestionLoading by remember { mutableStateOf(false) }

    suspend fun fetchFirst(targetType: String) {
        when (targetType) {
            "用户" -> {
                val batch = GitHub.shared.searchUsers(selection, page = 1, size = 24)
                users = batch
                page = 1
                more = batch.size == 24
            }
            "议题" -> {
                val batch = GitHub.shared.searchIssues(selection, page = 1, size = 24)
                issues = batch
                page = 1
                more = batch.size == 24
            }
            else -> {
                val batch = GitHub.shared.search(
                    query = queryFor(selection, language),
                    sort = sortParam(sort),
                    page = 1, size = 24,
                )
                results = batch
                page = 1
                more = batch.size == 24
            }
        }
    }

    fun loadNext() {
        if (loading || error != null || selection.isEmpty() || !more) return
        val targetType = type
        loading = true
        scope.launch {
            try {
                when (targetType) {
                    "用户" -> {
                        val batch = GitHub.shared.searchUsers(selection, page = page + 1, size = 24)
                        users = (users + batch).distinctBy { it.id }
                        page += 1
                        more = batch.size == 24
                    }
                    "议题" -> {
                        val batch = GitHub.shared.searchIssues(selection, page = page + 1, size = 24)
                        issues = (issues + batch).distinctBy { it.repoFull to it.number }
                        page += 1
                        more = batch.size == 24
                    }
                    else -> {
                        val batch = GitHub.shared.search(
                            query = queryFor(selection, language),
                            sort = sortParam(sort),
                            page = page + 1, size = 24,
                        )
                        results = (results + batch).distinctBy { it.id }
                        page += 1
                        more = batch.size == 24
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.userMessage
            }
            loading = false
        }
    }

    suspend fun refreshWork() {
        if (selection.isEmpty()) return
        while (loading) delay(80)
        loading = true
        error = null
        try {
            fetchFirst(type)
            SearchSession.queriedKey.value = SearchSession.queryKey(type, selection, sort, language)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.userMessage
        } finally {
            loading = false
        }
    }

    // 选择词、类型或筛选变化：延迟 300ms 重查第一页（对应 Swift .task(id:)）
    LaunchedEffect(type, selection, sort, language, revision) {
        if (selection.isEmpty()) return@LaunchedEffect
        val key = SearchSession.queryKey(type, selection, sort, language)
        val hasData = when (type) {
            "用户" -> users.isNotEmpty()
            "议题" -> issues.isNotEmpty()
            else -> results.isNotEmpty()
        }
        // 返回重组时条件没变且结果已在，直接沿用，不清空列表
        if (key == SearchSession.queriedKey.value && hasData) return@LaunchedEffect
        delay(300)
        when (type) {
            "用户" -> users = emptyList()
            "议题" -> issues = emptyList()
            else -> results = emptyList()
        }
        page = 0
        more = false
        error = null
        loading = true
        try {
            fetchFirst(type)
            SearchSession.queriedKey.value = key
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.userMessage
        }
        loading = false
    }

    // 输入联想：未提交时按关键词远程搜索几个相关仓库（去抖 400ms）
    LaunchedEffect(input, selection) {
        if (selection.isNotEmpty() || input.trim().length < 2) {
            suggestionRepos = emptyList()
            suggestionLoading = false
            return@LaunchedEffect
        }
        delay(600)
        suggestionLoading = true
        try {
            suggestionRepos = GitHub.shared.search(input.trim(), page = 1, size = 5)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            suggestionRepos = emptyList()
        }
        suggestionLoading = false
    }

    LaunchedEffect(initial) {
        if (input.isEmpty() && selection.isEmpty() && initial.isNotEmpty()) {
            input = initial
            selection = initial
            if (Library.shared.data.value.rememberHistory) {
                Library.shared.edit { d ->
                    d.copy(recentQueries = (listOf(initial) + d.recentQueries).distinct().take(8))
                }
            }
        } else if (input.isEmpty() && selection.isEmpty()) {
            requester.requestFocus()
        }
    }

    fun submitSearch(term: String) {
        val key = term.trim()
        if (key.isEmpty()) return
        focusManager.clearFocus()
        input = key
        selection = key
        if (data.rememberHistory) {
            Library.shared.edit { d ->
                d.copy(recentQueries = (listOf(key) + d.recentQueries).distinct().take(8))
            }
        }
    }

    val matched = Story.projects.filter {
        it.matches(selection) && (language == "全部语言" || it.language == language)
    }
    val items = remember(matched, results, sort) {
        val all = (matched + results).distinctBy { it.id }
        when (sort) {
            "最多 Star" -> all.sortedByDescending { it.stargazersCount ?: 0 }
            "最近更新" -> all.sortedByDescending { it.pushedAt ?: "" }
            else -> all
        }
    }
    val groups = remember(items) { items.chunked(12) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = SearchSession.scrollIndex.intValue,
    )
    val currentLoading by rememberUpdatedState(loading)
    val currentError by rememberUpdatedState(error)
    val currentCount by rememberUpdatedState(items.size)
    val hasSelection by rememberUpdatedState(selection.isNotEmpty())
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                SearchSession.scrollIndex.intValue = listState.firstVisibleItemIndex
                val groupCount = (currentCount + 11) / 12
                if (hasSelection && currentError == null && !currentLoading &&
                    currentCount > 0 && last >= groupCount - 1
                ) {
                    loadNext()
                }
            }
    }
    val userListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val issueListState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(userListState, type, selection, revision) {
        snapshotFlow { userListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (type == "用户" && more && !loading && error == null &&
                    users.isNotEmpty() && last >= users.size - 3
                ) loadNext()
            }
    }
    LaunchedEffect(issueListState, type, selection, revision) {
        snapshotFlow { issueListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (type == "议题" && more && !loading && error == null &&
                    issues.isNotEmpty() && last >= issues.size - 3
                ) loadNext()
            }
    }
    val retryLoad: () -> Unit = {
        error = null
        if (page == 0) revision += 1 else loadNext()
    }

    Column(Modifier.fillMaxSize().background(mist)) {
        // 搜索框行
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().background(paper).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(mist)
                    .padding(horizontal = 12.dp),
            ) {
                Icon(Icons.Filled.Search, null, tint = secondaryText, modifier = Modifier.size(17.dp))
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = ink),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitSearch(input) }),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp, vertical = 12.dp)
                        .focusRequester(requester),
                    decorationBox = { inner ->
                        Box {
                            if (input.isEmpty()) Text(
                                "搜索项目、作者或粘贴链接",
                                fontSize = 14.sp, color = secondaryText,
                            )
                            inner()
                        }
                    },
                )
                if (input.isNotEmpty()) {
                    Icon(
                        Icons.Filled.Clear, "清空",
                        tint = secondaryText,
                        modifier = Modifier
                            .size(17.dp)
                            .clickable { input = ""; selection = ""; requester.requestFocus() },
                    )
                }
            }
            Text(
                "搜索",
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = pop,
                modifier = Modifier
                    .clickable { submitSearch(input) }
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            )
        }
        if (selection.isNotEmpty()) {
            TextSegmentRow(searchTypes, type) { type = it }
        }
        if (selection.isEmpty()) {
            // 提示列表：搜索当前输入 / 最近搜索（可单条删除或清空）/ 热门搜索 / 输入联想
            val key = input.trim()
            val historyMatches = if (key.isEmpty()) data.recentQueries
            else data.recentQueries.filter { it.contains(key, ignoreCase = true) }
            val hotMatches = if (key.isEmpty()) searchHot
            else searchHot.filter { it.contains(key, ignoreCase = true) }
            val localProjects = if (key.isEmpty()) emptyList()
            else Story.projects.filter { it.matches(key) }.take(5)
            val remote = if (key.isNotEmpty()) suggestionRepos.filter { r -> localProjects.none { it.id == r.id } }
            else emptyList()
            LazyColumn(Modifier.fillMaxSize()) {
                if (key.isNotEmpty()) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { submitSearch(key) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Icon(Icons.Filled.Search, null, tint = pop, modifier = Modifier.size(18.dp))
                            Text("搜索「$key」", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = pop)
                        }
                    }
                }
                if (historyMatches.isNotEmpty()) {
                    item {
                        SectionHeader("最近搜索", if (key.isEmpty()) "清空" else null) {
                            Library.shared.edit { it.copy(recentQueries = emptyList()) }
                        }
                    }
                    items(historyMatches, key = { "history-$it" }) { term ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { submitSearch(term) }
                                .padding(start = 16.dp, end = 8.dp),
                        ) {
                            Icon(Icons.Filled.History, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                            Text(
                                term, fontSize = 15.sp, maxLines = 1,
                                modifier = Modifier.weight(1f).padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
                            )
                            Icon(
                                Icons.Filled.Close, "删除这条历史",
                                tint = secondaryText,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(RoundedCornerShape(50))
                                    .clickable {
                                        Library.shared.edit { d ->
                                            d.copy(recentQueries = d.recentQueries.filter { it != term })
                                        }
                                    }
                                    .padding(4.dp),
                            )
                        }
                    }
                }
                if (hotMatches.isNotEmpty()) {
                    item { SectionHeader("热门搜索") }
                    item { HotWords(hotMatches) { submitSearch(it) } }
                }
                if (localProjects.isNotEmpty()) {
                    item { SectionHeader("精选项目") }
                    items(localProjects.size, key = { "local-${localProjects[it].id}" }) { i ->
                        val p = localProjects[i]
                        SuggestionRow(p.avatar, p.fullName, p.description ?: p.language.orEmpty()) {
                            onPush(Route.Detail(p))
                        }
                    }
                }
                if (key.isNotEmpty() && (remote.isNotEmpty() || suggestionLoading)) {
                    item { SectionHeader("相关项目") }
                    if (remote.isEmpty()) {
                        item {
                            Text(
                                "正在联想…", fontSize = 12.sp, color = secondaryText,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    items(remote.size, key = { "remote-${remote[it].id}" }) { i ->
                        val p = remote[i]
                        SuggestionRow(p.avatar, p.fullName, p.description ?: p.language.orEmpty()) {
                            onPush(Route.Detail(p))
                        }
                    }
                }
            }
        } else if (type == "仓库") {
            // 筛选行：排序并排文字选择 + 语言下拉
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                searchSorts.forEach { option ->
                    val active = option == sort
                    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    Text(
                        option,
                        fontSize = if (active) 14.sp else 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) pop else secondaryText,
                        modifier = Modifier
                            .clickable(interactionSource = interaction, indication = null) {
                                if (!active) sort = option
                            }
                            .padding(vertical = 4.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                FilterMenu(searchLanguages, language) { language = it }
            }
            RefreshBox(
                onRefresh = { refreshWork() },
                modifier = Modifier.weight(1f),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 12.dp),
                ) {
                    if (items.isEmpty() && !loading && error == null) {
                        item { EmptyState("没有找到「$selection」", "换个关键词，或检查拼写试试。") }
                    }
                    items(groups.size) { index -> WaterfallGroup(groups[index], onOpen = { onPush(Route.Detail(it)) }) }
                    item { SearchFooter(loading, error, more, results.isNotEmpty() || matched.isNotEmpty(), retryLoad) { loadNext() } }
                }
            }
        } else if (type == "用户") {
            RefreshBox(onRefresh = { refreshWork() }, modifier = Modifier.weight(1f)) {
                LazyColumn(state = userListState, modifier = Modifier.fillMaxSize()) {
                    if (users.isEmpty() && !loading && error == null) {
                        item { EmptyState("没有找到「$selection」", "换个关键词，或检查拼写试试。") }
                    }
                    items(users.size, key = { users[it].id }) { i ->
                        val user = users[i]
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPush(Route.Author(user)) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            AccountBadge(user, 40.dp)
                            Column(Modifier.weight(1f)) {
                                Text(user.login, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text("GitHub 用户", fontSize = 12.sp, color = secondaryText)
                            }
                            Icon(
                                Icons.Filled.ChevronRight, null,
                                tint = secondaryText, modifier = Modifier.size(18.dp),
                            )
                        }
                        HorizontalDivider(color = hairline, thickness = 0.5.dp)
                    }
                    item { SearchFooter(loading, error, more, users.isNotEmpty(), retryLoad) { loadNext() } }
                }
            }
        } else {
            RefreshBox(onRefresh = { refreshWork() }, modifier = Modifier.weight(1f)) {
                LazyColumn(state = issueListState, modifier = Modifier.fillMaxSize()) {
                    if (issues.isEmpty() && !loading && error == null) {
                        item { EmptyState("没有找到「$selection」", "换个关键词，或检查拼写试试。") }
                    }
                    items(issues.size, key = { "${issues[it].repoFull}#${issues[it].number}" }) { i ->
                        val hit = issues[i]
                        val closed = hit.state == "closed"
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = hit.repoFull.isNotEmpty()) {
                                    onPush(Route.Thread(hit.project, hit.issue))
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Text(hit.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    if (closed) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = if (closed) "已关闭" else "开放",
                                    tint = if (closed) pop else success,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    "${hit.repoFull} #${hit.number} · ${hit.user?.login ?: "GitHub"}",
                                    fontSize = 12.sp, color = secondaryText, maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                CommentCount(hit.comments)
                            }
                        }
                        HorizontalDivider(color = hairline, thickness = 0.5.dp)
                    }
                    item { SearchFooter(loading, error, more, issues.isNotEmpty(), retryLoad) { loadNext() } }
                }
            }
        }
    }
}

/** 列表底部状态：加载中 / 加载失败可重试 / 加载更多 / 到底了。 */
@Composable
private fun SearchFooter(
    loading: Boolean,
    error: String?,
    more: Boolean,
    hasResults: Boolean,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().height(58.dp), contentAlignment = Alignment.Center) {
        when {
            error != null -> ErrorLine(error, onRetry)
            loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = pop)
            more -> Text(
                "加载更多", fontSize = 12.sp, color = secondaryText,
                modifier = Modifier.clickable(onClick = onLoadMore),
            )
            hasResults -> Text("已经到底了", fontSize = 12.sp, color = secondaryText)
        }
    }
}

/** 搜索提示区的小节标题（可选右侧文字操作，如「清空」）。 */
@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(title, fontSize = 13.sp, color = secondaryText, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(action, fontSize = 13.sp, color = pop, modifier = Modifier.clickable(onClick = onAction))
        }
    }
}

/** 热门搜索词，自动换行排列。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun HotWords(words: List<String>, onPick: (String) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        words.forEach { word ->
            Text(
                word,
                fontSize = 13.sp,
                color = ink,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(paper)
                    .clickable { onPick(word) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

/** 输入联想 / 精选匹配的一行项目。 */
@Composable
private fun SuggestionRow(avatar: String, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(mist),
            contentAlignment = Alignment.Center,
        ) {
            Picture(avatar, Modifier.fillMaxSize(), limit = 100)
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            if (subtitle.isNotBlank()) {
                Text(subtitle, fontSize = 12.sp, color = secondaryText, maxLines = 1)
            }
        }
    }
}

private fun queryFor(selection: String, language: String): String {
    var query = Project.parse(selection)?.let { "repo:$it" } ?: Story.queries[selection] ?: selection
    if (language != "全部语言") query += " language:$language"
    return query
}

/** 筛选下拉，对应 Swift 的 filter(_ value:) Menu。 */
@Composable
private fun FilterMenu(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { open = true }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(selected, fontSize = 13.sp)
            Icon(
                Icons.Filled.ExpandMore, null,
                tint = secondaryText, modifier = Modifier.size(16.dp),
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = paper,
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (option == selected) Icon(
                                Icons.Filled.Check, null, tint = pop, modifier = Modifier.size(14.dp),
                            ) else Spacer(Modifier.width(14.dp))
                            Text(
                                option,
                                fontWeight = if (option == selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (option == selected) pop else androidx.compose.ui.graphics.Color.Unspecified,
                            )
                        }
                    },
                    onClick = { open = false; onSelect(option) },
                )
            }
        }
    }
}

/**
 * 导入项目弹层，对应 Swift 的 ImportProject（底部 + 按钮弹出）。
 * 解析链接或 owner/repo，优先随包精选，其次联网取仓库详情，收藏后打开详情页。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ImportProjectSheet(onDismiss: () -> Unit, onOpen: (Project) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (loading) return
        val slug = Project.parse(input)
        if (slug == null) {
            error = "请检查链接，例如 https://github.com/localsend/localsend"
            return
        }
        error = null
        loading = true
        scope.launch {
            runCatching {
                val local = Story.lookup[slug.lowercase()]?.project
                local ?: GitHub.shared.repo(slug)
            }.onSuccess { repo ->
                val saved = Library.shared.data.value.saved.contains(repo.id)
                if (!saved) Library.shared.save(repo)
                loading = false
                onDismiss()
                onOpen(repo)
            }.onFailure { e ->
                loading = false
                error = e.userMessage
            }
        }
    }

    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp),
        ) {
            Text("添加 GitHub 项目", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "输入仓库链接或「作者/仓库名」，保存到我的收藏。",
                fontSize = 13.sp, color = secondaryText,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(mist)
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, color = ink),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    decorationBox = { inner ->
                        Box {
                            if (input.isEmpty()) Text(
                                "例如 localsend/localsend",
                                fontSize = 15.sp, color = secondaryText,
                            )
                            inner()
                        }
                    },
                )
            }
            if (error != null) Text(error!!, fontSize = 12.sp, color = pop)
            Button(
                onClick = { submit() },
                enabled = input.trim().isNotEmpty() && !loading,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp), strokeWidth = 2.dp,
                        color = Accent.onColor,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text("收藏并查看", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** 兴趣频道，对应 Swift 的 Interests。 */
@Composable
fun InterestsScreen(onBack: () -> Unit, onTodo: (String) -> Unit) {
    val data by Library.shared.data.collectAsState()
    Column(Modifier.fillMaxSize().background(mist)) {
        TitleBar("兴趣频道", onBack = onBack)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 80.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(20.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Text(
                    "选中感兴趣的频道，相关项目会优先出现在推荐里。",
                    fontSize = 13.sp, color = secondaryText,
                )
            }
            items(Story.channels) { item ->
                val selected = data.interests.contains(item)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .height(44.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) pop.copy(alpha = 0.1f) else paper)
                        .clickable {
                            Library.shared.edit { d ->
                                val interests =
                                    if (selected) d.interests.filter { it != item }
                                    else d.interests + item
                                d.copy(interests = interests, channels = (interests + Story.channels).distinct())
                            }
                        },
                ) {
                    if (selected) {
                        Icon(Icons.Filled.Check, null, tint = pop, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(3.dp))
                    }
                    Text(
                        item,
                        fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        color = if (selected) pop else ink,
                    )
                }
            }
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Text(
                    "恢复默认",
                    fontSize = 13.sp, color = secondaryText,
                    modifier = Modifier
                        .clickable {
                            Library.shared.edit { it.copy(channels = Story.channels, interests = emptyList()) }
                        }
                        .padding(vertical = 8.dp),
                )
            }
        }
    }
}
