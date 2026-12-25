package cn.wqwlkj.gitbook.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 极简 HTTP 层，替代 URLSession + NoRedirects 委托。 */
object Http {
    class Request(
        val url: String,
        val method: String = "GET",
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray? = null,
        val connectTimeout: Int = 16_000,
        val readTimeout: Int = 36_000,
    )

    class Wire(val data: ByteArray, val code: Int, val headers: Map<String, String>)

    suspend fun send(request: Request): Wire = withContext(Dispatchers.IO) {
        val connection = (URL(request.url).openConnection() as HttpURLConnection).apply {
            requestMethod = request.method
            instanceFollowRedirects = false // 对应 iOS 的 NoRedirects
            connectTimeout = request.connectTimeout
            readTimeout = request.readTimeout
            for ((key, value) in request.headers) setRequestProperty(key, value)
        }
        try {
            request.body?.let { body ->
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..399) connection.inputStream else connection.errorStream
            val data = stream?.use { it.readBytes() } ?: ByteArray(0)
            val headers = connection.headerFields.entries
                .filter { it.key != null }
                .associate { it.key.lowercase() to it.value.joinToString(", ") }
            Wire(data, code, headers)
        } catch (error: IOException) {
            throw error
        } finally {
            connection.disconnect()
        }
    }
}
