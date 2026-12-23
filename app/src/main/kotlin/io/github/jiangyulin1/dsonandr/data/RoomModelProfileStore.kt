package io.github.jiangyulin1.dsonandr.data

import androidx.room.withTransaction
import io.github.jiangyulin1.dsonandr.core.model.ModelEndpoint
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class RoomModelProfileStore(private val database: AppDatabase, private val keys: EncryptedKeyStore) {
    private val lock = Mutex()
    private val dao get() = database.modelProfileDao()

    suspend fun list(): List<ModelProfile> = dao.getAll().map { it.toProfile() }

    suspend fun load(profileId: String): Pair<ModelProfile, String> = lock.withLock {
        val row = requireNotNull(dao.getById(profileId)) { "模型方案不存在" }
        cleanupPendingKeys()
        row.toProfile() to readKey(row)
    }

    suspend fun active(default: ModelProfile): Pair<ModelProfile, String> = lock.withLock {
        cleanupPendingKeys()
        val row = dao.getActive() ?: return@withLock default to ""
        database.withTransaction { dao.setActive(row.id) }
        row.toProfile() to readKey(row)
    }

    suspend fun saveAndActivate(profile: ModelProfile, apiKey: String, credentialBaseUrl: String) = lock.withLock {
        require(apiKey.isBlank() || ModelEndpoint.sameOrigin(profile.baseUrl, credentialBaseUrl)) {
            "服务地址已变化，请重新输入该服务的密钥"
        }
        ModelEndpoint.origin(profile.baseUrl)
        cleanupPendingKeys()
        val previous = dao.getById(profile.id)
        previous?.let { keys.migrateLegacy(it.id, it.baseUrl) }
        val revision=maxOf(System.currentTimeMillis(),(previous?.updatedAt ?: 0L)+1L)
        val entity=ModelProfileEntity(profile.id,profile.name,profile.presetId,profile.baseUrl.trim(),profile.modelId,
            profile.maxContextTurns,false,revision)
        val reference=keyReference(entity)
        try {
            // Publish a new independent credential version before committing its database reference.
            // A SQL rollback or process death leaves the previous row's credential untouched.
            keys.saveApiKey(reference,profile.baseUrl,apiKey)
            database.withTransaction {
                dao.upsert(entity)
                dao.setActive(profile.id)
            }
        } catch (e: Exception) {
            runCatching { keys.deleteApiKey(reference) }
            throw e
        }
    }

    suspend fun activate(profileId: String): Pair<ModelProfile, String> = lock.withLock {
        val row = requireNotNull(dao.getById(profileId)) { "模型方案不存在" }
        cleanupPendingKeys()
        val key = readKey(row)
        database.withTransaction { dao.setActive(row.id) }
        row.toProfile().copy(isActive = true) to key
    }

    suspend fun delete(profileId: String): Boolean = lock.withLock {
        database.withTransaction {
            val wasActive = dao.getById(profileId)?.isActive == true
            dao.deleteById(profileId)
            if (wasActive) dao.getAll().firstOrNull()?.let { dao.setActive(it.id) }
            database.appSettingsDao().put(AppSettingEntity("pending_key_cleanup:$profileId",Json.encodeToString(profileId),System.currentTimeMillis()))
        }
        cleanupPendingKeys()
        database.appSettingsDao().get("pending_key_cleanup:$profileId") == null
    }

    private suspend fun cleanupPendingKeys() {
        database.appSettingsDao().pendingKeyCleanup().forEach { row ->
            val id=Json.decodeFromString<String>(row.valueJson)
            // Never delete credentials belonging to a newly recreated live profile.
            if (dao.getById(id) == null) {
                if (runCatching { keys.deleteProfileKeys(id) }.isSuccess) database.appSettingsDao().delete(row.key)
            } else database.appSettingsDao().delete(row.key)
        }
    }

    private fun readKey(row: ModelProfileEntity): String {
        val reference=keyReference(row)
        if (!keys.hasReference(reference)) {
            keys.migrateLegacy(row.id,row.baseUrl)
            keys.saveApiKey(reference,row.baseUrl,keys.getApiKey(row.id,row.baseUrl))
        }
        return keys.getApiKey(reference,row.baseUrl)
    }

    private fun keyReference(row: ModelProfileEntity)="${row.id.length}:${row.id}:${row.updatedAt}"

    private fun ModelProfileEntity.toProfile() = ModelProfile(id, name, presetId, baseUrl, modelId, maxContextTurns, isActive)
}
