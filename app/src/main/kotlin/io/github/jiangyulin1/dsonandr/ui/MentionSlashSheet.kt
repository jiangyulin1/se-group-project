package io.github.jiangyulin1.dsonandr.ui

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity
import io.github.jiangyulin1.dsonandr.core.model.SkillSpec

/** `@` 设备实体选择器（本机应用 + 常用/Shizuku 目录路径） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MentionPickerSheet(
    onSelect: (MentionEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }

    val installedApps = remember {
        val pm = context.packageManager
        runCatching {
            pm.getInstalledApplications(0)
                .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                .map { info ->
                    val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName)
                    MentionEntity.AppMention(
                        label = label,
                        packageName = info.packageName,
                        targetSdk = info.targetSdkVersion,
                    )
                }
                .sortedBy { it.label.lowercase() }
        }.getOrDefault(emptyList())
    }

    val quickPaths = remember {
        listOf(
            MentionEntity.PathMention("Download", "/sdcard/Download", true),
            MentionEntity.PathMention("Android/data", "/sdcard/Android/data", true),
            MentionEntity.PathMention("DCIM", "/sdcard/DCIM", true),
            MentionEntity.PathMention("Documents", "/sdcard/Documents", true),
            MentionEntity.PathMention("内部存储根目录", "/sdcard", true),
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("@ 引用设备实体", style = MaterialTheme.typography.titleMedium)
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("本机应用") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("目录与文件") })
            }

            if (selectedTab == 0) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索应用名或包名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val filtered = installedApps.filter {
                    query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
                }
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(filtered) { app ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(app)
                                    onDismiss()
                                }
                                .padding(vertical = 10.dp),
                        ) {
                            Text(app.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                app.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            } else {
                var customPath by remember { mutableStateOf("/sdcard/Android/data") }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    quickPaths.take(3).forEach { p ->
                        FilterChip(
                            selected = customPath == p.absolutePath,
                            onClick = {
                                onSelect(p)
                                onDismiss()
                            },
                            label = { Text(p.label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = customPath,
                    onValueChange = { customPath = it },
                    label = { Text("指定手机路径") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
                    items(quickPaths) { p ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(p)
                                    onDismiss()
                                }
                                .padding(vertical = 10.dp),
                        ) {
                            Text(p.label, style = MaterialTheme.typography.bodyLarge)
                            Text(p.absolutePath, style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

/** `/` 技能指令选择器 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlashSkillSheet(
    skills: List<SkillSpec>,
    onSelect: (SkillSpec) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("/ 调用领域技能规范", style = MaterialTheme.typography.titleMedium)
            skills.forEach { skill ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onSelect(skill)
                            onDismiss()
                        }
                        .padding(vertical = 10.dp),
                ) {
                    Text("${skill.slashCmd} · ${skill.title}", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        skill.triggerSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}
