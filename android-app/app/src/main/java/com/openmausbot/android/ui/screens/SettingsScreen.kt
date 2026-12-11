package com.openmausbot.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.openmausbot.android.data.OpenMausFeaturesStore
import com.openmausbot.android.data.ProviderConfig
import com.openmausbot.android.data.ShellMode
import com.openmausbot.android.terminal.BootstrapState
import com.openmausbot.android.terminal.TerminalController
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    providers: List<ProviderConfig>,
    defaultShellMode: ShellMode,
    terminalController: TerminalController,
    features: OpenMausFeaturesStore,
    isDarkTheme: Boolean,
    onToggleSkin: (Boolean) -> Unit,
    onSaveProvider: (ProviderConfig) -> Unit,
    onChangeDefaultShellMode: (ShellMode) -> Unit
) {
    val scope = rememberCoroutineScope()
    var editingProvider by remember { mutableStateOf<ProviderConfig?>(null) }
    val bootstrapState by terminalController.bootstrapState.collectAsState()
    val featuresVersion by features.version.collectAsState()

    var aboutMeDraft by remember(featuresVersion) { mutableStateOf(features.getAboutMe()) }
    var newRulePrefix by remember { mutableStateOf("") }
    val allowRules = remember(featuresVersion) { features.getAlwaysAllowRules() }
    val usageSummary = remember(featuresVersion) { features.getUsageSummary() }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Cài đặt OpenMausBot", fontWeight = FontWeight.Bold) })
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Giao diện OpenMausBot", fontWeight = FontWeight.SemiBold)
                            Text(
                                if (isDarkTheme) "Midnight (Tối #121212)" else "Daylight (Sáng)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = isDarkTheme, onCheckedChange = onToggleSkin)
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("About Me (Hồ sơ chủ nhân)", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Tự động nạp vào system prompt để mọi Agent hiểu bạn là ai.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = aboutMeDraft,
                            onValueChange = { aboutMeDraft = it },
                            placeholder = { Text("VD: Tên tôi là..., thích trả lời ngắn gọn...") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 4
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Button(onClick = { features.setAboutMe(aboutMeDraft.trim()) }) {
                                Text("Lưu About Me")
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Thống kê sử dụng AI (Usage)", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Tổng lượt gọi: ${usageSummary.totalRequests} • Prompt: ${usageSummary.totalPromptTokens} tokens • Trả lời: ${usageSummary.totalCompletionTokens} tokens",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Quyền chạy Shell mặc định cho AI", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ShellMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = defaultShellMode == mode,
                                    onClick = { onChangeDefaultShellMode(mode) },
                                    label = {
                                        Text(
                                            when (mode) {
                                                ShellMode.AUTO -> "Tự động"
                                                ShellMode.ASK -> "Hỏi duyệt"
                                                ShellMode.OFF -> "Tắt"
                                            }
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Always-Allow Shell Rules", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Lệnh bắt đầu bằng tiền tố này sẽ chạy ngay không cần hỏi duyệt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = newRulePrefix,
                                onValueChange = { newRulePrefix = it },
                                placeholder = { Text("VD: ls, git status, pwd") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    if (newRulePrefix.isNotBlank()) {
                                        features.addAlwaysAllowRule(newRulePrefix.trim())
                                        newRulePrefix = ""
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Thêm rule")
                            }
                        }
                        allowRules.forEach { rule ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    rule.commandPrefix,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { features.deleteAlwaysAllowRule(rule.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Xóa rule")
                                }
                            }
                        }
                    }
                }
            }

            item {
                val bs = bootstrapState
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Môi trường Linux / Termux Bootstrap", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = when (bs) {
                                    is BootstrapState.Installed -> "Đã cài đặt sẵn sàng (${terminalController.bootstrap.detectTermuxArch()})"
                                    is BootstrapState.Installing -> bs.status
                                    is BootstrapState.Error -> "Lỗi: ${bs.message}"
                                    is BootstrapState.NotInstalled -> "Chưa cài • bấm nút bên cạnh để cài 1 chạm"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (bs !is BootstrapState.Installed) {
                            Button(
                                onClick = { scope.launch { terminalController.installBootstrap() } },
                                enabled = bs !is BootstrapState.Installing
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null)
                                Text(" Cài")
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "Nhà cung cấp AI & API Key",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            items(providers, key = { it.id }) { p ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Key,
                            contentDescription = null,
                            tint = if (p.apiKey.isNotBlank()) MaterialTheme.colorScheme.secondary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                        ) {
                            Text(p.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "${p.defaultModel} • " +
                                    if (p.apiKey.isNotBlank()) "Đã nhập key" else "Chưa có key",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { editingProvider = p }) {
                            Text("Cấu hình")
                        }
                    }
                }
            }
        }
    }

    editingProvider?.let { p ->
        ProviderEditDialog(
            provider = p,
            onDismiss = { editingProvider = null },
            onSave = { updated ->
                onSaveProvider(updated)
                editingProvider = null
            }
        )
    }
}

@Composable
private fun ProviderEditDialog(
    provider: ProviderConfig,
    onDismiss: () -> Unit,
    onSave: (ProviderConfig) -> Unit
) {
    var apiKey by remember { mutableStateOf(provider.apiKey) }
    var baseUrl by remember { mutableStateOf(provider.baseUrl) }
    var defaultModel by remember { mutableStateOf(provider.defaultModel) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cấu hình ${provider.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = defaultModel,
                    onValueChange = { defaultModel = it },
                    label = { Text("Model mặc định") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        provider.copy(
                            apiKey = apiKey.trim(),
                            baseUrl = baseUrl.trim(),
                            defaultModel = defaultModel.trim()
                        )
                    )
                }
            ) { Text("Lưu") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}
