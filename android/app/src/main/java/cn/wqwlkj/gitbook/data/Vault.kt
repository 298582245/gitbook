package cn.wqwlkj.gitbook.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class GitHubCredential(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiration: Long? = null,
    val cacheScope: String? = null,
    val webGrant: Boolean? = null, // nil 表示旧的设备授权
) {
    companion object {
        /** 对应 Swift 的 GitHubCredential.stored：兼容 1.0 时代只存纯文本 token 的格式。 */
        fun stored(data: ByteArray): GitHubCredential? {
            runCatching { return AppJson.decodeFromString<GitHubCredential>(data.decodeToString()) }
            val legacy = data.decodeToString()
            if (legacy.isEmpty()) return null
            val asciiToken = legacy.all { it in 'a'..'z' || it in 'A'..'Z' || it.isDigit() || it == '_' }
            return if (asciiToken) GitHubCredential(accessToken = legacy) else null
        }
    }
}

/** 凭据保险箱：Keychain → Android Keystore AES-GCM + SharedPreferences。 */
object Vault {
    private const val SERVICE = "app.starleaf.github"
    private const val ACCOUNT = "token"
    private const val ALIAS = "gitbook_vault_key"

    private val prefs get() = App.context.getSharedPreferences(SERVICE, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val packed = cipher.iv + cipher.doFinal(plain)
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): ByteArray? = runCatching {
        val packed = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, packed, 0, 12))
        cipher.doFinal(packed, 12, packed.size - 12)
    }.getOrNull()

    fun load(): GitHubCredential? =
        prefs.getString(ACCOUNT, null)?.let { decrypt(it)?.let { bytes -> GitHubCredential.stored(bytes) } }

    fun set(token: GitHubCredential?) {
        val editor = prefs.edit()
        if (token == null) {
            editor.remove(ACCOUNT)
        } else {
            editor.putString(ACCOUNT, encrypt(AppJson.encodeToString(token).encodeToByteArray()))
        }
        editor.apply()
    }
}
