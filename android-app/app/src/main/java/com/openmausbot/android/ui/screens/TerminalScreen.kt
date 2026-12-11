package com.openmausbot.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.android.terminal.BootstrapState
import com.openmausbot.android.terminal.ExtraKey
import com.openmausbot.android.terminal.StyledLine
import com.openmausbot.android.terminal.TerminalController
import com.openmausbot.android.ui.theme.MausAccent
import com.openmausbot.android.ui.theme.MausAmber
import com.openmausbot.android.ui.theme.MausEmerald
import com.openmausbot.android.ui.theme.MausRose
import com.openmausbot.android.ui.theme.MonoTextStyle
import com.openmausbot.android.ui.theme.TerminalBg
import kotlinx.coroutines.launch

@Composable
fun TerminalScreen(
    controller: TerminalController,
    modifier: Modifier = Modifier
) {
    val tabs by controller.tabs.collectAsState()
    val activeTabId by controller.activeTabId.collectAsState()
    val snapshot by controller.activeSnapshot.collectAsState()
    val ctrlArmed by controller.ctrlArmed.collectAsState()
    val altArmed by controller.altArmed.collectAsState()
    val bootstrapState by controller.bootstrapState.collectAsState()

    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var commandInput by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        controller.ensureDefaultTab()
    }

    LaunchedEffect(snapshot.lines.size, activeTabId) {
        if (snapshot.lines.isNotEmpty()) {
            listState.scrollToItem(snapshot.lines.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(TerminalBg)
    ) {
        // Multi-session tab bar
        Surface(color = MaterialTheme.colorScheme.surface) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tabs.forEach { tab ->
                        val selected = tab.id == activeTabId
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.clickable { controller.selectTab(tab.id) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = tab.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                                if (tabs.size > 1) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Đóng tab",
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable { controller.closeTab(tab.id) }
                                    )
                                }
                            }
                        }
                    }
                }
                IconButton(onClick = { controller.createTab() }) {
                    Icon(Icons.Default.Add, contentDescription = "Mở tab Shell mới")
                }
                IconButton(onClick = { controller.clearActive() }) {
                    Icon(Icons.Default.CleaningServices, contentDescription = "Xóa màn hình")
                }
            }
        }

        // 1-tap Termux Bootstrap installer banner (AntiGem style)
        when (val bs = bootstrapState) {
            is BootstrapState.NotInstalled, is BootstrapState.Error -> {
                Surface(
                    color = Color(0xFF1F242D),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (bs is BootstrapState.Error) "Lỗi cài Termux: ${bs.message}"
                                else "Chưa cài Termux Bootstrap (đang dùng /system/bin/sh)",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (bs is BootstrapState.Error) MausRose else MausAmber
                            )
                            Text(
                                text = "Cài 1 chạm để có bash, pkg, curl, python, git, node (không cần root)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { scope.launch { controller.installBootstrap() } },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Cài ngay", fontSize = 12.sp)
                        }
                    }
                }
            }
            is BootstrapState.Installing -> {
                Surface(color = Color(0xFF1A2636), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = bs.status,
                            style = MaterialTheme.typography.labelMedium,
                            color = MausAccent
                        )
                    }
                }
            }
            is BootstrapState.Installed -> Unit
        }

        // Real ANSI-colored terminal viewport
        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(rememberScrollState()),
                contentPadding = PaddingValues(10.dp)
            ) {
                itemsIndexed(snapshot.lines) { _, line ->
                    AnsiLineText(line = line)
                }
            }
        }

        // Extra-key toolbar (ESC, TAB, CTRL, ALT, CTRL+C, arrows, symbols)
        Surface(color = MaterialTheme.colorScheme.surface) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ExtraKeyChip("CTRL", active = ctrlArmed) { controller.toggleCtrl() }
                ExtraKeyChip("ALT", active = altArmed) { controller.toggleAlt() }
                ExtraKeyChip("CTRL+C", active = false) { controller.sendCtrlC() }
                ExtraKey.entries.forEach { key ->
                    ExtraKeyChip(key.label, active = false) { controller.sendExtraKey(key) }
                }
            }
        }

        // Interactive command input
        Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$",
                    style = MonoTextStyle,
                    color = MausEmerald,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
                OutlinedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    placeholder = { Text("Nhập lệnh shell (vd: ls -la, pkg install nodejs)...") },
                    singleLine = true,
                    textStyle = MonoTextStyle,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            controller.sendCommand(commandInput)
                            commandInput = ""
                        }
                    ),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                IconButton(
                    onClick = {
                        controller.sendCommand(commandInput)
                        commandInput = ""
                    }
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Chạy lệnh", tint = MausEmerald)
                }
            }
        }
    }
}

@Composable
private fun AnsiLineText(line: StyledLine) {
    val annotated = remember(line) {
        buildAnnotatedString {
            if (line.spans.isEmpty()) {
                append(" ")
            } else {
                line.spans.forEach { span ->
                    val s = span.style
                    withStyle(
                        SpanStyle(
                            color = Color(s.effectiveFg()),
                            background = if (s.effectiveBg() == 0xFF0D1117L) Color.Transparent else Color(s.effectiveBg()),
                            fontWeight = if (s.bold) FontWeight.Bold else FontWeight.Normal,
                            fontStyle = if (s.italic) FontStyle.Italic else FontStyle.Normal,
                            textDecoration = if (s.underline) TextDecoration.Underline else TextDecoration.None
                        )
                    ) {
                        append(span.text)
                    }
                }
            }
        }
    }
    Text(
        text = annotated,
        style = MonoTextStyle,
        softWrap = false
    )
}

@Composable
private fun ExtraKeyChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (active) MausAccent else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MonoTextStyle.copy(fontSize = 11.5.sp),
            color = if (active) Color(0xFF061526) else MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
        )
    }
}
