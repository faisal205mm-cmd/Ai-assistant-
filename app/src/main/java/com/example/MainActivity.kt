package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.compose.rememberNavController
import com.example.core.NovaConstants
import com.example.core.configureAppCheck
import com.example.domain.model.ToolType
import com.example.tools.ConnectedAppMetadataReader
import com.example.tools.ConnectedAppNotificationService
import com.example.tools.OpenAiImageGenerator
import com.example.ui.components.ConfirmationModal
import com.example.ui.screens.ChatHistoryDrawerSheet
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MemoryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.NovaBackground
import com.example.ui.theme.NovaCyan
import com.example.ui.theme.NovaSurface
import com.example.ui.theme.NovaSurfaceElevated
import com.example.ui.theme.NovaTextSecondary
import com.example.ui.theme.NovaTheme
import com.example.ui.viewmodel.NovaViewModel

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val navDestinations = listOf(
    NavDestination(NovaConstants.ROUTE_HOME, R.string.nav_home, Icons.Filled.GraphicEq, Icons.Outlined.GraphicEq),
    NavDestination(NovaConstants.ROUTE_MEMORY, R.string.nav_memory, Icons.Filled.Psychology, Icons.Outlined.Psychology),
    NavDestination(NovaConstants.ROUTE_TOOLS, R.string.nav_tools, Icons.Filled.Build, Icons.Outlined.Build),
    NavDestination(NovaConstants.ROUTE_SETTINGS, R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Required Firebase App Check initialization with launch Intent before any UI/ViewModels
        configureAppCheck(this, intent)

        // STEP 2: Enable Edge-to-Edge layout
        enableEdgeToEdge()

        val sharedPayload = extractSharedPayload(intent)
        val sharedImagePayload = extractSharedImagePayload(intent)
        setContent {
            NovaTheme {
                NovaAppRoot(
                    launchedFromWakeWord = intent?.getBooleanExtra("from_wakeword", false) == true,
                    initialSharedPayload = sharedPayload,
                    initialSharedImage = sharedImagePayload
                )
            }
        }
    }

    private fun extractSharedPayload(src: Intent?): Triple<String, String, String?>? {
        if (src?.action != Intent.ACTION_SEND) return null
        if (src.type?.startsWith("image/") == true) return null
        val text = src.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (text.isBlank()) return null
        val subject = src.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val refPkg = referrer?.host?.takeIf { it.isNotBlank() && it != packageName }
        return Triple(subject, text, refPkg)
    }

    private fun extractSharedImagePayload(src: Intent?): Triple<Uri, String, String?>? {
        if (src?.action != Intent.ACTION_SEND) return null
        if (src.type?.startsWith("image/") != true) return null
        val uri: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            src.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            src.getParcelableExtra(Intent.EXTRA_STREAM)
        } ?: return null
        val caption = src.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val refPkg = referrer?.host?.takeIf { it.isNotBlank() && it != packageName }
        return Triple(uri, caption, refPkg)
    }
}

@Composable
private fun NovaAppRoot(
    launchedFromWakeWord: Boolean,
    initialSharedPayload: Triple<String, String, String?>? = null,
    initialSharedImage: Triple<Uri, String, String?>? = null,
    vm: NovaViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: NovaConstants.ROUTE_HOME

    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val messages by vm.currentMessages.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val activeConvId by vm.activeConversationId.collectAsStateWithLifecycle()
    val memories by vm.memories.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    val reminders by vm.reminders.collectAsStateWithLifecycle()
    val connectedApps by vm.connectedApps.collectAsStateWithLifecycle()
    val connectedAppEvents by vm.connectedAppEvents.collectAsStateWithLifecycle()
    val audioLevel by vm.audioLevel.collectAsStateWithLifecycle()
    val availableVoices by vm.availableVoices.collectAsStateWithLifecycle()
    val activeTtsEngineName by vm.activeTtsEngineName.collectAsStateWithLifecycle()
    val hasBanglaVoice by vm.hasBanglaVoice.collectAsStateWithLifecycle()
    val wakeWordActive by vm.wakeWordActive.collectAsStateWithLifecycle()
    val wakeWordStatus by vm.wakeWordStatus.collectAsStateWithLifecycle()
    val voiceAgentActive by vm.voiceAgentActive.collectAsStateWithLifecycle()
    val hasCustomApiKey by vm.hasCustomApiKey.collectAsStateWithLifecycle()
    val customApiKeyMask by vm.customApiKeyMask.collectAsStateWithLifecycle()
    val isTestingApiKey by vm.isTestingApiKey.collectAsStateWithLifecycle()
    val apiKeyFeedback by vm.apiKeyFeedback.collectAsStateWithLifecycle()
    val hasOpenAiApiKey by vm.hasOpenAiApiKey.collectAsStateWithLifecycle()
    val openAiApiKeyMask by vm.openAiApiKeyMask.collectAsStateWithLifecycle()
    val isTestingOpenAiKey by vm.isTestingOpenAiKey.collectAsStateWithLifecycle()
    val openAiKeyFeedback by vm.openAiKeyFeedback.collectAsStateWithLifecycle()

    var notificationAccessEnabled by remember {
        mutableStateOf(ConnectedAppNotificationService.isAccessEnabled(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.onAppForegrounded()
                Lifecycle.Event.ON_RESUME -> {
                    notificationAccessEnabled = ConnectedAppNotificationService.isAccessEnabled(context)
                }
                Lifecycle.Event.ON_STOP -> vm.onAppBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(initialSharedPayload) {
        initialSharedPayload?.let { (subject, text, refPkg) ->
            vm.importSharedContent(subject, text, refPkg)
        }
    }

    LaunchedEffect(initialSharedImage) {
        initialSharedImage?.let { (uri, caption, refPkg) ->
            val copiedPath = OpenAiImageGenerator.copyIncomingImageToInternal(context, uri)
            if (copiedPath != null) {
                vm.importSharedImage(copiedPath, caption, refPkg)
            } else {
                vm.showToast("Could not read the shared image.")
            }
        }
    }

    var selectedTool by remember { mutableStateOf(ToolType.WEB_SEARCH) }
    var showMicRationale by remember { mutableStateOf(false) }

    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var notifGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var contactsGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var showContactsRationale by remember { mutableStateOf(false) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        if (granted) {
            vm.startVoiceListening()
        } else {
            vm.showToast("Microphone permission denied. You can still type to NOVA AI.")
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
        vm.showToast(if (granted) "Notifications enabled for reminders" else "Notifications denied — reminder alerts won't appear.")
    }

    val contactsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        contactsGranted = granted
        if (granted) {
            vm.onContactsPermissionGranted()
            vm.showToast("Contacts indexed for voice calling & WhatsApp messaging")
        } else {
            vm.showToast("Contacts permission denied. You can still enter phone numbers manually.")
        }
    }

    val callPhoneLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.onCallPhonePermissionResult(granted)
        if (!granted) {
            vm.showToast("Opening dialer instead. Enable Phone permission for direct voice calling.")
        }
    }

    val sendSmsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.onSendSmsPermissionResult(granted)
        if (!granted) {
            vm.showToast("Opening SMS app instead. Enable SMS permission for direct voice sending.")
        }
    }

    LaunchedEffect(launchedFromWakeWord) {
        if (launchedFromWakeWord && micGranted) {
            vm.startVoiceListening()
        }
    }

    LaunchedEffect(uiState.requestContactsPermission) {
        if (uiState.requestContactsPermission) {
            showContactsRationale = true
            vm.consumeContactsPermissionPrompt()
        }
    }

    LaunchedEffect(uiState.requestCallPhonePermission) {
        if (uiState.requestCallPhonePermission) {
            vm.consumeCallPhonePermissionPrompt()
            callPhoneLauncher.launch(Manifest.permission.CALL_PHONE)
        }
    }

    LaunchedEffect(uiState.requestSendSmsPermission) {
        if (uiState.requestSendSmsPermission) {
            vm.consumeSendSmsPermissionPrompt()
            sendSmsLauncher.launch(Manifest.permission.SEND_SMS)
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.toastMessage) {
        val msg = uiState.toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.consumeToast()
    }

    val triggerVoiceCapture = {
        if (micGranted) {
            vm.startVoiceListening()
        } else {
            showMicRationale = true
        }
    }

    val navigateTo: (String) -> Unit = { route ->
        if (route != currentRoute) {
            navController.navigate(route) {
                popUpTo(NovaConstants.ROUTE_HOME) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()

    BackHandler(enabled = drawerState.isOpen) {
        coroutineScope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = true,
        scrimColor = Color.Black.copy(alpha = 0.65f),
        drawerContent = {
            ChatHistoryDrawerSheet(
                conversations = conversations,
                activeConversationId = activeConvId,
                onSelectConversation = { id ->
                    vm.selectConversation(id)
                    coroutineScope.launch { drawerState.close() }
                    navigateTo(NovaConstants.ROUTE_HOME)
                },
                onDeleteConversation = { vm.deleteConversation(it) },
                onNewConversation = {
                    vm.startNewConversation()
                    coroutineScope.launch { drawerState.close() }
                    navigateTo(NovaConstants.ROUTE_HOME)
                },
                onCloseDrawer = {
                    coroutineScope.launch { drawerState.close() }
                }
            )
        }
    ) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 840.dp

        Scaffold(
            containerColor = NovaBackground,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!isExpanded) {
                    NavigationBar(
                        containerColor = NovaSurface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        navDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = NovaCyan,
                                    selectedTextColor = NovaCyan,
                                    indicatorColor = ElectricViolet.copy(alpha = 0.25f),
                                    unselectedIconColor = NovaTextSecondary,
                                    unselectedTextColor = NovaTextSecondary
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isExpanded) {
                    NavigationRail(containerColor = NovaSurface) {
                        navDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = NovaCyan,
                                    selectedTextColor = NovaCyan,
                                    indicatorColor = ElectricViolet.copy(alpha = 0.25f),
                                    unselectedIconColor = NovaTextSecondary,
                                    unselectedTextColor = NovaTextSecondary
                                )
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = NovaConstants.ROUTE_HOME
                    ) {
                        composable(NovaConstants.ROUTE_HOME) {
                            HomeScreen(
                                uiState = uiState,
                                messages = messages,
                                audioLevel = audioLevel,
                                wakeWordActive = wakeWordActive,
                                voiceAgentActive = voiceAgentActive,
                                autoSpeakReplies = settings.autoSpeakReplies,
                                languageLabel = settings.languageMode.displayName,
                                onMicClick = triggerVoiceCapture,
                                onStopClick = { vm.interrupt() },
                                onToggleAutoSpeak = { vm.toggleAutoSpeak() },
                                onReplayMessage = { vm.replayMessage(it) },
                                onOpenHistory = { coroutineScope.launch { drawerState.open() } },
                                onSendText = { vm.sendUserMessage(it) },
                                onNewChat = { vm.startNewConversation() },
                                onQuickToolClick = { tool ->
                                    selectedTool = tool
                                    navigateTo(NovaConstants.ROUTE_TOOLS)
                                },
                                onAcceptMemory = { vm.acceptSuggestedMemory() },
                                onDismissMemory = { vm.dismissSuggestedMemory() }
                            )
                        }

                        composable(NovaConstants.ROUTE_MEMORY) {
                            MemoryScreen(
                                memoryEnabled = settings.memoryEnabled,
                                memories = memories,
                                onToggleMemoryEnabled = { enabled ->
                                    vm.updateSettings { it.copy(memoryEnabled = enabled) }
                                },
                                onAddMemory = { cat, body -> vm.addMemory(cat, body) },
                                onUpdateMemory = { vm.updateMemory(it) },
                                onDeleteMemory = { vm.deleteMemory(it) }
                            )
                        }

                        composable(NovaConstants.ROUTE_TOOLS) {
                            ToolsScreen(
                                selectedTool = selectedTool,
                                onSelectTool = { selectedTool = it },
                                webResult = uiState.lastWebSearchResult,
                                isWebSearching = uiState.isWebSearching,
                                onWebSearch = { vm.runWebSearch(it) },
                                reminders = reminders,
                                onCreateReminder = { t, w, cb -> vm.createReminderFromNaturalLanguage(t, w, cb) },
                                onToggleReminder = { vm.toggleReminderCompleted(it) },
                                onUpdateReminder = { vm.updateReminder(it) },
                                onDeleteReminder = { vm.deleteReminder(it) },
                                calcOutput = uiState.lastCalcOutput,
                                calcError = uiState.lastCalcError,
                                onEvaluateCalc = { vm.evaluateExpression(it) },
                                onFinanceResult = { out, err -> vm.setCalcResult(out, err) },
                                notes = notes,
                                onAddNote = { t, b -> vm.addNote(t, b) },
                                onUpdateNote = { vm.updateNote(it) },
                                onDeleteNote = { vm.deleteNote(it) },
                                installedApps = uiState.installedApps,
                                isLoadingApps = uiState.isLoadingApps,
                                connectedApps = connectedApps,
                                connectedAppEvents = connectedAppEvents,
                                notificationAccessEnabled = notificationAccessEnabled,
                                onOpenNotificationSettings = {
                                    if (!ConnectedAppNotificationService.openNotificationAccessSettings(context)) {
                                        vm.showToast("Open Android Settings → Notification access → NOVA AI.")
                                    }
                                },
                                onOpenAppInfo = { pkg ->
                                    ConnectedAppMetadataReader.openAppInfoSettings(context, pkg)
                                },
                                onAddManualAppEntry = { target, title, body ->
                                    vm.addConnectedAppEntry(target, "manual", title, body)
                                },
                                onDeleteAppEvent = { id -> vm.deleteConnectedAppEvent(id) },
                                onClearAppEvents = { pkg, name -> vm.clearConnectedAppEvents(pkg, name) },
                                onAskNovaAboutApp = { target, events ->
                                    vm.askNovaAboutConnectedApp(target, events)
                                    navigateTo(NovaConstants.ROUTE_HOME)
                                },
                                onRunSmartCommand = { cmd ->
                                    vm.sendUserMessage(cmd)
                                    navigateTo(NovaConstants.ROUTE_HOME)
                                },
                                contactsGranted = contactsGranted,
                                onRequestContactsPermission = { showContactsRationale = true },
                                onRunAppAction = { action, contact, msg, appName, cb ->
                                    vm.runAppAction(action, contact, msg, appName, cb)
                                },
                                onRefreshApps = { vm.refreshInstalledApps() },
                                onLaunchApp = { vm.launchApp(it) },
                                onConnectApp = { appItem, alias -> vm.connectApp(appItem, alias) },
                                onDisconnectApp = { appItem -> vm.disconnectApp(appItem.packageName, appItem.appName) },
                                settingShortcuts = vm.deviceSettingShortcuts,
                                onOpenSetting = { vm.openSettingShortcut(it) }
                            )
                        }

                        composable(NovaConstants.ROUTE_SETTINGS) {
                            SettingsScreen(
                                settings = settings,
                                availableVoices = availableVoices,
                                wakeWordActive = wakeWordActive,
                                wakeWordSupported = vm.wakeWordSupported,
                                wakeWordStatus = wakeWordStatus,
                                micPermissionGranted = micGranted,
                                notifPermissionGranted = notifGranted,
                                hasCustomApiKey = hasCustomApiKey,
                                customApiKeyMask = customApiKeyMask,
                                isTestingApiKey = isTestingApiKey,
                                apiKeyFeedback = apiKeyFeedback,
                                onSaveApiKey = { key, onSaved -> vm.saveCustomGeminiApiKey(key, onSaved) },
                                onTestApiKey = { key -> vm.testCustomGeminiApiKey(key) },
                                onClearApiKey = { vm.clearCustomGeminiApiKey() },
                                hasOpenAiApiKey = hasOpenAiApiKey,
                                openAiApiKeyMask = openAiApiKeyMask,
                                isTestingOpenAiKey = isTestingOpenAiKey,
                                openAiKeyFeedback = openAiKeyFeedback,
                                onSaveOpenAiApiKey = { key, onSaved -> vm.saveOpenAiApiKey(key, onSaved) },
                                onTestOpenAiApiKey = { key -> vm.testOpenAiApiKey(key) },
                                onClearOpenAiApiKey = { vm.clearOpenAiApiKey() },
                                onUpdateSettings = { vm.updateSettings(it) },
                                onPreviewVoice = { vm.previewCurrentVoice() },
                                onRefreshVoices = { vm.refreshVoices() },
                                activeEngineName = activeTtsEngineName,
                                hasBanglaVoice = hasBanglaVoice,
                                onDownloadVoicePack = {
                                    try {
                                        val installIntent = Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                                        context.startActivity(installIntent)
                                    } catch (_: Exception) {
                                        try {
                                            context.startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                                        } catch (_: Exception) {
                                            vm.showToast("Open Android Settings → Text-to-Speech to download Bangla HD voices.")
                                        }
                                    }
                                },
                                onToggleWakeWord = { enable ->
                                    if (enable && !micGranted) {
                                        showMicRationale = true
                                    } else {
                                        vm.toggleWakeWord(enable)
                                    }
                                },
                                onRequestMicPermission = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                onRequestNotifPermission = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                                onClearChats = { vm.clearAllConversations() },
                                onClearMemories = { vm.clearAllMemories() }
                            )
                        }
                    }
                }
            }
        }
    }
    }

    if (showMicRationale) {
        AlertDialog(
            onDismissRequest = { showMicRationale = false },
            containerColor = NovaSurfaceElevated,
            title = { Text("Microphone Access", color = Color.White) },
            text = { Text(stringResource(R.string.mic_permission_rationale)) },
            confirmButton = {
                Button(onClick = {
                    showMicRationale = false
                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }) {
                    Text("Allow Microphone")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showMicRationale = false }) {
                    Text("Not Now")
                }
            }
        )
    }

    if (showContactsRationale) {
        AlertDialog(
            onDismissRequest = { showContactsRationale = false },
            containerColor = NovaSurfaceElevated,
            title = { Text("Contacts Access", color = Color.White) },
            text = { Text("Allow NOVA AI to look up saved contact names and phone numbers so it can prepare WhatsApp messages, WhatsApp calls, phone calls, and SMS on your request. Contacts are never uploaded or stored in memory.") },
            confirmButton = {
                Button(onClick = {
                    showContactsRationale = false
                    contactsLauncher.launch(Manifest.permission.READ_CONTACTS)
                }) {
                    Text("Allow Contacts")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showContactsRationale = false }) {
                    Text("Not Now")
                }
            }
        )
    }

    uiState.pendingConfirmation?.let { pending ->
        ConfirmationModal(
            pending = pending,
            onConfirm = { vm.confirmPendingAction() },
            onDismiss = { vm.dismissPendingAction(spoken = false) }
        )
    }
}
