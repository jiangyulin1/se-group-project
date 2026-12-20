package io.github.jiangyulin1.dsonandr.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
    var apiKey by remember(currentApiKey) { mutableStateOf(currentApiKey) }
    var credentialBaseUrl by remember(currentProfile) { mutableStateOf(currentProfile.baseUrl) }
    var editingId by remember(currentProfile) { mutableStateOf(currentProfile.id) }
    var profileName by remember(currentProfile) { mutableStateOf(currentProfile.name) }
    var savedProfiles by remember { mutableStateOf<List<ModelProfile>>(emptyList()) }
    var modelFeedback by remember { mutableStateOf("") }
    var testingModel by remember { mutableStateOf(false) }

    var shizukuFeedback by remember { mutableStateOf("") }
    var busyShizuku by remember { mutableStateOf(false) }

    var fullAutoAuthorize by remember { mutableStateOf(container.fullAutoAuthorize) }
    var showFullAuthRiskDialog by remember { mutableStateOf(false) }

    var recentAudits by remember { mutableStateOf<List<AuditSnapshotEntity>>(emptyList()) }
    var auditFeedback by remember { mutableStateOf("") }

    fun reloadAudits() {
        scope.launch {
            recentAudits = withContext(Dispatchers.IO) {
                runCatching { container.persistence.auditSnapshotDao.getRecent() }.getOrDefault(emptyList())
            }
        }
    }

    LaunchedEffect(Unit) {
        onRefreshChannel()
        reloadAudits()
        savedProfiles = withContext(Dispatchers.IO) { container.modelProfiles.list() }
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
                                try {
                                    withContext(Dispatchers.IO) { container.modelProfiles.delete(saved.id) }
                                    val (profile, key) = container.loadActiveModelConfig()
                                    onModelChanged(profile, key)
                                    savedProfiles = withContext(Dispatchers.IO) { container.modelProfiles.list() }
                                } catch (_: Exception) { modelFeedback = "删除失败，原方案未切换" }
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
                    text = "风险告知：开启后，AI 执行文件清理、应用权限调整、配置文件修改及命令行操作时将不再逐次弹窗询问，直接自动执行。系统核心黑名单、受保护分区（/system、/data/data）与支付/密码界面仍保持强制拦截，修改操作照常留存快照备份。",
                    fontSize = 12.sp,
                    color = Color(0xFF6B7280),
                    lineHeight = 18.sp,
                )
                if (fullAutoAuthorize) {
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            container.setFullAutoAuthorize(false)
                            fullAutoAuthorize = false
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
            }

            // 4. 操作记录与一键撤销（Room audit_snapshots）
            SettingsCard(title = "操作记录与一键撤销", badge = "${recentAudits.size} 条", badgeColor = Color(0xFF6B7280)) {
                if (recentAudits.isEmpty()) {
                    Text("暂无手机变更记录。", fontSize = 12.sp, color = Color(0xFF9CA3AF))
                } else {
                    recentAudits.take(6).forEach { item ->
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
                                        text = "状态：${item.status}",
                                        fontSize = 11.sp,
                                        color = Color(0xFF6B7280),
                                    )
                                }
                                if (item.status == AuditStatus.APPLIED.name && item.rollbackActionJson != null) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                val result = container.auditRecovery.rollback(item.id)
                                                auditFeedback = result.message
                                                reloadAudits()
                                            }
                                        },
                                    ) { Text("撤销", fontSize = 12.sp, color = Color(0xFF4D6BFE)) }
                                }
                            }
                        }
                    }
                }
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
                    text = "开启后，AI 执行文件清理、应用权限调整、配置文件修改及命令行操作时将不再逐次弹窗询问，直接自动执行。\n\n系统核心黑名单、受保护系统分区及支付/密码界面拦截仍保持强制保护，且文件修改仍会自动生成 .bak 备份。",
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
                        container.setFullAutoAuthorize(true)
                        fullAutoAuthorize = true
                        showFullAuthRiskDialog = false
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
