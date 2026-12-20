package io.github.jiangyulin1.dsonandr.data

import androidx.room.withTransaction
import io.github.jiangyulin1.dsonandr.core.model.ModelEndpoint
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RoomModelProfileStore(private val database: AppDatabase, private val keys: EncryptedKeyStore) {
    private val lock = Mutex()
    private val dao get() = database.modelProfileDao()

    suspend fun list(): List<ModelProfile> = dao.getAll().map { it.toProfile() }

    suspend fun load(profileId: String): Pair<ModelProfile, String> = lock.withLock {
        val row = requireNotNull(dao.getById(profileId)) { "模型方案不存在" }
        keys.migrateLegacy(row.id, row.baseUrl)
        row.toProfile() to keys.getApiKey(row.id, row.baseUrl)
    }

    suspend fun active(default: ModelProfile): Pair<ModelProfile, String> = lock.withLock {
        val row = dao.getActive() ?: return@withLock default to ""
        keys.migrateLegacy(row.id, row.baseUrl)
        database.withTransaction { dao.setActive(row.id) }
        row.toProfile() to keys.getApiKey(row.id, row.baseUrl)
    }

    suspend fun saveAndActivate(profile: ModelProfile, apiKey: String, credentialBaseUrl: String) = lock.withLock {
        require(apiKey.isBlank() || ModelEndpoint.sameOrigin(profile.baseUrl, credentialBaseUrl)) {
            "服务地址已变化，请重新输入该服务的密钥"
        }
        ModelEndpoint.origin(profile.baseUrl)
        val previous = dao.getById(profile.id)
        previous?.let { keys.migrateLegacy(it.id, it.baseUrl) }
        val previousKey = previous?.let { keys.getApiKey(it.id, it.baseUrl) }
        try {
            database.withTransaction {
                dao.upsert(ModelProfileEntity(profile.id, profile.name, profile.presetId, profile.baseUrl.trim(),
                    profile.modelId, profile.maxContextTurns, false, System.currentTimeMillis()))
                dao.setActive(profile.id)
                keys.saveApiKey(profile.id, profile.baseUrl, apiKey)
            }
        } catch (e: Exception) {
            runCatching {
                if (previous != null) keys.saveApiKey(previous.id, previous.baseUrl, previousKey.orEmpty())
                else keys.deleteApiKey(profile.id)
            }
            throw e
        }
    }

    suspend fun activate(profileId: String): Pair<ModelProfile, String> = lock.withLock {
        val row = requireNotNull(dao.getById(profileId)) { "模型方案不存在" }
        keys.migrateLegacy(row.id, row.baseUrl)
        val key = keys.getApiKey(row.id, row.baseUrl)
        database.withTransaction { dao.setActive(row.id) }
        row.toProfile().copy(isActive = true) to key
    }

    suspend fun delete(profileId: String) = lock.withLock {
        database.withTransaction {
            val wasActive = dao.getById(profileId)?.isActive == true
            keys.deleteApiKey(profileId)
            dao.deleteById(profileId)
            if (wasActive) dao.getAll().firstOrNull()?.let { dao.setActive(it.id) }
        }
    }

    private fun ModelProfileEntity.toProfile() = ModelProfile(id, name, presetId, baseUrl, modelId, maxContextTurns, isActive)
}
