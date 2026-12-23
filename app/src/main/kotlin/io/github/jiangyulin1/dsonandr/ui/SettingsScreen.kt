package io.github.jiangyulin1.dsonandr.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jiangyulin1.dsonandr.core.model.AuditStatus
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import io.github.jiangyulin1.dsonandr.core.model.ModelEndpoint
import io.github.jiangyulin1.dsonandr.data.AuditSnapshotEntity
import io.github.jiangyulin1.dsonandr.runtime.AppContainer
import io.github.jiangyulin1.dsonandr.runtime.ModelPresetCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * 全屏「设置与手机增强能力」页：
 * 将模型 API 配置、Shizuku 通道与保活、一键完全授权（含风险告知与二次确认）
 * 以及 Room 操作记录与一键撤销统一收敛于此，保持主屏极致纯净。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    channelStatus: ChannelStatus,
    currentProfile: ModelProfile,
    currentApiKey: String,
    onRefreshChannel: () -> Unit,
    onModelChanged: (ModelProfile, String) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var presetId by remember(currentProfile) { mutableStateOf(currentProfile.presetId) }
    var baseUrl by remember(currentProfile) { mutableStateOf(currentProfile.baseUrl) }
    var modelId by remember(currentProfile) { mutableStateOf(currentProfile.modelId) }
    var apiKey by remember(currentProfile.id,currentProfile.baseUrl,currentApiKey) { mutableStateOf(currentApiKey) }
    var credentialBaseUrl by remember(currentProfile) { mutableStateOf(currentProfile.baseUrl) }
    var editingId by remember(currentProfile) { mutableStateOf(currentProfile.id) }
    var profileName by remember(currentProfile) { mutableStateOf(currentProfile.name) }
    var savedProfiles by remember { mutableStateOf<List<ModelProfile>>(emptyList()) }
    var modelFeedback by remember { mutableStateOf("") }
    var testingModel by remember { mutableStateOf(false) }

    var shizukuFeedback by remember { mutableStateOf("") }
    var busyShizuku by remember { mutableStateOf(false) }

    val safety by container.safetySettings.state.collectAsState()
    val storedSkills by container.skills.state.collectAsState()
    val fullAutoAuthorize = safety.fullAutoAuthorize
    var protectedDraft by remember(safety.extraProtectedPackages) { mutableStateOf(safety.extraProtectedPackages.sorted().joinToString("\n")) }
    var policyFeedback by remember { mutableStateOf("") }
    var skillFeedback by remember { mutableStateOf("") }
    var expandedSkill by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val skillPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val markdown = withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
                        val output=java.io.ByteArrayOutputStream()
                        val buffer=ByteArray(8192)
                        while (true) {
                            val count=stream.read(buffer)
                            if (count < 0) break
                            require(output.size()+count <= 131_072)
                            output.write(buffer,0,count)
                        }
                        val bytes=output.toByteArray()
                        require(bytes.size <= 131_072)
                        bytes.toString(Charsets.UTF_8)
                    }
                }
                container.skills.importMarkdown(markdown)
                skillFeedback="技能已导入"
            } catch (_: Exception) { skillFeedback="导入失败，请核对文件大小、id、命令和工具列表；内置技能不能被覆盖" }
        }
    }
    var showFullAuthRiskDialog by remember { mutableStateOf(false) }

    var recentAudits by remember { mutableStateOf<List<AuditSnapshotEntity>>(emptyList()) }
    var auditFeedback by remember { mutableStateOf("") }
    var auditFilter by remember { mutableStateOf<String?>(null) }
    var showAuditFilter by remember { mutableStateOf(false) }
    var hasMoreAudits by remember { mutableStateOf(false) }
    var loadingAudits by remember { mutableStateOf(false) }
    var busyRollback by remember { mutableStateOf<String?>(null) }
    var expandedAudit by remember { mutableStateOf<String?>(null) }

    fun reloadAudits(reset: Boolean = true) {
        if (loadingAudits) return
        loadingAudits=true
        val cursor=if (reset) null else recentAudits.lastOrNull()
        scope.launch {
            try {
                val page = withContext(Dispatchers.IO) { container.persistence.auditSnapshotDao.getPage(auditFilter,
                    cursor?.createdAt ?: Long.MAX_VALUE,cursor?.id ?: "\uffff",30) }
                recentAudits=if (reset) page else (recentAudits+page).distinctBy { it.id }
                hasMoreAudits=page.size == 30
            } catch (_: Exception) { auditFeedback="读取审计记录失败，原列表已保留" }
            finally { loadingAudits=false }
        }
    }

    LaunchedEffect(Unit) {
        onRefreshChannel()
        reloadAudits()
        try { savedProfiles = withContext(Dispatchers.IO) { container.modelProfiles.list() } }
        catch (_: Exception) { modelFeedback="读取模型方案失败，请检查本地数据库" }
        try { container.initializeConfiguration() } catch (_: Exception) { policyFeedback="安全配置恢复失败，设备操作将停止执行" }
    }

    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF7F8FA)),
    ) {
        // 顶部返回栏
        Surface(color = Color.White, shadowElevation = 1.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack) {
                    Text("‹ 返回", fontSize = 15.sp, color = Color(0xFF374151))
                }
                Text(
                    text = "设置与手机增强能力",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF111827),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. AI 模型与 API 接口
            SettingsCard(title = "AI 模型与接口", badge = currentProfile.modelId, badgeColor = Color(0xFF4D6BFE)) {
                savedProfiles.forEach { saved ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(saved.name, modifier = Modifier.weight(1f), fontSize = 12.sp)
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    val (profile, key) = withContext(Dispatchers.IO) { container.modelProfiles.activate(saved.id) }
                                    onModelChanged(profile, key)
                                    savedProfiles = withContext(Dispatchers.IO) { container.modelProfiles.list() }
                                    modelFeedback = "已切换方案"
                                } catch (_: Exception) { modelFeedback = "无法读取方案密钥，请检查系统密钥服务" }
                            }
                        }) { Text(if (saved.id == currentProfile.id) "使用中" else "切换") }
                        TextButton(onClick = {
                            scope.launch {
                                var removed=false
                                try {
                                    val cleaned=withContext(Dispatchers.IO) { container.modelProfiles.delete(saved.id) }
                                    removed=true
                                    onModelChanged(ModelPresetCatalog.defaultProfile(),"")
                                    val (profile, key) = container.loadActiveModelConfig()
                                    onModelChanged(profile, key)
                                    savedProfiles = withContext(Dispatchers.IO) { container.modelProfiles.list() }
                                    modelFeedback=if (cleaned) "方案及密钥已删除" else "方案已删除；密钥清理暂未成功，恢复系统密钥服务后会自动重试"
                                } catch (_: Exception) { modelFeedback = if (removed) "方案已删除，但其余配置读取失败，请重新选择方案" else "删除失败，原方案未切换" }
                            }
                        }) { Text("删除") }
                    }
                }
                TextButton(onClick = {
                    editingId = UUID.randomUUID().toString()
                    profileName = "新模型方案"
                    apiKey = ""
                    credentialBaseUrl = baseUrl
                }) { Text("新增独立方案") }
                OutlinedTextField(value = profileName, onValueChange = { profileName = it },
                    label = { Text("方案名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModelPresetCatalog.presets.forEach { preset ->
                        FilterChip(
                            selected = presetId == preset.id,
                            onClick = {
                                if (presetId != preset.id) editingId = UUID.randomUUID().toString()
                                apiKey = ModelEndpoint.retainedKey(apiKey, credentialBaseUrl, preset.defaultBaseUrl)
                                credentialBaseUrl = preset.defaultBaseUrl
                                profileName = preset.displayName
                                presetId = preset.id
                                baseUrl = preset.defaultBaseUrl
                                modelId = preset.defaultModelId
                            },
                            label = { Text(preset.displayName, fontSize = 12.sp) },
                        )
                    }
                }
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        apiKey = ModelEndpoint.retainedKey(apiKey, credentialBaseUrl, it)
                        credentialBaseUrl = it
                        baseUrl = it
                    },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    label = { Text("Model ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it; credentialBaseUrl = baseUrl },
                    label = { Text("API Key（本地加密存储）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        enabled = !testingModel,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            testingModel = true
                            scope.launch {
                                val probe = currentProfile.copy(
                                    presetId = presetId,
                                    baseUrl = baseUrl.trim(),
                                    modelId = modelId.trim(),
                                )
                                val res = container.llmClient.probeConnection(probe, apiKey.trim())
                                modelFeedback = if (res.ok) "连接成功 (${res.latencyMs}ms)" else "连接失败：${res.message}"
                                testingModel = false
                            }
                        },
                    ) { Text(if (testingModel) "测试中..." else "测试连接", maxLines = 1) }

                    Button(
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4D6BFE)),
                        onClick = {
                            scope.launch {
                                try {
                                    val updated = currentProfile.copy(id = editingId, name = profileName.ifBlank { "模型方案" },
                                        presetId = presetId, baseUrl = baseUrl.trim(), modelId = modelId.trim())
                                    container.saveActiveModelConfig(updated, apiKey.trim(), credentialBaseUrl)
                                    onModelChanged(updated, apiKey.trim())
                                    savedProfiles = withContext(Dispatchers.IO) { container.modelProfiles.list() }
                                    modelFeedback = "已加密保存配置"
                                } catch (e: Exception) {
                                    modelFeedback = if (e is IllegalArgumentException) "服务地址无效或密钥所属地址已变化" else "加密保存失败，原生效配置未变更"
                                }
                            }
                        },
                    ) { Text("保存配置", maxLines = 1) }
                }
                if (modelFeedback.isNotBlank()) {
                    Text(modelFeedback, fontSize = 12.sp, color = Color(0xFF4B5563))
                }
            }

            // 2. 手机增强助手（Shizuku）
            val ready = channelStatus.state == ChannelState.READY
            SettingsCard(
                title = "手机增强助手（Shizuku）",
                badge = if (ready) "已就绪" else "未就绪",
                badgeColor = if (ready) Color(0xFF10B981) else Color(0xFF9CA3AF),
            ) {
                Text(
                    text = channelStatus.message.ifBlank { "开启后，AI 可在需要时协助扫描手机空间、体检隐私权限与安全修改配置。" },
                    fontSize = 12.sp,
                    color = Color(0xFF6B7280),
                )
                if (channelStatus.state == ChannelState.UNAUTHORIZED) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4D6BFE)),
                        onClick = {
                            val ok = container.shizukuChannel.requestPermission()
                            shizukuFeedback = if (ok) "已调起授权弹窗，请在系统提示中允许" else "请先在 Shizuku 应用中启动服务"
                        },
                    ) { Text("一键请求 Shizuku 授权", maxLines = 1) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        enabled = !busyShizuku,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            busyShizuku = true
                            scope.launch {
                                val res = container.privilegedChannel.probeIdentity()
                                shizukuFeedback = if (res.ok) "通道正常 (${res.stdout.trim()})" else "自检未通过：${res.stderr}"
                                busyShizuku = false
                                onRefreshChannel()
                            }
                        },
                    ) { Text("通道自检", maxLines = 1) }

                    OutlinedButton(
                        enabled = !busyShizuku,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            busyShizuku = true
                            scope.launch {
                                val res = container.shizukuChannel.bootstrapKeepAlive()
                                shizukuFeedback = if (res.ok) "已完成后台保活豁免" else "保活设置失败：${res.stderr}"
                                busyShizuku = false
                            }
                        },
                    ) { Text("后台保活豁免", maxLines = 1) }
                }
                if (shizukuFeedback.isNotBlank()) {
                    Text(shizukuFeedback, fontSize = 12.sp, color = Color(0xFF4B5563))
                }
            }

            // 3. 安全确认策略 · 一键完全授权（含风险告知与防折行单行按钮）
            SettingsCard(
                title = "安全确认策略 · 一键完全授权",
                badge = if (fullAutoAuthorize) "已开启全自动" else "默认逐次确认",
                badgeColor = if (fullAutoAuthorize) Color(0xFFE5484D) else Color(0xFF6B7280),
                borderColor = if (fullAutoAuthorize) Color(0xFFFECDD3) else Color(0xFFECEFF4),
            ) {
                Text(
                    text = "开启后，常规文件清理、权限调整和配置修改可自动执行。命令输入和危险界面按钮仍需逐次确认；受保护目标与支付、密码界面保持拦截。可恢复的修改会保留原始状态。",
                    fontSize = 12.sp,
                    color = Color(0xFF6B7280),
                    lineHeight = 18.sp,
                )
                if (fullAutoAuthorize) {
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            scope.launch {
                                try { container.setFullAutoAuthorize(false) }
                                catch (_: Exception) { policyFeedback="保存安全策略失败，原策略保持生效" }
                            }
                        },
                    ) { Text("关闭完全授权", maxLines = 1) }
                } else {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFFFF1F2),
                            contentColor = Color(0xFFBE123C),
                        ),
                        border = BorderStroke(1.dp, Color(0xFFFECDD3)),
                        onClick = { showFullAuthRiskDialog = true },
                    ) { Text("一键完全授权", maxLines = 1) }
                }
                Row(verticalAlignment=Alignment.CenterVertically, modifier=Modifier.fillMaxWidth()) {
                    Text("只读探针自动放行",modifier=Modifier.weight(1f),fontSize=12.sp)
                    Switch(checked=safety.autoAllowReadOnly,onCheckedChange={ enabled -> scope.launch {
                        try { container.safetySettings.update { it.copy(autoAllowReadOnly=enabled) } }
                        catch (_: Exception) { policyFeedback="保存策略失败" }
                    } })
                }
                Row(verticalAlignment=Alignment.CenterVertically, modifier=Modifier.fillMaxWidth()) {
                    Text("允许为中风险操作授予本会话许可",modifier=Modifier.weight(1f),fontSize=12.sp)
                    Switch(checked=safety.allowSessionWaivers,onCheckedChange={ enabled -> scope.launch {
                        try { container.safetySettings.update { it.copy(allowSessionWaivers=enabled) } }
                        catch (_: Exception) { policyFeedback="保存策略失败" }
                    } })
                }
                OutlinedTextField(value=protectedDraft,onValueChange={protectedDraft=it},
                    label={Text("额外保护的应用包名（每行一个）")},modifier=Modifier.fillMaxWidth())
                Text("系统固定保护规则始终生效。",fontSize=11.sp,color=Color(0xFF6B7280))
                TextButton(onClick={scope.launch {
                    try {
                        val packages=protectedDraft.lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                        container.safetySettings.update { it.copy(extraProtectedPackages=packages) }
                        policyFeedback="安全策略已保存"
                    } catch (_: Exception) { policyFeedback="保存失败，请检查应用包名格式" }
                }}) { Text("保存受保护应用") }
                if (policyFeedback.isNotBlank()) Text(policyFeedback,fontSize=12.sp)
            }

            SettingsCard(title="领域技能",badge="${storedSkills.count { it.enabled }} 项已启用",badgeColor=Color(0xFF6B7280)) {
                storedSkills.forEach { skill ->
                    Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth()) {
                        Column(modifier=Modifier.weight(1f)) { Text(skill.title,fontSize=13.sp); Text(skill.slashCmd,fontSize=11.sp) }
                        Switch(checked=skill.enabled,onCheckedChange={enabled ->scope.launch {
                            try { container.skills.setEnabled(skill.id,enabled) }
                            catch (_: Exception) { skillFeedback="技能开关保存失败" }
                        }})
                    }
                    TextButton(onClick={expandedSkill=if (expandedSkill==skill.id) null else skill.id}) { Text("阅读技能规范") }
                    if (expandedSkill==skill.id) Text(skill.markdownBody,fontSize=12.sp)
                }
                TextButton(onClick={skillPicker.launch("*/*")}) { Text("从文件导入 SKILL.md") }
                if (skillFeedback.isNotBlank()) Text(skillFeedback,fontSize=12.sp)
            }

            // 4. 操作记录与一键撤销（Room audit_snapshots）
            SettingsCard(title = "操作记录与一键撤销", badge = "${recentAudits.size} 条", badgeColor = Color(0xFF6B7280)) {
                TextButton(enabled=!loadingAudits,onClick={showAuditFilter=true}) {
                    Text("筛选："+(auditFilter?.let { container.consoleState.sessionTitles[it] ?: "已删除的会话" } ?: "全部会话"))
                }
                DropdownMenu(expanded=showAuditFilter,onDismissRequest={showAuditFilter=false}) {
                    DropdownMenuItem(text={Text("全部会话")},onClick={auditFilter=null;showAuditFilter=false;reloadAudits()})
                    val ids=(container.consoleState.persistedSessions.map { it.sessionId }+recentAudits.map { it.sessionId }).distinct()
                    ids.forEach { id -> DropdownMenuItem(text={Text(container.consoleState.sessionTitles[id] ?: "已删除会话 ${id.take(8)}")},
                        onClick={auditFilter=id;showAuditFilter=false;reloadAudits()}) }
                }
                if (recentAudits.isEmpty()) {
                    Text("暂无手机变更记录。", fontSize = 12.sp, color = Color(0xFF9CA3AF))
                } else {
                    recentAudits.forEach { item ->
                        Surface(
                            color = Color(0xFFF8FAFC),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFFECEFF4)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "${humanizeToolName(item.toolName)} · ${item.targetEntity}",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color(0xFF1F2937),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "状态：${humanizeAuditStatus(item.status)} · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.createdAt)),
                                        fontSize = 11.sp,
                                        color = Color(0xFF6B7280),
                                    )
                                    TextButton(onClick={expandedAudit=if (expandedAudit==item.id) null else item.id}) { Text("查看变更详情") }
                                    if (expandedAudit==item.id) {
                                        Text("操作前：${item.beforeStateJson}\n执行/恢复结果：${item.afterStateJson ?: "尚无确定结果"}",fontSize=11.sp)
                                    }
                                }
                                if (item.status in setOf(AuditStatus.APPLIED.name,AuditStatus.UNKNOWN.name) && item.rollbackActionJson != null) {
                                    TextButton(
                                        enabled=busyRollback==null,
                                        onClick = {
                                            busyRollback=item.id
                                            scope.launch {
                                                try {
                                                    val result = container.auditRecovery.rollback(item.id)
                                                    auditFeedback = result.message
                                                    reloadAudits()
                                                } catch (_: Exception) { auditFeedback="恢复结果未能确认，请刷新记录后核对当前状态" }
                                                finally { busyRollback=null }
                                            }
                                        },
                                    ) { Text("撤销", fontSize = 12.sp, color = Color(0xFF4D6BFE)) }
                                }
                            }
                        }
                    }
                }
                if (hasMoreAudits) TextButton(enabled=!loadingAudits,onClick={reloadAudits(false)}) { Text("加载更早记录") }
                TextButton(enabled=!loadingAudits,onClick={reloadAudits()}) { Text("刷新记录") }
                if (loadingAudits) Text("正在读取记录…",fontSize=12.sp)
                if (auditFeedback.isNotBlank()) {
                    Text(auditFeedback, fontSize = 12.sp, color = Color(0xFF4D6BFE))
                }
            }
        }
    }

    if (showFullAuthRiskDialog) {
        AlertDialog(
            onDismissRequest = { showFullAuthRiskDialog = false },
            title = { Text("风险告知：开启一键完全授权", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "开启后，常规文件清理、权限调整和配置修改可自动执行。\n\n命令输入和危险界面按钮仍需确认；受保护目标、支付及密码界面保持拦截。可恢复的修改保留独立备份或原始值。",
                    fontSize = 13.sp,
                    color = Color(0xFF4B5563),
                    lineHeight = 20.sp,
                )
            },
            dismissButton = {
                OutlinedButton(
                    modifier = Modifier.width(88.dp),
                    onClick = { showFullAuthRiskDialog = false },
                ) { Text("取消", maxLines = 1) }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE5484D)),
                    onClick = {
                        scope.launch {
                            try { container.setFullAutoAuthorize(true); showFullAuthRiskDialog=false }
                            catch (_: Exception) { policyFeedback="保存安全策略失败，未开启自动授权" }
                        }
                    },
                ) { Text("确认完全授权", maxLines = 1) }
            },
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    badge: String,
    badgeColor: Color,
    borderColor: Color = Color(0xFFECEFF4),
    content: @Composable () -> Unit,
) {
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF111827))
                Text(badge, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = badgeColor, maxLines = 1)
            }
            content()
        }
    }
}

private fun humanizeAuditStatus(status: String): String = when(status) {
    "PENDING" -> "等待执行"
    "APPLIED" -> "已执行"
    "REJECTED" -> "已拒绝"
    "ROLLED_BACK" -> "已恢复并核验"
    "FAILED" -> "执行前已停止"
    else -> "结果待核实"
}

fun humanizeToolName(toolName: String): String = when (toolName) {
    "fs_list_dir", "file_list" -> "扫描手机目录"
    "fs_read_file", "file_read" -> "读取文件内容"
    "fs_search", "file_search" -> "搜索手机文件"
    "file_delete" -> "清理手机文件"
    "file_patch_apply" -> "修改配置文件"
    "app_perm_inspect" -> "体检应用权限"
    "app_perm_set" -> "调整应用权限"
    "app_op_set" -> "调整隐私行为"
    "app_toggle_enabled" -> "启停应用组件"
    "app_force_stop" -> "停止应用运行"
    "pkg_install_apk" -> "安装应用包"
    "ui_read_screen", "ui_inspect_screen" -> "查看当前屏幕"
    "ui_tap", "ui_swipe", "ui_keyevent", "ui_input" -> "协助操作界面"
    "debug_logcat", "debug_top_activity", "sys_device_probe" -> "检查设备状态"
    "shizuku_raw_shell" -> "执行系统指令"
    else -> "执行手机操作"
}
