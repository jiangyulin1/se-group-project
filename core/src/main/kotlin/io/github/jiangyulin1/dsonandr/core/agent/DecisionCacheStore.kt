package io.github.jiangyulin1.dsonandr.core.agent

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class CachedToolDecision(
    val cacheKey: String,
    val intentHash: String,
    val contextSignature: String,
    val toolPlanSummary: String,
    val hitCount: Int,
    val expiresAt: Long,
)

/** Room `tool_decision_cache` 仓储抽象契约 */
interface DecisionCacheStore {
    suspend fun lookup(cacheKey: String, nowMs: Long = System.currentTimeMillis()): CachedToolDecision?
    suspend fun put(entry: CachedToolDecision)
    suspend fun evictExpired(nowMs: Long = System.currentTimeMillis())
    suspend fun clear() {}

    companion object {
        fun computeKey(normalizedIntent: String, contextSignature: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$normalizedIntent|$contextSignature".toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

class InMemoryDecisionCacheStore : DecisionCacheStore {
    private val map = ConcurrentHashMap<String, CachedToolDecision>()

    override suspend fun lookup(cacheKey: String, nowMs: Long): CachedToolDecision? {
        var result: CachedToolDecision? = null
        map.computeIfPresent(cacheKey) { _, item ->
            if (item.expiresAt <= nowMs) null else item.copy(hitCount=item.hitCount+1).also { result=it }
        }
        return result
    }

    override suspend fun put(entry: CachedToolDecision) {
        map[entry.cacheKey] = entry
    }

    override suspend fun evictExpired(nowMs: Long) {
        map.entries.removeIf { it.value.expiresAt <= nowMs }
    }

    override suspend fun clear() { map.clear() }
}
