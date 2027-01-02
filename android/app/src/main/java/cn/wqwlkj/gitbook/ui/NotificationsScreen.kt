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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Issue
import cn.wqwlkj.gitbook.data.NotifyLog
import cn.wqwlkj.gitbook.data.Project
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 通知记录列表滚动位置：进入详情再返回时保持原位置。 */
private object NotifyScroll {
    var index = 0
    var offset = 0
}

/** 通知记录：后台推送过的通知留底列表，未读加粗红点，点击跳转对应仓库/议题并标已读。 */
@Composable
fun NotificationsScreen(onBack: () -> Unit, onPush: (Route) -> Unit) {
    val entries by NotifyLog.entries.collectAsState()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = NotifyScroll.index,
        initialFirstVisibleItemScrollOffset = NotifyScroll.offset,
    )
    DisposableEffect(Unit) {
        onDispose {
            NotifyScroll.index = listState.firstVisibleItemIndex
            NotifyScroll.offset = listState.firstVisibleItemScrollOffset
        }
    }

    Column(Modifier.fillMaxSize().background(paper)) {
        TitleBar("通知记录", onBack = onBack, trailing = {
            Text(
                "全部已读", fontSize = 13.sp, color = pop,
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .clickable { NotifyLog.markAllRead() },
            )
        })
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "还没有通知记录。\n点亮仓库或议题页的通知后，\n新动态会出现在这里。",
                    fontSize = 14.sp, color = secondaryText, lineHeight = 22.sp,
                    modifier = Modifier.padding(horizontal = 32.dp),
                )
            }
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = 20.dp),
            ) {
                items(entries.size) { index ->
                    val entry = entries[index]
                    Column(
                        Modifier.fillMaxWidth().clickable {
                            NotifyLog.markRead(entry.key)
                            val project = Project(fullName = entry.repoFull)
                            val target = when {
                                entry.number > 0 -> Route.Thread(
                                    project,
                                    Issue(
                                        number = entry.number,
                                        comments = 0,
                                        title = entry.title,
                                        body = null,
                                        htmlUrl = "https://github.com/${entry.repoFull}/issues/${entry.number}",
                                    ),
                                )
                                entry.tag.isNotEmpty() -> Route.ReleaseDetail(project, entry.tag)
                                entry.sha.isNotEmpty() -> Route.CommitDetail(project, entry.sha, entry.message)
                                entry.mode.isNotEmpty() -> {
                                    RepoSession.modes[project.id] = entry.mode
                                    Route.Repo(project, entry.mode)
                                }
                                else -> null
                            }
                            // 先垫一层仓库详情页，返回时先回到项目详情，与通知栏跳转保持一致
                            onPush(Route.Detail(project))
                            if (target != null) onPush(target)
                        }.padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!entry.read) {
                                Box(
                                    Modifier.size(7.dp).clip(CircleShape).background(pop),
                                )
                                Spacer(Modifier.width(7.dp))
                            }
                            Text(
                                entry.title,
                                fontSize = 15.sp,
                                fontWeight = if (!entry.read) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(entry.time)),
                                fontSize = 11.sp, color = secondaryText,
                            )
                        }
                        Text(
                            entry.text, fontSize = 13.sp, color = secondaryText,
                            lineHeight = 18.sp, maxLines = 3,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    HorizontalDivider(
                        Modifier.padding(start = 16.dp),
                        color = hairline, thickness = 0.5.dp,
                    )
                }
            }
        }
    }
}
