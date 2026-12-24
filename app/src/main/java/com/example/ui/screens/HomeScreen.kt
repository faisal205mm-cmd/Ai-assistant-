package com.example.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.example.tools.OpenAiImageGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.domain.model.ChatMessage
import com.example.domain.model.OrbState
import com.example.domain.model.SourceLink
import com.example.domain.model.ToolType
import com.example.ui.components.GlassCard
import com.example.ui.components.NovaOrb
import com.example.ui.components.StatusPill
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.ElectricVioletDeep
import com.example.ui.theme.ElectricVioletLight
import com.example.ui.theme.NovaBackground
import com.example.ui.theme.NovaCyan
import com.example.ui.theme.NovaError
import com.example.ui.theme.NovaErrorContainer
import com.example.ui.theme.NovaErrorSoft
import com.example.ui.theme.NovaSurfaceBorder
import com.example.ui.theme.NovaSurfaceElevated
import com.example.ui.theme.NovaSurfaceGlass
import com.example.ui.theme.fontFamilyForText
import com.example.ui.viewmodel.AssistantUiState

@Composable
fun HomeScreen(
    uiState: AssistantUiState,
    messages: List<ChatMessage>,
    audioLevel: Float,
    wakeWordActive: Boolean,
    voiceAgentActive: Boolean = false,
    autoSpeakReplies: Boolean = true,
    languageLabel: String,
    onMicClick: () -> Unit,
    onStopClick: () -> Unit,
    onToggleAutoSpeak: () -> Unit = {},
    onReplayMessage: (ChatMessage) -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onSendText: (String) -> Unit,
    onNewChat: () -> Unit,
    onQuickToolClick: (ToolType) -> Unit,
    onAcceptMemory: () -> Unit,
    onDismissMemory: () -> Unit
) {
    val context = LocalContext.current
    var inputText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, uiState.streamingReply) {
        if (messages.isNotEmpty() || uiState.streamingReply.isNotBlank()) {
            listState.animateScrollToItem(maxOf(0, messages.size))
        }
    }

    val isBusy = voiceAgentActive ||
        uiState.orbState == OrbState.LISTENING ||
        uiState.orbState == OrbState.THINKING ||
        uiState.orbState == OrbState.SPEAKING

    val statusDotColor = when (uiState.orbState) {
        OrbState.IDLE -> ElectricViolet
        OrbState.LISTENING -> NovaCyan
        OrbState.THINKING -> ElectricVioletLight
        OrbState.SPEAKING -> NovaCyan
        OrbState.ERROR -> NovaError
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0E1020),
                        NovaBackground,
                        NovaBackground
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter)
        ) {
            // Top Minimalist Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onOpenHistory,
                        modifier = Modifier.testTag("open_history_drawer_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = "Open chat history",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Column {
                        Text(
                            text = "NOVA AI",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = when {
                                voiceAgentActive -> "Voice Agent ON · Hands-Free"
                                wakeWordActive -> "$languageLabel · \"Hey Nova\" ON"
                                else -> languageLabel
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (voiceAgentActive || wakeWordActive) NovaCyan else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onToggleAutoSpeak,
                        modifier = Modifier.testTag("toggle_voice_reply_button")
                    ) {
                        Icon(
                            imageVector = if (autoSpeakReplies) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                            contentDescription = if (autoSpeakReplies) "Voice replies ON — tap to mute" else "Voice replies muted — tap to turn on",
                            tint = if (autoSpeakReplies) NovaCyan else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onNewChat,
                        modifier = Modifier.testTag("new_chat_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AddComment,
                            contentDescription = "New conversation",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Scrollable Orb + Transcript Area
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Hero Orb Section
                item(key = "hero_orb") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        NovaOrb(
                            state = uiState.orbState,
                            audioLevel = audioLevel,
                            size = if (messages.isEmpty()) 238.dp else 172.dp,
                            onClick = {
                                if (isBusy) onStopClick() else onMicClick()
                            }
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        StatusPill(
                            text = if (voiceAgentActive) "VOICE AGENT · ${uiState.orbState.name}" else uiState.orbState.name,
                            dotColor = if (voiceAgentActive) NovaCyan else statusDotColor
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = uiState.statusText,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = fontFamilyForText(uiState.statusText)
                            ),
                            color = if (uiState.orbState == OrbState.ERROR) NovaErrorSoft
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        AnimatedVisibility(
                            visible = voiceAgentActive,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            AssistChip(
                                onClick = onStopClick,
                                label = {
                                    Text(
                                        "Continuous mode active · Say \"Stop\" or tap to end",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.GraphicEq,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = NovaCyan
                                    )
                                },
                                shape = RoundedCornerShape(50),
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = NovaCyan.copy(alpha = 0.14f),
                                    labelColor = NovaCyan
                                ),
                                border = BorderStroke(1.dp, NovaCyan.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .padding(top = 8.dp)
                                    .testTag("end_voice_agent_chip")
                            )
                        }

                        AnimatedVisibility(
                            visible = uiState.errorMessage != null,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Surface(
                                modifier = Modifier
                                    .padding(top = 10.dp)
                                    .fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = NovaErrorContainer,
                                border = BorderStroke(1.dp, NovaError.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = uiState.errorMessage.orEmpty(),
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NovaErrorSoft
                                )
                            }
                        }

                        // Quick Tool Shortcuts Row
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            QuickToolChip("Search", Icons.Default.Public) { onQuickToolClick(ToolType.WEB_SEARCH) }
                            QuickToolChip("Remind", Icons.Default.Alarm) { onQuickToolClick(ToolType.REMINDER) }
                            QuickToolChip("Calc", Icons.Default.Calculate) { onQuickToolClick(ToolType.CALCULATOR) }
                            QuickToolChip("Note", Icons.Default.NoteAdd) { onQuickToolClick(ToolType.NOTES) }
                            QuickToolChip("Apps", Icons.Default.Apps) { onQuickToolClick(ToolType.APP_LAUNCHER) }
                            QuickToolChip("Settings", Icons.Default.Settings) { onQuickToolClick(ToolType.DEVICE_SETTINGS) }
                        }
                    }
                }

                // Memory Suggestion Banner
                if (!uiState.suggestedMemory.isNullOrBlank()) {
                    item(key = "memory_suggest") {
                        GlassCard(
                            borderColor = NovaCyan.copy(alpha = 0.45f)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.Psychology, contentDescription = null, tint = NovaCyan)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Save to Memory?",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = NovaCyan
                                    )
                                    Text(
                                        text = uiState.suggestedMemory,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = fontFamilyForText(uiState.suggestedMemory)
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(onClick = onDismissMemory) { Text("Skip") }
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = onAcceptMemory,
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet)
                                ) {
                                    Text("Approve & Save")
                                }
                            }
                        }
                    }
                }

                // Live Conversation Transcript
                items(messages, key = { it.id }) { msg ->
                    TranscriptBubble(
                        message = msg,
                        onReplay = { onReplayMessage(msg) },
                        onOpenSource = { url ->
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        }
                    )
                }

                // Active streaming reply indicator
                if (uiState.orbState == OrbState.THINKING && uiState.streamingReply.isNotBlank()) {
                    item(key = "streaming_bubble") {
                        TranscriptBubble(
                            message = ChatMessage(
                                id = -1,
                                conversationId = -1,
                                role = "assistant",
                                content = uiState.streamingReply,
                                toolName = uiState.activeToolBanner,
                                sources = uiState.lastSources
                            ),
                            onReplay = {},
                            onOpenSource = { url ->
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }
                            }
                        )
                    }
                }
            }

            // Bottom Voice + Text Control Dock
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = NovaSurfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, NovaSurfaceBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("home_text_input"),
                            placeholder = {
                                Text(
                                    text = "Ask in English or বাংলা...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricViolet,
                                unfocusedBorderColor = NovaSurfaceBorder,
                                focusedContainerColor = NovaBackground,
                                unfocusedContainerColor = NovaBackground
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (inputText.isNotBlank()) {
                                        onSendText(inputText)
                                        inputText = ""
                                    }
                                }
                            )
                        )

                        if (inputText.isNotBlank()) {
                            FilledIconButton(
                                onClick = {
                                    onSendText(inputText)
                                    inputText = ""
                                },
                                modifier = Modifier
                                    .size(50.dp)
                                    .testTag("send_text_button"),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = ElectricViolet
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Send message",
                                    tint = Color.White
                                )
                            }
                        } else if (isBusy) {
                            FilledIconButton(
                                onClick = onStopClick,
                                modifier = Modifier
                                    .size(50.dp)
                                    .testTag("stop_voice_button"),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = NovaError
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Stop,
                                    contentDescription = "Stop listening or speaking",
                                    tint = Color.White
                                )
                            }
                        } else {
                            FilledIconButton(
                                onClick = onMicClick,
                                modifier = Modifier
                                    .size(50.dp)
                                    .testTag("mic_button"),
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = ElectricViolet
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = "Tap to talk",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickToolChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = NovaCyan
            )
        },
        shape = RoundedCornerShape(50),
        colors = AssistChipDefaults.assistChipColors(
            containerColor = NovaSurfaceGlass,
            labelColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.dp, NovaSurfaceBorder)
    )
}

@Composable
private fun TranscriptBubble(
    message: ChatMessage,
    onReplay: () -> Unit,
    onOpenSource: (String) -> Unit
) {
    val isUser = message.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 320.dp),
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            color = if (isUser) ElectricVioletDeep.copy(alpha = 0.85f) else NovaSurfaceElevated,
            border = BorderStroke(
                1.dp,
                if (isUser) ElectricViolet.copy(alpha = 0.55f) else NovaSurfaceBorder
            )
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                if (!isUser) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(NovaCyan)
                            )
                            Text(
                                text = if (!message.toolName.isNullOrBlank()) "NOVA · ${message.toolName.replace('_', ' ').uppercase()}" else "NOVA AI",
                                style = MaterialTheme.typography.labelSmall,
                                color = NovaCyan,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (message.id > 0) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable { onReplay() }
                                    .testTag("replay_message_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Listen to reply",
                                    tint = NovaCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = fontFamilyForText(message.content)
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (!message.imagePath.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    GeneratedChatImageCard(
                        imagePath = message.imagePath,
                        caption = message.content
                    )
                }

                if (message.sources.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "WEB SOURCES",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    message.sources.take(4).forEach { source ->
                        SourceLinkRow(source, onOpenSource)
                    }
                }
            }
        }
    }
}

@Composable
private fun GeneratedChatImageCard(
    imagePath: String,
    caption: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = imagePath) {
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(imagePath)?.asImageBitmap() }.getOrNull()
        }
    }

    bitmap?.let { bmp ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Image(
                bitmap = bmp,
                contentDescription = caption.take(100).ifBlank { "Generated image" },
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable {
                        OpenAiImageGenerator.shareImage(context, imagePath, caption)
                    }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AssistChip(
                    onClick = {
                        scope.launch {
                            OpenAiImageGenerator.saveToGallery(context, imagePath, "NOVA_ChatGPT").fold(
                                onSuccess = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() },
                                onFailure = { e -> Toast.makeText(context, e.message ?: "Save failed", Toast.LENGTH_SHORT).show() }
                            )
                        }
                    },
                    label = { Text("Save") },
                    leadingIcon = {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp), tint = NovaCyan)
                    },
                    shape = RoundedCornerShape(50),
                    colors = AssistChipDefaults.assistChipColors(containerColor = NovaSurfaceGlass, labelColor = NovaCyan),
                    border = BorderStroke(1.dp, NovaCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("save_generated_image_chip")
                )
                AssistChip(
                    onClick = {
                        OpenAiImageGenerator.shareImage(context, imagePath, caption).onFailure { e ->
                            Toast.makeText(context, e.message ?: "Share failed", Toast.LENGTH_SHORT).show()
                        }
                    },
                    label = { Text("Share") },
                    leadingIcon = {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = NovaCyan)
                    },
                    shape = RoundedCornerShape(50),
                    colors = AssistChipDefaults.assistChipColors(containerColor = NovaSurfaceGlass, labelColor = NovaCyan),
                    border = BorderStroke(1.dp, NovaCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("share_generated_image_chip")
                )
            }
        }
    }
}

@Composable
private fun SourceLinkRow(source: SourceLink, onOpen: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(NovaSurfaceGlass)
            .clickable { onOpen(source.url) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = "Open source link",
            modifier = Modifier.size(14.dp),
            tint = NovaCyan
        )
        Text(
            text = source.title,
            style = MaterialTheme.typography.bodyMedium,
            color = NovaCyan,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
