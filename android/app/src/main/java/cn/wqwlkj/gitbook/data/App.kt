package cn.wqwlkj.gitbook.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 数据层需要的全局 Context，在 MainActivity.onCreate 里初始化。 */
object App {
    lateinit var context: Context

    /** 通知点击带来的跳转目标（可观察），由主壳消费后清空。 */
    var launchTarget: Target? by mutableStateOf(null)

    data class Target(
        val repoFull: String,
        val number: Int,
        val title: String,
        val key: String,
        val sha: String = "",
        val message: String = "",
        val tag: String = "",
        val mode: String = "",
    )
}
