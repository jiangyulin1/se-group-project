package io.github.jiangyulin1.dsonandr.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jiangyulin1.dsonandr.R
import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import io.github.jiangyulin1.dsonandr.core.model.SessionState
import io.github.jiangyulin1.dsonandr.core.model.SkillSpec
import io.github.jiangyulin1.dsonandr.runtime.AppContainer
import io.github.jiangyulin1.dsonandr.runtime.ModelPresetCatalog
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import java.util.UUID

private val BrandBlue = Color(0xFF4D6BFE)
private val UserBubbleBg = Color(0xFFF0F4FF)
private val SubtleBg = Color(0xFFF4F5F7)

/**
 * 消费级极简移动端 AI 控制台（v1.0.0）：
 * - 顶栏极简 3 元素（抽屉菜单、居中模型选择、新建对话），主屏完全隐藏技术状态
 * - 欢迎页居中品牌微标 + 2 张开发者可配置纯展示引导卡片
 * - ChatGPT 风格富文本 Markdown 对话流 + 默认折叠的隐性系统能力胶囊 + 白话安全确认卡
 * - 底部一体式大圆角药丸输入栏 + 历史会话抽屉（Room 持久化恢复）+ 独立设置页
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun MainConsoleScreen(container: AppContainer) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val listState = rememberLazyListState()

    val summaries by container.runtimeCoordinator.sessionSummaries.collectAsState()
    val consoleState = container.consoleState
    val persistenceError by container.runtimeCoordinator.persistenceError.collectAsState()
    val safetyConfiguration by container.safetySettings.state.collectAsState()
    val activeSessionId = consoleState.activeSessionId

    var channelStatus by remember { mutableStateOf(ChannelStatus(ChannelState.SERVICE_STOPPED)) }
    var currentProfile by remember { mutableStateOf(ModelPresetCatalog.defaultProfile()) }
    var currentApiKey by remember { mutableStateOf("") }
    var modelConfigError by remember { mutableStateOf("") }

    var showSettings by remember { mutableStateOf(false) }
    var showModelQuickSheet by remember { mutableStateOf(false) }
    var showPlusSheet by remember { mutableStateOf(false) }
    var showMentionSheet by remember { mutableStateOf(false) }
    var showSlashSheet by remember { mutableStateOf(false) }

    var inputText by remember { mutableStateOf("") }
    val selectedMentions = remember { mutableStateListOf<MentionEntity>() }
    var selectedSkill by remember { mutableStateOf<SkillSpec?>(null) }

    var traceExpanded by remember { mutableStateOf(false) }
    var approvalTechExpanded by remember { mutableStateOf(false) }
    var copiedNoticeId by remember { mutableStateOf<String?>(null) }

    fun refreshChannel() {
        scope.launch { channelStatus = container.privilegedChannel.status() }
    }

    fun answerApproval(request: GateDecision.ConfirmRequired, decision: ApprovalDecision) {
        if (!container.runtimeCoordinator.resolveApproval(request.approvalId,decision)) {
            consoleState.persistenceFeedback="审批已处理或已失效，未重复提交决定"
        }
        approvalTechExpanded=false
    }

    fun sendPrompt(
        promptText: String,
        mentions: List<MentionEntity> = emptyList(),
        slashCmd: String? = null,
    ) {
        val clean = promptText.trim()
        if (clean.isBlank()) return
        consoleState.appendUserMessage(activeSessionId, clean, mentions, slashCmd)
        scope.launch {
            try {
                val prereq = container.currentDevicePrerequisite()
                container.runtimeCoordinator.submitPrompt(
                sessionId = activeSessionId,
                userPrompt = clean,
                profile = currentProfile,
                apiKey = currentApiKey,
                prerequisite = prereq,
                mentions = mentions,
                explicitSlashCmd = slashCmd,
                )
            } catch (_: Exception) { consoleState.reportSubmissionFailure(activeSessionId) }
        }
    }

    LaunchedEffect(Unit) {
        refreshChannel()
        try {
            val (savedProfile, savedKey) = container.loadActiveModelConfig()
            currentProfile = savedProfile
            currentApiKey = savedKey
        } catch (_: Exception) { modelConfigError = "无法读取加密密钥，请在设置中检查模型方案" }
    }

    LaunchedEffect(Unit) {
        container.shizukuStateTicks.collect {
            channelStatus = container.privilegedChannel.status()
        }
    }

    val visibleError = modelConfigError.ifBlank { persistenceError ?: consoleState.persistenceFeedback }
    if (visibleError.isNotBlank()) {
        val acknowledge = {
            modelConfigError = ""; consoleState.persistenceFeedback = ""
            container.runtimeCoordinator.acknowledgePersistenceError()
        }
        AlertDialog(onDismissRequest = acknowledge, title = { Text("操作未完成") },
            text = { Text(visibleError) }, confirmButton = { TextButton(onClick = acknowledge) { Text("知道了") } })
    }

    if (showSettings) {
        SettingsScreen(
            container = container,
            channelStatus = channelStatus,
            currentProfile = currentProfile,
            currentApiKey = currentApiKey,
            onRefreshChannel = { refreshChannel() },
            onModelChanged = { prof, key ->
                currentProfile = prof
                currentApiKey = key
            },
            onBack = { showSettings = false },
        )
        return
    }

    val anyBackgroundApproval = summaries.any { it.pendingApprovalId != null && it.sessionId != activeSessionId }
    val activeMessages = consoleState.sessionMessages[activeSessionId].orEmpty()
    val activeTraces = consoleState.sessionTraces[activeSessionId].orEmpty()
    val activeToolLogs = consoleState.sessionToolLogs[activeSessionId].orEmpty()
    val activeStreaming = consoleState.sessionStreamingText[activeSessionId].orEmpty()
    val activeApproval = consoleState.pendingApprovals.values.filter { it.sessionId == activeSessionId }
        .minWithOrNull(compareBy<GateDecision.ConfirmRequired> { it.createdAt }.thenBy { it.approvalId })
    val isRunning = consoleState.sessionRunning[activeSessionId] == true

    LaunchedEffect(activeMessages.size, activeStreaming.length, activeToolLogs.size) {
        if (activeMessages.isNotEmpty()) {
            listState.animateScrollToItem((activeMessages.size + 2).coerceAtLeast(0))
        }
    }

    // 合并内存活跃与 Room 持久化的历史会话，去重后按最近活跃排序
    val drawerSessions = remember(summaries, consoleState.persistedSessions.toList(), consoleState.sessionTitles.toMap()) {
        val map = linkedMapOf<String, Pair<String, SessionState?>>()
        summaries.forEach { s ->
            val title = consoleState.sessionTitles[s.sessionId] ?: s.title
            map[s.sessionId] = title to s.state
        }
        consoleState.persistedSessions.forEach { meta ->
            if (!map.containsKey(meta.sessionId)) {
                map[meta.sessionId] = meta.title to SessionState.COMPLETED
            }
        }
        map.entries.toList()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Color(0xFFF9FAFB),
                modifier = Modifier.width(300.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("历史对话", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF111827))
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, Color(0xFFE5E7EB)),
                            modifier = Modifier.clickable {
                                consoleState.createAndSelectSession("新对话")
                                scope.launch { drawerState.close() }
                            },
                        ) {
                            Text(
                                text = "+ 新对话",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF374151),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }

                    HorizontalDivider(color = Color(0xFFE5E7EB))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(drawerSessions, key = { it.key }) { (sid, info) ->
                            val (title, st) = info
                            val isSelected = sid == activeSessionId
                            val hasPending = summaries.firstOrNull { it.sessionId == sid }?.pendingApprovalId != null
                            Surface(
                                color = if (isSelected) Color(0xFFEEF2FF) else Color.Transparent,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        consoleState.selectSession(sid)
                                        scope.launch { drawerState.close() }
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = title,
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                        color = if (isSelected) Color(0xFF111827) else Color(0xFF4B5563),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (hasPending) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFFE5484D)),
                                            )
                                        } else if (st == SessionState.RUNNING) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(BrandBlue),
                                            )
                                        }
                                        if (drawerSessions.size > 1) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .clickable { consoleState.deleteSession(sid) },
                                            ) {
                                                Text(
                                                    text = "×",
                                                    fontSize = 16.sp,
                                                    color = Color(0xFF9CA3AF),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Color(0xFFE5E7EB))

                    // 抽屉底部统一设置入口（完全收口 Shizuku、API 与一键授权）
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Color(0xFFECEFF4)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch { drawerState.close() }
                                showSettings = true
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "⚙  设置与手机增强能力",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF1F2937),
                            )
                            Text("›", fontSize = 16.sp, color = Color(0xFF9CA3AF))
                        }
                    }
                }
            }
        },
    ) {
        Scaffold(
            containerColor = Color.White,
            topBar = {
                // 极简三元素顶栏：左菜单、居中模型选择、右新对话（主屏零技术标识）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White)
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box {
                        TextButton(onClick = { scope.launch { drawerState.open() } }) {
                            Text("≡", fontSize = 22.sp, color = Color(0xFF374151))
                        }
                        if (anyBackgroundApproval) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 10.dp, end = 10.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFE5484D)),
                            )
                        }
                    }

                    Surface(
                        color = Color.Transparent,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.clickable { showModelQuickSheet = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = currentProfile.modelId.take(20),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF111827),
                                maxLines = 1,
                            )
                            Text("▾", fontSize = 12.sp, color = Color(0xFF9CA3AF))
                        }
                    }

                    TextButton(onClick = { consoleState.createAndSelectSession("新对话") }) {
                        Text("+", fontSize = 22.sp, color = Color(0xFF374151))
                    }
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White)
                    .padding(innerPadding),
            ) {
                if (activeMessages.isEmpty() && activeStreaming.isBlank()) {
                    // 极简消费级欢迎页：居中品牌微标 + 2 张开发者可配置纯展示引导卡片
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 56.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(
                                color = Color.White,
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, Color(0xFFECEFF4)),
                                shadowElevation = 2.dp,
                                modifier = Modifier.size(68.dp),
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_brand_logo),
                                    contentDescription = "ds-on-andr",
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Text(
                                text = "你好，有什么可以帮你的？",
                                fontSize = 21.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF111827),
                            )
                            Text(
                                text = "随时聊天答疑，也能顺手帮你打理手机",
                                fontSize = 13.sp,
                                color = Color(0xFF6B7280),
                            )
                        }

                        // 2 张组件化引导卡片（无横向胶囊、无用户侧编辑按钮）
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            WelcomeCardDefaults.cards.take(2).forEach { card ->
                                WelcomePromptCard(
                                    spec = card,
                                    onClick = { spec ->
                                        sendPrompt(
                                            promptText = spec.prompt,
                                            mentions = spec.linkedMentions,
                                            slashCmd = spec.linkedSlashCmd,
                                        )
                                    },
                                )
                            }
                        }
                    }
                } else {
                    // ChatGPT 风格极简富文本对话流
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        item { Spacer(modifier = Modifier.height(4.dp)) }

                        items(activeMessages, key = { it.id }) { msg ->
                            if (msg.isUser) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.End,
                                ) {
                                    Surface(
                                        color = UserBubbleBg,
                                        shape = RoundedCornerShape(
                                            topStart = 18.dp,
                                            topEnd = 6.dp,
                                            bottomStart = 18.dp,
                                            bottomEnd = 18.dp,
                                        ),
                                        modifier = Modifier.widthIn(max = 300.dp),
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                            if (msg.mentions.isNotEmpty() || msg.skillBadge != null) {
                                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    msg.skillBadge?.let {
                                                        Text(it, color = BrandBlue, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                                    }
                                                    msg.mentions.forEach { m ->
                                                        Text("@${m.label}", color = BrandBlue, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                                    }
                                                }
                                                Spacer(modifier = Modifier.height(4.dp))
                                            }
                                            Text(
                                                text = msg.text,
                                                fontSize = 14.sp,
                                                color = Color(0xFF111827),
                                                lineHeight = 21.sp,
                                            )
                                        }
                                    }
                                }
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 2.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    MarkdownText(markdown = msg.text)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = if (copiedNoticeId == msg.id) "已复制" else "复制",
                                            fontSize = 12.sp,
                                            color = if (copiedNoticeId == msg.id) BrandBlue else Color(0xFF9CA3AF),
                                            modifier = Modifier.clickable {
                                                clipboard.setText(AnnotatedString(msg.text))
                                                copiedNoticeId = msg.id
                                            },
                                        )
                                        val lastUserText = activeMessages.lastOrNull { it.isUser }?.text
                                        if (!lastUserText.isNullOrBlank() && !isRunning) {
                                            Text(
                                                text = "重试",
                                                fontSize = 12.sp,
                                                color = Color(0xFF9CA3AF),
                                                modifier = Modifier.clickable {
                                                    sendPrompt(lastUserText)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 隐性折叠系统能力胶囊（默认收起，不干扰普通阅读，答辩时可点击展开）
                        if (activeTraces.isNotEmpty() || activeToolLogs.isNotEmpty()) {
                            item {
                                val lastTool = activeToolLogs.lastOrNull()
                                val statusLabel = if (isRunning && lastTool != null && !lastTool.finished) {
                                    "正在${humanizeToolName(lastTool.toolName)}..."
                                } else {
                                    "已完成 · ${activeToolLogs.size.coerceAtLeast(1)} 项手机协助"
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Surface(
                                        color = SubtleBg,
                                        shape = RoundedCornerShape(20.dp),
                                        modifier = Modifier.clickable { traceExpanded = !traceExpanded },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(if (isRunning) BrandBlue else Color(0xFF10B981)),
                                            )
                                            Text(
                                                text = "$statusLabel ${if (traceExpanded) "▾" else "▸"}",
                                                fontSize = 12.sp,
                                                color = Color(0xFF4B5563),
                                            )
                                        }
                                    }

                                    if (traceExpanded) {
                                        Surface(
                                            color = Color(0xFFF8FAFC),
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, Color(0xFFE5E7EB)),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                activeTraces.forEach { t ->
                                                    Text(
                                                        text = "• [${t.role.displayName}] ${t.goal} (${t.elapsedMs}ms)",
                                                        fontSize = 12.sp,
                                                        color = Color(0xFF4B5563),
                                                    )
                                                }
                                                activeToolLogs.takeLast(8).forEach { log ->
                                                    val mark = if (!log.finished) "…" else if (log.ok) "✓" else "✗"
                                                    Text(
                                                        text = "$mark ${humanizeToolName(log.toolName)} (${log.toolName}): ${log.summary}",
                                                        fontSize = 12.sp,
                                                        color = if (log.ok) Color(0xFF6B7280) else Color(0xFFE5484D),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (activeStreaming.isNotBlank()) {
                            item {
                                MarkdownText(
                                    markdown = "$activeStreaming ▍",
                                    modifier = Modifier.padding(horizontal = 2.dp),
                                )
                            }
                        } else if (isRunning) {
                            item {
                                Text(
                                    text = "正在思考...",
                                    fontSize = 13.sp,
                                    color = Color(0xFF9CA3AF),
                                    modifier = Modifier.padding(horizontal = 2.dp),
                                )
                            }
                        }

                        item { Spacer(modifier = Modifier.height(8.dp)) }
                    }
                }

                // 白话化安全确认卡（原始命令/JSON 收进「查看技术详情 ▸」）
                if (activeApproval != null) {
                    PlainApprovalCard(
                        approval = activeApproval,
                        techExpanded = approvalTechExpanded,
                        onToggleTech = { approvalTechExpanded = !approvalTechExpanded },
                        onDeny = {
                            answerApproval(activeApproval,ApprovalDecision.DENY)
                        },
                        onApprove = {
                            answerApproval(activeApproval,ApprovalDecision.ALLOW_ONCE)
                        },
                        onApproveForSession = if (safetyConfiguration.allowSessionWaivers && activeApproval.riskLevel == io.github.jiangyulin1.dsonandr.core.model.RiskLevel.MEDIUM) ({
                            answerApproval(activeApproval,ApprovalDecision.ALLOW_FOR_SESSION_DOMAIN)
                        }) else null,
                    )
                }

                // 底部一体化大圆角药丸输入栏
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (selectedMentions.isNotEmpty() || selectedSkill != null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            selectedSkill?.let { sk ->
                                InputChip(
                                    selected = true,
                                    onClick = { selectedSkill = null },
                                    label = { Text("${sk.title} ×", fontSize = 12.sp) },
                                )
                            }
                            selectedMentions.forEach { entity ->
                                InputChip(
                                    selected = true,
                                    onClick = { selectedMentions.remove(entity) },
                                    label = { Text("@${entity.label} ×", fontSize = 12.sp) },
                                )
                            }
                        }
                    }

                    Surface(
                        color = SubtleBg,
                        shape = RoundedCornerShape(28.dp),
                        border = BorderStroke(1.dp, Color(0xFFE5E7EB)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // 左侧 + 号统一收纳 @应用 / @文件 / /技能
                            Surface(
                                color = Color.White,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clickable { showPlusSheet = true },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("+", fontSize = 20.sp, color = Color(0xFF374151))
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 6.dp),
                            ) {
                                if (inputText.isEmpty()) {
                                    Text(
                                        text = "发消息，或说说想让手机做什么...",
                                        fontSize = 14.sp,
                                        color = Color(0xFF9CA3AF),
                                    )
                                }
                                BasicTextField(
                                    value = inputText,
                                    onValueChange = {
                                        inputText = it
                                        if (it.endsWith("@")) showMentionSheet = true
                                        if (it == "/") showSlashSheet = true
                                    },
                                    textStyle = TextStyle(
                                        fontSize = 14.sp,
                                        color = Color(0xFF111827),
                                        lineHeight = 20.sp,
                                    ),
                                    cursorBrush = SolidColor(BrandBlue),
                                    maxLines = 4,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            // 右侧圆形发送 / 停止生成按钮
                            val canSend = inputText.isNotBlank()
                            Surface(
                                color = when {
                                    isRunning -> Color(0xFF111827)
                                    canSend -> BrandBlue
                                    else -> Color(0xFFD1D5DB)
                                },
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clickable(enabled = isRunning || canSend) {
                                        if (isRunning) {
                                            container.runtimeCoordinator.cancelSession(activeSessionId)
                                            consoleState.sessionRunning[activeSessionId] = false
                                        } else {
                                            val text = inputText
                                            val mentionsCopy = selectedMentions.toList()
                                            val slash = selectedSkill?.slashCmd
                                            inputText = ""
                                            selectedMentions.clear()
                                            selectedSkill = null
                                            sendPrompt(text, mentionsCopy, slash)
                                        }
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = if (isRunning) "■" else "↑",
                                        fontSize = if (isRunning) 12.sp else 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 顶部模型快速切换面板
    if (showModelQuickSheet) {
        ModalBottomSheet(onDismissRequest = { showModelQuickSheet = false }, containerColor = Color.White) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("切换对话模型", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF111827))
                    TextButton(onClick = {
                        showModelQuickSheet = false
                        showSettings = true
                    }) {
                        Text("配置 API ›", fontSize = 13.sp, color = BrandBlue)
                    }
                }
                ModelPresetCatalog.presets.take(4).forEach { preset ->
                    val selected = currentProfile.presetId == preset.id
                    Surface(
                        color = if (selected) Color(0xFFEEF2FF) else Color(0xFFF9FAFB),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, if (selected) BrandBlue else Color(0xFFE5E7EB)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    try {
                                        val saved = withContext(Dispatchers.IO) {
                                            container.modelProfiles.list().firstOrNull {
                                                it.presetId == preset.id && it.baseUrl == preset.defaultBaseUrl
                                            }
                                        }
                                        val (updated, key) = if (saved != null) {
                                            withContext(Dispatchers.IO) { container.modelProfiles.activate(saved.id) }
                                        } else {
                                            val fresh = currentProfile.copy(id = UUID.randomUUID().toString(), name = preset.displayName,
                                                presetId = preset.id, baseUrl = preset.defaultBaseUrl, modelId = preset.defaultModelId)
                                            container.saveActiveModelConfig(fresh, "", fresh.baseUrl)
                                            fresh to ""
                                        }
                                        currentProfile = updated
                                        currentApiKey = key
                                        showModelQuickSheet = false
                                    } catch (_: Exception) { modelConfigError = "切换失败，请检查加密存储后重试" }
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(preset.defaultModelId, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color(0xFF111827))
                                Text(preset.displayName, fontSize = 12.sp, color = Color(0xFF6B7280))
                            }
                            if (selected) Text("✓", color = BrandBlue, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    // 底部 + 号极简附件菜单
    if (showPlusSheet) {
        ModalBottomSheet(onDismissRequest = { showPlusSheet = false }, containerColor = Color.White) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("添加上下文", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF111827))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    PlusTile(
                        symbol = "@",
                        label = "引用应用",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showPlusSheet = false
                            showMentionSheet = true
                        },
                    )
                    PlusTile(
                        symbol = "📁",
                        label = "选择文件",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showPlusSheet = false
                            showMentionSheet = true
                        },
                    )
                    PlusTile(
                        symbol = "/",
                        label = "快捷技能",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showPlusSheet = false
                            showSlashSheet = true
                        },
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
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

@Composable
private fun PlusTile(
    symbol: String,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        color = Color(0xFFF7F8FA),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFFECEFF4)),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(symbol, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = BrandBlue)
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color(0xFF374151))
        }
    }
}

@Composable
private fun PlainApprovalCard(
    approval: GateDecision.ConfirmRequired,
    techExpanded: Boolean,
    onToggleTech: () -> Unit,
    onDeny: () -> Unit,
    onApprove: () -> Unit,
    onApproveForSession: (() -> Unit)? = null,
) {
    var now by remember(approval.approvalId) { mutableStateOf(System.currentTimeMillis()) }
    var submitted by remember(approval.approvalId) { mutableStateOf(false) }
    LaunchedEffect(approval.approvalId) {
        while (now < approval.expiresAt) { delay(250); now = System.currentTimeMillis() }
    }
    val remaining = ((approval.expiresAt - now).coerceAtLeast(0L) + 999) / 1000
    val lines = approval.previewDetail.lines()
    val rawTool = lines.firstOrNull { it.startsWith("工具：") }?.removePrefix("工具：")?.trim().orEmpty()
    val rawTarget = lines.firstOrNull { it.startsWith("目标：") }?.removePrefix("目标：")?.trim().orEmpty()
    val friendlyAction = humanizeToolName(rawTool)
    val plainSummary = buildString {
        append("即将对 ")
        append(rawTarget.ifBlank { "当前手机环境" })
        append(" 执行「$friendlyAction」操作。")
        if (rawTool == "file_patch_apply") {
            append("修改前会保留独立备份，可在设置中核对并申请恢复。")
        } else if (rawTool == "file_delete") {
            append("删除无法通用恢复，请核对清单与总大小后决定。")
        } else {
            append("操作记录会自动留存。")
        }
    }

    Surface(
        color = Color(0xFFFFFBF2),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, Color(0xFFFDE68A)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "需要你的确认 · $friendlyAction",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF111827),
            )
            val risk=when(approval.riskLevel.name) { "LOW" -> "低"; "MEDIUM" -> "中"; else -> "高" }
            Text("风险：$risk · 剩余 ${remaining} 秒，超时自动拒绝", fontSize = 12.sp)
            approval.previewDetail.lines().firstOrNull { it.startsWith("总字节数：") }?.let { Text(it,fontSize=12.sp) }
            Text(
                text = plainSummary,
                fontSize = 12.sp,
                color = Color(0xFF4B5563),
                lineHeight = 18.sp,
            )
            Text(
                text = "查看技术详情 ${if (techExpanded) "▾" else "▸"}",
                fontSize = 12.sp,
                color = Color(0xFF6B7280),
                modifier = Modifier.clickable(onClick = onToggleTech),
            )
            if (techExpanded) {
                Surface(
                    color = Color.White,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFFFDE68A)),
                    modifier = Modifier.fillMaxWidth().heightIn(max=260.dp).verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = approval.previewDetail,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF4B5563),
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    enabled = remaining > 0 && !submitted,
                    onClick = {submitted=true;onDeny()},
                ) { Text("暂不执行", maxLines = 1) }
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = remaining > 0 && !submitted,
                    colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                    onClick = {submitted=true;onApprove()},
                ) { Text("确认执行", maxLines = 1) }
            }
            if (onApproveForSession != null) {
                TextButton(enabled = remaining > 0 && !submitted, onClick = {submitted=true;onApproveForSession()}) { Text("本会话同工具、同目标允许") }
            }
        }
    }
}
