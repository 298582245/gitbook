package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * iOS PageBar 的还原：左侧「≡」菜单（兴趣频道/我的关注/私密笔记/浏览记录/设置），
 * 中间标题，右侧搜索。四个底部页签（首页/热榜/收藏/我的）共用。
 */
@Composable
fun PageBarShell(center: @Composable () -> Unit, onPush: (Route) -> Unit) {
    var menuOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().height(46.dp).background(paper).padding(horizontal = 6.dp)) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .size(38.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .clickable { menuOpen = true },
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.Icon(
                Icons.Filled.Menu, "菜单",
                tint = ink, modifier = Modifier.size(21.dp),
            )
            androidx.compose.material3.DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = paper,
            ) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { androidx.compose.material3.Text("兴趣频道") },
                    onClick = { menuOpen = false; onPush(Route.Channels) },
                )
                androidx.compose.material3.DropdownMenuItem(
                    text = { androidx.compose.material3.Text("我的关注") },
                    onClick = { menuOpen = false; onPush(Route.FollowingList) },
                )
                androidx.compose.material3.DropdownMenuItem(
                    text = { androidx.compose.material3.Text("浏览记录") },
                    onClick = { menuOpen = false; onPush(Route.Collection("history")) },
                )
                androidx.compose.material3.DropdownMenuItem(
                    text = { androidx.compose.material3.Text("设置") },
                    onClick = { menuOpen = false; onPush(Route.Preferences) },
                )
            }
        }
        Box(Modifier.align(Alignment.Center)) { center() }
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .size(38.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .clickable { SearchSession.reset(); onPush(Route.Search("")) },
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.Icon(
                Icons.Filled.Search, "搜索",
                tint = ink, modifier = Modifier.size(21.dp),
            )
        }
    }
}

/** 左滑行：滑出右侧操作按钮（不直接执行），点按钮弹二次确认，确认后才删除。
 *  open/onToggle 由列表提升：同一时刻列表里只有一行保持展开，打开新行时旧行自动收回。 */
@Composable
fun SwipeRow(
    label: String,
    confirmTitle: String,
    open: Boolean,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    val currentDelete by androidx.compose.runtime.rememberUpdatedState(onDelete)
    val currentToggle by androidx.compose.runtime.rememberUpdatedState(onToggle)
    var confirming by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val maxOffset = with(androidx.compose.ui.platform.LocalDensity.current) { 88.dp.toPx() }
    // 位置同步更新（手势回调主线程直接改状态），彻底消除快滑时「松手判定滞后」导致的残留展开
    var pos by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var settleJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val spring = androidx.compose.animation.core.spring<Float>(
        dampingRatio = 0.85f, stiffness = 380f,
    )

    // open 状态变化（含其他行展开导致本行收回）直接归位，不播动画
    androidx.compose.runtime.LaunchedEffect(open) {
        settleJob?.cancel()
        pos = if (open) -maxOffset else 0f
    }

    Box(Modifier.fillMaxWidth()) {
        // 背景层：右侧红色操作按钮
        Row(
            Modifier.matchParentSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Box(
                Modifier
                    .width(88.dp)
                    .fillMaxHeight()
                    .background(pop)
                    .clickable { confirming = true },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        // 前景层：内容随手势平移，滑过一半松手吸附到展开位
        Box(
            Modifier
                .offset { IntOffset(pos.roundToInt(), 0) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { settleJob?.cancel() },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            pos = (pos + amount).coerceIn(-maxOffset, 0f)
                        },
                        onDragEnd = {
                            val openNow = pos <= -maxOffset / 2
                            val target = if (openNow) -maxOffset else 0f
                            settleJob = scope.launch {
                                androidx.compose.animation.core.animate(
                                    initialValue = pos,
                                    targetValue = target,
                                    animationSpec = spring,
                                ) { value, _ -> pos = value }
                                currentToggle(openNow)
                            }
                        },
                    )
                },
        ) { content() }
    }

    if (confirming) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(confirmTitle) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirming = false
                    currentDelete()
                }) { Text(if (label == "取消关注") "取消关注" else "删除", color = pop) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirming = false }) { Text("取消") }
            },
        )
    }
}

/** 页面顶栏：左侧可选返回键 + 居中标题 + 右侧可选操作。 */
@Composable
fun TitleBar(title: String, onBack: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    Box(
        Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (onBack != null) Box(Modifier.align(Alignment.CenterStart)) { BackButton(onBack) }
        if (trailing != null) Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}

/** 返回键：圆形浅底 + 左向箭头。 */
@Composable
fun BackButton(onBack: () -> Unit) {
    Box(
        Modifier
            .padding(start = 4.dp)
            .size(34.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(Color.Black.copy(alpha = 0.05f))
            .clickable(onClick = onBack),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            "返回",
            tint = ink,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 关注按钮，对应 Profile.swift 的 FollowButton。 */
@Composable
fun FollowChip(project: cn.wqwlkj.gitbook.data.Project, data: cn.wqwlkj.gitbook.data.LibraryData, onTodo: (String) -> Unit) {
    if (data.followsOnGitHub(project.author)) {
        Text(
            "GitHub 已关注", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = secondaryText,
            modifier = Modifier
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                .background(mist)
                .clickable { onTodo("在浏览器管理关注") }
                .padding(horizontal = 10.dp, vertical = 10.dp),
        )
    } else {
        val active = data.follows(project)
        Text(
            when {
                active -> "本机已关注"
                data.account == null -> "关注作者"
                else -> "本机关注"
            },
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = if (active) secondaryText else pop,
            modifier = Modifier
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                .clickable { cn.wqwlkj.gitbook.data.Library.shared.follow(project) }
                .padding(horizontal = 12.dp)
                .padding(vertical = 10.dp),
        )
    }
}

/** 账号徽标：无账号用首字母占位。 */
@Composable
fun AccountBadge(account: cn.wqwlkj.gitbook.data.Account?, size: androidx.compose.ui.unit.Dp) {
    if (account != null) {
        Box(
            Modifier
                .size(size)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape((size.value * 0.3f).dp))
        ) {
            Picture(account.avatar, Modifier.fillMaxSize(), limit = 200)
        }
    } else {
        Box(
            Modifier
                .size(size)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape((size.value * 0.3f).dp))
                .background(mist),
            contentAlignment = Alignment.Center,
        ) {
            Text("G", fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold, color = secondaryText)
        }
    }
}

/** iOS 风格分段选择器，对应 Design.swift 的 Segment。 */
@Composable
fun SegmentRow(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier
            .padding(horizontal = 15.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(Color(0xFF767680).copy(alpha = 0.12f))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { option ->
            val active = option == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (active) paper else Color.Transparent)
                    .clickable { onSelect(option) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) ink else secondaryText,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 文字式切换：大胶囊分段条，选中加大加粗品牌红；两端选中带圆角，中间仅微圆角。 */
@Composable
fun TextSegmentRow(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(
        Modifier
            .padding(horizontal = 15.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(Color(0xFF767680).copy(alpha = 0.12f))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val lastIndex = options.lastIndex
        options.forEachIndexed { index, option ->
            val active = option == selected
            val edge = index == 0 || index == lastIndex
            val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(if (edge) 7.dp else 3.dp))
                    .background(if (active) paper else Color.Transparent)
                    .clickable(interactionSource = interaction, indication = null) {
                        if (!active) onSelect(option)
                    }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option,
                    fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) pop else secondaryText,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 空状态占位，对应 ContentUnavailableView。 */
@Composable
fun EmptyState(
    title: String,
    description: String,
    icon: ImageVector? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(top = 95.dp, start = 30.dp, end = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = secondaryText, modifier = Modifier.height(44.dp))
        Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = ink)
        Text(description, fontSize = 13.sp, color = secondaryText, lineHeight = 19.sp)
        if (action != null) action()
    }
}

/**
 * 统一的下拉刷新容器：品牌红指示器、保证进入旋转动画、超过 5 秒自动收起。
 * onRefresh 为挂起函数；超时会取消它（网络层自行放弃连接），圈圈一定会消失。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RefreshBox(
    onRefresh: suspend () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    var refreshing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val state = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            scope.launch {
                refreshing = true
                try {
                    kotlinx.coroutines.withTimeoutOrNull(5000) { onRefresh() }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // 5 秒超时或页面销毁：放弃本次刷新，圈圈照常收起
                } finally {
                    kotlinx.coroutines.delay(150)
                    refreshing = false
                }
            }
        },
        state = state,
        modifier = modifier,
        indicator = {
            androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = refreshing,
                // 自定义 indicator 不会自动居中，必须显式对齐顶部中央
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = androidx.compose.ui.graphics.Color.White,
                color = pop,
            )
        },
        content = content,
    )
}

/**
 * 「译」按钮，对齐官方安卓版：API 33+ 用系统设备端翻译并弹窗展示译文，
 * 低版本把文本交给系统里注册 PROCESS_TEXT 的翻译工具（弹系统选择框）。
 */
/** 关注铃铛：仓库（number=0）或议题（number>0）通知开关，红色=已关注。 */
@Composable
fun WatchBell(repoFull: String, number: Int = 0, title: String = "", known: Int = 0) {    val context = androidx.compose.ui.platform.LocalContext.current
    var watching by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(repoFull, number) {
        watching = cn.wqwlkj.gitbook.data.WatchStore.has(repoFull, number)
    }
    val permission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    androidx.compose.material3.Icon(
        if (watching) Icons.Filled.Notifications
        else Icons.Filled.NotificationsNone,
        "通知关注",
        tint = if (watching) pop else ink,
        modifier = Modifier
            .size(44.dp)
            .padding(11.dp)
            .clickable {
                if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(
                        context, android.Manifest.permission.POST_NOTIFICATIONS,
                    ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                watching = cn.wqwlkj.gitbook.data.WatchStore.toggle(repoFull, number, title, known)
                if (number > 0) cn.wqwlkj.gitbook.data.WatchWorker.ensure(context)
                android.widget.Toast.makeText(
                    context,
                    if (watching) "已开启通知，有新动态会提醒你" else "已关闭通知",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            },
    )
}

@Composable
fun TranslateAction(getText: () -> String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val data by cn.wqwlkj.gitbook.data.Library.shared.data.collectAsState()
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    // 当前页面文本：每次组合成功后同步一次（自动翻译要用最新内容）
    var text by remember { mutableStateOf("") }
    androidx.compose.runtime.SideEffect { text = getText() }

    fun run() {
        val body = text
        if (body.isBlank() || busy) return
        if (!cn.wqwlkj.gitbook.data.Translation.needsTranslate(body)) {
            android.widget.Toast.makeText(context, "内容已经是中文", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        failed = false
        scope.launch {
            val translated = cn.wqwlkj.gitbook.data.Translation.translate(body)
            busy = false
            if (translated != null) {
                result = translated
            } else {
                failed = true
                android.widget.Toast.makeText(
                    context,
                    "翻译失败：" + (cn.wqwlkj.gitbook.data.Translation.lastError ?: "未知原因"),
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    // 自动翻译：设置开启且内容是外语时，进入页面自动翻一次
    androidx.compose.runtime.LaunchedEffect(text, data.autoTranslate) {
        if (data.autoTranslate && !busy && result == null && failed == false &&
            cn.wqwlkj.gitbook.data.Translation.needsTranslate(text)
        ) run()
    }

    Text(
        if (busy) "译…" else if (failed) "译!" else "译",
        fontSize = 14.sp,
        color = when {
            busy || failed -> secondaryText
            else -> pop
        },
        modifier = Modifier
            .clickable(enabled = !busy) { run() }
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )

    result?.let { translated ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("译文") },
            text = {
                Text(
                    translated,
                    fontSize = 14.sp, lineHeight = 21.sp,
                    modifier = Modifier
                        .heightIn(max = 430.dp)
                        .verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { result = null }) { Text("关闭") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(
                        android.content.ClipData.newPlainText("translation", translated)
                    )
                    android.widget.Toast.makeText(context, "已复制", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("复制") }
            },
        )
    }
}
