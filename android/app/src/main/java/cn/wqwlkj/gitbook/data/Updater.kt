package cn.wqwlkj.gitbook.data

import android.content.Context
import android.net.Uri
import android.provider.MediaStore

/** 在线更新：检查本仓库最新 Release，下载 APK 到下载目录后触发系统安装。 */
object Updater {
    const val REPO = "298582245/gitbook"
    const val APK_SUBDIR = "GitBook"
    /** Release 下载页（检查失败或无 APK 附件时引导用户在浏览器打开）。 */
    const val RELEASES_PAGE = "https://github.com/298582245/gitbook/releases/latest"

    /** 当前版本名（versionName），从 PackageManager 读取。 */
    fun currentVersion(): String = runCatching {
        App.context.packageManager
            .getPackageInfo(App.context.packageName, 0).versionName ?: "0.0.0"
    }.getOrDefault("0.0.0")

    /** 当前版本号（versionCode），与 update.json 的 minVersionCode 比较。 */
    fun currentVersionCode(): Int = runCatching {
        val info = App.context.packageManager.getPackageInfo(App.context.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt()
        else @Suppress("DEPRECATION") info.versionCode
    }.getOrDefault(0)

    /** tag（v0.2.0 / 0.2.0）是否比当前版本新（逐段数值比较）。 */
    fun isNewer(tag: String, current: String = currentVersion()): Boolean {
        fun parts(s: String) = s.trim().removePrefix("v").removePrefix("V")
            .split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(tag)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /**
     * 拉取最新 Release；检查更新必须绕过响应缓存，否则可能拿到旧版本信息。
     * 用短超时（连接 6 秒、读取 10 秒），网络不通时尽快失败，不把检查更新拖很久。
     */
    suspend fun latest(): Result<Release> = runCatching {
        val saved = FetchPolicy.mode
        FetchPolicy.mode = FetchPolicy.Mode.MANUAL
        try {
            GitHub.shared.get<Release>(
                "repos/$REPO/releases/latest",
                connectTimeout = 6_000, readTimeout = 10_000,
            )
        } finally {
            FetchPolicy.mode = saved
        }
    }

    fun apkAsset(release: Release): Release.Asset? =
        release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
            .maxByOrNull { it.size }

    /** 加入下载中心（与单文件下载同一套进度/历史机制）。 */
    fun download(asset: Release.Asset) {
        DownloadCenter.asset(REPO, APK_SUBDIR, asset.url, asset.name)
    }

    /**
     * 下载完成后按文件名查询 MediaStore Downloads 的 content URI。
     * 兼容两种落盘路径：Download/GitBook/（旧版）与 Download/GitBook/GitBook/（下载中心按项目名再建一层）。
     */
    fun downloadedApkUri(name: String): Uri? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        val resolver = App.context.contentResolver
        val base = android.os.Environment.DIRECTORY_DOWNLOADS + "/GitBook"
        val relatives = listOf("$base/$APK_SUBDIR/", "$base/")
        for (relative in relatives) {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf("$name%", relative),
                "${MediaStore.MediaColumns._ID} DESC",
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    return Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString())
                }
            }
        }
        return null
    }

    /** 触发系统安装器；未授予「安装未知应用」时先带去授权页并返回 false。 */
    fun install(context: Context, uri: Uri): Boolean = runCatching {
        // Android 8+：用 canRequestPackageInstalls() 直接查 AppOps 开关状态。
        // checkSelfPermission 对 REQUEST_INSTALL_PACKAGES 这类 AppOp 权限在 MIUI 上不可靠（授权后仍返回未授予）。
        if (android.os.Build.VERSION.SDK_INT >= 26 &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:${App.context.packageName}"))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return@runCatching false
        }
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK,
            )
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
