package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Account
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Library
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.launch

/** 我的喜欢 / 浏览记录，对应 CollectionList。 */
@Composable
fun CollectionScreen(kind: String, onBack: () -> Unit, onPush: (Route) -> Unit, onTodo: (String) -> Unit) {
    val data by Library.shared.data.collectAsState()
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    // 当前左滑展开的行：同一时间只保留一行展开
    var openKey by remember { mutableStateOf<Any?>(null) }
    val title = if (kind == "likes") "我的喜欢" else "浏览记录"
    val projects = if (kind == "likes") data.projects(data.liked) else data.projects(data.history)

    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar(title, onBack = onBack, trailing = {
            if (kind == "history" && projects.isNotEmpty()) {
                Text(
                    "清空", fontSize = 14.sp, color = pop,
                    modifier = Modifier.clickable { confirmClear = true }.padding(horizontal = 8.dp),
                )
            }
        })
        if (projects.isEmpty()) {
            EmptyState(title = "暂无$title", description = "去发现页看看喜欢的开源项目吧。")
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                itemsIndexed(projects, key = { _, it -> it.id }) { index, p ->
                    SwipeRow(
                        label = "删除",
                        confirmTitle = "删除这条记录？",
                        open = openKey == p.id,
                        onToggle = { now -> if (now) openKey = p.id else if (openKey == p.id) openKey = null },
                        onDelete = {
                            openKey = null
                            Library.shared.edit { it.copy(history = it.history - p.id) }
                        },
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(paper)
                                .clickable { onPush(Route.Detail(p)) }
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Avatar(p, 26.dp)
                                Text(p.fullName, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                            Text(
                                p.title,
                                fontSize = 14.sp, color = secondaryText, lineHeight = 19.sp,
                                minLines = 2, maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (index < projects.lastIndex) {
                        HorizontalDivider(
                            color = Color.Black.copy(alpha = 0.08f), thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空浏览记录？") },
            confirmButton = {
                TextButton(onClick = {
                    Library.shared.edit { it.copy(history = emptyList()) }
                    confirmClear = false
                }) { Text("清空记录", color = pop) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}

/** 关注的作者列表，对应 FollowingList。 */
@Composable
fun FollowingScreen(onBack: () -> Unit, onPush: (Route) -> Unit, onTodo: (String) -> Unit) {
    val data by Library.shared.data.collectAsState()
    var openKey by remember { mutableStateOf<Any?>(null) }
    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar("我的关注", onBack = onBack)
        val authors = data.following
        if (authors.isEmpty()) {
            EmptyState("还没有关注的作者", "在项目详情里关注作者，之后就能在这里找到。")
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                itemsIndexed(authors, key = { _, it -> it.id }) { index, account ->
                    // 仅本机关注可左滑取消；GitHub 同步的关注需在 GitHub 操作
                    if (data.followed.contains(account.id)) {
                        SwipeRow(
                            label = "取消关注",
                            confirmTitle = "不再关注 ${account.login}？",
                            open = openKey == account.id,
                            onToggle = { now -> if (now) openKey = account.id else if (openKey == account.id) openKey = null },
                            onDelete = {
                                openKey = null
                                Library.shared.edit { it.copy(followed = it.followed - account.id) }
                            },
                        ) {
                            AuthorRow(account) { onPush(Route.Author(account, null)) }
                        }
                    } else {
                        AuthorRow(account) { onPush(Route.Author(account, null)) }
                    }
                    if (index < authors.lastIndex) {
                        HorizontalDivider(
                            color = Color.Black.copy(alpha = 0.08f), thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthorRow(account: Account, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(paper)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
    ) {
        AccountBadge(account, 32.dp)
        Text(account.login, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

/** 作者主页，对应 AuthorPage：作者信息 + 其公开项目瀑布流（GitHub 搜索翻页）。 */
@Composable
fun AuthorScreen(author: Account, hint: Project?, onBack: () -> Unit, onPush: (Route) -> Unit, onTodo: (String) -> Unit) {
    val data by Library.shared.data.collectAsState()
    val scope = rememberCoroutineScope()
    // 从 @提及 等入口只有 login 没有头像直链，进来后拉一次用户信息补全
    var who by remember { mutableStateOf(author) }
    LaunchedEffect(author.id) {
        if (who.avatarUrl == null) {
            runCatching { GitHub.shared.get("users/${author.login}", serializer = Account.serializer()) }
                .onSuccess { who = it }
        }
    }
    var results by remember { mutableStateOf<List<Project>>(emptyList()) }
    var page by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    fun loadNext() {
        if (loading || error != null || page >= 41) return
        loading = true
        error = null
        scope.launch {
            runCatching {
                GitHub.shared.search("user:${author.login}", sort = "updated", page = page + 1, size = 24)
            }.onSuccess { batch ->
                val seen = results.map { it.id }.toMutableSet()
                results = results + batch.filter { seen.add(it.id) }
                page += 1
                more = batch.size == 24
                loading = false
            }.onFailure { e ->
                error = e.userMessage
                loading = false
            }
        }
    }

    LaunchedEffect(author.id) { loadNext() }

    val items = (if (hint != null) listOf(hint) else emptyList()) + results
    val currentLoading by rememberUpdatedState(loading)
    val currentError by rememberUpdatedState(error)
    val currentCount by rememberUpdatedState(items.size)
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (currentError == null && !currentLoading && currentCount > 0 && last >= currentCount / 2) {
                    loadNext()
                }
            }
    }

    Column(Modifier.fillMaxSize().background(mist)) {
        Column(
            Modifier.fillMaxWidth().background(paper).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AccountBadge(who, 54.dp)
                Text(who.login, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.weight(1f))
                hint?.let {
                    FollowChip(it, data, onTodo)
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 7.dp, end = 7.dp, top = 6.dp, bottom = 10.dp),
        ) {
            items((items.size + 11) / 12) { index ->
                WaterfallGroup(items.drop(index * 12).take(12), onOpen = { onPush(Route.Detail(it)) })
            }
            item {
                PagerFooter(
                    loading = loading,
                    error = error,
                    more = more,
                    hasItems = page > 0 && results.isNotEmpty(),
                    onRetry = { error = null; loadNext() },
                )
            }
        }
    }
}

@Composable
private fun LoadingBox() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
    }
}
