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
            val (bytes, status) = ResponseCache.images.load(
                Http.Request(source), Http::send,
                scope = "image", ttl = 604_800, kind = ResponseCache.Kind.IMAGE,
            )
            if (status == 200 && bytes.size < 18_000_000) bytes else null
        } else {
            runCatching { App.context.assets.open("Content/$source").use { it.readBytes() } }.getOrNull()
        }

        val bitmap = data?.let { decode(it, limit) } ?: return@withContext null
        val image = bitmap.asImageBitmap()
        cache.put(key, image)
        image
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
