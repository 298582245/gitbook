package cn.wqwlkj.gitbook.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import cn.wqwlkj.gitbook.data.Project

/** 图片视图，对应 Swift 的 Picture：加载中/失败为空，由外层控制占位。 */
@Composable
fun Picture(
    source: String?,
    modifier: Modifier = Modifier,
    fit: Boolean = false,
    limit: Int = 760,
) {
    var bitmap by remember(source) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(source) {
        bitmap = source?.let { runCatching { Thumbnails.load(it, limit) }.getOrNull() }
    }
    Box(modifier) {
        bitmap?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 作者头像：精选项目用随包图标，其余用 GitHub 头像，底色配首字母。 */
@Composable
fun Avatar(project: Project, size: Dp) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(mist)
    ) {
        Text(
            text = project.author.take(1).uppercase(),
            fontSize = (size.value * 0.52).sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.Center),
        )
        val source = if (project.story != null) "a-${project.name}.png" else project.avatar
        Picture(source, Modifier.fillMaxSize(), limit = 128)
    }
}
