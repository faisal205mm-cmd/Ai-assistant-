package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.ConnectedApp
import com.example.domain.model.ConnectedAppEvent
import com.example.domain.model.LaunchableApp
import com.example.tools.ConnectedAppMetadataReader
import com.example.tools.ConnectedAppNotificationService
import com.example.ui.components.AppIconImage
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.NovaCyan
import com.example.ui.theme.NovaError
import com.example.ui.theme.NovaErrorSoft
import com.example.ui.theme.NovaSuccess
import com.example.ui.theme.NovaSurfaceBorder
import com.example.ui.theme.NovaSurfaceElevated
import com.example.ui.theme.NovaSurfaceGlass
import com.example.ui.theme.fontFamilyForText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectedAppDataSheet(
    app: ConnectedApp,
    events: List<ConnectedAppEvent>,
    notificationAccessEnabled: Boolean,
    onOpenNotificationSettings: () -> Unit,
    onLaunchApp: (LaunchableApp) -> Unit,
    onOpenAppInfo: (String) -> Unit,
    onDisconnect: (ConnectedApp) -> Unit,
    onAddManualEntry: (ConnectedApp, String, String) -> Unit,
    onDeleteEvent: (Long) -> Unit,
    onClearEvents: (String) -> Unit,
    onAskNovaAboutApp: (ConnectedApp, List<ConnectedAppEvent>) -> Unit,
    onRunSmartCommand: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var sourceFilter by rememberSaveable { mutableStateOf("all") }
    var showAddDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var activeSmartAction by remember { mutableStateOf<String?>(null) }

    val lowerId = remember(app.packageName, app.appName) {
        "${app.packageName} ${app.appName}".lowercase()
    }
    val isWhatsApp = "whatsapp" in lowerId
    val isYouTube = "youtube" in lowerId
    val isNotebookLm = "notebooklm" in lowerId || "notebook lm" in lowerId || "tailwind" in lowerId
    val isChatGpt = "chatgpt" in lowerId || "openai" in lowerId
    val isGoogle = "googlequicksearchbox" in lowerId || app.appName.equals("Google", true) || "chrome" in lowerId

    val metadata = remember(app.packageName) {
        ConnectedAppMetadataReader.read(context, app.packageName, app.appName)
    }

    val filteredEvents = remember(events, sourceFilter) {
        when (sourceFilter) {
            "notification" -> events.filter { it.source == "notification" }
            "shared" -> events.filter { it.source == "shared" || it.source == "manual" }
            else -> events
        }
    }

    val notifCount = remember(events) { events.count { it.source == "notification" } }
    val sharedCount = remember(events) { events.count { it.source == "shared" || it.source == "manual" } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NovaSurfaceElevated,
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // App header with icon, metadata & quick actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppIconImage(
                    packageName = app.packageName,
                    appName = app.appName,
                    size = 52.dp,
                    cornerRadius = 14.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.appName,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "v${metadata.versionName} · ${app.packageName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NovaCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (metadata.updatedAt > 0L) {
                        val updatedStr = remember(metadata.updatedAt) {
                            SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(metadata.updatedAt))
                        }
                        Text(
                            text = "Updated $updatedStr · ${events.size} saved item(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = { onOpenAppInfo(app.packageName) },
                    modifier = Modifier.testTag("connected_app_info_button")
                ) {
                    Icon(Icons.Default.Settings, contentDescription = "App info settings", tint = NovaCyan)
                }
            }

            // Action strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onLaunchApp(LaunchableApp(app.appName, app.packageName)) },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                    modifier = Modifier.testTag("connected_app_open_button")
                ) {
                    Icon(Icons.Default.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open App")
                }
                OutlinedButton(
                    onClick = {
                        onAskNovaAboutApp(app, events)
                        onDismiss()
                    },
                    border = BorderStroke(1.dp, NovaCyan.copy(alpha = 0.65f)),
                    modifier = Modifier.testTag("connected_app_ask_nova_button")
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp), tint = NovaCyan)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Ask NOVA", color = NovaCyan)
                }
                OutlinedButton(
                    onClick = { showAddDialog = true },
                    modifier = Modifier.testTag("connected_app_add_data_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save Data")
                }
                OutlinedButton(
                    onClick = {
                        onDisconnect(app)
                        onDismiss()
                    },
                    border = BorderStroke(1.dp, NovaError.copy(alpha = 0.65f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NovaError)
                ) {
                    Text("Disconnect")
                }
            }

            // Contextual smart actions tailored to this connected app
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when {
                    isWhatsApp -> {
                        Button(
                            onClick = { activeSmartAction = "wa_call" },
                            colors = ButtonDefaults.buttonColors(containerColor = NovaSuccess),
                            modifier = Modifier.testTag("smart_action_wa_call")
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.Black)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Call via WhatsApp", color = Color.Black)
                        }
                        OutlinedButton(
                            onClick = { activeSmartAction = "wa_msg" },
                            border = BorderStroke(1.dp, NovaSuccess.copy(alpha = 0.65f)),
                            modifier = Modifier.testTag("smart_action_wa_msg")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = NovaSuccess)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Send Message", color = NovaSuccess)
                        }
                    }
                    isYouTube -> {
                        Button(
                            onClick = { activeSmartAction = "yt_best" },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                            modifier = Modifier.testTag("smart_action_yt_best")
                        ) {
                            Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Find Best Video")
                        }
                        OutlinedButton(
                            onClick = { activeSmartAction = "notebooklm" },
                            border = BorderStroke(1.dp, NovaCyan.copy(alpha = 0.65f))
                        ) {
                            Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp), tint = NovaCyan)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Audio Overview", color = NovaCyan)
                        }
                    }
                    isNotebookLm -> {
                        Button(
                            onClick = { activeSmartAction = "notebooklm" },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                            modifier = Modifier.testTag("smart_action_notebooklm")
                        ) {
                            Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Video Audio Overview")
                        }
                    }
                    isChatGpt -> {
                        Button(
                            onClick = { activeSmartAction = "chatgpt_img" },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                            modifier = Modifier.testTag("smart_action_chatgpt_image")
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Generate Image")
                        }
                        OutlinedButton(
                            onClick = { activeSmartAction = "share_to_app" },
                            border = BorderStroke(1.dp, NovaCyan.copy(alpha = 0.65f))
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = NovaCyan)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Ask ChatGPT", color = NovaCyan)
                        }
                    }
                    isGoogle -> {
                        Button(
                            onClick = { activeSmartAction = "google_search" },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet)
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Search Google")
                        }
                    }
                    else -> {
                        Button(
                            onClick = { activeSmartAction = "share_to_app" },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                            modifier = Modifier.testTag("smart_action_share_app")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Send to ${app.appName}")
                        }
                    }
                }
            }

            // Notification Access Status Banner
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = NovaSurfaceGlass,
                border = BorderStroke(
                    1.dp,
                    if (notificationAccessEnabled) NovaSuccess.copy(alpha = 0.45f) else NovaErrorSoft.copy(alpha = 0.55f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (notificationAccessEnabled) Icons.Default.CheckCircle else Icons.Default.NotificationsOff,
                        contentDescription = null,
                        tint = if (notificationAccessEnabled) NovaSuccess else NovaErrorSoft,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (notificationAccessEnabled) {
                                "Live notification access is ON"
                            } else {
                                "Enable Notification Access to see live data"
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            text = if (notificationAccessEnabled) {
                                "New messages & alerts from ${app.appName} appear here automatically (OTPs skipped)."
                            } else {
                                "Android blocks direct access to other apps' private storage. Allow Notification Access or share text/links into NOVA AI."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!notificationAccessEnabled) {
                        Button(
                            onClick = onOpenNotificationSettings,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                            modifier = Modifier.testTag("enable_notification_access_button")
                        ) {
                            Text("Enable")
                        }
                    }
                }
            }

            // Filter row + Clear button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = sourceFilter == "all",
                        onClick = { sourceFilter = "all" },
                        label = { Text("All (${events.size})") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricViolet,
                            selectedLabelColor = Color.White,
                            labelColor = NovaCyan
                        )
                    )
                    FilterChip(
                        selected = sourceFilter == "notification",
                        onClick = { sourceFilter = "notification" },
                        label = { Text("Alerts ($notifCount)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricViolet,
                            selectedLabelColor = Color.White,
                            labelColor = NovaCyan
                        )
                    )
                    FilterChip(
                        selected = sourceFilter == "shared",
                        onClick = { sourceFilter = "shared" },
                        label = { Text("Shared ($sharedCount)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricViolet,
                            selectedLabelColor = Color.White,
                            labelColor = NovaCyan
                        )
                    )
                }
                if (events.isNotEmpty()) {
                    TextButton(onClick = { showClearConfirm = true }) {
                        Text("Clear", color = NovaError)
                    }
                }
            }

            // Data items list
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (filteredEvents.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = NovaCyan.copy(alpha = 0.7f),
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = "No captured data for ${app.appName} yet",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "New notifications from ${app.appName} will show up here when Notification Access is enabled, or tap Share → NOVA AI inside ${app.appName}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredEvents, key = { it.id }) { item ->
                            val timeStr = remember(item.timestamp) {
                                SimpleDateFormat("dd MMM · hh:mm a", Locale.getDefault()).format(Date(item.timestamp))
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = NovaSurfaceGlass,
                                border = BorderStroke(1.dp, NovaSurfaceBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (!ConnectedAppNotificationService.tryOpenOriginalNotification(item.notificationKey)) {
                                            onLaunchApp(LaunchableApp(app.appName, app.packageName))
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = if (item.source == "notification") Icons.Default.Notifications else Icons.Default.Share,
                                        contentDescription = null,
                                        tint = if (item.source == "notification") NovaCyan else ElectricViolet,
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(18.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title.ifBlank { item.appName },
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontFamily = fontFamilyForText(item.title)
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (item.content.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = item.content,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontFamily = fontFamilyForText(item.content)
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 4,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "${item.source.replaceFirstChar { it.uppercase() }} · $timeStr",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = NovaCyan.copy(alpha = 0.85f)
                                        )
                                    }
                                    IconButton(onClick = { onDeleteEvent(item.id) }) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Delete item",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Tap any item to jump back to ${app.appName}. Private internal app storage stays protected by Android.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showAddDialog) {
        var title by rememberSaveable { mutableStateOf("") }
        var body by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Save Data for ${app.appName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title / Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Text, note, or link") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddManualEntry(app, title.ifBlank { "${app.appName} note" }, body)
                        showAddDialog = false
                    },
                    enabled = body.isNotBlank() || title.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear ${app.appName} Data?") },
            text = { Text("Removes all saved notifications and shared items for ${app.appName} inside NOVA AI. Does not affect the original app.") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearEvents(app.packageName)
                        showClearConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = NovaError)
                ) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }

    activeSmartAction?.let { actionKey ->
        var inputA by rememberSaveable(actionKey) { mutableStateOf("") }
        var inputB by rememberSaveable(actionKey) { mutableStateOf("") }
        val (dialogTitle, labelA, hintA, needsB, labelB, buttonText) = when (actionKey) {
            "wa_call" -> SmartActionUi("WhatsApp Call", "Contact name or phone number", "e.g. Rahim or 01712345678", false, "", "Call Now")
            "wa_msg" -> SmartActionUi("WhatsApp Message", "Contact name or phone number", "e.g. Rahim", true, "Message text", "Send")
            "yt_best" -> SmartActionUi("Find Best YouTube Video", "Topic to search", "e.g. Python tutorial Bangla", false, "", "Find Best")
            "notebooklm" -> SmartActionUi("NotebookLM Audio Overview", "YouTube video link or topic", "Paste YouTube URL or write topic...", false, "", "Create Overview")
            "chatgpt_img" -> SmartActionUi("Generate Image with ChatGPT", "Describe the image", "e.g. A glowing futuristic Dhaka skyline at night", false, "", "Generate")
            "google_search" -> SmartActionUi("Google Search", "What to search?", "e.g. Dhaka weather today", false, "", "Search")
            else -> SmartActionUi("Send to ${app.appName}", "Prompt, text, or link", "Write what to send to ${app.appName}...", false, "", "Send Now")
        }

        AlertDialog(
            onDismissRequest = { activeSmartAction = null },
            title = { Text(dialogTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = inputA,
                        onValueChange = { inputA = it },
                        label = { Text(labelA) },
                        placeholder = { Text(hintA) },
                        singleLine = !needsB && actionKey != "share_to_app" && actionKey != "chatgpt_img",
                        minLines = if (actionKey == "share_to_app" || actionKey == "chatgpt_img") 2 else 1,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (needsB) {
                        OutlinedTextField(
                            value = inputB,
                            onValueChange = { inputB = it },
                            label = { Text(labelB) },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val a = inputA.trim()
                        val b = inputB.trim()
                        val cmd = when (actionKey) {
                            "wa_call" -> "WhatsApp e $a ke call dao"
                            "wa_msg" -> "WhatsApp e $a ke message dao: $b"
                            "yt_best" -> "YouTube e $a best video konta"
                            "notebooklm" -> "NotebookLM diye $a er audio overview banao"
                            "chatgpt_img" -> "ChatGPT diye $a image generate kore dao"
                            "google_search" -> "Google e $a search koro"
                            else -> "Send this to ${app.appName}: $a"
                        }
                        activeSmartAction = null
                        onDismiss()
                        onRunSmartCommand(cmd)
                    },
                    enabled = inputA.isNotBlank() && (!needsB || inputB.isNotBlank()),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet)
                ) {
                    Text(buttonText)
                }
            },
            dismissButton = {
                TextButton(onClick = { activeSmartAction = null }) { Text("Cancel") }
            }
        )
    }
}

private data class SmartActionUi(
    val title: String,
    val labelA: String,
    val hintA: String,
    val needsB: Boolean,
    val labelB: String,
    val buttonText: String
)
