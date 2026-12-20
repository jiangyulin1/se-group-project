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

    @Volatile
    var fullAutoAuthorize: Boolean = appPrefs.getBoolean("full_auto_authorize", false)
        private set

    fun setFullAutoAuthorize(enabled: Boolean) {
        fullAutoAuthorize = enabled
        appPrefs.edit().putBoolean("full_auto_authorize", enabled).apply()
    }

    val persistence: RoomPersistenceModule = RoomPersistenceModule.create(appContext)
    val skillLoader: SkillLoader = SkillLoader().also {
        AndroidSkillAssetLoader.loadBuiltinSkills(appContext, it)
    }
    val llmClient: OpenAiCompatLlmClient = OpenAiCompatLlmClient()
    val toolRegistry = BuiltinToolCatalog.createDefaultRegistry()
    val arbitrator = DeviceResourceArbitrator()
    val safetyGate = DefaultSafetyGate(
        snapshotStore = persistence.auditSnapshotStore(),
        fullAutoAuthorizeProvider = { fullAutoAuthorize },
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
    )
    val coordinatorAgent = CoordinatorAgent(
        llmClient = llmClient,
        contextAssembler = contextAssembler,
        toolRegistry = toolRegistry,
        skillLoader = skillLoader,
        gateway = toolGateway,
    )
    private val containerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val auditRecovery = AuditRecoveryService(persistence.auditSnapshotStore(), privilegedChannel, arbitrator)

    init {
        containerScope.launch { persistence.approvalStore.recoverInterrupted() }
    }

    val runtimeCoordinator = AgentRuntimeCoordinator(
        coordinatorAgent = coordinatorAgent,
        channel = privilegedChannel,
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

    suspend fun loadActiveModelConfig(): Pair<ModelProfile, String> = withContext(Dispatchers.IO) {
        val active = persistence.modelProfileDao.getActive()
        val profile = if (active != null) {
            ModelProfile(
                id = active.id,
                name = active.name,
                presetId = active.presetId,
                baseUrl = active.baseUrl,
                modelId = active.modelId,
                maxContextTurns = active.maxContextTurns,
                isActive = active.isActive,
            )
        } else {
            ModelPresetCatalog.defaultProfile()
        }
        profile to keyStore.getApiKey(profile.id)
    }

    suspend fun saveActiveModelConfig(profile: ModelProfile, apiKey: String) = withContext(Dispatchers.IO) {
        val entity = ModelProfileEntity(
            id = profile.id,
            name = profile.name,
            presetId = profile.presetId,
            baseUrl = profile.baseUrl,
            modelId = profile.modelId,
            maxContextTurns = profile.maxContextTurns,
            isActive = true,
            updatedAt = System.currentTimeMillis(),
        )
        persistence.modelProfileDao.upsert(entity)
        persistence.modelProfileDao.setActive(profile.id)
        keyStore.saveApiKey(profile.id, apiKey)
    }
}
