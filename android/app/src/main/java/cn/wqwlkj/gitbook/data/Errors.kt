package cn.wqwlkj.gitbook.data

import java.io.IOException
import java.util.concurrent.CancellationException

/** 用户可读的业务错误，对应 Swift 的 ServiceError。 */
class ServiceError(text: String, val temporary: Boolean = false) : Exception(text)

val Throwable.userMessage: String
    get() = when (this) {
        is ServiceError -> message ?: ""
        is kotlinx.serialization.SerializationException -> "暂时无法读取返回的数据，请稍后重试。"
        is IOException -> "网络连接失败，请稍后再试。"
        else -> message ?: toString()
    }

/** 登录轮询时判断是否为可自动重试的临时故障，对应 Swift 的 temporaryLoginFailure。 */
val Throwable.temporaryLoginFailure: Boolean
    get() = when (this) {
        is ServiceError -> temporary
        is CancellationException -> true
        is IOException -> true
        else -> false
    }
