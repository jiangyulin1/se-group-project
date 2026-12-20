package io.github.jiangyulin1.dsonandr.core.agent

import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import io.github.jiangyulin1.dsonandr.core.tools.ToolSchema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets

data class LlmToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

data class LlmMessage(
    val role: String,
    val content: String? = null,
    val toolCalls: List<LlmToolCall> = emptyList(),
    val toolCallId: String? = null,
)

sealed interface LlmStreamEvent {
    data class ReasoningDelta(val text: String) : LlmStreamEvent
    data class ContentDelta(val text: String) : LlmStreamEvent
    data class Completed(val message: LlmMessage) : LlmStreamEvent
}

data class ProbeConnectionResult(
    val ok: Boolean,
    val httpStatus: Int,
    val latencyMs: Long,
    val supportsToolCalling: Boolean,
    val message: String,
)

interface LlmClient {
    fun streamChat(
        profile: ModelProfile,
        apiKey: String,
        messages: List<LlmMessage>,
        tools: List<ToolSchema>,
    ): Flow<LlmStreamEvent>

    suspend fun probeConnection(profile: ModelProfile, apiKey: String): ProbeConnectionResult
}

/**
 * 基于标准 `HttpURLConnection` 的 OpenAI Chat Completions 兼容流式客户端，
 * 同时兼容桌面 JVM 与 Android ART 运行时，支持 DeepSeek 官方、ChatAnywhere、硅基流动、OpenRouter 及本地 Ollama。
 */
class OpenAiCompatLlmClient(
    private val connectTimeoutMs: Int = 15_000,
    private val streamReadTimeoutMs: Int = 90_000,
    private val probeReadTimeoutMs: Int = 20_000,
) : LlmClient {

    private val json = Json { ignoreUnknownKeys = true }

    override fun streamChat(
        profile: ModelProfile,
        apiKey: String,
        messages: List<LlmMessage>,
        tools: List<ToolSchema>,
    ): Flow<LlmStreamEvent> = flow {
        io.github.jiangyulin1.dsonandr.core.model.ModelEndpoint.origin(profile.baseUrl)
        val endpoint = normalizeCompletionsUrl(profile.baseUrl)
        val bodyBytes = buildRequestPayload(profile.modelId, messages, tools, stream = true)
            .toString()
            .toByteArray(StandardCharsets.UTF_8)

        val conn = (URI.create(endpoint).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = streamReadTimeoutMs
            doInput = true
            doOutput = true
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "text/event-stream")
            if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
        }

        try {
            conn.outputStream.use { it.write(bodyBytes) }
            val statusCode = conn.responseCode
            if (statusCode !in 200..299) {
                val errStream = conn.errorStream ?: conn.inputStream
                val errBody = errStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IllegalStateException("LLM HTTP $statusCode，请检查模型服务和配置")
            }

            val contentBuilder = StringBuilder()
            val toolCallBuilders = linkedMapOf<Int, MutableToolCallBuilder>()

            BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("data:")) {
                        val payload = trimmed.removePrefix("data:").trim()
                        if (payload == "[DONE]") break
                        if (payload.isNotEmpty()) {
                            parseSseChunk(payload, contentBuilder, toolCallBuilders).forEach { emit(it) }
                        }
                    }
                    line = reader.readLine()
                }
            }

            val finalCalls = toolCallBuilders.entries
                .sortedBy { it.key }
                .map { it.value.build() }

            emit(
                LlmStreamEvent.Completed(
                    LlmMessage(
                        role = "assistant",
                        content = contentBuilder.toString().ifEmpty { null },
                        toolCalls = finalCalls,
                    ),
                ),
            )
        } finally {
            conn.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun probeConnection(profile: ModelProfile, apiKey: String): ProbeConnectionResult =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            var conn: HttpURLConnection? = null
            try {
                io.github.jiangyulin1.dsonandr.core.model.ModelEndpoint.origin(profile.baseUrl)
                val endpoint = normalizeCompletionsUrl(profile.baseUrl)
                val probeTool = ToolSchema(
                    name = "ping_probe",
                    description = "Connectivity check probe",
                    parameters = buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {})
                    },
                )
                val payloadBytes = buildRequestPayload(
                    modelId = profile.modelId,
                    messages = listOf(LlmMessage(role = "user", content = "Reply with OK")),
                    tools = listOf(probeTool),
                    stream = false,
                    maxTokens = 16,
                ).toString().toByteArray(StandardCharsets.UTF_8)

                conn = (URI.create(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = connectTimeoutMs
                    readTimeout = probeReadTimeoutMs
                    doInput = true
                    doOutput = true
                    useCaches = false
                    instanceFollowRedirects = false
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
                }
                conn.outputStream.use { it.write(payloadBytes) }

                val statusCode = conn.responseCode
                val latency = System.currentTimeMillis() - start
                val respStream = if (statusCode in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val respBody = respStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()

                if (statusCode in 200..299) {
                    val root = json.parseToJsonElement(respBody).jsonObject
                    val hasChoices = root["choices"]?.jsonArray?.isNotEmpty() == true
                    ProbeConnectionResult(
                        ok = hasChoices,
                        httpStatus = statusCode,
                        latencyMs = latency,
                        supportsToolCalling = true,
                        message = if (hasChoices) "连接成功 (${latency}ms)" else "响应缺少 choices 字段",
                    )
                } else {
                    ProbeConnectionResult(
                        ok = false,
                        httpStatus = statusCode,
                        latencyMs = latency,
                        supportsToolCalling = false,
                        message = "HTTP $statusCode，请检查模型服务和配置",
                    )
                }
            } catch (e: Exception) {
                ProbeConnectionResult(
                    ok = false,
                    httpStatus = -1,
                    latencyMs = System.currentTimeMillis() - start,
                    supportsToolCalling = false,
                    message = "连接异常，请检查服务地址和网络",
                )
            } finally {
                conn?.disconnect()
            }
        }

    private fun parseSseChunk(
        rawJson: String,
        contentBuilder: StringBuilder,
        toolBuilders: MutableMap<Int, MutableToolCallBuilder>,
    ): List<LlmStreamEvent> {
        val events = mutableListOf<LlmStreamEvent>()
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return events
        val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: return events
        val delta = choice["delta"]?.jsonObject ?: return events

        delta["reasoning_content"]?.jsonPrimitive?.contentOrNull?.let { r ->
            if (r.isNotEmpty()) events.add(LlmStreamEvent.ReasoningDelta(r))
        }
        delta["content"]?.jsonPrimitive?.contentOrNull?.let { c ->
            if (c.isNotEmpty()) {
                contentBuilder.append(c)
                events.add(LlmStreamEvent.ContentDelta(c))
            }
        }
        val toolDeltas: JsonArray? = delta["tool_calls"]?.jsonArray
        toolDeltas?.forEach { elem ->
            val obj = elem.jsonObject
            val idx = obj["index"]?.jsonPrimitive?.intOrNull ?: 0
            val builder = toolBuilders.getOrPut(idx) { MutableToolCallBuilder() }
            obj["id"]?.jsonPrimitive?.contentOrNull?.let { builder.id = it }
            val fn = obj["function"]?.jsonObject
            fn?.get("name")?.jsonPrimitive?.contentOrNull?.let { builder.name += it }
            fn?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { builder.arguments += it }
        }
        return events
    }

    private fun buildRequestPayload(
        modelId: String,
        messages: List<LlmMessage>,
        tools: List<ToolSchema>,
        stream: Boolean,
        maxTokens: Int? = null,
    ): JsonObject = buildJsonObject {
        put("model", modelId)
        put("stream", stream)
        put("temperature", 0.2)
        if (maxTokens != null) put("max_tokens", maxTokens)
        put(
            "messages",
            buildJsonArray {
                messages.forEach { msg ->
                    add(
                        buildJsonObject {
                            put("role", msg.role)
                            if (msg.content != null) put("content", msg.content)
                            if (msg.toolCallId != null) put("tool_call_id", msg.toolCallId)
                            if (msg.toolCalls.isNotEmpty()) {
                                put(
                                    "tool_calls",
                                    buildJsonArray {
                                        msg.toolCalls.forEach { tc ->
                                            add(
                                                buildJsonObject {
                                                    put("id", tc.id)
                                                    put("type", "function")
                                                    put(
                                                        "function",
                                                        buildJsonObject {
                                                            put("name", tc.name)
                                                            put("arguments", tc.argumentsJson)
                                                        },
                                                    )
                                                },
                                            )
                                        }
                                    },
                                )
                            }
                        },
                    )
                }
            },
        )
        if (tools.isNotEmpty()) {
            put(
                "tools",
                buildJsonArray {
                    tools.forEach { add(it.toOpenAiFunctionJson()) }
                },
            )
        }
    }

    private fun normalizeCompletionsUrl(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/').removeSuffix("/anthropic")
        return when {
            clean.endsWith("/chat/completions") -> clean
            clean.endsWith("/v1") -> "$clean/chat/completions"
            else -> "$clean/v1/chat/completions"
        }
    }

    private class MutableToolCallBuilder {
        var id: String = ""
        var name: String = ""
        var arguments: String = ""

        fun build() = LlmToolCall(
            id = id.ifBlank { "call_${name}" },
            name = name,
            argumentsJson = arguments.ifBlank { "{}" },
        )
    }
}
