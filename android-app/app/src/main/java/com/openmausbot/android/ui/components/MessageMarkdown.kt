package com.openmausbot.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.android.ui.theme.MausEmerald
import com.openmausbot.android.ui.theme.MausMutedDark
import com.openmausbot.android.ui.theme.MonoTextStyle
import com.openmausbot.android.ui.theme.TerminalBg

private sealed interface MdBlock {
    data class Prose(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
}

private fun parseBlocks(content: String): List<MdBlock> {
    val result = mutableListOf<MdBlock>()
    val regex = Regex("```([a-zA-Z0-9_+\\-.]*)[ \\t]*\\n?([\\s\\S]*?)```")
    var lastEnd = 0
    for (m in regex.findAll(content)) {
        if (m.range.first > lastEnd) {
            val prose = content.substring(lastEnd, m.range.first).trim()
            if (prose.isNotEmpty()) result.add(MdBlock.Prose(prose))
        }
        result.add(MdBlock.Code(m.groupValues[1].trim(), m.groupValues[2].trimEnd()))
        lastEnd = m.range.last + 1
    }
    if (lastEnd < content.length) {
        val tail = content.substring(lastEnd).trim()
        if (tail.isNotEmpty()) result.add(MdBlock.Prose(tail))
    }
    if (result.isEmpty() && content.isNotBlank()) {
        result.add(MdBlock.Prose(content))
    }
    return result
}

private fun formatInlineMarkdown(text: String, codeBg: Color, codeFg: Color): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                    continue
                }
            }
            if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBg,
                            color = codeFg,
                            fontSize = 13.sp
                        )
                    ) {
                        append(" ${text.substring(i + 1, end)} ")
                    }
                    i = end + 1
                    continue
                }
            }
            append(text[i])
            i++
        }
    }
}

@Composable
fun MessageMarkdown(
    content: String,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    val blocks = remember(content) { parseBlocks(content) }
    val clipboard = LocalClipboardManager.current
    val inlineCodeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    val inlineCodeFg = MaterialTheme.colorScheme.primary

    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MdBlock.Prose -> {
                        Text(
                            text = formatInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg),
                            color = textColor,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    is MdBlock.Code -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(TerminalBg)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF161B22))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = block.lang.ifBlank { "code" },
                                    color = MausMutedDark,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(block.code)) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Sao chép code",
                                        tint = MausMutedDark,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            Text(
                                text = block.code,
                                color = MausEmerald,
                                style = MonoTextStyle,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
