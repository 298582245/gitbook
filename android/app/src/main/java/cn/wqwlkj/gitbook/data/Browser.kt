package cn.wqwlkj.gitbook.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 浏览器选择：登录页与详情页「在浏览器打开」共用。
 * 首次打开弹出选择框并记住；设置页可改回「每次询问」（__ask）或重新选择。
 */
object BrowserOpener {
    class Choice(val name: String, val packageName: String?)

    /** 待处理的选择请求；url 为 null 表示仅重新记住偏好（不打开页面）。 */
    class PickRequest(val url: String?)

    val pickRequest = MutableStateFlow<PickRequest?>(null)

    /** 偏好变更信号：设置页观察它以即时刷新当前选择文案。 */
    val changes = MutableStateFlow(0)

    private val prefs get() = App.context.getSharedPreferences("browser", Context.MODE_PRIVATE)

    /** 已记住的浏览器包名；null = 未设置；"__ask" = 每次询问。 */
    fun preferred(): String? = prefs.getString("pkg", null)

    fun remember(packageName: String?) {
        prefs.edit().putString("pkg", packageName ?: "__ask").apply()
        changes.value += 1
    }

    /** 已安装的可处理 https 的浏览器。 */
    fun browsers(): List<ResolveInfo> {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        return App.context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
    }

    fun label(info: ResolveInfo): String =
        info.loadLabel(App.context.packageManager).toString().ifEmpty { info.activityInfo.packageName }

    fun open(url: String) {
        when (val pkg = preferred()) {
            null, "__ask" -> pickRequest.value = PickRequest(url)
            else -> launch(url, pkg)
        }
    }

    /** 仅修改偏好（设置页入口），不打开页面。 */
    fun requestPick() {
        pickRequest.value = PickRequest(null)
    }

    fun launch(url: String, packageName: String?) {
        val context = App.context
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            if (packageName != null) intent.setPackage(packageName)
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // 记住的浏览器可能已被卸载：退回系统选择器
            askOnce(url)
        }
    }

    /** 本次用系统选择器询问，不改变记住的偏好。 */
    fun askOnce(url: String) {
        try {
            App.context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                    "选择浏览器",
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) { }
    }
}
