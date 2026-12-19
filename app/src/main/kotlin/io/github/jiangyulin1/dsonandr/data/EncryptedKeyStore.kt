package io.github.jiangyulin1.dsonandr.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 基于 Android Keystore 与 EncryptedSharedPreferences 的 API Key 加密存储，
 * 避免模型密钥以明文形式写入 SQLite 或日志。
 */
class EncryptedKeyStore(context: Context) {

    private val prefs: SharedPreferences = runCatching {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrElse {
        context.applicationContext.getSharedPreferences("${PREFS_NAME}_fallback", Context.MODE_PRIVATE)
    }

    fun saveApiKey(profileId: String, apiKey: String) {
        prefs.edit().putString(keyRef(profileId), apiKey.trim()).apply()
    }

    fun getApiKey(profileId: String): String = prefs.getString(keyRef(profileId), "").orEmpty()

    fun deleteApiKey(profileId: String) {
        prefs.edit().remove(keyRef(profileId)).apply()
    }

    fun maskedPreview(profileId: String): String {
        val raw = getApiKey(profileId)
        return when {
            raw.isBlank() -> "未配置"
            raw.length <= 8 -> "••••"
            else -> "${raw.take(4)}••••${raw.takeLast(4)}"
        }
    }

    private fun keyRef(profileId: String): String = "key_$profileId"

    companion object {
        private const val PREFS_NAME = "ds_on_andr_secure_keys"
    }
}
