package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.FeedCache
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.Story
import cn.wqwlkj.gitbook.data.Trend
import cn.wqwlkj.gitbook.data.nonempty
import kotlinx.coroutines.launch

private val rankChoices = listOf("总榜", "1 天", "3 天", "7 天", "最新")

/** 热榜，对应 SwiftUI 的 Rankings。总榜/最新暂用随包快照，涨幅榜先快照后联网刷新。 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RankScreen(onOpen: (Project) -> Unit) {
    var choice by rememberSaveable { mutableStateOf("总榜") }
    val days = choice.take(1).toIntOrNull()
    var trends by remember { mutableStateOf<List<Trend>>(emptyList()) }
    var known by remember { mutableStateOf<Map<String, Project>>(emptyMap()) }
    var offline by remember { mutableStateOf(false) }
    /** 离线回落时用的是随包快照（而不是本地缓存）。 */
    var bundled by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var latest by remember {
        mutableStateOf(FeedCache.get(FeedCache.KEY_RANK_LATEST)?.projects ?: emptyList())
    }
    var latestOffline by remember { mutableStateOf(true) }
    var infoShown by rememberSaveable { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    /** 最新页签：联网拉热门项目按最近更新排序；失败优先用最近一次缓存，无缓存才回退随包精选。 */
    suspend fun loadLatest() {
        latestOffline = true
        loading = true
        try {
            val fresh = GitHub.shared.search("stars:>500 archived:false", sort = "updated", page = 1, size = 30)
            if (fresh.isNotEmpty()) {
                latest = fresh
                FeedCache.put(FeedCache.KEY_RANK_LATEST, fresh)
            }
            latestOffline = false
        } catch (_: Exception) {
        } finally {
            loading = false
        }
    }

    /** 联网补齐榜单项目的详情（头像、简介），供榜单行展示。 */
    suspend fun enrichTrends(list: List<Trend>) {
        val missing = mutableListOf<Trend>()
        for (row in list.take(18)) {
            val p = runCatching { GitHub.shared.repo(row.repoName) }.getOrNull()
                ?: Story.lookup[row.id]?.project
            if (p != null) known = known + (row.id to p) else missing.add(row)
        }
        for (chunk in missing.chunked(6)) {
            val query = chunk.joinToString(" ") { "repo:${it.repoName}" }
            val projects = runCatching { GitHub.shared.search(query) }.getOrNull() ?: break
            known = known + projects.associateBy { it.id }
        }
    }

    suspend fun loadTrends() {
        val d = choice.take(1).toIntOrNull() ?: return
        val cached = FeedCache.getTrends(FeedCache.rankDaysKey(d))
        trends = cached?.trends ?: Trend.snapshot(d)
        bundled = cached == null
        offline = true
        loading = true
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                val live = GitHub.shared.trend(d)
                trends = live
                offline = false
                bundled = false
                FeedCache.putTrends(FeedCache.rankDaysKey(d), live)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            loading = false
        }
        if (!offline) enrichTrends(trends)
    }

    /** 总榜实时化：ClickHouse 全量累计 WatchEvent 排序，失败优先用上次缓存，再回退随包快照。 */
    suspend fun loadTotal() {
        val cached = FeedCache.getTrends(FeedCache.KEY_RANK_TOTAL)
        trends = cached?.trends ?: emptyList()
        bundled = false
        offline = true
        loading = true
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                val live = GitHub.shared.total()
                trends = live
                offline = false
                FeedCache.putTrends(FeedCache.KEY_RANK_TOTAL, live)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            loading = false
        }
        if (!offline) enrichTrends(trends)
    }

    LaunchedEffect(choice) {
        when {
            days != null -> loadTrends()
            choice == "总榜" -> loadTotal()
            choice == "最新" -> loadLatest()
        }
    }

    val trendMode = days != null || (choice == "总榜" && trends.isNotEmpty())
    val fallback = if (choice == "总榜") Story.top else Story.projects.sortedByDescending { it.pushedAt ?: "" }
    val shown = if (choice == "最新" && latest.isNotEmpty()) latest else fallback

    Column(Modifier.fillMaxSize()) {
        TitleBar("热榜")
        TextSegmentRow(rankChoices, choice) { choice = it }
        RefreshBox(
            onRefresh = {
                when {
                    days != null -> loadTrends()
                    choice == "总榜" -> loadTotal()
                    choice == "最新" -> loadLatest()
                    else -> kotlinx.coroutines.delay(400) // 精选为随包快照
                }
            },
            modifier = Modifier.weight(1f),
        ) {
            if (trendMode) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (choice == "总榜") "累计 Star 事件" else "新增 Star 事件",
                            fontSize = 12.sp,
                            color = pop,
                            modifier = Modifier.clickable { infoShown = true },
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            (when {
                                !offline -> ""
                                bundled -> "随包快照 · "
                                else -> "缓存 · "
                            }) + (trends.firstOrNull()?.asof?.let { asofText(it) } ?: "") + " 东八区",
                            fontSize = 12.sp,
                            color = secondaryText,
                        )
                    }
                    LazyColumn {
                        items(trends.size) { index ->
                            val row = trends[index]
                            val repo = known[row.id]
                                ?: Story.lookup[row.id]?.project
                                ?: Project(fullName = row.repoName)
                            TrendRow(index + 1, row, repo) { onOpen(it) }
                            if (index < trends.lastIndex)
                                HorizontalDivider(Modifier.padding(start = 52.dp), color = hairline)
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Text(
                        when {
                            choice == "总榜" -> if (loading) "正在获取实时榜单…" else "实时统计不可用 · 显示随包快照"
                            !latestOffline -> "热门项目 · 按最近更新排序"
                            latest.isNotEmpty() -> "热门项目 · 按最近更新排序（最近缓存）"
                            else -> "精选项目 · 按最近推送排序（缓存）"
                        },
                        fontSize = 12.sp,
                        color = secondaryText,
                        modifier = Modifier.padding(8.dp),
                    )
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 8.dp, end = 8.dp, top = 8.dp, bottom = 12.dp,
                        ),
                    ) {
                        items(shown.chunked(12).size) { index ->
                            WaterfallGroup(shown.chunked(12)[index], onOpen)
                        }
                    }
                }
            }
        }
    }

    if (infoShown) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { infoShown = false },
            title = { Text("涨星统计") },
            text = {
                Text(
                    if (choice == "总榜")
                        "按 ClickHouse 公开 GitHub 事件库中全部 WatchEvent 次数（累计）排序，数据有数天延迟，未扣除取消 Star。下拉可刷新。"
                    else
                        "按 ClickHouse 公开 GitHub 事件库中，截至标注时间前 ${days ?: 1} 天的 WatchEvent 次数排序。" +
                            "公开事件可能延迟或缺失，未扣除取消 Star。下拉可刷新。"
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { infoShown = false }) { Text("知道了") }
            },
        )
    }
}

@Composable
private fun TrendRow(rank: Int, row: Trend, repo: Project, onOpen: (Project) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onOpen(repo) }
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "$rank",
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (rank == 1) pop else secondaryText,
            modifier = Modifier.width(28.dp),
        )
        Avatar(repo, 38.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(repo.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(
                repo.description?.nonempty ?: repo.author,
                fontSize = 12.sp,
                color = secondaryText,
                maxLines = 2,
                lineHeight = 16.sp,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Star, null, tint = secondaryText, modifier = Modifier.size(12.dp))
            Text(
                "+${row.growth}",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = pop,
            )
        }
    }
}

/** ClickHouse 的 cutoff 是 UTC，展示为东八区；解析失败回退原文。 */
private fun asofText(raw: String): String = runCatching {
    val parser = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }
    val fmt = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("GMT+08:00")
    }
    fmt.format(parser.parse(raw.take(19))!!)
}.getOrDefault(raw.take(16))
