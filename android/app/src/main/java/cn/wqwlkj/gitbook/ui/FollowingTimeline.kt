package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.FollowingProjects
import cn.wqwlkj.gitbook.data.Library
import cn.wqwlkj.gitbook.data.Project
import kotlinx.coroutines.launch

/**
 * 首页「关注」页签，对应 Swift 的 FollowingTimeline：
 * 同步状态条 + 作者横条 + 关注作者的公开项目瀑布流，滚动到底自动追加下一批。
 */
@Composable
fun FollowingTimeline(onPush: (Route) -> Unit) {
    val data by Library.shared.data.collectAsState()
    val feed = remember { FollowingProjects() }
    val scope = rememberCoroutineScope()

    val names = data.following.map { it.id }
    val allowedNames = remember(names) { names.toSet() }
    val local = data.records.values
        .filter { data.follows(it) && it.`private` != true }
        .sortedWith(compareByDescending<Project> { it.pushedAt ?: "" }.thenByDescending { it.id })
    val projects = (local + feed.items.collectAsState().value.filter { allowedNames.contains(it.author.lowercase()) })
        .distinctBy { it.id }

    suspend fun refreshWork() {
        Library.shared.syncFollowing()
        if (feed.names != names || !feed.hasLoaded || feed.expired) feed.reload(names)
    }

    LaunchedEffect(names) {
        if (feed.names != names || !feed.hasLoaded || feed.expired) feed.reload(names)
    }

    val items = projects
    val groups = remember(items) { items.chunked(12) }
    val listState = rememberLazyListState()
    val loading by feed.loading.collectAsState()
    val error by feed.error.collectAsState()
    val loaded by rememberUpdatedState(feed.hasLoaded)
    val hasMore by rememberUpdatedState(feed.hasMore)
    val currentCount by rememberUpdatedState(items.size)
    val currentLoading by rememberUpdatedState(loading)
    val currentError by rememberUpdatedState(error)
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                val groupCount = (currentCount + 11) / 12
                if (currentError == null && !currentLoading && hasMore && loaded &&
                    currentCount > 0 && last >= groupCount - 1
                ) {
                    feed.next()
                }
            }
    }

    RefreshBox(
        onRefresh = { refreshWork() },
        modifier = Modifier.fillMaxSize(),
    ) {
        if (names.isEmpty() && data.account == null) {
            ConnectFollowing { onPush(Route.Account) }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 10.dp),
            ) {
                item { SyncStatusLine(onPush, reload = { scope.launch { Library.shared.syncFollowing() } }) }
                if (names.isNotEmpty()) {
                    item { AuthorStrip(data, onPush) }
                    items(groups.size) { index -> WaterfallGroup(groups[index], onOpen = { onPush(Route.Detail(it)) }) }
                    item {
                        Box(Modifier.fillMaxWidth().height(58.dp), contentAlignment = Alignment.Center) {
                            when {
                                error != null -> ErrorLine(error!!) { scope.launch { feed.retry() } }
                                loading -> Text("正在加载公开项目", fontSize = 12.sp, color = secondaryText)
                                hasMore -> Text("查看更多作者的项目", fontSize = 12.sp, color = secondaryText)
                                loaded && items.isEmpty() -> Text(
                                    "暂无公开项目，点上方头像查看作者主页",
                                    fontSize = 12.sp, color = secondaryText,
                                )
                                loaded -> Text("已看完本次推荐", fontSize = 12.sp, color = secondaryText)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 未登录引导，对应 Swift 的 ConnectFollowing。 */
@Composable
private fun ConnectFollowing(onLogin: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp).padding(top = 90.dp),
    ) {
        Box(
            Modifier.size(76.dp).clip(CircleShape).background(pop.copy(alpha = 0.09f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.People, null, tint = pop, modifier = Modifier.size(31.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("看看你关注的作者", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(
            "连接 GitHub 后，在这里查看你关注的作者和他们最近更新的公开项目。",
            fontSize = 13.sp, color = secondaryText, lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = onLogin,
            shape = RoundedCornerShape(50),
            modifier = Modifier.padding(top = 6.dp),
        ) {
            Text("去授权登录", fontWeight = FontWeight.SemiBold)
        }
    }
}

/** 同步状态条，对应 Swift 的 SyncStatus。 */
@Composable
private fun SyncStatusLine(onPush: (Route) -> Unit, reload: () -> Unit) {
    val data by Library.shared.data.collectAsState()
    val failure by Library.shared.failure.collectAsState()
    when {
        data.account == null -> Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(paper)
                .clickable { onPush(Route.Account) }
                .padding(16.dp),
        ) {
            Text("同步 GitHub 关注", fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("去授权登录", fontSize = 14.sp, color = pop)
        }
        failure != null -> Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth().background(paper).padding(16.dp),
        ) {
            Text(failure!!, fontSize = 13.sp, color = secondaryText, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Text("重新同步", fontSize = 13.sp, color = pop, modifier = Modifier.clickable(onClick = reload))
                Text("重新授权", fontSize = 13.sp, color = pop, modifier = Modifier.clickable { onPush(Route.Account) })
            }
        }
        data.githubFollowing == null -> Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().background(paper).padding(16.dp),
        ) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = pop)
            Text("正在同步 GitHub 关注…", fontSize = 13.sp, color = secondaryText)
        }
    }
}

/** 作者横条，对应 Swift 的 authorStrip。 */
@Composable
private fun AuthorStrip(data: cn.wqwlkj.gitbook.data.LibraryData, onPush: (Route) -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().background(paper).padding(vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onPush(Route.FollowingList) }
                .padding(horizontal = 16.dp),
        ) {
            Text("关注的作者", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("全部 ${data.following.size}", fontSize = 12.sp, color = secondaryText)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
        ) {
            data.following.forEach { author ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.width(60.dp).clickable {
                        onPush(Route.Author(author, data.records.values.firstOrNull {
                            it.author.lowercase() == author.id
                        }))
                    },
                ) {
                    Box(
                        Modifier.size(46.dp).clip(CircleShape).background(mist),
                        contentAlignment = Alignment.Center,
                    ) {
                        Picture(author.avatar, Modifier.fillMaxSize(), limit = 160)
                    }
                    Text(
                        author.login, fontSize = 10.sp, color = secondaryText,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
