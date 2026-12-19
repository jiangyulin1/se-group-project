package io.github.jiangyulin1.dsonandr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jiangyulin1.dsonandr.core.model.AgentEvent
import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import io.github.jiangyulin1.dsonandr.core.model.RiskLevel
import io.github.jiangyulin1.dsonandr.core.model.SessionState
import io.github.jiangyulin1.dsonandr.core.model.SkillSpec
import io.github.jiangyulin1.dsonandr.core.model.SubAgentTrace
import io.github.jiangyulin1.dsonandr.runtime.AppContainer
import io.github.jiangyulin1.dsonandr.runtime.ModelPresetCatalog
import kotlinx.coroutines.launch

private data class UiMessageItem(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val mentions: List<MentionEntity> = emptyList(),
    val skillBadge: String? = null,
)

/**
 * 参考 DeepSeek 官方极简设计语言的主控工作画布：
 * - 单列居中流 + 左侧并发会话抽屉（红点审批角标）
 * - 顶栏双状态胶囊（Shizuku 通道窗 / 模型与安全窗）
 * - 方案 1：收敛式可折叠子智能体调度面板 + 后台非打扰审批提醒
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainConsoleScreen(container: AppContainer) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val summaries by container.runtimeCoordinator.sessionSummaries.collectAsState()

    var activeSessionId by remember {
        mutableStateOf(container.runtimeCoordinator.createSession("新运维任务"))
    }
    var channelStatus by remember { mutableStateOf(ChannelStatus(ChannelState.SERVICE_STOPPED)) }
    var currentProfile by remember { mutableStateOf(ModelPresetCatalog.defaultProfile()) }
    var currentApiKey by remember { mutableStateOf("") }

    var showShizukuModal by remember { mutableStateOf(false) }
    var showModelModal by remember { mutableStateOf(false) }
    var showMentionSheet by remember { mutableStateOf(false) }
    var showSlashSheet by remember { mutableStateOf(false) }

    var inputText by remember { mutableStateOf("") }
    val selectedMentions = remember { mutableStateListOf<MentionEntity>() }
    var selectedSkill by remember { mutableStateOf<SkillSpec?>(null) }

    val sessionMessages = remember { mutableStateMapOf<String, MutableList<UiMessageItem>>() }
    val sessionTraces = remember { mutableStateMapOf<String, MutableList<SubAgentTrace>>() }
    val pendingApprovals = remember { mutableStateMapOf<String, GateDecision.ConfirmRequired>() }
    var subAgentPanelExpanded by remember { mutableStateOf(true) }

    fun refreshChannel() {
        scope.launch { channelStatus = container.privilegedChannel.status() }
    }

    LaunchedEffect(activeSessionId) {
        container.runtimeCoordinator.foregroundSessionId = activeSessionId
    }

    LaunchedEffect(Unit) {
        refreshChannel()
        val (savedProfile, savedKey) = container.loadActiveModelConfig()
        currentProfile = savedProfile
        currentApiKey = savedKey
    }

    LaunchedEffect(Unit) {
        container.shizukuStateTicks.collect {
            channelStatus = container.privilegedChannel.status()
        }
    }

    LaunchedEffect(Unit) {
        container.runtimeCoordinator.events.collect { ev ->
            when (ev) {
                is AgentEvent.SubAgentUpdated -> {
                    val list = sessionTraces.getOrPut(ev.sessionId) { mutableStateListOf() }
                    val idx = list.indexOfFirst { it.taskId == ev.trace.taskId }
                    if (idx >= 0) list[idx] = ev.trace else list.add(ev.trace)
                }
                is AgentEvent.ApprovalRequested -> {
                    pendingApprovals[ev.sessionId] = ev.request
                }
                is AgentEvent.TurnCompleted -> {
                    val msgs = sessionMessages.getOrPut(ev.sessionId) { mutableStateListOf() }
                    msgs.add(UiMessageItem("a_${System.nanoTime()}", isUser = false, text = ev.finalText))
                }
                is AgentEvent.ErrorOccurred -> {
                    val msgs = sessionMessages.getOrPut(ev.sessionId) { mutableStateListOf() }
                    msgs.add(UiMessageItem("e_${System.nanoTime()}", isUser = false, text = "[错误 ${ev.errorCode}] ${ev.message}"))
                }
                else -> Unit
            }
        }
    }

    val anyBackgroundApproval = summaries.any { it.pendingApprovalId != null && it.sessionId != activeSessionId }
    val activeMessages = sessionMessages[activeSessionId].orEmpty()
    val activeTraces = sessionTraces[activeSessionId].orEmpty()
    val activeApproval = pendingApprovals[activeSessionId]

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("并发任务会话", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            activeSessionId = container.runtimeCoordinator.createSession("新运维任务")
                            scope.launch { drawerState.close() }
                        },
                    ) { Text("+ 新建并发会话") }

                    HorizontalDivider()
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(summaries, key = { it.sessionId }) { s ->
                            val isSelected = s.sessionId == activeSessionId
                            Surface(
                                color = if (isSelected) Color(0xFFEEF2FF) else Color.Transparent,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clickable {
                                        activeSessionId = s.sessionId
                                        scope.launch { drawerState.close() }
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(s.title, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            text = "${s.state.name}${if (s.activeSubAgentCount > 0) " · ${s.activeSubAgentCount} 子任务" else ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (s.pendingApprovalId != null) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFFE5484D)),
                                        )
                                    } else if (s.state == SessionState.RUNNING) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF4D6BFE)),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider()
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFE5484D)),
                        onClick = {
                            scope.launch { container.runtimeCoordinator.emergencyStopAllUiTasks() }
                        },
                    ) { Text("全局急停所有任务") }
                }
            }
        },
    ) {
        Scaffold(
            topBar = {
                Surface(color = Color(0xFFFFFFFF), shadowElevation = 1.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box {
                            TextButton(onClick = { scope.launch { drawerState.open() } }) {
                                Text("会话", fontWeight = FontWeight.SemiBold)
                            }
                            if (anyBackgroundApproval) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 6.dp, end = 6.dp)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFE5484D)),
                                )
                            }
                        }

                        AssistChip(
                            onClick = { showShizukuModal = true },
                            label = {
                                val text = if (channelStatus.state == ChannelState.READY) {
                                    "Shizuku · UID ${channelStatus.uid ?: 2000}"
                                } else {
                                    "Shizuku 未就绪"
                                }
                                Text(text, maxLines = 1)
                            },
                        )

                        AssistChip(
                            onClick = { showModelModal = true },
                            label = { Text(currentProfile.modelId.take(16), maxLines = 1) },
                        )
                    }
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFFFFFFF))
                    .padding(innerPadding),
            ) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (activeMessages.isEmpty()) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 64.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("ds-on-andr", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    "使用 @ 引用应用或目录，使用 / 加载技能规范",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    items(activeMessages, key = { it.id }) { msg ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = if (msg.isUser) Alignment.End else Alignment.Start,
                        ) {
                            Surface(
                                color = if (msg.isUser) Color(0xFFEEF2FF) else Color(0xFFF6F8FA),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    if (msg.mentions.isNotEmpty() || msg.skillBadge != null) {
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            msg.skillBadge?.let { Text(it, color = Color(0xFF4D6BFE), style = MaterialTheme.typography.labelSmall) }
                                            msg.mentions.forEach { m ->
                                                Text("@${m.label}", color = Color(0xFF4D6BFE), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                    }
                                    Text(msg.text, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }

                    if (activeTraces.isNotEmpty()) {
                        item {
                            Surface(
                                color = Color(0xFFF6F8FA),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { subAgentPanelExpanded = !subAgentPanelExpanded },
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "${if (subAgentPanelExpanded) "▾" else "▸"} 子智能体协同调度 (${activeTraces.size} 项)",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color(0xFF4D6BFE),
                                    )
                                    if (subAgentPanelExpanded) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        activeTraces.forEach { t ->
                                            Text(
                                                text = "[${t.role.displayName}] ${t.goal} · ${t.status.name} (${t.elapsedMs}ms)",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 当前前台会话触发的风险审批卡片
                if (activeApproval != null) {
                    Surface(
                        color = if (activeApproval.riskLevel == RiskLevel.HIGH) Color(0xFFFFF1F2) else Color(0xFFFFFBEB),
                        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                        shadowElevation = 4.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(activeApproval.previewTitle, fontWeight = FontWeight.SemiBold)
                            Text(activeApproval.previewDetail, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    container.runtimeCoordinator.resolveApproval(activeApproval.approvalId, ApprovalDecision.DENY)
                                    pendingApprovals.remove(activeSessionId)
                                }) { Text("拒绝") }
                                Button(onClick = {
                                    container.runtimeCoordinator.resolveApproval(activeApproval.approvalId, ApprovalDecision.ALLOW_ONCE)
                                    pendingApprovals.remove(activeSessionId)
                                }) { Text("允许一次") }
                            }
                        }
                    }
                }

                // 底部悬浮胶囊输入区
                Surface(
                    color = Color(0xFFF6F8FA),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (selectedMentions.isNotEmpty() || selectedSkill != null) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                selectedSkill?.let { sk ->
                                    InputChip(
                                        selected = true,
                                        onClick = { selectedSkill = null },
                                        label = { Text("${sk.slashCmd} ×") },
                                    )
                                }
                                selectedMentions.forEach { entity ->
                                    InputChip(
                                        selected = true,
                                        onClick = { selectedMentions.remove(entity) },
                                        label = { Text("@${entity.label} ×") },
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { next ->
                                inputText = next
                                if (next.endsWith("@")) showMentionSheet = true
                                if (next == "/") showSlashSheet = true
                            },
                            placeholder = { Text("描述系统运维或调试需求...") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 4,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { showMentionSheet = true }) { Text("@ 实体") }
                                OutlinedButton(onClick = { showSlashSheet = true }) { Text("/ 技能") }
                            }
                            Button(
                                enabled = inputText.isNotBlank(),
                                onClick = {
                                    val text = inputText.trim()
                                    val mentionsCopy = selectedMentions.toList()
                                    val slash = selectedSkill?.slashCmd
                                    val msgs = sessionMessages.getOrPut(activeSessionId) { mutableStateListOf() }
                                    msgs.add(UiMessageItem("u_${System.nanoTime()}", true, text, mentionsCopy, slash))
                                    inputText = ""
                                    selectedMentions.clear()
                                    selectedSkill = null

                                    scope.launch {
                                        val prereq = container.currentDevicePrerequisite()
                                        container.runtimeCoordinator.submitPrompt(
                                            sessionId = activeSessionId,
                                            userPrompt = text,
                                            profile = currentProfile,
                                            apiKey = currentApiKey,
                                            prerequisite = prereq,
                                            mentions = mentionsCopy,
                                            explicitSlashCmd = slash,
                                        )
                                    }
                                },
                            ) { Text("发送") }
                        }
                    }
                }
            }
        }
    }

    if (showShizukuModal) {
        ShizukuConfigModal(
            container = container,
            channelStatus = channelStatus,
            onRefreshStatus = { refreshChannel() },
            onDismiss = { showShizukuModal = false },
        )
    }
    if (showModelModal) {
        ModelSafetyConfigModal(
            container = container,
            currentProfile = currentProfile,
            currentApiKey = currentApiKey,
            skills = container.skillLoader.allEnabled(),
            onSave = { prof, key ->
                currentProfile = prof
                currentApiKey = key
                showModelModal = false
                scope.launch {
                    container.saveActiveModelConfig(prof, key)
                }
            },
            onDismiss = { showModelModal = false },
        )
    }
    if (showMentionSheet) {
        MentionPickerSheet(
            onSelect = { entity ->
                if (selectedMentions.none { it == entity }) selectedMentions.add(entity)
                if (inputText.endsWith("@")) inputText = inputText.dropLast(1)
            },
            onDismiss = { showMentionSheet = false },
        )
    }
    if (showSlashSheet) {
        SlashSkillSheet(
            skills = container.skillLoader.allEnabled(),
            onSelect = { sk ->
                selectedSkill = sk
                if (inputText == "/") inputText = ""
            },
            onDismiss = { showSlashSheet = false },
        )
    }
}
