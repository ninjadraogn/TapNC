package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.TextButton
import com.example.ai.AiProviderSettings
import com.example.ai.AiProviderType
import com.example.ui.AiChatUiState
import com.example.ui.ChatUiMessage
import com.example.ui.components.HelpInfoButton
import com.example.ui.theme.AmbientViolet
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun AiAssistantScreen(
    chatState: AiChatUiState,
    aiSettings: AiProviderSettings = AiProviderSettings(),
    onOpenAiSettings: () -> Unit = {},
    onSendPrompt: (String) -> Unit,
    onLoadJsonToWriter: (String) -> Unit
) {
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val starterPrompts = remember {
        listOf(
            "Bedtime lights off" to "Build a bedtime NTAG215 JSON with Home Assistant bedroom light off and Do Not Disturb",
            "Fit 3 webhooks in 504B" to "How do I fit 3 smart light webhooks under 504 bytes on an NTAG215 tag?",
            "Password vs Permanent Lock" to "Should I use NTAG215 password protection or permanent read-only lock?"
        )
    }

    LaunchedEffect(chatState.messages.size) {
        if (chatState.messages.isNotEmpty()) {
            listState.animateScrollToItem(chatState.messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("ai_assistant_screen")
    ) {
        // Refined ambient Studio AI header
        Surface(
            color = Color.Transparent,
            border = BorderStroke(1.dp, AmbientViolet.copy(alpha = 0.35f)),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                AmbientViolet.copy(alpha = 0.20f),
                                MaterialTheme.colorScheme.surfaceContainer
                            )
                        )
                    )
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(AmbientViolet.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = AmbientViolet,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "TapNC Studio AI",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (aiSettings.provider == AiProviderType.DISABLED) {
                                "AI is off — tap Switch to pick a provider"
                            } else {
                                "${aiSettings.provider.displayName} • ${aiSettings.effectiveModel()}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = onOpenAiSettings,
                        modifier = Modifier.testTag("ai_change_provider_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Change AI provider",
                            tint = AmbientViolet,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Switch", color = AmbientViolet, style = MaterialTheme.typography.labelLarge)
                    }
                    HelpInfoButton(
                        title = "TapNC Studio AI",
                        body = "Use Built-in Gemini, OpenAI, Anthropic Claude, OpenRouter, a direct Gemini API key, or a self-hosted Ollama server to design NFC scenes, troubleshoot tag errors, or shrink JSON under 504 bytes. Tap 'Switch' anytime to change AI providers.",
                        testTag = "help_ai_studio"
                    )
                }
            }

        // Scrollable chat thread
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(chatState.messages, key = { it.id }) { msg ->
                ChatBubble(
                    message = msg,
                    onLoadJson = { json -> onLoadJsonToWriter(json) }
                )
            }
        }

        if (!chatState.error.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 4.dp),
                shape = MaterialTheme.shapes.small
            ) {
                Text(
                    text = chatState.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        // Concise pill prompt suggestions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            starterPrompts.forEach { (chipLabel, fullPrompt) ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = !chatState.sending) { onSendPrompt(fullPrompt) }
                ) {
                    Text(
                        text = chipLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                    )
                }
            }
        }

        // Floating pill composer bar
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Ask to build a smart tag or webhook…") },
                    maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_prompt_input")
                )
                FilledIconButton(
                    onClick = {
                        if (input.isNotBlank()) {
                            val toSend = input
                            input = ""
                            onSendPrompt(toSend)
                        }
                    },
                    enabled = !chatState.sending && input.isNotBlank(),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.testTag("chat_send_button")
                ) {
                    if (chatState.sending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send message",
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatUiMessage,
    onLoadJson: (String) -> Unit
) {
    val alignment = if (message.fromUser) Alignment.CenterEnd else Alignment.CenterStart
    val bgColor = if (message.fromUser) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val borderColor = if (message.fromUser) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    } else {
        Color.White.copy(alpha = 0.08f)
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = alignment
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (message.fromUser) 20.dp else 6.dp,
                bottomEnd = if (message.fromUser) 6.dp else 20.dp
            ),
            color = bgColor,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.fillMaxWidth(if (message.fromUser) 0.84f else 0.94f)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = if (message.fromUser) "You" else "TapNC AI",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (message.fromUser) MaterialTheme.colorScheme.primary else AmbientViolet
                )
                Spacer(modifier = Modifier.height(5.dp))
                if (message.text.isBlank() && message.streaming) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Designing tag routine…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    FormattedChatMessage(text = message.text)
                }

                if (!message.extractedJson.isNullOrBlank() && !message.streaming) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { onLoadJson(message.extractedJson) },
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("load_chat_json_button")
                    ) {
                        Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Load into Tag Studio")
                    }
                }
            }
        }
    }
}

@Composable
private fun FormattedChatMessage(text: String) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.background.copy(alpha = 0.85f)
    val textColor = MaterialTheme.colorScheme.onSurface

    val segments = remember(text) { parseMarkdownSegments(text) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { segment ->
            when (segment) {
                is ChatSegment.CodeBlock -> {
                    Surface(
                        color = codeBg,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = segment.code,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = primaryColor,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                is ChatSegment.Paragraph -> {
                    val styled = remember(segment.text, primaryColor, textColor) {
                        buildInlineMarkdown(segment.text, primaryColor, textColor)
                    }
                    Text(
                        text = styled,
                        style = if (segment.isHeading) {
                            MaterialTheme.typography.titleSmall
                        } else {
                            MaterialTheme.typography.bodyMedium
                        },
                        color = if (segment.isHeading) primaryColor else textColor
                    )
                }
            }
        }
    }
}

private sealed interface ChatSegment {
    data class Paragraph(val text: String, val isHeading: Boolean = false) : ChatSegment
    data class CodeBlock(val code: String) : ChatSegment
}

private fun parseMarkdownSegments(raw: String): List<ChatSegment> {
    val result = mutableListOf<ChatSegment>()
    val lines = raw.lines()
    var inCode = false
    val codeBuf = StringBuilder()
    val paraBuf = StringBuilder()

    fun flushParagraph() {
        val t = paraBuf.toString().trim()
        if (t.isNotEmpty()) result.add(ChatSegment.Paragraph(t))
        paraBuf.clear()
    }

    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.startsWith("```")) {
            if (inCode) {
                val c = codeBuf.toString().trim()
                if (c.isNotEmpty()) result.add(ChatSegment.CodeBlock(c))
                codeBuf.clear()
                inCode = false
            } else {
                flushParagraph()
                inCode = true
            }
            continue
        }
        if (inCode) {
            codeBuf.appendLine(line)
            continue
        }
        if (trimmed.startsWith("#")) {
            flushParagraph()
            val heading = trimmed.trimStart('#').trim()
            if (heading.isNotEmpty()) result.add(ChatSegment.Paragraph(heading, isHeading = true))
            continue
        }
        if (trimmed.isEmpty()) {
            flushParagraph()
        } else {
            val normalized = when {
                trimmed.startsWith("* ") -> "• " + trimmed.removePrefix("* ")
                trimmed.startsWith("- ") -> "• " + trimmed.removePrefix("- ")
                else -> trimmed
            }
            if (paraBuf.isNotEmpty()) paraBuf.append('\n')
            paraBuf.append(normalized)
        }
    }
    if (inCode && codeBuf.isNotBlank()) {
        result.add(ChatSegment.CodeBlock(codeBuf.toString().trim()))
    } else {
        flushParagraph()
    }
    return result
}

private fun buildInlineMarkdown(
    text: String,
    accent: Color,
    baseColor: Color
): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    pushStyle(
                        SpanStyle(
                            fontWeight = FontWeight.SemiBold,
                            color = baseColor
                        )
                    )
                    append(text.substring(i + 2, end))
                    pop()
                    i = end + 2
                    continue
                }
            }
            if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    pushStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            color = accent
                        )
                    )
                    append(text.substring(i + 1, end))
                    pop()
                    i = end + 1
                    continue
                }
            }
            append(text[i])
            i++
        }
    }
}
