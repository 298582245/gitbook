package cn.wqwlkj.gitbook.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Account
import cn.wqwlkj.gitbook.data.FetchPolicy
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Library
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.stars
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.launch

/** 项目详情，对应 SwiftUI 的 ProjectDetail。 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    project: Project,
    onBack: () -> Unit,
    onPush: (Route) -> Unit,
    onTodo: (String) -> Unit,
) {
    val data by Library.shared.data.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fresh by remember { mutableStateOf<Project?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var pictures by remember { mutableStateOf<List<String>>(emptyList()) }
    var starring by remember { mutableStateOf<Boolean?>(null) }
    var changing by remember { mutableStateOf(false) }
    var starError by remember { mutableStateOf<String?>(null) }
    var confirmStar by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var releaseCount by remember { mutableIntStateOf(-1) }
    var releaseLatest by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()

    val repo = fresh ?: project
    val liked = data.liked.contains(repo.id)
    val saved = data.saved.contains(repo.id)
    val summary = repo.story?.body ?: repo.description ?: ""
    val tbox = remember { TranslationBox() }
    val photos = remember(repo.id, pictures) {
        val local = repo.story?.images ?: emptyList()
        if (local.isNotEmpty()) local
        else if (pictures.isNotEmpty()) pictures
        else listOfNotNull(repo.preview)
    }

    fun share() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, repo.web)
        }
        context.startActivity(Intent.createChooser(intent, repo.name))
    }

    fun openWeb(url: String) = cn.wqwlkj.gitbook.data.BrowserOpener.open(url)

    suspend fun refreshWork() {
        try {
            val recent = if (FetchPolicy.mode != FetchPolicy.Mode.MANUAL) GitHub.shared.recent(repo.id) else null
            val updated = recent ?: GitHub.shared.repo(repo.fullName)
            fresh = updated
            failure = null
            Library.shared.edit { it.updated(updated) }
            // 精选无图时从 README 提取预览图（最多 6 张）
            if (updated.`private` != true && updated.story?.images.isNullOrEmpty() && pictures.isEmpty()) {
                runCatching { GitHub.shared.file(updated) }.getOrNull()?.let { bytes ->
                    val text = String(bytes, 0, minOf(bytes.size, 300_000))
                    pictures = Readme.previewImages(text, updated)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.userMessage
        }
    }

    /** 查询当前标星状态，对应 iOS loadStar（未登录时静默跳过）。 */
    fun loadStar() {
        starError = null
        starring = null
        if (Library.shared.data.value.account == null) return
        changing = true
        scope.launch {
            try {
                starring = GitHub.shared.star(repo)
            } catch (e: Exception) {
                starError = e.userMessage
            }
            changing = false
        }
    }

    /** 切换标星，对应 iOS changeStar。 */
    fun changeStar() {
        val previous = starring ?: return
        changing = true
        starError = null
        scope.launch {
            try {
                starring = GitHub.shared.star(repo, !previous)
                val copy = repo.stargazersCount?.let {
                    repo.copy(stargazersCount = maxOf(0, it + if (previous) -1 else 1))
                } ?: repo
                fresh = copy
                Library.shared.edit { lib -> lib.updated(copy) }
            } catch (e: Exception) {
                starError = e.userMessage
            }
            changing = false
        }
    }

    LaunchedEffect(project.id, revision) {
        if (fresh == null) {
            Library.shared.edit { it.visited(project) }
            refreshWork()
        }
    }

    // 登录状态或仓库变化时查询标星状态
    LaunchedEffect(data.account?.id, repo.id) { loadStar() }

    // 静默加载 Releases 数量与最新版本（失败不打扰详情页）
    LaunchedEffect(repo.id) {
        if (repo.`private` == true) return@LaunchedEffect
        runCatching { GitHub.shared.releases(repo.fullName, size = 100) }.onSuccess { list ->
            releaseCount = list.size
            releaseLatest = list.firstOrNull()?.tagName
        }
    }

    Column(Modifier.fillMaxSize().background(paper)) {
        // 顶栏：返回 / 头像+名字 / 关注 / 分享
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(end = 4.dp).padding(vertical = 4.dp),
        ) {
            Box(Modifier.padding(8.dp)) {
                BackButton(onBack)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.clickable {
                    onPush(Route.Author(repo.owner ?: Account(login = repo.author)))
                },
            ) {
                Avatar(repo, 30.dp)
                Text(repo.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            TranslateAction(tbox) { listOf(summary.ifBlank { repo.story?.title ?: repo.name }) }
            WatchBell(repo.fullName, title = repo.name)
            Icon(
                Icons.Filled.Language, "浏览器打开",
                tint = pop,
                modifier = Modifier.size(44.dp).padding(12.dp).clickable { openWeb(repo.web) },
            )
        }

        RefreshBox(
            onRefresh = { refreshWork() },
            modifier = Modifier.weight(1f),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
            ) {
                // 封面图横向翻页，对应 Gallery
                val pagerState = rememberPagerState { photos.size }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxWidth().height(235.dp).background(mist),
                ) { page ->
                    Picture(photos[page], Modifier.fillMaxSize())
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 36.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            if (summary.isBlank()) tbox.tr(repo.story?.title ?: repo.name)
                            else repo.story?.title ?: repo.name,
                            fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp,
                        )
                        if (summary.isNotEmpty()) {
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(tbox.tr(summary), fontSize = 15.sp, lineHeight = 23.sp)
                            }
                        }
                        if (repo.tags.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                repo.tags.forEach { tag ->
                                    Text(
                                        "#$tag", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                                        color = pop, maxLines = 1,
                                        modifier = Modifier.clickable {
                                            SearchSession.reset()
                                            onPush(Route.Search(tag))
                                        },
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            buildList {
                                repo.language?.let { add(it) }
                                repo.licenseText?.let { add(it) }
                                repo.forksCount?.let { add(it.stars) }
                            }.forEach {
                                // 主题色胶囊，文字按亮度自动黑/白
                                Text(
                                    it,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Accent.onColor,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(pop)
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        Text(
                            repo.fullName + if (repo.date.isEmpty()) "" else "  ·  更新于 ${repo.date}",
                            fontSize = 12.sp, color = secondaryText,
                        )
                    }

                    // GitHub Star 行：未登录跳登录页，已登录查询/切换标星
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(mist)
                                .clickable {
                                    when {
                                        data.account == null -> onPush(Route.Account)
                                        starring == null -> loadStar()
                                        else -> confirmStar = true
                                    }
                                }
                                .padding(horizontal = 20.dp)
                                .height(51.dp),
                        ) {
                            Text(
                                if (starring == true) "已在 GitHub 标星" else "GitHub Star",
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.weight(1f))
                            if (changing) {
                                androidx.compose.material3.CircularProgressIndicator(
                                    Modifier.size(16.dp), strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Icon(
                                Icons.Filled.Star, null,
                                tint = if (starring == true) warning else secondaryText,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(repo.stargazersCount?.stars ?: "—", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                        starError?.let {
                            Text(it, fontSize = 12.sp, color = pop, modifier = Modifier.padding(top = 8.dp))
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        // README / 源码 / 动态同页三段，一个入口（样式与 GitHub Star 行一致）
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(mist)
                                .clickable { onPush(Route.Repo(repo, "README")) }
                                .padding(horizontal = 20.dp)
                                .height(52.dp),
                        ) {
                            Text("阅读 README · 源码 · 动态", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            Icon(
                                Icons.Filled.ChevronRight, null,
                                tint = secondaryText, modifier = Modifier.size(18.dp),
                            )
                        }
                        // Releases 胶囊（GitHub Star 行同款样式）
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(mist)
                                .clickable { onPush(Route.Releases(repo)) }
                                .padding(horizontal = 20.dp)
                                .height(52.dp),
                        ) {
                            Text(
                                buildString {
                                    append("Releases")
                                    releaseLatest?.let { append(" · $it") }
                                    if (releaseCount > 0) append("  ${releaseCount}个")
                                },
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.weight(1f))
                            Icon(
                                Icons.Filled.ChevronRight, null,
                                tint = secondaryText, modifier = Modifier.size(18.dp),
                            )
                        }
                        if (failure != null) {
                            TextButton(onClick = { failure = null; scope.launch { refreshWork() } }) {
                                Text("$failure  重试", fontSize = 12.sp)
                            }
                        }
                    }

                    // 项目讨论（GitHub Issues）
                    Discussion(project = repo, onPush = onPush, openWeb = ::openWeb)
                }
            }
        }

        HorizontalDivider(color = hairline, thickness = 0.5.dp)
        // 底栏：参与讨论 / 喜欢 / 收藏 / 分享
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(mist)
                    .clickable { scope.launch { scroll.animateScrollTo(scroll.maxValue) } }
                    .padding(horizontal = 12.dp)
                    .height(36.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("参与讨论…", fontSize = 14.sp, color = secondaryText)
            }
            Spacer(Modifier.weight(1f))
            Icon(
                if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                "喜欢",
                tint = if (liked) pop else ink,
                modifier = Modifier.size(44.dp).padding(12.dp).clickable {
                    Library.shared.like(repo)
                    android.widget.Toast.makeText(
                        context,
                        if (liked) "已取消喜欢" else "已喜欢，可在「我的 → 喜欢」查看",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
            )
            Icon(
                if (saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                "收藏",
                tint = if (saved) pop else ink,
                modifier = Modifier.size(44.dp).padding(12.dp).clickable {
                    Library.shared.save(repo)
                    android.widget.Toast.makeText(
                        context,
                        if (saved) "已移出收藏" else "已收藏，可在「我的收藏」查看",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
            )
            Icon(
                Icons.Filled.Share, "分享",
                tint = ink,
                modifier = Modifier.size(44.dp).padding(12.dp).clickable { share() },
            )
        }
    }

    if (confirmStar) {
        AlertDialog(
            onDismissRequest = { confirmStar = false },
            title = {
                Text(
                    if (starring == true) "在 GitHub 取消标星？"
                    else "在 GitHub 标星 ${repo.fullName}？",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmStar = false
                    changeStar()
                }) { Text(if (starring == true) "取消 Star" else "确认 Star", color = pop) }
            },
            dismissButton = {
                TextButton(onClick = { confirmStar = false }) { Text("取消") }
            },
        )
    }
}

