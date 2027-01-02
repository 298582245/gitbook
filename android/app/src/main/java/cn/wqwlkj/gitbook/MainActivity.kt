package cn.wqwlkj.gitbook

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import cn.wqwlkj.gitbook.data.App
import cn.wqwlkj.gitbook.data.GitHubSignIn
import cn.wqwlkj.gitbook.data.Library
import cn.wqwlkj.gitbook.data.Resources
import cn.wqwlkj.gitbook.ui.AuthorScreen
import cn.wqwlkj.gitbook.ui.AccountScreen
import cn.wqwlkj.gitbook.ui.CacheSettingsScreen
import cn.wqwlkj.gitbook.ui.CollectionScreen
import cn.wqwlkj.gitbook.ui.DetailScreen
import cn.wqwlkj.gitbook.ui.CommitScreen
import cn.wqwlkj.gitbook.ui.DownloadsScreen
import cn.wqwlkj.gitbook.ui.NotificationsScreen
import cn.wqwlkj.gitbook.ui.WatchListScreen
import cn.wqwlkj.gitbook.ui.ExploreScreen
import cn.wqwlkj.gitbook.ui.FollowingScreen
import cn.wqwlkj.gitbook.ui.AppUpdate
import cn.wqwlkj.gitbook.ui.GitBookTheme
import cn.wqwlkj.gitbook.ui.UpdateDialog
import cn.wqwlkj.gitbook.ui.ImportProjectSheet
import cn.wqwlkj.gitbook.ui.InterestsScreen
import cn.wqwlkj.gitbook.ui.PreferencesScreen
import cn.wqwlkj.gitbook.ui.PrivacyScreen
import cn.wqwlkj.gitbook.ui.ProfileScreen
import cn.wqwlkj.gitbook.ui.RankScreen
import cn.wqwlkj.gitbook.ui.ReleasesScreen
import cn.wqwlkj.gitbook.ui.ReleaseDetailScreen
import cn.wqwlkj.gitbook.ui.RepoFileScreen
import cn.wqwlkj.gitbook.ui.RepoScreen
import cn.wqwlkj.gitbook.ui.Route
import cn.wqwlkj.gitbook.ui.SavedScreen
import cn.wqwlkj.gitbook.ui.SearchScreen
import cn.wqwlkj.gitbook.ui.ThreadScreen
import cn.wqwlkj.gitbook.ui.IssuesHubScreen
import cn.wqwlkj.gitbook.ui.Accent
import cn.wqwlkj.gitbook.ui.hairline
import cn.wqwlkj.gitbook.ui.ink
import cn.wqwlkj.gitbook.ui.mist
import cn.wqwlkj.gitbook.ui.paper
import cn.wqwlkj.gitbook.ui.pop
import cn.wqwlkj.gitbook.ui.secondaryText
import kotlinx.coroutines.launch

/** 底部导航位，对应 iOS 的 SectionTab。 */
private enum class SectionTab(val label: String) {
    HOME("首页"),
    RANK("热榜"),
    ADD("添加项目"),
    SAVED("收藏"),
    PROFILE("我的"),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        App.context = applicationContext
        Resources.init(assets)
        // 校正登录态：凭据已丢失/失效但本机还残留账号，清掉残留，避免「我的」显示已登录而操作提示未登录
        if (Library.shared.data.value.account != null &&
            !cn.wqwlkj.gitbook.data.GitHub.shared.hasCredential()
        ) {
            Library.shared.edit { it.copy(account = null) }
        }
        cn.wqwlkj.gitbook.data.WatchWorker.ensure(this)
        // 后台自动缓存最新内容：定时刷新发现/最新/热榜缓存（设置里可关，默认开）
        cn.wqwlkj.gitbook.data.FeedCacheWorker.ensure(this)
        // 启动时静默检查更新：发现新版本发一条通知（同 key 只发一次，不会重复轰炸）
        kotlinx.coroutines.MainScope().launch {
            runCatching {
                val r = cn.wqwlkj.gitbook.data.Updater.latest().getOrNull()
                if (r != null && cn.wqwlkj.gitbook.data.Updater.isNewer(r.tagName)) {
                    cn.wqwlkj.gitbook.data.WatchNotify.post(
                        this@MainActivity,
                        key = "update:${r.tagName}",
                        title = "GitBook 有新版本 ${r.tagName}",
                        text = "当前 v${cn.wqwlkj.gitbook.data.Updater.currentVersion()}，去「设置 → 检查更新」下载",
                        repoFull = cn.wqwlkj.gitbook.data.Updater.REPO,
                        number = 0,
                    )
                }
            }
        }
        deliverOAuthCallback(intent)
        deliverNotification(intent)
        setContent {
            GitBookTheme {
                Shell()
            }
        }
    }

    /**
     * 崩溃记录器：任何未捕获异常的完整堆栈写进 files/crash_log.txt（保留最近 5 次），
     * 供闪退后回溯定位。默认 handler 照常执行（系统仍会弹「应用已停止」）。
     */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
                    .format(java.util.Date())
                val entry = "==== $stamp  thread=${thread.name} ====\n" +
                    android.util.Log.getStackTraceString(error) + "\n"
                val file = java.io.File(filesDir, "crash_log.txt")
                val old = if (file.length() > 500_000) "" else file.readText()
                // 只保留最近 5 次：按 "==== " 分段后从尾部截取
                val trimmed = (old + entry).split("==== ").takeLast(5).joinToString("==== ")
                file.writeText(trimmed)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        deliverOAuthCallback(intent)
        deliverNotification(intent)
    }

    /** 通知栏点击：记下跳转目标并标记该通知已读，主壳启动后跳到对应仓库/议题。 */
    private fun deliverNotification(intent: Intent?) {
        val repo = intent?.getStringExtra("gitbook_repo") ?: return
        if (repo.isEmpty()) return
        val key = intent.getStringExtra("gitbook_key") ?: ""
        if (key.isNotEmpty()) cn.wqwlkj.gitbook.data.NotifyLog.markRead(key)
        App.launchTarget = App.Target(
            repoFull = repo,
            number = intent.getIntExtra("gitbook_number", 0),
            title = intent.getStringExtra("gitbook_title") ?: "",
            key = key,
            sha = intent.getStringExtra("gitbook_sha") ?: "",
            message = intent.getStringExtra("gitbook_message") ?: "",
            tag = intent.getStringExtra("gitbook_tag") ?: "",
            mode = intent.getStringExtra("gitbook_mode") ?: "",
        )
    }

    /** GitHub OAuth 网页授权的 deep link 回调送达登录状态机。 */
    private fun deliverOAuthCallback(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "cn.wqwlkj.gitbook") GitHubSignIn.onCallback(uri.toString())
    }
}

/** 主壳：五个底部页签，已打开的页面常驻保持状态（对应 iOS 的 ZStack + opacity）。 */
@Composable
private fun Shell() {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun todo(message: String) = scope.launch { snackbar.showSnackbar(message) }
    fun openWeb(url: String) = cn.wqwlkj.gitbook.data.BrowserOpener.open(url)

    // 进 App 自动检查更新：有新版本弹提示，低于 update.json 最低版本则强制更新
    LaunchedEffect(Unit) { AppUpdate.autoCheck() }
    UpdateDialog()

    var tab by rememberSaveable { mutableStateOf("HOME") }
    var opened by rememberSaveable { mutableStateOf(setOf("HOME")) }
    var showImport by rememberSaveable { mutableStateOf(false) }

    /** 推入的页面栈，对应 iOS NavigationPath。 */
    val path = remember { mutableStateListOf<Route>() }
    val onPush: (Route) -> Unit = { path.add(it) }

    androidx.activity.compose.BackHandler(enabled = path.isNotEmpty()) {
        path.removeAt(path.lastIndex)
    }

    LaunchedEffect(App.launchTarget) {
        // 通知栏点击跳转：先清掉旧页面栈，固定垫一层仓库详情页再压内容页，返回一次必回仓库详情
        val target = App.launchTarget ?: return@LaunchedEffect
        App.launchTarget = null
        val project = cn.wqwlkj.gitbook.data.Project(fullName = target.repoFull)
        path.clear()
        path.add(Route.Detail(project))
        when {
            target.number > 0 -> path.add(
                Route.Thread(
                    project,
                    cn.wqwlkj.gitbook.data.Issue(
                        number = target.number,
                        comments = 0,
                        title = target.title,
                        body = null,
                        htmlUrl = "https://github.com/${target.repoFull}/issues/${target.number}",
                    ),
                ),
            )
            target.tag.isNotEmpty() -> path.add(Route.ReleaseDetail(project, target.tag))
            target.sha.isNotEmpty() -> path.add(Route.CommitDetail(project, target.sha, target.message))
            target.mode.isNotEmpty() -> {
                cn.wqwlkj.gitbook.ui.RepoSession.modes[project.id] = target.mode
                path.add(Route.Repo(project, target.mode))
            }
        }
    }

    LaunchedEffect(Unit) {
        Library.shared.observeGeneration().collect {
            Library.shared.syncFollowing(automatic = true)
        }
    }

    // Android 13+ 通知权限：进 App 主动向用户申请（授权过就不再弹）
    val notifPerm = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Box(Modifier.fillMaxSize().background(mist)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                opened.forEach { name ->
                    val visible = tab == name
                    Box(
                        Modifier
                            .fillMaxSize()
                            .zIndex(if (visible) 1f else 0f)
                            .graphicsLayer { alpha = if (visible) 1f else 0f }
                            // 吞掉落空点击：隐藏页签不可交互，也不会被点穿
                            .pointerInput(Unit) { detectTapGestures { } },
                    ) {
                        when (SectionTab.valueOf(name)) {
                            SectionTab.HOME -> ExploreScreen(
                                onOpen = { path.add(Route.Detail(it)) },
                                onPush = onPush,
                            )
                            SectionTab.RANK -> RankScreen(onOpen = { path.add(Route.Detail(it)) })
                            SectionTab.SAVED -> SavedScreen(
                                onOpen = { path.add(Route.Detail(it)) },
                                onNeedLogin = { path.add(Route.Account) },
                            )
                            SectionTab.PROFILE -> ProfileScreen(
                                onPush = { path.add(it) },
                                onTodo = { todo(it) },
                            )
                            SectionTab.ADD -> {}
                        }
                    }
                }
            }
            HorizontalDivider(color = hairline, thickness = 0.5.dp)
            BottomBar(SectionTab.valueOf(tab)) { item ->
                if (item == SectionTab.ADD) {
                    showImport = true
                } else {
                    opened = opened + item.name
                    tab = item.name
                }
            }
        }
        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp),
        )
        // 推入的页面覆盖在最上层（盖住底部导航），对应 iOS push
        if (path.isNotEmpty()) {
            val onBack: () -> Unit = { path.removeAt(path.lastIndex); Unit }
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(3f)
                    .background(mist)
                    // 吞掉落空点击：详情页空白处不再穿透到底下的页签（如首页菜单按钮）
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                when (val route = path.last()) {
                    is Route.Detail -> DetailScreen(
                        project = route.project,
                        onBack = onBack,
                        onPush = onPush,
                        onTodo = { todo(it) },
                    )
                    is Route.Author -> AuthorScreen(
                        author = route.author,
                        onBack = onBack,
                        onPush = onPush,
                        onTodo = { todo(it) },
                    )
                    is Route.Collection -> CollectionScreen(
                        kind = route.kind,
                        onBack = onBack,
                        onPush = onPush,
                        onTodo = { todo(it) },
                    )
                    Route.FollowingList -> FollowingScreen(
                        onBack = onBack,
                        onPush = onPush,
                        onTodo = { todo(it) },
                    )
                    is Route.Repo -> RepoScreen(
                        project = route.project,
                        initial = route.mode,
                        onBack = onBack,
                        onPush = onPush,
                        openWeb = ::openWeb,
                    )
                    is Route.RepoFile -> RepoFileScreen(
                        project = route.project,
                        file = route.file,
                        branch = route.branch,
                        onBack = onBack,
                        onPush = onPush,
                        openWeb = ::openWeb,
                    )
                    is Route.Thread -> ThreadScreen(
                        project = route.project,
                        issue = route.issue,
                        onBack = onBack,
                        onTodo = { todo(it) },
                        onPush = onPush,
                        openWeb = ::openWeb,
                        onNeedLogin = { path.add(Route.Account) },
                    )
                    is Route.IssuesHub -> IssuesHubScreen(
                        project = route.project,
                        onBack = onBack,
                        onPush = onPush,
                    )
                    // PR 详情复用 ThreadScreen：构造带 pull_request 标记的合成 Issue，内部会补拉 pulls 接口
                    is Route.PullRequest -> ThreadScreen(
                        project = route.project,
                        issue = cn.wqwlkj.gitbook.data.Issue(
                            number = route.number,
                            comments = 0,
                            title = "",
                            htmlUrl = "https://github.com/${route.project.fullName}/pull/${route.number}",
                            pull_request = kotlinx.serialization.json.JsonObject(emptyMap()),
                        ),
                        onBack = onBack,
                        onTodo = { todo(it) },
                        onPush = onPush,
                        openWeb = ::openWeb,
                        onNeedLogin = { path.add(Route.Account) },
                    )
                    is Route.Releases -> ReleasesScreen(
                        project = route.project,
                        onBack = onBack,
                        onPush = onPush,
                        openWeb = ::openWeb,
                    )
                    is Route.ReleaseDetail -> ReleaseDetailScreen(
                        project = route.project,
                        tag = route.tag,
                        onBack = onBack,
                        onPush = onPush,
                        openWeb = ::openWeb,
                    )
                    is Route.CommitDetail -> CommitScreen(
                        project = route.project,
                        sha = route.sha,
                        message = route.message,
                        onBack = onBack,
                        openWeb = ::openWeb,
                    )
                    Route.Account -> AccountScreen(onBack = onBack)
                    Route.Downloads -> DownloadsScreen(onBack = onBack)
                    Route.Notifications -> NotificationsScreen(onBack = onBack, onPush = onPush)
                    Route.Watches -> WatchListScreen(onBack = onBack, onPush = onPush)
                    is Route.Search -> SearchScreen(
                        initial = route.initial,
                        onBack = onBack,
                        onPush = onPush,
                    )
                    Route.Channels -> InterestsScreen(
                        onBack = onBack,
                        onTodo = { todo(it) },
                    )
                    Route.Preferences -> PreferencesScreen(
                        onBack = onBack,
                        onPush = onPush,
                        openWeb = ::openWeb,
                    )
                    Route.Cache -> CacheSettingsScreen(
                        onBack = onBack,
                        onTodo = { todo(it) },
                    )
                    Route.Privacy -> PrivacyScreen(
                        onBack = onBack,
                        openWeb = ::openWeb,
                    )
                }
            }
        }
        if (showImport) {
            ImportProjectSheet(
                onDismiss = { showImport = false },
                onOpen = { path.add(Route.Detail(it)) },
            )
        }
        val pickRequest by cn.wqwlkj.gitbook.data.BrowserOpener.pickRequest.collectAsState()
        pickRequest?.let { request ->
            BrowserPickerDialog(request) { cn.wqwlkj.gitbook.data.BrowserOpener.pickRequest.value = null }
        }
    }
}

/** 浏览器选择弹窗：列出已安装浏览器，点选记住为默认；底部可改回每次询问。 */
@Composable
private fun BrowserPickerDialog(
    request: cn.wqwlkj.gitbook.data.BrowserOpener.PickRequest,
    onDismiss: () -> Unit,
) {
    val browsers = remember { cn.wqwlkj.gitbook.data.BrowserOpener.browsers() }
    val currentPkg = cn.wqwlkj.gitbook.data.BrowserOpener.preferred()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (request.url == null) "选择默认浏览器" else "用哪个浏览器打开？") },
        text = {
            Column {
                if (browsers.isEmpty()) {
                    Text("未找到可用浏览器", fontSize = 14.sp, color = secondaryText)
                }
                browsers.forEach { info ->
                    val pkg = info.activityInfo.packageName
                    val selected = pkg == currentPkg
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                cn.wqwlkj.gitbook.data.BrowserOpener.remember(pkg)
                                request.url?.let { cn.wqwlkj.gitbook.data.BrowserOpener.launch(it, pkg) }
                                onDismiss()
                            }
                            .padding(vertical = 12.dp),
                    ) {
                        if (selected) {
                            androidx.compose.material3.Icon(
                                Icons.Filled.Check, null,
                                tint = pop, modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            cn.wqwlkj.gitbook.data.BrowserOpener.label(info),
                            fontSize = 15.sp,
                            color = if (selected) pop else ink,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
                HorizontalDivider(color = hairline)
                val askSelected = currentPkg == "__ask"
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            cn.wqwlkj.gitbook.data.BrowserOpener.remember(null)
                            request.url?.let { cn.wqwlkj.gitbook.data.BrowserOpener.askOnce(it) }
                            onDismiss()
                        }
                        .padding(vertical = 12.dp),
                ) {
                    if (askSelected) {
                        androidx.compose.material3.Icon(
                            Icons.Filled.Check, null,
                            tint = pop, modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        "每次询问（系统选择器）",
                        fontSize = 14.sp,
                        color = if (askSelected) pop else secondaryText,
                        fontWeight = if (askSelected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun BottomBar(current: SectionTab, onSelect: (SectionTab) -> Unit) {
    Column(Modifier.background(paper).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(53.dp).padding(horizontal = 4.dp)) {
            SectionTab.entries.forEach { item ->
                val active = item == current
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelect(item) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (item == SectionTab.ADD) {
                        Box(
                            Modifier
                                .width(48.dp)
                                .height(35.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(pop),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Add, null, tint = Accent.onColor, modifier = Modifier.size(23.dp))
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                when (item) {
                                    SectionTab.HOME -> if (active) Icons.Filled.Home else Icons.Outlined.Home
                                    SectionTab.RANK -> if (active) Icons.Filled.Whatshot else Icons.Outlined.Whatshot
                                    SectionTab.SAVED -> if (active) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder
                                    SectionTab.PROFILE -> if (active) Icons.Filled.Person else Icons.Outlined.Person
                                    SectionTab.ADD -> Icons.Filled.Add
                                },
                                null,
                                tint = if (active) pop else ink,
                                modifier = Modifier.size(21.dp),
                            )
                            Text(
                                item.label,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) pop else ink,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}
