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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
private val searchHints = listOf("LocalSend", "AI", "Excalidraw", "苹果", "Swift", "照片", "Rust")

/**
 * 搜索会话：状态放在对象里跨组合存活。
 * 推入详情页会卸载 SearchScreen 的组合，remember 会丢状态导致返回后回到输入页；
 * 会话对象保住关键词/结果/滚动位置，返回时仍在结果列表。
 */
object SearchSession {
    val input = mutableStateOf("")
    val selection = mutableStateOf("")
    val sort = mutableStateOf("综合")
    val language = mutableStateOf("全部语言")
    val results = mutableStateOf<List<Project>>(emptyList())
    val page = mutableIntStateOf(0)
    val more = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    /** 当前 results 对应的查询条件，防止返回重组时自动重查清空列表。 */
    val queriedKey = mutableStateOf<String?>(null)
    val scrollIndex = mutableIntStateOf(0)

    fun reset() {
        input.value = ""
        selection.value = ""
        sort.value = "综合"
        language.value = "全部语言"
        results.value = emptyList()
        page.intValue = 0
        more.value = false
        error.value = null
        queriedKey.value = null
        scrollIndex.intValue = 0
    }

    fun queryKey(selection: String, sort: String, language: String) =
        "$selection\u0001$sort\u0001$language"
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
    var sort by SearchSession.sort
    var language by SearchSession.language

    var results by SearchSession.results
    var page by SearchSession.page
    var more by SearchSession.more
    var loading by remember { mutableStateOf(false) }
    var error by SearchSession.error

    fun loadNext() {
        if (loading || error != null || selection.isEmpty()) return
        loading = true
        scope.launch {
            runCatching {
                GitHub.shared.search(
                    query = queryFor(selection, language),
                    sort = if (sort == "最多 Star") "stars" else if (sort == "最近更新") "updated" else "",
                    page = page + 1, size = 24,
                )
            }.onSuccess { batch ->
                results = (results + batch).distinctBy { it.id }
                page += 1
                more = batch.size == 24
            }.onFailure { e -> error = e.userMessage }
            loading = false
        }
    }

    suspend fun refreshWork() {
        if (selection.isEmpty()) return
        while (loading) delay(80)
        loading = true
        error = null
        try {
            val batch = GitHub.shared.search(
                query = queryFor(selection, language),
                sort = if (sort == "最多 Star") "stars" else if (sort == "最近更新") "updated" else "",
                page = 1, size = 24,
            )
            results = batch
            page = 1
            more = batch.size == 24
            SearchSession.queriedKey.value = SearchSession.queryKey(selection, sort, language)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.userMessage
        } finally {
            loading = false
        }
    }

    // 选择词或筛选变化：延迟 300ms 重查第一页（对应 Swift .task(id:)）
    LaunchedEffect(selection, sort, language) {
        if (selection.isEmpty()) return@LaunchedEffect
        val key = SearchSession.queryKey(selection, sort, language)
        // 返回重组时条件没变且结果已在，直接沿用，不清空列表
        if (key == SearchSession.queriedKey.value && results.isNotEmpty()) return@LaunchedEffect
        delay(300)
        results = emptyList()
        page = 0
        more = false
        error = null
        loading = true
        runCatching {
            GitHub.shared.search(
                query = queryFor(selection, language),
                sort = if (sort == "最多 Star") "stars" else if (sort == "最近更新") "updated" else "",
                page = 1, size = 24,
            )
        }.onSuccess { batch ->
            results = batch
            page = 1
            more = batch.size == 24
            SearchSession.queriedKey.value = key
        }.onFailure { e -> error = e.userMessage }
        loading = false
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

    Column(Modifier.fillMaxSize().background(mist)) {
        // 搜索框行
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().background(paper).padding(horizontal = 14.dp, vertical = 9.dp),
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
                        .padding(horizontal = 7.dp, vertical = 11.dp)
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
                    .padding(horizontal = 8.dp, vertical = 10.dp),
            )
        }
        if (selection.isEmpty()) {
            // 提示列表：最近搜索 + 试试这些项目
            LazyColumn(Modifier.fillMaxSize()) {
                if (data.recentQueries.isNotEmpty()) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text("最近搜索", fontSize = 13.sp, color = secondaryText, modifier = Modifier.weight(1f))
                            Text(
                                "清空", fontSize = 13.sp, color = pop,
                                modifier = Modifier.clickable {
                                    Library.shared.edit { it.copy(recentQueries = emptyList()) }
                                },
                            )
                        }
                    }
                    items(data.recentQueries) { term ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { submitSearch(term) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Icon(Icons.Filled.History, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                            Text(term, fontSize = 15.sp, maxLines = 1)
                        }
                    }
                }
                item {
                    Text(
                        "试试这些项目",
                        fontSize = 13.sp, color = secondaryText,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(searchHints) { hint ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { submitSearch(hint) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Icon(Icons.Filled.ArrowOutward, null, tint = secondaryText, modifier = Modifier.size(16.dp))
                        Text(hint, fontSize = 15.sp, maxLines = 1)
                    }
                }
            }
        } else {
            // 筛选行：排序并排文字选择 + 语言下拉
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                searchSorts.forEach { option ->
                    val active = option == sort
                    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    Text(
                        option,
                        fontSize = if (active) 14.sp else 13.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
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
                    contentPadding = PaddingValues(start = 7.dp, end = 7.dp, bottom = 10.dp),
                ) {
                    if (items.isEmpty() && !loading && error == null) {
                        item { EmptyState("没有找到「$selection」", "换个关键词，或检查拼写试试。") }
                    }
                    items(groups.size) { index -> WaterfallGroup(groups[index], onOpen = { onPush(Route.Detail(it)) }) }
                    item {
                        Box(Modifier.fillMaxWidth().height(58.dp), contentAlignment = Alignment.Center) {
                            when {
                                error != null -> ErrorLine(error!!) { error = null; loadNext() }
                                loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = pop)
                                more -> Text("加载更多项目", fontSize = 12.sp, color = secondaryText)
                                results.isNotEmpty() -> Text("已经到底了", fontSize = 12.sp, color = secondaryText)
                            }
                        }
                    }
                }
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
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { open = true }
                .padding(horizontal = 11.dp, vertical = 7.dp),
        ) {
            Text(selected, fontSize = 13.sp)
            Text("▾", fontSize = 10.sp, color = secondaryText)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = Color.White,
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (option == selected) Icon(
                                Icons.Filled.Check, null, tint = pop, modifier = Modifier.size(14.dp),
                            ) else Spacer(Modifier.width(14.dp))
                            Text(
                                option,
                                fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Normal,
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
            Text("添加 GitHub 项目", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                "输入仓库链接或「作者/仓库名」，保存到我的收藏。",
                fontSize = 13.sp, color = secondaryText,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(mist)
                    .padding(horizontal = 14.dp, vertical = 4.dp),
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
            if (error != null) Text(error!!, fontSize = 12.sp, color = Color(0xFFE5484D))
            Button(
                onClick = { submit() },
                enabled = input.trim().isNotEmpty() && !loading,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp), strokeWidth = 2.dp,
                        color = Color.White,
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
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
                        .padding(vertical = 6.dp),
                )
            }
        }
    }
}
