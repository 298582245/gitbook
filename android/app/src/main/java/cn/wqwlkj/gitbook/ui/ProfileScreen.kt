package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Library

private data class ProfileRow(val name: String, val key: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val menuRows = listOf(
    ProfileRow("下载", "downloads", Icons.Filled.Download),
    ProfileRow("通知关注", "watches", Icons.Filled.NotificationsActive),
    ProfileRow("通知记录", "notifications", Icons.Filled.Notifications),
    ProfileRow("浏览记录", "history", Icons.Filled.History),
    ProfileRow("关注的作者", "following", Icons.Filled.Person),
)

private val prefRows = listOf(
    ProfileRow("兴趣频道", "channels", Icons.Filled.Tune),
    ProfileRow("账号与数据", "preferences", Icons.Filled.Settings),
)

/** 我的，对应 SwiftUI 的 ProfilePage；子页通过导航栈推入。 */
@Composable
fun ProfileScreen(onPush: (Route) -> Unit, onTodo: (String) -> Unit) {
    val data by Library.shared.data.collectAsState()

    Column(Modifier.fillMaxSize()) {
        TitleBar("我的")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(15.dp)) {
            item {
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(paper).padding(18.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(13.dp),
                        modifier = Modifier.clickable { onPush(Route.Account) },
                    ) {
                        AccountBadge(data.account, 62.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                data.account?.login ?: "连接 GitHub",
                                fontSize = 19.sp, fontWeight = FontWeight.Bold,
                            )
                            Text(
                                if (data.account == null) "同步关注、管理 Star 和参与讨论" else "已连接 GitHub",
                                fontSize = 12.sp, color = secondaryText,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth()) {
                        CountLink("关注", data.following.size, Modifier.weight(1f)) { onPush(Route.FollowingList) }
                        CountLink("喜欢", data.liked.size, Modifier.weight(1f)) { onPush(Route.Collection("likes")) }
                        CountLink("浏览", data.history.size, Modifier.weight(1f)) { onPush(Route.Collection("history")) }
                    }
                }
                Spacer(Modifier.height(15.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(paper)) {
                    menuRows.forEachIndexed { index, row ->
                        MenuRow(row) {
                            when (row.key) {
                                "downloads" -> onPush(Route.Downloads)
                                "notifications" -> onPush(Route.Notifications)
                                "watches" -> onPush(Route.Watches)
                                "following" -> onPush(Route.FollowingList)
                                else -> onPush(Route.Collection(row.key))
                            }
                        }
                        if (index < menuRows.lastIndex)
                            HorizontalDivider(Modifier.padding(start = 54.dp), color = Color.Black.copy(alpha = 0.08f))
                    }
                }
                Spacer(Modifier.height(15.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(paper)) {
                    prefRows.forEachIndexed { index, row ->
                        MenuRow(row) {
                            when (row.key) {
                                "channels" -> onPush(Route.Channels)
                                "preferences" -> onPush(Route.Preferences)
                                else -> onTodo("${row.name}还没做")
                            }
                        }
                        if (index < prefRows.lastIndex)
                            HorizontalDivider(Modifier.padding(start = 54.dp), color = Color.Black.copy(alpha = 0.08f))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "GitBook · 发现开源好项目",
                    fontSize = 12.sp, color = secondaryText,
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.CountLink(
    label: String, number: Int, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Column(
        modifier.clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("$number", fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Text(label, fontSize = 13.sp, color = secondaryText)
    }
}

@Composable
private fun MenuRow(row: ProfileRow, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().height(54.dp).clickable(onClick = onClick).padding(horizontal = 16.dp),
    ) {
        Icon(
            row.icon, row.name,
            tint = pop,
            modifier = Modifier.size(21.dp),
        )
        Text(row.name, fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Text("›", fontSize = 18.sp, color = Color.Black.copy(alpha = 0.25f))
    }
}
