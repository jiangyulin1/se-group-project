package io.github.jiangyulin1.dsonandr.core.model

import kotlinx.serialization.Serializable
import java.security.MessageDigest

@Serializable
data class InspectedEntry(val path: String, val kind: String, val sizeBytes: Long, val modified: String)

@Serializable
data class PathInspection(
    val ok: Boolean,
    val path: String,
    val exists: Boolean = false,
    val isDirectory: Boolean = false,
    val sizeBytes: Long = 0,
    val revision: String = "absent",
    val contentSha256: String? = null,
    val content: String? = null,
    val entries: List<InspectedEntry> = emptyList(),
    val errorCode: String? = null,
)

fun contentDigest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { "%02x".format(it) }
