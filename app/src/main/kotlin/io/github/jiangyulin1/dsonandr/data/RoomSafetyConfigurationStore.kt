package io.github.jiangyulin1.dsonandr.data

import android.content.SharedPreferences
import androidx.room.withTransaction
import io.github.jiangyulin1.dsonandr.core.safety.SafetyConfiguration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class RoomSafetyConfigurationStore(private val database: AppDatabase, private val legacy: SharedPreferences? = null) {
    private val changes=Mutex()
    private var initialized=false
    private val current=MutableStateFlow(SafetyConfiguration())
    val state=current.asStateFlow()

    suspend fun load(): SafetyConfiguration = changes.withLock {
        if (!initialized) {
            val saved=database.appSettingsDao().get("safety_policy")
            val configuration=saved?.let { Json.decodeFromString<SafetyConfiguration>(it.valueJson) }
                ?: SafetyConfiguration(fullAutoAuthorize=legacy?.getBoolean("full_auto_authorize",false) ?: false)
            if (saved == null) database.withTransaction {
                database.appSettingsDao().put(AppSettingEntity("safety_policy",Json.encodeToString(configuration),System.currentTimeMillis()))
            }
            current.value=configuration
            initialized=true
            legacy?.edit()?.remove("full_auto_authorize")?.commit()
        }
        current.value
    }

    suspend fun save(configuration: SafetyConfiguration) {
        update { configuration }
    }

    suspend fun update(transform: (SafetyConfiguration) -> SafetyConfiguration) {
        load()
        changes.withLock {
            val configuration=transform(current.value)
            require(configuration.extraProtectedPackages.all { Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*").matches(it) && it.length <= 255 }) { "受保护包名格式无效" }
            database.withTransaction {
                database.appSettingsDao().put(AppSettingEntity("safety_policy",Json.encodeToString(configuration),System.currentTimeMillis()))
            }
            current.value=configuration
        }
    }
}
