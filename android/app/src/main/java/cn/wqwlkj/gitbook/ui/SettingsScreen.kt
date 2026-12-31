package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.Library
import cn.wqwlkj.gitbook.data.ResponseCache
import kotlinx.coroutines.launch

private val Divider = Color.Black.copy(alpha = 0.08f)

/** 设置页，对应 Swift 的 Preferences（外观项待暗色主题支持，暂缺）。 */
@Composable
fun PreferencesScreen(onBack: () -> Unit, onPush: (Route) -> Unit, openWeb: (String) -> Unit) {
    val data by Library.shared.data.collectAsState()
    var clearConfirm by remember { mutableStateOf(false) }
    var tokenDialog by remember { mutableStateOf(false) }
    var colorDialog by remember { mutableStateOf(false) }
    val tokenSet = !data.personalToken.isNullOrBlank()
    val appContext = androidx.compose.ui.platform.LocalContext.current
    // 在线更新：状态机与弹窗统一在 AppUpdate / UpdateDialog（启动自动检查也走同一套）

    // 浏览器偏好变更信号：与下方的 SettingsRow 调用在同一重组作用域内读取，选择后即时刷新
    val browserVersion by cn.wqwlkj.gitbook.data.BrowserOpener.changes.collectAsState()
    val browserTitle = remember(browserVersion) {
        val pkg = cn.wqwlkj.gitbook.data.BrowserOpener.preferred()
        if (pkg == null || pkg == "__ask") {
            "默认浏览器 · 每次询问"
        } else {
            "默认浏览器 · " + (
                cn.wqwlkj.gitbook.data.BrowserOpener.browsers()
                    .firstOrNull { it.activityInfo.packageName == pkg }
                    ?.let { cn.wqwlkj.gitbook.data.BrowserOpener.label(it) }
                    ?: pkg
                )
        }
    }

    Column(Modifier.fillMaxSize().background(mist)) {
        TitleBar("设置", onBack = onBack)
        Column(
            verticalArrangement = Arrangement.spacedBy(15.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(15.dp),
        ) {
            SettingsCard {
                SettingsRow("GitHub 账号", arrow = true) { onPush(Route.Account) }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                SettingsRow(
                    if (tokenSet) "GitHub 令牌 · 已设置" else "GitHub 令牌 · 未设置",
                    arrow = true,
                ) { tokenDialog = true }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                SettingsRow("检查更新 · v${cn.wqwlkj.gitbook.data.Updater.currentVersion()}", arrow = true) {
                    AppUpdate.manualCheck()
                }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                SettingsRow("兴趣频道", arrow = true) { onPush(Route.Channels) }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("自动翻译", fontSize = 15.sp)
                        Text(
                            "内容包含中文时不自动翻译，需要时手动点「译」",
                            fontSize = 12.sp, color = secondaryText,
                        )
                    }
                    Switch(
                        checked = data.autoTranslate,
                        onCheckedChange = { value -> Library.shared.edit { it.copy(autoTranslate = value) } },
                        colors = SwitchDefaults.colors(checkedTrackColor = pop),
                    )
                }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                val context = androidx.compose.ui.platform.LocalContext.current
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("后台检查常驻通知", fontSize = 15.sp)
                        Text(
                            "显示每次检查结果",
                            fontSize = 12.sp, color = secondaryText,
                        )
                    }
                    Switch(
                        checked = data.watchStatusNotify,
                        onCheckedChange = { value ->
                            Library.shared.edit { it.copy(watchStatusNotify = value) }
                            if (!value) {
                                cn.wqwlkj.gitbook.data.WatchNotify.cancelStatus(context)
                            } else if (cn.wqwlkj.gitbook.data.WatchStore.items.value.isNotEmpty()) {
                                // 打开后立即跑一次检查，不用等下一个 15 分钟周期
                                val request = androidx.work.OneTimeWorkRequestBuilder<cn.wqwlkj.gitbook.data.WatchWorker>()
                                    .setConstraints(
                                        androidx.work.Constraints.Builder()
                                            .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build(),
                                    )
                                    .build()
                                androidx.work.WorkManager.getInstance(context).enqueue(request)
                            }
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = pop),
                    )
                }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                SettingsRow(browserTitle, arrow = true) {
                    cn.wqwlkj.gitbook.data.BrowserOpener.requestPick()
                }
            }
            // 外观：主题强调色，点选即时全局生效
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text("主题颜色", fontSize = 15.sp)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        accentPresets.forEach { c ->
                            val selected = Accent.color == Accent.readable(c)
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(c)
                                    .then(
                                        if (selected) Modifier.border(
                                            2.dp, ink,
                                            androidx.compose.foundation.shape.CircleShape,
                                        ) else Modifier,
                                    )
                                    .clickable { Accent.set(c) },
                            )
                        }
                    }
                    Text(
                        "链接、按钮、强调文字与标签胶囊全部跟随主题色。过浅的自定义颜色会自动加深以保证可读。",
                        fontSize = 12.sp, color = secondaryText, lineHeight = 17.sp,
                    )
                    SettingsRow("自定义颜色", arrow = true) { colorDialog = true }
                }
            }
            SettingsCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp),
                ) {
                    Text("保留浏览和搜索记录", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = data.rememberHistory,
                        onCheckedChange = { value -> Library.shared.edit { it.copy(rememberHistory = value) } },
                        colors = SwitchDefaults.colors(checkedTrackColor = pop),
                    )
                }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                SettingsRow("清空浏览和搜索记录", destructive = true) { clearConfirm = true }
                Text(
                    "本机关注、喜欢和收藏独立保存。登录后读取 GitHub 关注列表，退出时移除同步的作者，保留本机资料。",
                    fontSize = 12.sp, color = secondaryText, lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp, top = 4.dp),
                )
            }
            SettingsCard {
                SettingsRow("缓存管理", arrow = true) { onPush(Route.Cache) }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("自动缓存最新内容", fontSize = 15.sp)
                        Text(
                            "后台定时缓存发现、最新与热榜内容",
                            fontSize = 12.sp, color = secondaryText,
                        )
                    }
                    Switch(
                        checked = data.autoFeedCache,
                        onCheckedChange = { value ->
                            Library.shared.edit { it.copy(autoFeedCache = value) }
                            if (value) {
                                cn.wqwlkj.gitbook.data.FeedCacheWorker.ensure(appContext, force = true)
                            } else {
                                cn.wqwlkj.gitbook.data.FeedCacheWorker.cancel(appContext)
                            }
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = pop),
                    )
                }
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                SettingsRow("隐私与数据使用", arrow = true) { onPush(Route.Privacy) }
            }
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("数据来源", fontSize = 13.sp, color = secondaryText)
                    Text(
                        "GitHub 公开仓库",
                        fontSize = 14.sp, color = pop,
                        modifier = Modifier.clickable { openWeb("https://github.com") },
                    )
                    Text(
                        "ClickHouse 公开事件统计",
                        fontSize = 14.sp, color = pop,
                        modifier = Modifier.clickable { openWeb("https://play.clickhouse.com") },
                    )
                    Text(
                        "内置精选资料采集于 2026 年 12 月 17 日。联网成功的内容会自动缓存，离线时优先显示最近缓存，无缓存才显示内置内容。插画仅作封面，详情中的项目图片来自原仓库。非 GitHub 官方应用。",
                        fontSize = 12.sp, color = secondaryText, lineHeight = 17.sp,
                    )
                }
            }
        }
    }
    UpdateDialog()
    if (clearConfirm) {
        AlertDialog(
            onDismissRequest = { clearConfirm = false },
            title = { Text("确定清空本机浏览与搜索记录？") },
            confirmButton = {
                TextButton(onClick = {
                    Library.shared.edit { it.copy(history = emptyList(), recentQueries = emptyList()) }
                    clearConfirm = false
                }) { Text("清空", color = pop) }
            },
            dismissButton = {
                TextButton(onClick = { clearConfirm = false }) { Text("取消") }
            },
        )
    }
    if (tokenDialog) {
        var draft by remember { mutableStateOf(data.personalToken ?: "") }
        AlertDialog(
            onDismissRequest = { tokenDialog = false },
            title = { Text("GitHub 令牌") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "粘贴 GitHub Personal Access Token（GitHub → Settings → Developer settings → Personal access tokens，无需勾选任何权限），未登录时用它把限额提升到 5000 次/小时。令牌仅保存在本机。",
                        fontSize = 12.sp, color = secondaryText, lineHeight = 17.sp,
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        placeholder = { Text("ghp_… 或 github_pat_…", fontSize = 13.sp) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = draft.trim()
                    Library.shared.edit { it.copy(personalToken = value.ifEmpty { null }) }
                    // 令牌立即生效：清掉匿名期留下的额度封锁，不必重启 App
                    cn.wqwlkj.gitbook.data.GitHub.shared.resetRateLimits()
                    tokenDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                Row {
                    if (tokenSet) {
                        TextButton(onClick = {
                            Library.shared.edit { it.copy(personalToken = null) }
                            cn.wqwlkj.gitbook.data.GitHub.shared.resetRateLimits()
                            tokenDialog = false
                        }) { Text("移除", color = pop) }
                    }
                    TextButton(onClick = { tokenDialog = false }) { Text("取消") }
                }
            },
        )
    }
    if (colorDialog) {
        // HSV 调色盘：色相/饱和度/亮度滑杆 + hex 输入，双向同步，实时预览实际应用色
        val start = remember {
            FloatArray(3).also {
                android.graphics.Color.RGBToHSV(
                    (Accent.color.red * 255).toInt(),
                    (Accent.color.green * 255).toInt(),
                    (Accent.color.blue * 255).toInt(),
                    it,
                )
            }
        }
        var hue by remember { mutableStateOf(start[0]) }
        var sat by remember { mutableStateOf(start[1]) }
        var bri by remember { mutableStateOf(start[2]) }
        var draft by remember {
            mutableStateOf(
                "#%06X".format(
                    ((Accent.color.red * 255).toInt() shl 16) or
                        ((Accent.color.green * 255).toInt() shl 8) or
                        (Accent.color.blue * 255).toInt(),
                ),
            )
        }
        var invalid by remember { mutableStateOf(false) }

        val raw = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, bri)))
        val applied = Accent.readable(raw)
        val pure = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))

        fun syncDraftFromHsv() {
            draft = "#%06X".format(
                ((raw.red * 255).toInt() shl 16) or ((raw.green * 255).toInt() shl 8) or (raw.blue * 255).toInt(),
            )
        }

        AlertDialog(
            onDismissRequest = { colorDialog = false },
            title = { Text("自定义主题颜色") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(applied)
                                .border(2.dp, Color.Black.copy(alpha = 0.08f), CircleShape),
                        )
                        Column {
                            Text("预览", fontSize = 12.sp, color = secondaryText)
                            Text(draft, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    PaletteSlider(
                        "色相", hue, 0f..360f,
                        Brush.horizontalGradient(
                            listOf(
                                Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
                                Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF), Color(0xFFFF0000),
                            ),
                        ),
                    ) { hue = it; syncDraftFromHsv() }
                    PaletteSlider("饱和度", sat, 0f..1f, Brush.horizontalGradient(listOf(Color.White, pure))) {
                        sat = it; syncDraftFromHsv()
                    }
                    PaletteSlider("亮度", bri, 0f..1f, Brush.horizontalGradient(listOf(Color.Black, pure))) {
                        bri = it; syncDraftFromHsv()
                    }
                    androidx.compose.material3.OutlinedTextField(
                        value = draft,
                        // 输入永远先写回（否则删一个字母就被弹回，没法编辑）；滑杆/预览只在内容合法时跟随
                        onValueChange = { input ->
                            draft = input
                            invalid = false
                            Accent.parse(input)?.let { c ->
                                val hsv = FloatArray(3)
                                android.graphics.Color.RGBToHSV(
                                    (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt(), hsv,
                                )
                                hue = hsv[0]
                                sat = hsv[1]
                                bri = hsv[2]
                            }
                        },
                        singleLine = true,
                        placeholder = { Text("#RRGGBB", fontSize = 13.sp) },
                        supportingText = {
                            if (invalid) Text("格式不对，应为 #RRGGBB", fontSize = 12.sp, color = pop)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val c = Accent.parse(draft)
                    if (c == null) {
                        invalid = true
                    } else {
                        Accent.set(c)
                        colorDialog = false
                    }
                }) { Text("应用") }
            },
            dismissButton = {
                TextButton(onClick = { colorDialog = false }) { Text("取消") }
            },
        )
    }
}

/**
 * 缓存管理，对应 Swift 的 CacheSettings：总用量条 + 分类用量 + 本次运行统计 + 清除缓存。
 */
@Composable
fun CacheSettingsScreen(onBack: () -> Unit, onTodo: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var api by remember { mutableStateOf(ResponseCache.api.report()) }
    var images by remember { mutableStateOf(ResponseCache.images.report()) }
    var confirm by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }

    fun refresh() {
        api = ResponseCache.api.report()
        images = ResponseCache.images.report()
    }

    Column(Modifier.fillMaxSize().background(mist)) {
        TitleBar("缓存管理", onBack = onBack)
        Column(
            verticalArrangement = Arrangement.spacedBy(15.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(15.dp),
        ) {
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        formatBytes(api.bytes + images.bytes),
                        fontSize = 26.sp, fontWeight = FontWeight.Bold,
                    )
                    // 用量条：红 = 图片与头像，蓝 = 项目与榜单，灰 = 余量（上限 250 MB）
                    Row(
                        Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(50)).background(mist),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(images.bytes.coerceAtMost(250_000_000) / 250_000_000f)
                                .height(9.dp)
                                .background(pop),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth(api.bytes.coerceAtMost(250_000_000) / 250_000_000f)
                                .height(9.dp)
                                .background(toneBlue),
                        )
                    }
                    Text(
                        "最多使用 250 MB，空间不足时优先清理较少使用的缓存。",
                        fontSize = 12.sp, color = secondaryText,
                    )
                }
                HorizontalDivider(color = Divider)
                ReportRow("图片与头像", formatBytes(images.bytes))
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                ReportRow("项目与榜单", formatBytes(api.bytes))
                HorizontalDivider(Modifier.padding(start = 16.dp), color = Divider)
                SettingsRow(
                    if (clearing) "正在清除…" else "清除缓存",
                    destructive = true,
                    enabled = !clearing,
                ) { confirm = true }
                Text(
                    "清理不会退出登录，也不会删除收藏、喜欢、关注、历史和笔记。已打开的页面可继续阅读。",
                    fontSize = 12.sp, color = secondaryText, lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp, top = 4.dp),
                )
            }
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("本次运行 · 数据请求", fontSize = 13.sp, color = secondaryText)
                    Spacer(Modifier.height(4.dp))
                    StatLine("联网请求", api.requests)
                    StatLine("读取本地缓存", api.hits)
                    StatLine("合并重复请求", api.merged)
                    StatLine("内容未变化", api.unchanged)
                    StatLine("复用过期缓存", api.stale)
                    StatLine("触发限流保护", api.throttled)
                    api.search?.let { StatLine("搜索剩余额度", it) }
                    api.core?.let { StatLine("常规剩余额度", it) }
                    Text(
                        "统计只保存在内存中，含榜单数据，不含图片和登录请求。额度取自 GitHub 最近返回的响应，实际剩余量可能变化。",
                        fontSize = 12.sp, color = secondaryText, lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("清除本机缓存？") },
            text = { Text("将删除缓存的接口数据与图片，不影响登录和本机资料。") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    clearing = true
                    scope.launch {
                        runCatching {
                            GitHub.shared.clearCache()
                            ResponseCache.images.clear()
                            cn.wqwlkj.gitbook.data.FeedCache.clear()
                        }
                        Thumbnails.clear()
                        refresh()
                        clearing = false
                        onTodo("缓存已清除")
                    }
                }) { Text("确认清除", color = pop) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text("取消") }
            },
        )
    }
}

/** 隐私与数据使用，对应 Swift 的 PrivacyOverview。 */
@Composable
fun PrivacyScreen(onBack: () -> Unit, openWeb: (String) -> Unit) {
    Column(Modifier.fillMaxSize().background(mist)) {
        TitleBar("隐私与数据使用", onBack = onBack)
        Column(
            verticalArrangement = Arrangement.spacedBy(15.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(15.dp),
        ) {
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("保存在这台设备上", fontSize = 13.sp, color = secondaryText)
                    Text(
                        "GitBook 是基于 zhulin025 的 GitHub 开源项目 GitBook 进行修改的独立客户端。喜欢、收藏、私人笔记、本机关注、兴趣偏好和历史记录保存在应用内。你可以关闭历史记录、删除笔记或清理缓存。系统备份可能包含这些本机资料。",
                        fontSize = 14.sp, lineHeight = 21.sp,
                    )
                }
            }
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("访问第三方服务", fontSize = 13.sp, color = secondaryText)
                    Text(
                        "浏览、搜索、查看图片或下载源码时，应用直接向 GitHub 及其内容分发服务请求数据。查询可能包含搜索词、作者名、仓库名或文件路径。涨星榜会向 ClickHouse 的公开服务查询统计。开启「自动缓存最新内容」时，应用会在后台定时向 GitHub 刷新发现、最新与热榜数据。服务提供方可收到 IP 地址等网络信息。",
                        fontSize = 14.sp, lineHeight = 21.sp,
                    )
                    LinkLine("GitHub 隐私声明") {
                        openWeb("https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement")
                    }
                    LinkLine("ClickHouse 隐私政策") { openWeb("https://clickhouse.com/legal/privacy-policy") }
                }
            }
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("GitHub 登录与公开操作", fontSize = 13.sp, color = secondaryText)
                    Text(
                        "登录可选。个人访问和续期凭据保存在此设备的加密存储中。连接后会同步关注，并可查看 Star。确认标星或回复后，相关内容会发送到 GitHub 并可能公开。断开连接可移除本机凭据和同步的作者。",
                        fontSize = 14.sp, lineHeight = 21.sp,
                    )
                    LinkLine("在 GitHub 撤销授权") { openWeb("https://github.com/settings/applications") }
                }
            }
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("离线翻译", fontSize = 13.sp, color = secondaryText)
                    Text(
                        "应用内置 foxlet-translate 离线翻译引擎（Bergamot/Marian）与 Mozilla Firefox Translations 的英→中模型。模型随应用安装在本机，翻译全程在你的设备上完成，任何文本都不会发送到翻译服务器，也不依赖网络。",
                        fontSize = 14.sp, lineHeight = 21.sp,
                    )
                }
            }
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("关于本应用", fontSize = 13.sp, color = secondaryText)
                    Text(
                        "GitBook 无自建账号服务，不接入广告或跨应用追踪。请求次数统计只保存在本机内存中。",
                        fontSize = 14.sp, lineHeight = 21.sp,
                    )
                    LinkLine("GitHub：298582245") { openWeb("https://github.com/298582245") }
                    LinkLine("本项目源码：298582245/gitbook") { openWeb("https://github.com/298582245/gitbook") }
                    LinkLine("上游开源项目：zhulin025/GitBook") { openWeb("https://github.com/zhulin025/GitBook") }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(paper),
    ) { content() }
}

@Composable
private fun SettingsRow(
    name: String,
    arrow: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
    ) {
        Text(
            name, fontSize = 15.sp,
            color = if (destructive) pop else ink,
        )
        Spacer(Modifier.weight(1f))
        if (arrow) Text("›", fontSize = 18.sp, color = Color.Black.copy(alpha = 0.25f))
    }
}

@Composable
private fun ReportRow(label: String, value: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp),
    ) {
        Text(label, fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Text(value, fontSize = 14.sp, color = secondaryText)
    }
}

@Composable
private fun StatLine(label: String, value: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(label, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        Text("$value", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun LinkLine(label: String, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 14.sp, color = pop,
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** 调色盘滑杆：渐变轨道 + 拖动圆钮（轨道色透明由渐变底衬显示）。 */
@Composable
private fun PaletteSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    track: Brush,
    onChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, fontSize = 12.sp, color = secondaryText)
        Box(Modifier.fillMaxWidth().height(26.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(track),
            )
            Slider(
                value = value,
                onValueChange = onChange,
                valueRange = range,
                colors = SliderDefaults.colors(
                    thumbColor = ink,
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun formatBytes(count: Int): String = when {
    count >= 1_000_000 -> String.format(java.util.Locale.US, "%.1f MB", count / 1_000_000.0)
    count >= 1_000 -> String.format(java.util.Locale.US, "%.0f KB", count / 1_000.0)
    count > 0 -> "$count B"
    else -> "0 KB"
}
