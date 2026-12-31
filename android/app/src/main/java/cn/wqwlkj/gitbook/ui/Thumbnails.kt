package cn.wqwlkj.gitbook.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import android.util.LruCache
import cn.wqwlkj.gitbook.data.App
import cn.wqwlkj.gitbook.data.Http
import cn.wqwlkj.gitbook.data.ResponseCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 缩略图加载器，对应 Swift 的 actor Thumbnails：
 * 内存 LRU + 复用 ResponseCache.images 的 7 天磁盘缓存，本地走 assets/Content。
 */
object Thumbnails {
    private val cache = object : LruCache<String, ImageBitmap>(45_000_000) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.asAndroidBitmap().byteCount
    }

    suspend fun load(source: String, limit: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val week = System.currentTimeMillis() / 604_800_000L
        val key = "$source:$limit:$week"
        cache.get(key)?.let { return@withContext it }

        val data: ByteArray? = if (source.startsWith("https://")) {
            val (bytes, status) = try {
                // 图片多用短超时：连不上尽快走重试，不干等 16s
                ResponseCache.images.load(
                    Http.Request(source, connectTimeout = 8_000, readTimeout = 20_000), ::fetchImage,
                    scope = "image", ttl = 604_800, kind = ResponseCache.Kind.IMAGE,
                )
            } catch (error: Throwable) {
                android.util.Log.w("GitBookImg", "图片加载失败 $source", error)
                throw error
            }
            if (status == 200 && bytes.size < 18_000_000) bytes
            else {
                android.util.Log.w("GitBookImg", "bad response $status size=${bytes.size} $source")
                null
            }
        } else {
            runCatching { App.context.assets.open("Content/$source").use { it.readBytes() } }.getOrNull()
        }

        val bitmap = data?.let { decode(it, limit) } ?: return@withContext null
        val image = bitmap.asImageBitmap()
        cache.put(key, image)
        image
    }

    /** 图片专用 HTTP：跟随重定向（github.com 头像、user-attachments 等直链都是 302），最多 5 跳。 */
    private suspend fun fetchImage(request: Http.Request): Http.Wire {
        var url = request.url
        repeat(5) {
            val step = Http.Request(
                url, request.method, request.headers, request.body,
                request.connectTimeout, request.readTimeout,
            )
            val wire = Http.send(step)
            if (wire.code !in setOf(301, 302, 303, 307, 308)) return wire
            val to = wire.headers["location"] ?: return wire
            url = runCatching { java.net.URL(java.net.URL(url), to).toString() }.getOrNull() ?: return wire
        }
        return Http.send(Http.Request(url, request.method, request.headers, request.body))
    }

    /** 取图片原始字节（跟随重定向），供保存原图用。非 https 或失败返回 null。 */
    suspend fun fetchBytes(source: String): ByteArray? = withContext(Dispatchers.IO) {
        if (!source.startsWith("https://")) return@withContext null
        val wire = fetchImage(Http.Request(source))
        if (wire.code == 200 && wire.data.isNotEmpty()) wire.data else null
    }

    /** 清空内存缩略图（磁盘部分由 ResponseCache.images.clear() 负责），对应 Swift 的 clear()。 */
    fun clear() {
        cache.evictAll()
    }

    private fun decode(data: ByteArray, limit: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        // 对齐 iOS 的 ThumbnailMaxPixelSize：最长边约等于 limit 像素
        var sample = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxDim / (sample * 2) >= limit) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(data, 0, data.size, options)
    }
}
