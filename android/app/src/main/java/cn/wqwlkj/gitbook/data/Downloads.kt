package cn.wqwlkj.gitbook.data

import android.content.ContentValues
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 保存文件到系统下载目录（MediaStore.Downloads，API 29+；低版本写应用外部目录）。 */
object Downloads {

    /**
     * MIME 必须与扩展名一致：MediaStore 插入时会校验两者，不匹配就按 MIME 自动补/改扩展名
     * （此前把 md/json/py 等都报成 text/plain，导致下载出来全变成 .txt）。
     * 用系统 MimeTypeMap 精确映射；映射不到（md/kt/vue/LICENSE 等无扩展名文件）一律
     * application/octet-stream，MediaStore 对它不会改名，文件名保持原样。
     */
    fun mime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return "application/octet-stream"
        // ts 会被系统映射成视频格式（MPEG 传输流），保持原样不认
        if (ext == "ts") return "application/octet-stream"
        return android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    /** 保存成功返回展示名；失败返回 null。subdir 按项目名建目录，避免不同仓库同名文件混在一起。 */
    fun save(bytes: ByteArray, name: String, mime: String, subdir: String? = null): String? = runCatching {
        val relative = DIRECTORY + (subdir?.let { "/$it" } ?: "")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = App.context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
        } else {
            val target = unique(File(legacyDir(subdir), name))
            target.writeBytes(bytes)
            MediaScannerConnection.scanFile(App.context, arrayOf(target.absolutePath), arrayOf(mime), null)
        }
        name
    }.getOrNull()

    /**
     * 流式下载到系统下载目录（不整包驻留内存，支持大文件），onProgress(read, total, speed)。
     * total 为 -1 表示服务端未给 Content-Length。失败返回 false。
     */
    fun stream(
        request: Http.Request,
        subdir: String,
        name: String,
        mime: String,
        onProgress: (Long, Long, Long) -> Unit,
    ): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = App.context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$DIRECTORY/$subdir")
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            var ok = false
            try {
                resolver.openOutputStream(uri)?.use { out -> ok = pump(request, out, onProgress) }
                if (!ok) resolver.delete(uri, null, null)
            } catch (error: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw error
            }
            ok
        } else {
            val target = unique(File(legacyDir(subdir), name))
            val ok = target.outputStream().use { out -> pump(request, out, onProgress) }
            if (ok) MediaScannerConnection.scanFile(App.context, arrayOf(target.absolutePath), arrayOf(mime), null)
            ok
        }
    }.getOrDefault(false)

    private val DIRECTORY = Environment.DIRECTORY_DOWNLOADS + "/GitBook"

    /**
     * 打开 Downloads/GitBook/<subdir> 所在目录：用 SAF 目录 URI 发 ACTION_VIEW，弹系统选择器让用户挑文件管理器
     * （系统文件管理、支持目录 URI 的 MT/NP 等）。没有可用应用返回 false。
     *
     * 直接起 chooser 不做 resolveActivity 预检：预检受包可见性/应用列表权限限制，
     * 会被误判为「没有可用的文件管理器」（明明系统「文件」应用就支持）；
     * chooser 由系统进程查询目标，不受调用方可见性影响。
     */
    fun openFolder(context: android.content.Context, subdir: String): Boolean = runCatching {
        val rel = "Download/GitBook" + if (subdir.isBlank()) "" else "/$subdir"
        val uri = android.provider.DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:$rel",
        )
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "vnd.android.document/directory")
            // 绝不能加 FLAG_GRANT_READ_URI_PERMISSION：这个 externalstorage 文档 URI 属于系统 DocumentsProvider，
            // 本 App 自己都没有它的访问权限（targetSdk 35 无全盘存储权限），带 grant 启动时系统校验
            // 「UID does not have permission to content://...」直接抛 SecurityException。
            // 目标文件管理器（系统「文件」有 MANAGE_DOCUMENTS）自己就能访问该目录，无需我们授权。
        }
        val chooser = android.content.Intent.createChooser(intent, "打开所在目录")
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        true
    }.onFailure {
        android.util.Log.w("GitBook", "openFolder failed", it)
    }.getOrDefault(false)

    private fun legacyDir(subdir: String?): File {
        val dir = File(File(App.context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "GitBook"), subdir ?: "")
        dir.mkdirs()
        return dir
    }

    /** 把响应体拷进输出流，边读边回报进度（节流到约 400ms 一次）。HTTP 非 2xx 抛错。 */
    private fun pump(request: Http.Request, out: OutputStream, onProgress: (Long, Long, Long) -> Unit): Boolean {
        val connection = (URL(request.url).openConnection() as HttpURLConnection).apply {
            requestMethod = request.method
            instanceFollowRedirects = true
            connectTimeout = 16_000
            readTimeout = 60_000
            for ((key, value) in request.headers) setRequestProperty(key, value)
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw ServiceError("下载失败（$code）。")
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: -1L
            var read = 0L
            var lastEmit = System.currentTimeMillis()
            var lastBytes = 0L
            var lastTime = lastEmit
            val buffer = ByteArray(64 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    out.write(buffer, 0, n)
                    read += n
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 400) {
                        val dt = now - lastTime
                        if (dt > 0) onProgress(read, total, (read - lastBytes) * 1000 / dt)
                        lastBytes = read
                        lastTime = now
                        lastEmit = now
                    }
                }
            }
            out.flush()
            onProgress(read, if (total < 0) read else total, 0)
            return true
        } finally {
            connection.disconnect()
        }
    }

    /** 同名文件自动追加序号（下载目录不允许同名覆盖插入）。 */
    private fun unique(file: File): File {
        if (!file.exists()) return file
        val base = file.nameWithoutExtension
        val ext = file.extension
        var index = 1
        while (true) {
            val candidate = File(file.parentFile, "$base($index).$ext")
            if (!candidate.exists()) return candidate
            index += 1
        }
    }
}
