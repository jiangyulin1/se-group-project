package io.github.jiangyulin1.dsonandr.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import io.github.jiangyulin1.dsonandr.core.model.ModelEndpoint

/**
 * 基于 Android Keystore 与 EncryptedSharedPreferences 的 API Key 加密存储，
 * 避免模型密钥以明文形式写入 SQLite 或日志。
 */
class EncryptedKeyStore internal constructor(
    private val encryptedPreferences: () -> SharedPreferences,
    private val legacyPreferences: SharedPreferences,
) {
    constructor(context: Context) : this(
        encryptedPreferences = {
            val app = context.applicationContext
            val masterKey = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(app, PREFS_NAME, masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        },
        legacyPreferences = context.applicationContext.getSharedPreferences("${PREFS_NAME}_fallback", Context.MODE_PRIVATE),
    )

    private val prefs: SharedPreferences by lazy { encryptedPreferences() }

    private inline fun <T> securely(block: () -> T): T = try {
        block()
    } catch (_: Exception) {
        // Provider exception messages must not expose credential material.
        throw KeyStorageException()
    }

    @Synchronized
    fun saveApiKey(profileId: String, baseUrl: String, apiKey: String) = securely {
        val origin = ModelEndpoint.origin(baseUrl)
        check(prefs.edit().putString("key_$profileId", apiKey.trim())
            .putString("origin_$profileId", origin).commit())
        check(legacyPreferences.edit().remove("key_$profileId").commit())
    }

    @Synchronized
    fun getApiKey(profileId: String, baseUrl: String): String = securely {
        if (prefs.getString("origin_$profileId", null) != ModelEndpoint.origin(baseUrl)) ""
        else prefs.getString("key_$profileId", "").orEmpty()
    }

    @Synchronized
    fun hasReference(reference: String): Boolean = securely { prefs.contains("origin_$reference") }

    @Synchronized
    fun deleteProfileKeys(profileId: String) = securely {
        val versionPrefix="${profileId.length}:$profileId:"
        val editor=prefs.edit()
        prefs.all.keys.filter { it == "key_$profileId" || it == "origin_$profileId" ||
            it.startsWith("key_$versionPrefix") || it.startsWith("origin_$versionPrefix") }.forEach { editor.remove(it) }
        check(editor.commit())
        check(legacyPreferences.edit().remove("key_$profileId").commit())
    }

    /** Migrate only against an existing saved profile, before its endpoint can be edited. */
    @Synchronized
    fun migrateLegacy(profileId: String, savedBaseUrl: String) = securely {
        if (prefs.contains("origin_$profileId")) {
            check(legacyPreferences.edit().remove("key_$profileId").commit())
            return@securely
        }
        val oldKey = prefs.getString("key_$profileId", null)
            ?: legacyPreferences.getString("key_$profileId", null)
            ?: return@securely
        saveApiKey(profileId, savedBaseUrl, oldKey)
    }

    @Synchronized
    fun deleteApiKey(profileId: String) = securely {
        check(prefs.edit().remove("key_$profileId").remove("origin_$profileId").commit())
        check(legacyPreferences.edit().remove("key_$profileId").commit())
    }

    companion object {
        private const val PREFS_NAME = "ds_on_andr_secure_keys"
    }
}

class KeyStorageException : IllegalStateException("密钥加密存储不可用，未保存配置；请检查设备锁屏及系统密钥服务")
