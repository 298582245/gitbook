package cn.wqwlkj.gitbook.data

import android.net.Uri
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * GitHub OAuth，对应 Swift 的 GitHubOAuth：网页 PKCE 登录、设备码登录与 token 刷新。
 * 网页授权在 Android 上由 Custom Tabs 打开、deep link 回调（登录 UI 属后续步骤）。
 */
class GitHubOAuth(
    val clientSecret: String? = null,
    val clientID: String = "",
) {
    /** 可注入以便测试，对应 Swift 的 send 闭包。 */
    var send: suspend (Http.Request) -> ByteArray = { request ->
        val wire = Http.send(request)
        val status = wire.code
        if (status != 200 && status != 400) {
            throw ServiceError(
                "GitHub 暂时无法处理授权（$status）。",
                temporary = status >= 500 || status == 408 || status == 429
            )
        }
        wire.data
    }

    var wait: suspend (Int) -> Unit = { seconds -> delay(seconds * 1000L) }

    class WebSession internal constructor(clientID: String) {
        val state: String = random()
        val verifier: String = random()
        val expires: Long = System.currentTimeMillis() + 600_000
        val url: String

        init {
            val challenge = b64url(java.security.MessageDigest.getInstance("SHA-256")
                .digest(verifier.toByteArray(Charsets.UTF_8)))
            fun param(value: String) = java.net.URLEncoder.encode(value, "UTF-8")
            url = "https://github.com/login/oauth/authorize" +
                "?client_id=${param(clientID)}" +
                "&redirect_uri=${param(GitHubOAuth.CALLBACK)}" +
                "&scope=${param(GitHubOAuth.SCOPES)}" +
                "&state=${param(state)}" +
                "&code_challenge=${param(challenge)}" +
                "&code_challenge_method=S256"
        }

        /** 校验回调地址并返回授权码，对应 Swift 的 validate(_:)。 */
        fun validate(url: String): String {
            val invalid = ServiceError("授权回调校验失败，请重新登录。")
            if (expires <= System.currentTimeMillis()) throw invalid
            val uri = Uri.parse(url)
            val query: List<Pair<String, String>> = uri.encodedQuery?.split('&')?.mapNotNull { pair ->
                val i = pair.indexOf('=')
                if (i <= 0) null else Uri.decode(pair.take(i)) to Uri.decode(pair.substring(i + 1))
            } ?: emptyList()
            val base = uri.buildUpon().query(null).fragment(null).build().toString()
            if (base != GitHubOAuth.CALLBACK) throw invalid
            fun field(name: String): String? {
                val matches = query.filter { it.first == name }
                if (matches.size > 1) throw invalid
                return matches.firstOrNull()?.second
            }
            if (field("state") != state) throw invalid
            if (query.any { it.first == "error" }) {
                throw ServiceError("GitHub 未授予权限，可重新登录或使用设备授权。")
            }
            return field("code")?.nonempty ?: throw invalid
        }

        companion object {
            private fun b64url(bytes: ByteArray) = android.util.Base64.encodeToString(
                bytes, android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING or android.util.Base64.URL_SAFE
            )
            private fun random() = b64url(ByteArray(32).also { java.security.SecureRandom().nextBytes(it) })
        }
    }

    fun webSession(): WebSession {
        if (clientID.isEmpty()) throw UNCONFIGURED
        if (clientSecret?.nonempty == null) throw NO_SECRET
        return WebSession(clientID)
    }

    suspend fun exchange(url: String, session: WebSession): GitHubCredential {
        val code = session.validate(url)
        val secret = clientSecret?.nonempty ?: throw NO_SECRET
        val response = post(
            "oauth/access_token",
            mapOf(
                "code" to code, "code_verifier" to session.verifier,
                "redirect_uri" to CALLBACK, "client_secret" to secret,
            )
        )
        return credential(response, web = true)
    }

    class Challenge(
        val userCode: String,
        val expiration: Long,
        val interval: Int,
        val deviceCode: String,
    )

    suspend fun begin(): Challenge {
        val response = post("device/code", mapOf("scope" to SCOPES))
        val device = response.deviceCode
        val code = response.userCode
        val lifetime = response.expiresIn
        if (response.verificationUri != VERIFICATION_URL || device.isNullOrEmpty() ||
            code.isNullOrEmpty() || code.length > 16 ||
            !code.all { it in 'a'..'z' || it in 'A'..'Z' || it.isDigit() || it == '-' } ||
            lifetime == null || lifetime <= 0
        ) {
            throw ServiceError("未能获取有效的 GitHub 授权码，请重试。")
        }
        return Challenge(
            userCode = code,
            expiration = System.currentTimeMillis() + lifetime * 1000L,
            interval = maxOf(response.interval ?: 5, 1),
            deviceCode = device,
        )
    }

    suspend fun authorize(
        challenge: Challenge,
        isBackground: () -> Boolean = { false },
        connectionChanged: (Boolean) -> Unit = {},
    ): GitHubCredential {
        var interval = challenge.interval
        var failures = 0
        while (challenge.expiration > System.currentTimeMillis()) {
            // 即使切后台或手动重试也保持 GitHub 的最小轮询间隔
            wait(maxOf(interval, if (failures == 0) 0 else minOf(30, failures * 5)))
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (challenge.expiration <= System.currentTimeMillis()) break
            if (isBackground()) continue
            try {
                val response = post(
                    "oauth/access_token",
                    mapOf(
                        "device_code" to challenge.deviceCode,
                        "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                    )
                )
                if (failures > 0) connectionChanged(true)
                failures = 0
                when (response.error) {
                    "authorization_pending" -> continue
                    "slow_down" -> interval = maxOf(interval + 5, response.interval ?: 0)
                    else -> return credential(response)
                }
            } catch (error: Throwable) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!error.temporaryLoginFailure) throw error
                failures += 1
                if (failures == 1) connectionChanged(false)
            }
        }
        throw EXPIRED
    }

    suspend fun refresh(token: String, web: Boolean = false): GitHubCredential {
        val fields = mutableMapOf(
            "grant_type" to "refresh_token",
            "refresh_token" to token,
        )
        if (web) {
            val secret = clientSecret?.nonempty ?: throw NO_SECRET
            fields["client_secret"] = secret
        }
        return credential(post("oauth/access_token", fields), web = web)
    }

    @Serializable
    private data class Response(
        @SerialName("device_code") val deviceCode: String? = null,
        @SerialName("user_code") val userCode: String? = null,
        @SerialName("verification_uri") val verificationUri: String? = null,
        @SerialName("expires_in") val expiresIn: Int? = null,
        val interval: Int? = null,
        @SerialName("access_token") val accessToken: String? = null,
        @SerialName("refresh_token") val refreshToken: String? = null,
        val error: String? = null,
    )

    private suspend fun post(path: String, fields: Map<String, String>): Response {
        if (clientID.isEmpty()) throw UNCONFIGURED
        val request = Http.Request(
            url = "https://github.com/login/$path",
            method = "POST",
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/json",
                "User-Agent" to "GitBook-Android",
            ),
            body = AppJson.encodeToString(fields + ("client_id" to clientID)).encodeToByteArray(),
        )
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val bytes = send(request)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val response = runCatching {
            AppJson.decodeFromString<Response>(bytes.decodeToString())
        }.getOrElse { throw ServiceError("GitHub 授权失败，请重试。") }
        when (response.error) {
            null, "authorization_pending", "slow_down" -> return response
            "access_denied" -> throw ServiceError("已取消 GitHub 授权。")
            "expired_token", "incorrect_device_code" -> throw EXPIRED
            "bad_refresh_token" -> throw ServiceError("GitHub 授权已过期，请在「我的」中重新授权。")
            "bad_verification_code", "redirect_uri_mismatch", "incorrect_client_credentials" ->
                throw ServiceError("GitHub 无法完成登录，请重新授权或改用设备授权。")
            "device_flow_disabled" -> throw ServiceError("GitHub 应用尚未启用设备授权。")
            else -> throw ServiceError("GitHub 授权失败，请重试。")
        }
    }

    private fun credential(response: Response, web: Boolean = false): GitHubCredential {
        val access = response.accessToken
        if (access.isNullOrEmpty()) throw ServiceError("未能完成 GitHub 授权，请重试。")
        return GitHubCredential(
            accessToken = access,
            refreshToken = response.refreshToken,
            expiration = response.expiresIn?.let { System.currentTimeMillis() + it * 1000L },
            webGrant = if (web) true else null,
        )
    }

    companion object {
        const val CALLBACK = "cn.wqwlkj.gitbook://oauth/callback"
        const val SCOPES = "public_repo user:follow"
        const val VERIFICATION_URL = "https://github.com/login/device"
        private val UNCONFIGURED =
            ServiceError("此版本未配置 GitHub 授权。你仍可浏览公开项目和使用本机收藏。")
        private val NO_SECRET = ServiceError("此安装包未配置网页登录，请展开「设备授权」登录。")
        private val EXPIRED = ServiceError("授权码已过期，请重新发起授权。")

        private fun bundled(name: String): String? = runCatching {
            App.context.assets.open(name).use { it.readBytes().decodeToString() }.nonempty
        }.getOrNull()

        val live: GitHubOAuth by lazy {
            GitHubOAuth(
                clientSecret = bundled("GitBookOAuth.dat"),
                clientID = bundled("GitBookOAuthClientID.txt") ?: "",
            )
        }
    }
}
