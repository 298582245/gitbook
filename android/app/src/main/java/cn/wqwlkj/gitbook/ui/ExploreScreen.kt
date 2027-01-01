package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.FeedCache
import cn.wqwlkj.gitbook.data.FetchPolicy
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.Story
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 发现页，对应 Swift 的 Home：页签 + 频道 + 双列瀑布流。 */
@Composable
fun ExploreScreen(
    onOpen: (cn.wqwlkj.gitbook.data.Project) -> Unit,
    onPush: (Route) -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf("发现") }
    var topic by rememberSaveable { mutableStateOf("推荐") }

    Column(Modifier.fillMaxSize().background(mist)) {
        PageBarShell(center = {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                listOf("关注", "发现", "最新").forEach { title ->
                    TabItem(title, title == mode) {
                        if (mode != title) {
                            mode = title
                            topic = "推荐"
                        }
                    }
                }
            }
        }, onPush = onPush)
        when (mode) {
            "关注" -> FollowingTimeline(onPush)
            else -> {
                Channels(topic) { topic = it }
                Feed(mode, topic, onOpen)
            }
        }
    }
}

@Composable
private fun TabItem(title: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        Modifier
            .width(52.dp)
            .height(40.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            fontSize = if (selected) 19.sp else 16.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) pop else secondaryText,
        )
    }
}

@Composable
private fun Channels(selected: String, onSelect: (String) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(paper)
            .padding(top = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            (listOf("推荐") + Story.channels).forEach { text ->
                val selected = text == selected
                val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Text(
                    text = text,
                    fontSize = if (selected) 17.sp else 15.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) pop else secondaryText,
                    modifier = Modifier
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                        ) { if (!selected) onSelect(text) }
                        .padding(vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun Placeholder(message: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(message, color = secondaryText, textAlign = TextAlign.Center, fontSize = 14.sp)
    }
}

/** 信息流：发现/最新均为联网数据，随包精选仅作离线/出错兜底。
 *  发现 = 热门项目（每次打开随机起点，内容不同）+ 频道 topic 过滤；
 *  最新 = 热门项目按最近更新排序。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun Feed(mode: String, topic: String, onOpen: (cn.wqwlkj.gitbook.data.Project) -> Unit) {
    val curated = remember(topic, mode) {
        val base = Story.projects.filter { topic == "推荐" || it.tags.contains(topic) }
        if (mode == "最新") base.sortedByDescending { it.date } else base
    }
    var results by remember { mutableStateOf<List<Project>>(emptyList()) }
    var page by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var startPage by remember { mutableIntStateOf(1) }
    var pending by remember { mutableStateOf<List<Project>?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    fun baseQuery(): String {
        val topicPart = if (topic != "推荐") "${Story.queries[topic] ?: ""} " else ""
        return when {
            mode == "最新" -> {
                val since = java.time.LocalDate.now().minusDays(30)
                "${topicPart}created:>=$since stars:>10 archived:false"
            }
            topic != "推荐" -> "${topicPart}stars:>100 archived:false"
            else -> "stars:>500 archived:false"
        }
    }
    fun sortName() = if (mode == "最新") "updated" else "stars"

    fun loadNext(onDone: (() -> Unit)? = null) {
        if (loading || error != null || pending != null) { onDone?.invoke(); return }
        loading = true
        scope.launch {
            runCatching {
                val nextPage = if (mode == "最新") page + 1 else startPage + page
                GitHub.shared.search(baseQuery(), sort = sortName(), page = nextPage, size = 24)
            }.onSuccess { batch ->
                // 首次加载（含预置缓存）直接替换；滚动加载下一页才追加
                results = if (page == 0) batch else results + batch
                page += 1
                more = batch.size == 24
                // 成功结果落盘：下次获取失败时显示这次的内容，而不是随包旧快照
                FeedCache.put(FeedCache.key(mode, topic), results)
            }.onFailure { e ->
                error = e.userMessage
            }
            loading = false
            onDone?.invoke()
        }
    }

    /** 下拉刷新（官方同款）：随机换一页；滚得深时结果挂起，顶部弹「有新项目」胶囊。 */
    suspend fun refreshWork() {
        while (loading) kotlinx.coroutines.delay(80)
        loading = true
        error = null
        try {
            if (mode != "最新") startPage = (1..12).random()
            val batch = GitHub.shared.search(
                baseQuery(),
                sort = sortName(),
                page = if (mode == "最新") 1 else startPage,
                size = 24,
            )
            val scrolled = listState.firstVisibleItemIndex >= 2
            val changed = batch.map { it.id } != results.take(batch.size).map { it.id }
            if (scrolled && changed) {
                pending = batch
            } else {
                results = batch
                page = 1
                more = batch.size == 24
            }
            FeedCache.put(FeedCache.key(mode, topic), batch)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.userMessage
        } finally {
            loading = false
        }
    }

    LaunchedEffect(mode, topic) {
        // 先显示最近一次成功缓存（没有缓存才回退随包精选），再联网更新
        results = FeedCache.get(FeedCache.key(mode, topic))?.projects ?: emptyList()
        page = 0
        more = false
        error = null
        pending = null
        delay(300)
        startPage = (1..12).random()
        loadNext()
    }

    // 联网结果优先；离线/出错时回退随包精选
    val items = if (results.isEmpty()) curated else results
    val groups = remember(items) { items.chunked(12) }
    val currentLoading by rememberUpdatedState(loading)
    val currentError by rememberUpdatedState(error)
    val currentCount by rememberUpdatedState(items.size)
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                // 最后一组卡片可见时（即接近底部）追加下一页
                val groupCount = (currentCount + 11) / 12
                if (currentError == null && !currentLoading &&
                    currentCount > 0 && last >= groupCount - 1
                ) {
                    loadNext()
                }
            }
    }

    Box(Modifier.fillMaxSize()) {
        RefreshBox(
            onRefresh = { refreshWork() },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 8.dp, end = 8.dp, top = 8.dp, bottom = 12.dp
                )
            ) {
            if (mode == "最新") {
                item {
                    Text(
                        text = "近 30 天新建项目 · 按最近更新排序",
                        fontSize = 12.sp,
                        color = secondaryText,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
            items(groups.size) { index ->
                WaterfallGroup(groups[index], onOpen)
            }
            item {
                PagerFooter(
                    loading = loading,
                    error = error,
                    more = more,
                    hasItems = results.isNotEmpty(),
                    onRetry = {
                        error = null
                        loadNext()
                    },
                )
            }
            }
        }
        // 官方同款：刷新出的新结果先挂起，点胶囊应用并回到顶部
        pending?.let { batch ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(pop)
                    .clickable {
                        results = batch
                        page = 1
                        more = batch.size == 24
                        pending = null
                        scope.launch { listState.animateScrollToItem(0) }
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    "有新项目，点击查看",
                    color = Accent.onColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
