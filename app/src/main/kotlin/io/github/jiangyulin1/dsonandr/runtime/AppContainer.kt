package io.github.jiangyulin1.dsonandr.runtime

import android.content.Context
import android.os.Build
import io.github.jiangyulin1.dsonandr.channel.ShizukuChannel
import io.github.jiangyulin1.dsonandr.core.agent.AgentRuntimeCoordinator
import io.github.jiangyulin1.dsonandr.core.agent.ContextAssembler
import io.github.jiangyulin1.dsonandr.core.agent.CoordinatorAgent
import io.github.jiangyulin1.dsonandr.core.agent.OpenAiCompatLlmClient
import io.github.jiangyulin1.dsonandr.core.agent.SkillLoader
import io.github.jiangyulin1.dsonandr.core.agent.ToolExecutionGateway
import io.github.jiangyulin1.dsonandr.core.channel.PrivilegedChannel
import io.github.jiangyulin1.dsonandr.core.model.DevicePrerequisite
import io.github.jiangyulin1.dsonandr.core.safety.BlacklistPolicy
import io.github.jiangyulin1.dsonandr.core.safety.DefaultSafetyGate
import io.github.jiangyulin1.dsonandr.core.safety.DeviceResourceArbitrator
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import io.github.jiangyulin1.dsonandr.data.RoomPersistenceModule

/**
 * 宿主应用依赖装配容器：
 * 将 `:core` 多智能体引擎、Room 持久化模块与 Shizuku 底层通道统一装配，供 UI 与 ForegroundService 共享。
 */
class AppContainer(
    private val appContext: Context,
    val shizukuChannel: ShizukuChannel = ShizukuChannel(appContext),
    val privilegedChannel: PrivilegedChannel = shizukuChannel,
) {
    val persistence: RoomPersistenceModule = RoomPersistenceModule.create(appContext)
    val skillLoader: SkillLoader = SkillLoader().also {
        AndroidSkillAssetLoader.loadBuiltinSkills(appContext, it)
    }
    val llmClient: OpenAiCompatLlmClient = OpenAiCompatLlmClient()
    val toolRegistry = BuiltinToolCatalog.createDefaultRegistry()
    val arbitrator = DeviceResourceArbitrator()
    val safetyGate = DefaultSafetyGate(snapshotStore = persistence.auditSnapshotStore())
    val contextAssembler = ContextAssembler(
        skillLoader = skillLoader,
        decisionCache = persistence.decisionCacheStore(),
    )
    val toolGateway = ToolExecutionGateway(
        toolRegistry = toolRegistry,
        channel = privilegedChannel,
        safetyGate = safetyGate,
        arbitrator = arbitrator,
        contextAssembler = contextAssembler,
    )
    val coordinatorAgent = CoordinatorAgent(
        llmClient = llmClient,
        contextAssembler = contextAssembler,
        toolRegistry = toolRegistry,
        skillLoader = skillLoader,
        gateway = toolGateway,
    )
    val runtimeCoordinator = AgentRuntimeCoordinator(
        coordinatorAgent = coordinatorAgent,
        channel = privilegedChannel,
    )

    suspend fun currentDevicePrerequisite(): DevicePrerequisite {
        val status = privilegedChannel.status()
        val defaultPolicy = BlacklistPolicy()
        return DevicePrerequisite(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            androidApiLevel = Build.VERSION.SDK_INT,
            channelStatus = status,
            hyperOsSecurityDebuggingHint = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true),
            protectedPackages = defaultPolicy.protectedPackages,
            protectedPathPrefixes = defaultPolicy.forbiddenPathPrefixes,
        )
    }
}
