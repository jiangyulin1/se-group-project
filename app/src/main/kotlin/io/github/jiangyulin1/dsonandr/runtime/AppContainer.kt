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
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import io.github.jiangyulin1.dsonandr.core.safety.BlacklistPolicy
import io.github.jiangyulin1.dsonandr.core.safety.AuditRecoveryService
import io.github.jiangyulin1.dsonandr.core.safety.DefaultSafetyGate
import io.github.jiangyulin1.dsonandr.core.safety.DeviceResourceArbitrator
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import io.github.jiangyulin1.dsonandr.data.EncryptedKeyStore
import io.github.jiangyulin1.dsonandr.data.ModelProfileEntity
import io.github.jiangyulin1.dsonandr.data.RoomPersistenceModule
import io.github.jiangyulin1.dsonandr.data.RoomModelProfileStore
import io.github.jiangyulin1.dsonandr.data.RoomSafetyConfigurationStore
import io.github.jiangyulin1.dsonandr.data.RoomSkillStore
import io.github.jiangyulin1.dsonandr.ui.UiAutomationOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 宿主应用依赖装配容器：
 * 将 `:core` 多智能体引擎、Room 持久化模块、EncryptedKeyStore 与 Shizuku 底层通道统一装配，供 UI 与 ForegroundService 共享。
 */
class AppContainer(
    private val appContext: Context,
) {
    private val _shizukuStateTicks = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val shizukuStateTicks: SharedFlow<Unit> = _shizukuStateTicks.asSharedFlow()

    val shizukuChannel: ShizukuChannel = ShizukuChannel(appContext) {
        _shizukuStateTicks.tryEmit(Unit)
    }
    val privilegedChannel: PrivilegedChannel = shizukuChannel
    val keyStore: EncryptedKeyStore = EncryptedKeyStore(appContext)
    private val appPrefs = appContext.getSharedPreferences("ds_on_andr_prefs", Context.MODE_PRIVATE)

    val fullAutoAuthorize: Boolean get() = safetySettings.state.value.fullAutoAuthorize

    suspend fun setFullAutoAuthorize(enabled: Boolean) = withContext(Dispatchers.IO) {
        safetySettings.update { it.copy(fullAutoAuthorize=enabled) }
    }

    val persistence: RoomPersistenceModule = RoomPersistenceModule.create(appContext)
    val modelProfiles = RoomModelProfileStore(persistence.database, keyStore)
    val safetySettings = RoomSafetyConfigurationStore(persistence.database,appPrefs)
    val skillLoader: SkillLoader = SkillLoader().also {
        AndroidSkillAssetLoader.loadBuiltinSkills(appContext, it)
    }
    val llmClient: OpenAiCompatLlmClient = OpenAiCompatLlmClient()
    val toolRegistry = BuiltinToolCatalog.createDefaultRegistry()
    val skills = RoomSkillStore(persistence.database,skillLoader,toolRegistry.all().map { it.name }.toSet())
    val arbitrator = DeviceResourceArbitrator()
    val safetyGate = DefaultSafetyGate(
        snapshotStore = persistence.auditSnapshotStore(),
        configurationProvider = { safetySettings.load() },
    )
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
        approvalStore = persistence.approvalStore,
        configurationProvider = { safetySettings.load() },
    )
    val coordinatorAgent = CoordinatorAgent(
        llmClient = llmClient,
        contextAssembler = contextAssembler,
        toolRegistry = toolRegistry,
        skillLoader = skillLoader,
        gateway = toolGateway,
    )
    private val containerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val auditRecovery = AuditRecoveryService(persistence.auditSnapshotStore(), privilegedChannel, arbitrator,
        onMutationStart={contextAssembler.beginMutation()},onMutationEnd={contextAssembler.endMutation()},
        policyProvider={safetySettings.load().policy()})

    init {
        containerScope.launch { persistence.approvalStore.recoverInterrupted() }
    }

    val runtimeCoordinator = AgentRuntimeCoordinator(
        coordinatorAgent = coordinatorAgent,
        channel = privilegedChannel,
        sessionPersistence = persistence.sessions,
        beforeTurn = { initializeConfiguration() },
    )
    val uiOverlay = UiAutomationOverlay(
        context = appContext,
        onPauseToggle = { paused ->
            if (paused) arbitrator.pauseUi() else arbitrator.resumeUi()
        },
        onEmergencyStop = {
            arbitrator.resumeUi()
            containerScope.launch { runtimeCoordinator.emergencyStopAllUiTasks() }
        },
    )
    val consoleState = ConsoleUiStateHolder(
        runtimeCoordinator = runtimeCoordinator,
        persistence = persistence,
        uiOverlay = uiOverlay,
    )

    suspend fun currentDevicePrerequisite(): DevicePrerequisite {
        initializeConfiguration()
        val status = privilegedChannel.status()
        val defaultPolicy = safetySettings.load().policy()
        return DevicePrerequisite(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            androidApiLevel = Build.VERSION.SDK_INT,
            channelStatus = status,
            hyperOsSecurityDebuggingHint = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true),
            protectedPackages = defaultPolicy.protectedPackages,
            protectedPathPrefixes = defaultPolicy.forbiddenPathPrefixes,
        )
    }

    suspend fun initializeConfiguration() {
        safetySettings.load()
        skills.initialize()
    }

    suspend fun loadActiveModelConfig(): Pair<ModelProfile, String> = withContext(Dispatchers.IO) {
        modelProfiles.active(ModelPresetCatalog.defaultProfile())
    }

    suspend fun saveActiveModelConfig(profile: ModelProfile, apiKey: String, credentialBaseUrl: String) = withContext(Dispatchers.IO) {
        modelProfiles.saveAndActivate(profile, apiKey, credentialBaseUrl)
    }
}
