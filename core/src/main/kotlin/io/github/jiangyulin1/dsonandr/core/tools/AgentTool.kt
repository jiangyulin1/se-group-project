package io.github.jiangyulin1.dsonandr.core.tools

import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.RiskLevel
import io.github.jiangyulin1.dsonandr.core.model.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 暴露给大模型 Function Calling 的结构化工具定义。
 */
data class ToolSchema(
    val name: String,
    val description: String,
    val parameters: JsonObject,
) {
    fun toOpenAiFunctionJson(): JsonObject = buildJsonObject {
        put("type", "function")
        putJsonObject("function") {
            put("name", name)
            put("description", description)
            put("parameters", parameters)
        }
    }
}

/**
 * 工具互斥资源类型：用于资源仲裁器在多会话并发下调度物理独占资源。
 */
enum class ResourceLockKind {
    NONE,
    UI_SCREEN,
    PACKAGE_WRITE,
}

/**
 * 领域结构化工具统一抽象接口。
 * 具体的 Android/Shizuku 工具实现由底层成员基于此接口扩展并注册至 [ToolRegistry]。
 */
interface AgentTool {
    val name: String
    val riskLevel: RiskLevel
    val lockKind: ResourceLockKind
        get() = ResourceLockKind.NONE
    val schema: ToolSchema

    /** 从调用参数中提取受影响实体（包名或路径），供 SafetyGate 与包锁使用 */
    fun extractTargetEntity(args: JsonObject): String? = null

    suspend fun execute(args: JsonObject, channel: PrivilegedChannel): ToolResult
}

/**
 * 工具注册中心，支持按子智能体权限白名单过滤暴露给模型的 Schema 集合。
 */
class ToolRegistry(tools: List<AgentTool> = emptyList()) {
    private val toolMap = LinkedHashMap<String, AgentTool>()

    init {
        tools.forEach { register(it) }
    }

    fun register(tool: AgentTool) {
        toolMap[tool.name] = tool
    }

    fun get(name: String): AgentTool? = toolMap[name]

    fun all(): List<AgentTool> = toolMap.values.toList()

    fun schemasFor(allowedNames: Set<String>? = null): List<ToolSchema> =
        toolMap.values
            .filter { allowedNames == null || it.name in allowedNames }
            .map { it.schema }
}
