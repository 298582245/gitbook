package cn.wqwlkj.gitbook.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import cn.wqwlkj.gitbook.data.GitHub
import cn.wqwlkj.gitbook.data.GitHubOAuth
import cn.wqwlkj.gitbook.data.GitHubSignIn
import cn.wqwlkj.gitbook.data.Library
import cn.wqwlkj.gitbook.data.userMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** GitHub 账号页：网页 PKCE 登录 + 设备授权 + 断开连接，对应 Swift 的 AccountPage。 */
@Composable
fun AccountScreen(onBack: () -> Unit) {
    val state = GitHubSignIn.shared.state
    val data by Library.shared.data.collectAsState()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var disconnecting by remember { mutableStateOf(false) }
    var disconnectFailure by remember { mutableStateOf<String?>(null) }
    var confirmLogout by remember { mutableStateOf(false) }
    var showDevice by remember { mutableStateOf(false) }
    var copiedTick by remember { mutableStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var openFailure by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val account = data.account

    // 前后台同步给轮询（切后台暂停），离开页面时取消登录流程
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) GitHubSignIn.shared.inBackground = false
            if (event == Lifecycle.Event.ON_STOP) GitHubSignIn.shared.inBackground = true
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            GitHubSignIn.shared.cancel()
        }
    }

    LaunchedEffect(state.challenge?.expiration) {
        while (isActive) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    fun openWeb(url: String) = cn.wqwlkj.gitbook.data.BrowserOpener.open(url)

    fun disconnect() {
        disconnecting = true
        disconnectFailure = null
        scope.launch {
            try {
                GitHub.shared.disconnect()
                Library.shared.edit { it.copy(account = null) }
            } catch (e: Exception) {
                disconnectFailure = e.userMessage
            }
            disconnecting = false
        }
    }

    Column(Modifier.fillMaxSize().background(mist)) {
        TitleBar("GitHub 账号", onBack = onBack)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state.phase) {
                GitHubSignIn.Phase.IDLE -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(76.dp).clip(RoundedCornerShape(22.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Picture(account?.avatarUrl ?: "kitten.png", Modifier.fillMaxSize(), limit = 220)
                        }
                        Text(
                            if (account != null) "@${account.login}" else "连接 GitHub 账号",
                            fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        )
                        if (account != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.CheckCircle, null,
                                    tint = Color(0xFF34C759), modifier = Modifier.size(18.dp),
                                )
                                Text("  账号已连接", fontSize = 14.sp, color = Color(0xFF34C759))
                            }
                        } else {
                            Text("同步关注和 Star，参与项目讨论。", fontSize = 14.sp, color = secondaryText)
                        }
                    }
                    if (disconnecting) {
                        ProgressLine("正在断开连接…")
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(17.dp))
                                    Text("  网页登录", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "推荐", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = pop,
                                    modifier = Modifier
                                        .background(pop.copy(alpha = 0.1f), RoundedCornerShape(50))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "在系统浏览器登录 GitHub，请核对授权应用名称和开发者。确认后自动返回，无需粘贴设备码。",
                                fontSize = 14.sp, lineHeight = 20.sp,
                            )
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    disconnectFailure = null
                                    GitHubSignIn.shared.startWeb(Library.shared)
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                            ) {
                                Text(
                                    if (account == null) "使用 GitHub 登录" else "重新授权 GitHub",
                                    fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showDevice = !showDevice }
                                    .padding(vertical = 10.dp),
                            ) {
                                Icon(Icons.Filled.Key, null, modifier = Modifier.size(16.dp))
                                Text("  设备授权", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.weight(1f))
                                Text("一次性短码", fontSize = 12.sp, color = secondaryText)
                                Icon(
                                    Icons.Filled.ExpandMore, null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            AnimatedVisibility(visible = showDevice) {
                                Column {
                                    Text(
                                        "网页登录遇到问题时，可获取一次性授权码，再复制到 GitHub 设备验证页面。",
                                        fontSize = 12.sp, color = secondaryText,
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedButton(
                                        onClick = {
                                            disconnectFailure = null
                                            GitHubSignIn.shared.start(Library.shared)
                                        },
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier.fillMaxWidth().height(44.dp),
                                    ) { Text("获取一次性授权码", fontSize = 14.sp) }
                                }
                            }
                        }
                        Text(
                            "登录将读取关注列表。标星和回复需要公开仓库读写权限（public_repo），该权限也涵盖其他公开仓库写操作。凭据仅保存在本机加密存储，支持自动续期。",
                            fontSize = 12.sp, color = secondaryText, lineHeight = 17.sp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (account != null) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                TextButton(onClick = { confirmLogout = true }) {
                                    Text("断开 GitHub 连接", color = pop, fontSize = 14.sp)
                                }
                                Text(
                                    "管理 GitHub 已授权的应用",
                                    fontSize = 12.sp, color = secondaryText,
                                    modifier = Modifier.clickable { openWeb("https://github.com/settings/applications") },
                                )
                            }
                        }
                        Text(
                            if (account == null)
                                "不登录也能浏览公开项目，收藏和笔记保存在本机。"
                            else "断开连接会移除本机登录凭据，保留你的收藏和笔记。",
                            fontSize = 12.sp, color = secondaryText, textAlign = TextAlign.Center,
                        )
                    }
                }
                GitHubSignIn.Phase.WEB -> ProgressLine("请在 GitHub 窗口中确认登录…")
                GitHubSignIn.Phase.EXCHANGING -> ProgressLine("正在完成 GitHub 授权…")
                GitHubSignIn.Phase.REQUESTING -> ProgressLine("正在获取 GitHub 授权码…")
                GitHubSignIn.Phase.CODE -> state.challenge?.let { code ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("你的 GitHub 一次性授权码", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(80.dp)
                                .background(mist, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                code.userCode,
                                fontSize = 34.sp, fontWeight = FontWeight.Bold,
                                letterSpacing = 2.sp,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val remaining = ((code.expiration - now) / 1000).coerceAtLeast(0)
                            val minutes = remaining / 60
                            val seconds = remaining % 60
                            Text(
                                "%d:%02d".format(minutes, seconds),
                                fontSize = 14.sp, color = secondaryText,
                            )
                            Text("  后失效", fontSize = 14.sp, color = secondaryText)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {
                                GitHubSignIn.shared.copyCode(andOpen = false)
                                copiedTick += 1
                            }) {
                                Text(
                                    if (state.copied) "已复制" else "复制授权码",
                                    color = if (state.copied) secondaryText else pop, fontSize = 14.sp,
                                )
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFE5E5EA)))
                        Text(
                            if (state.copied)
                                "授权码已复制到本机剪贴板。在 GitHub 的设备验证页面粘贴即可。"
                            else "点下方按钮后，授权码会复制到本机剪贴板。登录 GitHub 后，在设备验证页面粘贴这个码。",
                            fontSize = 14.sp, lineHeight = 19.sp,
                        )
                        Text(
                            "只在 github.com 使用此码，请勿转发给他人。",
                            fontSize = 12.sp, color = secondaryText,
                        )
                    }
                    Button(
                        onClick = { GitHubSignIn.shared.copyCode(andOpen = true) },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                    ) {
                        Text(
                            if (state.opened) "重新复制并打开 GitHub" else "复制并打开 GitHub",
                            fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        if (state.offline)
                            "连接暂时中断，正在自动重试。授权码仍然有效。"
                        else if (state.opened)
                            "正在等待 GitHub 确认，完成后会自动登录。"
                        else "确认授权后，返回 GitBook，登录会自动完成。",
                        fontSize = 12.sp,
                        color = if (state.offline) Color(0xFFFF9500) else secondaryText,
                        textAlign = TextAlign.Center,
                    )
                }
                GitHubSignIn.Phase.VERIFYING -> ProgressLine("GitHub 已授权，正在读取账号…")
                GitHubSignIn.Phase.RETRY_VERIFICATION -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Verified, null,
                            tint = Color(0xFF34C759), modifier = Modifier.size(26.dp),
                        )
                        Text("  GitHub 已授权", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { GitHubSignIn.shared.retryVerification(Library.shared) },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                    ) { Text("重试读取账号", fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                }
                GitHubSignIn.Phase.CONNECTED -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.CheckCircle, null,
                            tint = Color(0xFF34C759), modifier = Modifier.size(26.dp),
                        )
                        Text("  已连接 @${account?.login ?: ""}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            val message = state.message ?: disconnectFailure ?: openFailure
            if (message != null) {
                Text(
                    message,
                    fontSize = 14.sp,
                    color = if (state.phase == GitHubSignIn.Phase.CODE) secondaryText else pop,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (state.phase != GitHubSignIn.Phase.IDLE && state.phase != GitHubSignIn.Phase.CONNECTED) {
                TextButton(onClick = { GitHubSignIn.shared.cancel() }) {
                    Text(
                        if (state.phase == GitHubSignIn.Phase.RETRY_VERIFICATION) "重新开始" else "取消授权",
                        color = secondaryText, fontSize = 14.sp,
                    )
                }
            }
        }
    }

    // 连接成功后短暂展示并自动返回
    LaunchedEffect(state.phase) {
        if (state.phase == GitHubSignIn.Phase.CONNECTED) {
            delay(650)
            onBack()
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("在此设备断开 GitHub 连接？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    disconnect()
                }) { Text("断开连接", color = pop) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun ProgressLine(text: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 52.dp),
    ) {
        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
        Text(text, fontSize = 14.sp, color = secondaryText)
    }
}
