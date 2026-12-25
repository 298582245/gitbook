package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Library
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val savedChoices = listOf("收藏", "喜欢", "GitHub Star", "我的仓库")

/** 收藏夹：收藏/喜欢读本机，GitHub Star 拉 user/starred，我的仓库拉 user/repos，登录后分页。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SavedScreen(onOpen: (Project) -> Unit, onNeedLogin: () -> Unit) {
    val data by Library.shared.data.collectAsState()
    var segment by rememberSaveable { mutableStateOf("收藏") }
    var starred by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<List<Project>>(emptyList()) }
    var page by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(1) }
    var more by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    var loading by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var starError by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var listAccount by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var own by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<List<Project>>(emptyList()) }
    var ownPage by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(1) }
    var ownMore by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    var ownLoading by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var ownError by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    suspend fun fetchStarred(first: Boolean) {
        if (loading) return
        val requested = if (first) 1 else page
        loading = true
        try {
            val rows = GitHub.shared.get<List<Project>>(
                "user/starred", mapOf("page" to requested.toString()),
            )
            if (first) starred = rows.distinctBy { it.id } else starred = (starred + rows).distinctBy { it.id }
            page = requested + 1
            more = rows.size == 30
            starError = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (first) starError = e.userMessage
        } finally {
            loading = false
        }
    }

    suspend fun fetchOwn(first: Boolean) {
        if (ownLoading) return
        val requested = if (first) 1 else ownPage
        ownLoading = true
        try {
            val rows = GitHub.shared.get<List<Project>>(
                "user/repos",
                mapOf("page" to requested.toString(), "per_page" to "30", "sort" to "pushed"),
            )
            if (first) own = rows.distinctBy { it.id } else own = (own + rows).distinctBy { it.id }
            ownPage = requested + 1
            ownMore = rows.size == 30
            ownError = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (first) ownError = e.userMessage
        } finally {
            ownLoading = false
        }
    }

    // 切页签或账号变化时重置并拉取第一页
    LaunchedEffect(segment, data.account?.id) {
        val changed = listAccount != data.account?.id
        listAccount = data.account?.id
        when (segment) {
            "GitHub Star" -> if (data.account != null) {
                if (changed) {
                    starred = emptyList()
                    page = 1
                    more = true
                }
                fetchStarred(first = true)
            }
            "我的仓库" -> if (data.account != null) {
                if (changed) {
                    own = emptyList()
                    ownPage = 1
                    ownMore = true
                }
                fetchOwn(first = true)
            }
        }
    }

    val localItems = when (segment) {
        "喜欢" -> data.projects(data.liked)
        else -> data.projects(data.saved)
    }
    val showStarred = segment == "GitHub Star" && data.account != null
    val showOwn = segment == "我的仓库" && data.account != null
    val remoteMode = showStarred || showOwn

    // 联网页签接近底部时翻页
    val listState = rememberLazyListState()
    val currentLoading by androidx.compose.runtime.rememberUpdatedState(loading || ownLoading)
    LaunchedEffect(remoteMode, segment) {
        if (!remoteMode) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                val count = if (showOwn) own.size else starred.size
                val canMore = if (showOwn) ownMore else more
                val hasError = if (showOwn) ownError else starError
                if (!currentLoading && canMore && hasError == null && count > 0 && last >= count / 2) {
                    scope.launch {
                        if (showOwn) fetchOwn(first = false) else fetchStarred(first = false)
                    }
                }
            }
    }

    Column(Modifier.fillMaxSize()) {
        TitleBar("收藏夹")
        TextSegmentRow(savedChoices, segment) { segment = it }
        RefreshBox(
            onRefresh = {
                when {
                    segment == "GitHub Star" && data.account != null -> fetchStarred(first = true)
                    segment == "我的仓库" && data.account != null -> fetchOwn(first = true)
                    else -> kotlinx.coroutines.delay(400) // 收藏/喜欢为本机数据，无网络请求
                }
            },
            modifier = Modifier.weight(1f),
        ) {
            when {
                segment == "GitHub Star" && data.account == null -> EmptyState(
                    title = "同步你的 Star",
                    description = "连接账号后，可以查看你在 GitHub 上标星的仓库。",
                    icon = Icons.Filled.Star,
                    action = { Button(onClick = onNeedLogin) { Text("连接 GitHub") } },
                )
                segment == "我的仓库" && data.account == null -> EmptyState(
                    title = "查看你的仓库",
                    description = "连接账号后，可以浏览你在 GitHub 上的项目。",
                    icon = Icons.Filled.Folder,
                    action = { Button(onClick = onNeedLogin) { Text("连接 GitHub") } },
                )
                showStarred && starError != null -> Column(Modifier.fillMaxSize()) {
                    ErrorLine(starError!!) { scope.launch { fetchStarred(first = true) } }
                }
                showOwn && ownError != null -> Column(Modifier.fillMaxSize()) {
                    ErrorLine(ownError!!) { scope.launch { fetchOwn(first = true) } }
                }
                showStarred && starred.isEmpty() -> Column(Modifier.fillMaxSize()) {
                    if (loading) {
                        Box(
                            Modifier.fillMaxSize().padding(30.dp),
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) {
                            androidx.compose.material3.CircularProgressIndicator(
                                Modifier.padding(30.dp), strokeWidth = 2.dp,
                            )
                        }
                    } else {
                        EmptyState(
                            title = "还没有 Star 过仓库",
                            description = "在 GitHub 标星的项目会同步到这里。",
                            icon = Icons.Filled.Star,
                        )
                    }
                }
                showOwn && own.isEmpty() -> Column(Modifier.fillMaxSize()) {
                    if (ownLoading) {
                        Box(
                            Modifier.fillMaxSize().padding(30.dp),
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) {
                            androidx.compose.material3.CircularProgressIndicator(
                                Modifier.padding(30.dp), strokeWidth = 2.dp,
                            )
                        }
                    } else {
                        EmptyState(
                            title = "还没有公开仓库",
                            description = "你在 GitHub 上的项目会显示在这里。",
                            icon = Icons.Filled.Folder,
                        )
                    }
                }
                !remoteMode && localItems.isEmpty() -> EmptyState(
                    title = "还没有${segment}的项目",
                    description = "在项目详情里标记，之后就能在这里找到。",
                    icon = if (segment == "喜欢") Icons.Filled.Favorite else Icons.Filled.Bookmark,
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(start = 7.dp, end = 7.dp, top = 6.dp, bottom = 10.dp),
                ) {
                    val items = when {
                        showOwn -> own
                        showStarred -> starred
                        else -> localItems
                    }
                    items((items.size + 11) / 12) { index ->
                        WaterfallGroup(items.drop(index * 12).take(12), onOpen)
                    }
                    if (remoteMode && currentLoading && items.isNotEmpty()) {
                        item {
                            Text(
                                "正在加载更多…", fontSize = 12.sp,
                                color = secondaryText,
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}
