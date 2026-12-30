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
     * 打开已下载的文件（与 QQ「用其他应用打开」同一套路）：
     * 从 MediaStore.Downloads 查到该文件的 content:// URI，配对应文件 MIME 发 ACTION_VIEW 并授权，
     * 弹出系统「打开方式」——系统文件、MT/NP 管理器、浏览器等都会出现，打开后就在文件所在目录。
     * 查不到记录（API<29 或文件已删）时退回按目录打开。失败返回 false。
     */
    fun openFile(context: android.content.Context, subdir: String, name: String): Boolean {
        val uri = fileUri(subdir, name) ?: return openFolder(context, subdir)
        return runCatching {
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime(name))
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = android.content.Intent.createChooser(intent, "选择打开方式")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
            true
        }.onFailure {
            android.util.Log.w("GitBook", "openFile failed", it)
        }.getOrDefault(false)
    }

    /** 在 MediaStore 下载库中按「相对路径 + 显示名」找已下载文件的 URI。 */
    private fun fileUri(subdir: String, name: String): android.net.Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = App.context.contentResolver
        val rel = "$DIRECTORY/".let { if (subdir.isBlank()) it else "$it$subdir/" }
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        return runCatching {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection,
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(name, rel), null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                android.content.ContentUris.withAppendedId(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(0),
                )
            }
        }.getOrNull()
    }

    /**
     * 按目录打开 Downloads/GitBook/<subdir>：SAF 目录 URI 发 ACTION_VIEW，只有系统「文件」等
     * 声明了目录 MIME 的应用会响应（MT/NP 不支持目录 MIME，所以需走 openFile）。
     *
     * 不做 resolveActivity 预检（受应用列表权限限制会误判）；也绝不能加 FLAG_GRANT_READ_URI_PERMISSION：
     * externalstorage 文档 URI 本 App 无访问权限，带 grant 启动时系统校验直接抛 SecurityException。
     */
    private fun openFolder(context: android.content.Context, subdir: String): Boolean = runCatching {
        val rel = "Download/GitBook" + if (subdir.isBlank()) "" else "/$subdir"
        val uri = android.provider.DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:$rel",
        )
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "vnd.android.document/directory")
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
