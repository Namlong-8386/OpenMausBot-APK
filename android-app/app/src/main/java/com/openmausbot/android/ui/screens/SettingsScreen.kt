package com.openmausbot.android.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.openmausbot.android.data.ProviderConfig
import com.openmausbot.android.data.ShellMode
import com.openmausbot.android.shell.PtyNative
import com.openmausbot.android.terminal.BootstrapState
import com.openmausbot.android.terminal.TerminalController
import com.openmausbot.android.ui.theme.MausAmber
import com.openmausbot.android.ui.theme.MausEmerald
import com.openmausbot.android.ui.theme.MonoTextStyle
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    providers: List<ProviderConfig>,
    defaultShellMode: ShellMode,
    terminalController: TerminalController,
    onSaveProvider: (ProviderConfig) -> Unit,
    onChangeDefaultShellMode: (ShellMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val bootstrapState by terminalController.bootstrapState.collectAsState()
    val scope = rememberCoroutineScope()

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Cài đặt & API Keys", fontWeight = FontWeight.Bold) },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Môi trường Shell Native (AntiGem / Termux)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = buildString {
                                appendLine("Android : ${Build.VERSION.RELEASE} (ABI: ${terminalController.bootstrap.detectTermuxArch()})")
                                appendLine("PTY     : ${if (PtyNative.isLoaded) "Native /dev/ptmx (16KB ELF)" else "Fallback Pipe"}")
                                appendLine("Bootstrap: ${if (terminalController.bootstrap.isBootstrapInstalled()) "Đã cài đặt" else "Chưa cài (/system/bin/sh)"}")
                                appendLine("Node.js : ${if (terminalController.bootstrap.isNodeInstalled()) "Đã cài" else "Chưa cài (pkg install nodejs)"}")
                                append("Workspace: ${terminalController.bootstrap.workspaceDir.absolutePath}")
                            },
                            style = MonoTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { scope.launch { terminalController.installBootstrap() } },
                            enabled = bootstrapState !is BootstrapState.Installing,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                when (val s = bootstrapState) {
                                    is BootstrapState.Installing -> s.status
                                    is BootstrapState.Installed -> "Cài lại Termux Bootstrap"
                                    else -> "Tải & Cài Termux Bootstrap (1 chạm)"
                                }
                            )
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Chế độ duyệt lệnh Shell mặc định cho AI",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "ASK: hiện thẻ Duyệt/Từ chối trong khung chat • AUTO: AI chạy thẳng • OFF: tắt shell",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ShellMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = defaultShellMode == mode,
                                    onClick = { onChangeDefaultShellMode(mode) },
                                    label = { Text(mode.name) }
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Nhà cung cấp LLM & API Keys",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            items(providers, key = { it.id }) { provider ->
                ProviderConfigCard(provider = provider, onSave = onSaveProvider)
            }
        }
    }
}

@Composable
private fun ProviderConfigCard(
    provider: ProviderConfig,
    onSave: (ProviderConfig) -> Unit
) {
    var apiKey by remember(provider.id, provider.apiKey) { mutableStateOf(provider.apiKey) }
    var baseUrl by remember(provider.id, provider.baseUrl) { mutableStateOf(provider.baseUrl) }
    var defaultModel by remember(provider.id, provider.defaultModel) { mutableStateOf(provider.defaultModel) }
    var showKey by remember { mutableStateOf(false) }
    var savedToast by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Key,
                    contentDescription = null,
                    tint = if (apiKey.isNotBlank()) MausEmerald else MausAmber,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${provider.name} (${provider.type.name})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (apiKey.isNotBlank()) "Đã nhập key" else "Chưa có key",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (apiKey.isNotBlank()) MausEmerald else MausAmber
                )
            }

            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    savedToast = false
                },
                label = { Text("API Key") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Hiện/ẩn API Key"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = defaultModel,
                onValueChange = {
                    defaultModel = it
                    savedToast = false
                },
                label = { Text("Model mặc định") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = baseUrl,
                onValueChange = {
                    baseUrl = it
                    savedToast = false
                },
                label = { Text("Base URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (savedToast) {
                    Text(
                        text = "Đã lưu!",
                        style = MaterialTheme.typography.labelMedium,
                        color = MausEmerald,
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
                Button(
                    onClick = {
                        onSave(
                            provider.copy(
                                apiKey = apiKey.trim(),
                                baseUrl = baseUrl.trim(),
                                defaultModel = defaultModel.trim()
                            )
                        )
                        savedToast = true
                    }
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Lưu cấu hình")
                }
            }
        }
    }
}
