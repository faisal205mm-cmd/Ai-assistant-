package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import com.example.domain.model.ConnectedApp
import com.example.domain.model.ConnectedAppEvent
import com.example.domain.model.LaunchableApp
import com.example.domain.model.NoteItem
import com.example.domain.model.ReminderItem
import com.example.domain.model.ReminderParseResult
import com.example.domain.model.SettingShortcut
import com.example.domain.model.ToolExecutionResult
import com.example.domain.model.ToolType
import com.example.ui.components.AppIconImage
import com.example.ui.components.SectionHeader
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.NovaCyan
import com.example.ui.theme.NovaErrorSoft
import com.example.ui.theme.NovaSurfaceBorder
import com.example.ui.theme.NovaSurfaceGlass

@Composable
fun ToolsScreen(
    selectedTool: ToolType,
    onSelectTool: (ToolType) -> Unit,
    webResult: ToolExecutionResult?,
    isWebSearching: Boolean,
    onWebSearch: (String) -> Unit,
    reminders: List<ReminderItem>,
    onCreateReminder: (String, String, (ReminderParseResult) -> Unit) -> Unit,
    onToggleReminder: (ReminderItem) -> Unit,
    onUpdateReminder: (ReminderItem) -> Unit,
    onDeleteReminder: (ReminderItem) -> Unit,
    calcOutput: String,
    calcError: String?,
    onEvaluateCalc: (String) -> Unit,
    onFinanceResult: (String?, String?) -> Unit,
    notes: List<NoteItem>,
    onAddNote: (String, String) -> Unit,
    onUpdateNote: (NoteItem) -> Unit,
    onDeleteNote: (Long) -> Unit,
    installedApps: List<LaunchableApp>,
    isLoadingApps: Boolean = false,
    connectedApps: List<ConnectedApp>,
    connectedAppEvents: List<ConnectedAppEvent> = emptyList(),
    notificationAccessEnabled: Boolean = false,
    onOpenNotificationSettings: () -> Unit = {},
    onOpenAppInfo: (String) -> Unit = {},
    onAddManualAppEntry: (ConnectedApp, String, String) -> Unit = { _, _, _ -> },
    onDeleteAppEvent: (Long) -> Unit = {},
    onClearAppEvents: (String, String) -> Unit = { _, _ -> },
    onAskNovaAboutApp: (ConnectedApp, List<ConnectedAppEvent>) -> Unit = { _, _ -> },
    onRunSmartCommand: (String) -> Unit = {},
    contactsGranted: Boolean,
    onRequestContactsPermission: () -> Unit,
    onRunAppAction: (String, String, String, String, (String, Boolean) -> Unit) -> Unit,
    onRefreshApps: () -> Unit,
    onLaunchApp: (LaunchableApp) -> Unit,
    onConnectApp: (LaunchableApp, String) -> Unit,
    onDisconnectApp: (ConnectedApp) -> Unit,
    settingShortcuts: List<SettingShortcut>,
    onOpenSetting: (SettingShortcut) -> Unit
) {
    var showConnectDialog by remember { mutableStateOf(false) }
    var inspectingApp by remember { mutableStateOf<ConnectedApp?>(null) }
    val eventCounts = remember(connectedAppEvents) {
        connectedAppEvents.groupingBy { it.packageName }.eachCount()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 680.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionHeader(
            title = "AI Tools",
            subtitle = if (connectedApps.isEmpty()) "Tap + to connect any mobile app"
            else "${connectedApps.size} connected app(s) · Tap + to add more",
            action = {
                FilledIconButton(
                    onClick = {
                        onRefreshApps()
                        showConnectDialog = true
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("connect_app_button"),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = ElectricViolet,
                        contentColor = Color.White
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Connect mobile app"
                    )
                }
            }
        )

        // Connected apps Data Hub strip — tap any chip to inspect its live data & actions
        if (connectedApps.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                connectedApps.forEach { app ->
                    val count = eventCounts[app.packageName] ?: 0
                    val baseLabel = app.alias.ifBlank { app.appName }
                    val label = if (count > 0) "$baseLabel ($count)" else baseLabel
                    AssistChip(
                        onClick = { inspectingApp = app },
                        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
                        leadingIcon = {
                            AppIconImage(
                                packageName = app.packageName,
                                appName = app.appName,
                                size = 22.dp,
                                cornerRadius = 6.dp
                            )
                        },
                        shape = RoundedCornerShape(50),
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = NovaSurfaceGlass,
                            labelColor = MaterialTheme.colorScheme.onSurface
                        ),
                        border = BorderStroke(1.dp, NovaCyan.copy(alpha = 0.45f)),
                        modifier = Modifier.testTag("connected_chip_${app.packageName}")
                    )
                }
            }

            if (!notificationAccessEnabled) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NovaSurfaceGlass,
                    border = BorderStroke(1.dp, NovaErrorSoft.copy(alpha = 0.45f)),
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
                            Icons.Default.NotificationsOff,
                            contentDescription = null,
                            tint = NovaErrorSoft,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Enable Notification Access to read live alerts from connected apps.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = onOpenNotificationSettings,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet)
                        ) {
                            Text("Enable")
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToolType.entries.forEach { tool ->
                FilterChip(
                    selected = selectedTool == tool,
                    onClick = { onSelectTool(tool) },
                    label = { Text(tool.title) },
                    modifier = Modifier.testTag("tool_tab_${tool.id}"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ElectricViolet,
                        selectedLabelColor = Color.White,
                        labelColor = NovaCyan
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selectedTool == tool,
                        borderColor = NovaSurfaceBorder
                    )
                )
            }
        }

        when (selectedTool) {
            ToolType.WEB_SEARCH -> WebSearchPanel(webResult, isWebSearching, onWebSearch)
            ToolType.REMINDER -> RemindersPanel(reminders, onCreateReminder, onToggleReminder, onUpdateReminder, onDeleteReminder)
            ToolType.CALCULATOR -> CalculatorPanel(calcOutput, calcError, onEvaluateCalc, onFinanceResult)
            ToolType.NOTES -> NotesPanel(notes, onAddNote, onUpdateNote, onDeleteNote)
            ToolType.APP_LAUNCHER -> {
                QuickAppActionCard(
                    contactsGranted = contactsGranted,
                    onRequestContactsPermission = onRequestContactsPermission,
                    onRunAction = onRunAppAction
                )
                Spacer(modifier = Modifier.height(6.dp))
                AppLauncherPanel(
                    apps = installedApps,
                    connectedApps = connectedApps,
                    eventCounts = eventCounts,
                    onRefresh = onRefreshApps,
                    onLaunch = onLaunchApp,
                    onConnect = onConnectApp,
                    onDisconnect = onDisconnectApp,
                    onInspectConnectedApp = { inspectingApp = it }
                )
            }
            ToolType.DEVICE_SETTINGS -> DeviceSettingsPanel(settingShortcuts, onOpenSetting)
        }

        Spacer(modifier = Modifier.height(24.dp))
    }

    if (showConnectDialog) {
        ConnectAppDialog(
            installedApps = installedApps,
            isLoadingApps = isLoadingApps,
            connectedApps = connectedApps,
            onRefresh = onRefreshApps,
            onConnect = onConnectApp,
            onDisconnect = onDisconnectApp,
            onInspectConnectedApp = { inspectingApp = it },
            onDismiss = { showConnectDialog = false }
        )
    }

    inspectingApp?.let { target ->
        val appEvents = remember(connectedAppEvents, target.packageName) {
            connectedAppEvents.filter { it.packageName == target.packageName }
        }
        ConnectedAppDataSheet(
            app = target,
            events = appEvents,
            notificationAccessEnabled = notificationAccessEnabled,
            onOpenNotificationSettings = onOpenNotificationSettings,
            onLaunchApp = onLaunchApp,
            onOpenAppInfo = onOpenAppInfo,
            onDisconnect = onDisconnectApp,
            onAddManualEntry = onAddManualAppEntry,
            onDeleteEvent = onDeleteAppEvent,
            onClearEvents = { pkg -> onClearAppEvents(pkg, target.appName) },
            onAskNovaAboutApp = onAskNovaAboutApp,
            onRunSmartCommand = onRunSmartCommand,
            onDismiss = { inspectingApp = null }
        )
    }
}
