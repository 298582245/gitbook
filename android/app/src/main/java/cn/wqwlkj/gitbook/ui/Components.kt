package cn.wqwlkj.gitbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import cn.wqwlkj.gitbook.data.Project
import cn.wqwlkj.gitbook.data.stars

/** 项目封面，对应 Swift 的 Cover（不含各项目专属定制封面，后续补）。 */
@Composable
fun Cover(project: Project, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().aspectRatio(project.ratio.toFloat())) {
        val primary = project.story?.images?.firstOrNull()
        if (project.story != null && primary != null) {
            Picture(primary, Modifier.fillMaxSize())
        } else {
            Fallback(project)
        }
    }
}

@Composable
private fun Fallback(project: Project) {
    val tone = cardTones[project.seed % cardTones.size]
    val tone2 = cardTones[(project.seed + 3) % cardTones.size]
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        listOf(
                            paper.copy(alpha = 1f),
                            tone.copy(alpha = 0.18f),
                            tone2.copy(alpha = 0.30f),
                        )
                    )
                )
        ) {
            Avatar(project, w * 0.32f)
            Spacer(Modifier.height(11.dp))
            Text(
                text = project.name,
                fontSize = (w.value * 0.135).sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
            )
        }
    }
}

/** 项目卡片，对应 Swift 的 ProjectCard（喜欢/收藏按钮在详情页底栏）。 */
@Composable
fun ProjectCard(project: Project, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(paper)
            .clickable(onClick = onClick)
    ) {
        Box {
            Cover(project)
            project.stargazersCount?.let { stars ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.46f))
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text("★", fontSize = 9.sp, color = Color.White)
                    Text(stars.stars, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
        Text(
            text = project.title,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 20.sp,
            maxLines = 2,
            modifier = Modifier.padding(horizontal = 10.dp).padding(top = 8.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(start = 10.dp, end = 3.dp, top = 6.dp, bottom = 5.dp)
                .fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.weight(1f)
            ) {
                Avatar(project, 19.dp)
                Text(
                    text = project.author,
                    fontSize = 12.sp,
                    color = secondaryText,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 12 个一组按估高分配双列，与 Swift 的 Waterfall 分组逻辑一致：追加新页不重排旧组。 */
@Composable
fun WaterfallGroup(group: List<Project>, onOpen: (Project) -> Unit) {
    val (left, right) = remember(group) { splitColumns(group) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.weight(1f)
        ) { left.forEach { ProjectCard(it, onClick = { onOpen(it) }) } }
        Column(
            verticalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.weight(1f)
        ) { right.forEach { ProjectCard(it, onClick = { onOpen(it) }) } }
    }
}

private fun splitColumns(items: List<Project>): Pair<List<Project>, List<Project>> {
    val left = mutableListOf<Project>()
    val right = mutableListOf<Project>()
    var delta = 0.0
    for (p in items) {
        val estimatedHeight = 1 / p.ratio + if (p.title.length > 10) 0.48 else 0.38
        if (delta <= 0) {
            left.add(p)
            delta += estimatedHeight
        } else {
            right.add(p)
            delta -= estimatedHeight
        }
    }
    return left to right
}

/** 错误提示 + 重试，对应 Swift 的 ErrorLine。 */
@Composable
fun ErrorLine(message: String, retry: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = retry)
            .padding(16.dp)
    ) {
        Text(message, color = secondaryText, textAlign = TextAlign.Center, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text("重试", color = pop, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

/** 列表尾部加载状态，对应 Swift 的 Pager。 */
@Composable
fun PagerFooter(
    loading: Boolean,
    error: String?,
    more: Boolean,
    hasItems: Boolean,
    onRetry: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
    ) {
        when {
            error != null -> ErrorLine(error, onRetry)
            loading -> CircularProgressIndicator(strokeWidth = 2.dp)
            more -> Text("加载更多项目", color = secondaryText, fontSize = 12.sp)
            hasItems -> Text("已经到底了", color = secondaryText, fontSize = 12.sp)
        }
    }
}
