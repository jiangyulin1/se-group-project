package io.github.jiangyulin1.dsonandr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.jiangyulin1.dsonandr.core.model.ChannelState
import io.github.jiangyulin1.dsonandr.core.model.ChannelStatus
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import io.github.jiangyulin1.dsonandr.core.model.ModelEndpoint
import androidx.compose.runtime.collectAsState
import io.github.jiangyulin1.dsonandr.core.model.SkillSpec
import io.github.jiangyulin1.dsonandr.runtime.AppContainer
import io.github.jiangyulin1.dsonandr.runtime.ModelPresetCatalog
import kotlinx.coroutines.launch

/** 配置窗 A：Shizuku 常驻守护通道与系统保活自举 */
@Composable
fun ShizukuConfigModal(
    container: AppContainer,
    channelStatus: ChannelStatus,
    onRefreshStatus: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var probeLog by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Shizuku 特权通道与保活") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "当前状态：${channelStatus.state.name} (UID=${channelStatus.uid ?: "未就绪"})",
                    style = MaterialTheme.typography.titleSmall,
                )
                if (channelStatus.message.isNotBlank()) {
                    Text(text = channelStatus.message, style = MaterialTheme.typography.bodySmall)
                }

                if (channelStatus.state == ChannelState.UNAUTHORIZED) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        onClick = {
                            val requested = container.shizukuChannel.requestPermission()
                            probeLog = if (requested) "已调起 Shizuku 授权弹窗，请在系统提示中点击始终允许" else "Shizuku Binder 未就绪"
                        },
                    ) { Text("请求 Shizuku 授权") }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { onRefreshStatus() },
                    ) { Text("刷新状态") }

                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                val res = container.privilegedChannel.probeIdentity()
                                probeLog = if (res.ok) "探针通过: ${res.stdout}" else "探针失败: ${res.stderr}"
                                busy = false
                                onRefreshStatus()
                            }
                        },
                    ) { Text("通道自检") }
                }

                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            val res = container.shizukuChannel.bootstrapKeepAlive()
                            probeLog = if (res.ok) "后台保活白名单自举完成" else "保活自举失败: ${res.stderr}"
                            busy = false
                        }
                    },
                ) { Text("执行系统后台保活白名单自举") }

                if (probeLog.isNotBlank()) {
                    Text(text = probeLog, style = MaterialTheme.typography.bodySmall)
                }

                HorizontalDivider()
                Text(
                    text = "客观权限边界：未 Root 时 Shizuku 运行在 UID 2000，可访问 /sdcard/Android/data 与系统服务接口，不可读写 /data/data 应用私有内部目录。HyperOS 模拟点击需开启开发者选项「USB调试（安全设置）」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}

/** 配置窗 B：模型 API 通道、Skill 技能开关与安全策略 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
@Deprecated("模型、安全策略和技能管理已统一到 SettingsScreen")
fun ModelSafetyConfigModal(
    container: AppContainer,
    currentProfile: ModelProfile,
    currentApiKey: String,
    skills: List<SkillSpec>,
    onSave: (ModelProfile, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var presetId by remember { mutableStateOf(currentProfile.presetId) }
    var baseUrl by remember { mutableStateOf(currentProfile.baseUrl) }
    var modelId by remember { mutableStateOf(currentProfile.modelId) }
    var apiKey by remember(currentProfile.id,currentProfile.baseUrl,currentApiKey) { mutableStateOf(currentApiKey) }
    var testResult by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val safety by container.safetySettings.state.collectAsState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("模型通道、Skill 与安全策略") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("服务商预设 (OpenAI 兼容)", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModelPresetCatalog.presets.forEach { preset ->
                        FilterChip(
                            selected = presetId == preset.id,
                            onClick = {
                                apiKey=ModelEndpoint.retainedKey(apiKey,baseUrl,preset.defaultBaseUrl)
                                presetId = preset.id
                                baseUrl = preset.defaultBaseUrl
                                modelId = preset.defaultModelId
                            },
                            label = { Text(preset.displayName) },
                        )
                    }
                }

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { apiKey=ModelEndpoint.retainedKey(apiKey,baseUrl,it); baseUrl = it },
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
                    onValueChange = { apiKey = it },
                    label = { Text("API Key (掩码保护)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !testing,
                        onClick = {
                            testing = true
                            scope.launch {
                                val probeProfile = currentProfile.copy(
                                    presetId = presetId,
                                    baseUrl = baseUrl.trim(),
                                    modelId = modelId.trim(),
                                )
                                val res = container.llmClient.probeConnection(probeProfile, apiKey.trim())
                                testResult = if (res.ok) "连接成功 (${res.latencyMs}ms)" else "失败: ${res.message}"
                                testing = false
                            }
                        },
                    ) { Text(if (testing) "测试中..." else "测试连接") }
                }

                if (testResult.isNotBlank()) {
                    Text(text = testResult, style = MaterialTheme.typography.bodySmall)
                }

                HorizontalDivider()
                Text("已加载领域技能 (${skills.size})", style = MaterialTheme.typography.labelMedium)
                skills.forEach { s ->
                    Text(
                        text = "• ${s.slashCmd} ${s.title}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("只读探针自动放行", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = safety.autoAllowReadOnly, onCheckedChange = { enabled -> scope.launch {
                        try { container.safetySettings.update { it.copy(autoAllowReadOnly=enabled) } }
                        catch (_: Exception) { testResult="安全策略保存失败" }
                    } })
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "高危删除、应用卸载、配置写回及支付/密码界面拦截保持硬锁定。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        confirmButton = {
            Button(
                onClick = {
                    val updated = currentProfile.copy(
                        name = ModelPresetCatalog.presets.firstOrNull { it.id == presetId }?.displayName ?: presetId,
                        presetId = presetId,
                        baseUrl = baseUrl.trim(),
                        modelId = modelId.trim(),
                    )
                    onSave(updated, apiKey.trim())
                },
            ) { Text("保存配置") }
        },
    )
}
