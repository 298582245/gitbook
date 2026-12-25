package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Issue
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.WatchStore

/** 通知关注列表：设置过的仓库/议题都在这里，点击跳转，铃铛可取消关注。 */
@Composable
fun WatchListScreen(onBack: () -> Unit, onPush: (Route) -> Unit) {
    val watches by WatchStore.items.collectAsState()
    val context = LocalContext.current

    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar("通知关注", onBack = onBack)
        if (watches.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "还没有设置通知关注。\n在仓库或议题页点亮 🔔，\n新动态就会提醒你。",
                    fontSize = 14.sp, color = secondaryText, lineHeight = 22.sp,
                    modifier = Modifier.padding(horizontal = 30.dp),
                )
            }
        } else {
            val sorted = watches.sortedBy { if (it.kind == "issue") 0 else 1 }
            LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
                items(sorted.size) { index ->
                    val watch = sorted[index]
                    Column(
                        Modifier.fillMaxWidth().clickable {
                            val project = Project(fullName = watch.repoFull)
                            onPush(
                                if (watch.number > 0) Route.Thread(
                                    project,
                                    Issue(
                                        number = watch.number,
                                        comments = 0,
                                        title = watch.title,
                                        body = null,
                                        htmlUrl = "https://github.com/${watch.repoFull}/issues/${watch.number}",
                                    ),
                                ) else Route.Detail(project),
                            )
                        }.padding(horizontal = 17.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (watch.number > 0) watch.title else watch.repoFull.substringAfterLast('/'),
                                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                )
                                Text(
                                    if (watch.number > 0) "${watch.repoFull} #${watch.number}" else watch.repoFull,
                                    fontSize = 12.sp, color = secondaryText,
                                )
                            }
                            Text(
                                if (watch.number > 0) "议题" else "仓库",
                                fontSize = 10.sp, color = secondaryText,
                            )
                            Spacer(Modifier.size(10.dp))
                            Icon(
                                Icons.Filled.Notifications, "关闭通知",
                                tint = pop,
                                modifier = Modifier
                                    .size(44.dp)
                                    .padding(11.dp)
                                    .clickable {
                                        WatchStore.toggle(watch.repoFull, watch.number)
                                        android.widget.Toast.makeText(
                                            context,
                                            if (watch.number > 0) "已关闭该议题的通知" else "已关闭该仓库的通知",
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                            )
                        }
                    }
                    HorizontalDivider(
                        Modifier.padding(start = 17.dp),
                        color = Color.Black.copy(alpha = 0.06f), thickness = 0.5.dp,
                    )
                }
            }
        }
    }
}
