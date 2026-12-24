package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Launch
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import com.example.domain.engine.BilingualDateParser
import com.example.domain.engine.SafeExpressionEvaluator
import com.example.domain.model.ConnectedApp
import com.example.domain.model.LaunchableApp
import com.example.domain.model.NoteItem
import com.example.domain.model.ReminderItem
import com.example.domain.model.ReminderParseResult
import com.example.domain.model.SettingShortcut
import com.example.domain.model.ToolExecutionResult
import com.example.ui.components.AppIconImage
import com.example.ui.components.GlassCard
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.NovaCyan
import com.example.ui.theme.NovaError
import com.example.ui.theme.NovaErrorSoft
import com.example.ui.theme.NovaSurfaceBorder
import com.example.ui.theme.NovaSurfaceElevated
import com.example.ui.theme.NovaSurfaceGlass
import com.example.ui.theme.fontFamilyForText

@Composable
fun WebSearchPanel(
    result: ToolExecutionResult?,
    isSearching: Boolean,
    onSearch: (String) -> Unit
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("Live Web Search", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Fetches real source links from Wikipedia (Bangla & English) and DuckDuckGo without storing queries externally.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("tool_search_input"),
                    placeholder = { Text("Search current topic...") },
                    singleLine = true
                )
                Button(
                    onClick = { if (query.isNotBlank()) onSearch(query) },
                    enabled = query.isNotBlank() && !isSearching,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                    modifier = Modifier.testTag("tool_search_button")
                ) {
                    if (isSearching) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Search, contentDescription = "Search web")
                }
            }
        }

        if (result != null) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = if (result.success) NovaCyan.copy(alpha = 0.4f) else NovaError.copy(alpha = 0.5f)
            ) {
                Text(
                    text = if (result.success) "FETCHED FACTS & SOURCES" else "SEARCH ERROR",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (result.success) NovaCyan else NovaErrorSoft
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(result.summary, style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(8.dp))
                result.sources.forEach { src ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.url))) }
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = NovaSurfaceGlass,
                        border = BorderStroke(1.dp, NovaSurfaceBorder)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = src.title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = fontFamilyForText(src.title)),
                                    color = NovaCyan,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open link", modifier = Modifier.size(16.dp), tint = NovaCyan)
                            }
                            if (src.snippet.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = src.snippet,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = fontFamilyForText(src.snippet)),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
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
fun RemindersPanel(
    reminders: List<ReminderItem>,
    onCreate: (title: String, whenText: String, onResult: (ReminderParseResult) -> Unit) -> Unit,
    onToggleComplete: (ReminderItem) -> Unit,
    onUpdate: (ReminderItem) -> Unit,
    onDelete: (ReminderItem) -> Unit
) {
    var title by rememberSaveable { mutableStateOf("") }
    var whenText by rememberSaveable { mutableStateOf("") }
    var feedback by remember { mutableStateOf<String?>(null) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var editing by remember { mutableStateOf<ReminderItem?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("Schedule Reminder (Bangla / English)", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("What should I remind you?") },
                placeholder = { Text("e.g. Call doctor / ওষুধ খাওয়া") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("reminder_title_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = whenText,
                onValueChange = { whenText = it },
                label = { Text("When?") },
                placeholder = { Text("e.g. in 15 min, tomorrow 9 am, ১০ মিনিট পর") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("reminder_time_input")
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    onCreate(title, whenText) { parsed ->
                        when (parsed) {
                            is ReminderParseResult.Parsed -> {
                                feedback = "Scheduled for ${parsed.humanTime}"
                                suggestions = emptyList()
                                title = ""
                                whenText = ""
                            }
                            is ReminderParseResult.Ambiguous -> {
                                feedback = parsed.reason
                                suggestions = parsed.suggestions
                            }
                        }
                    }
                },
                enabled = title.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                modifier = Modifier.fillMaxWidth().testTag("add_reminder_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Set Reminder")
            }

            if (!feedback.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = feedback!!,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = fontFamilyForText(feedback!!)),
                    color = if (suggestions.isEmpty()) NovaCyan else NovaErrorSoft
                )
            }
            if (suggestions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    suggestions.take(3).forEach { sug ->
                        AssistChip(onClick = { whenText = sug }, label = { Text(sug) })
                    }
                }
            }
        }

        reminders.forEach { item ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onToggleComplete(item) }) {
                        Icon(
                            imageVector = if (item.isCompleted) Icons.Default.CheckCircle else Icons.Outlined.Circle,
                            contentDescription = "Toggle completed",
                            tint = if (item.isCompleted) NovaCyan else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = fontFamilyForText(item.title)),
                            color = if (item.isCompleted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = BilingualDateParser.formatMillis(item.triggerAtMillis),
                            style = MaterialTheme.typography.labelMedium,
                            color = NovaCyan
                        )
                    }
                    IconButton(onClick = { editing = item }) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit reminder")
                    }
                    IconButton(onClick = { onDelete(item) }) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete reminder", tint = NovaError)
                    }
                }
            }
        }
    }

    editing?.let { rem ->
        var editTitle by remember(rem) { mutableStateOf(rem.title) }
        var editWhen by remember(rem) { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = NovaSurfaceElevated,
            title = { Text("Edit Reminder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editTitle, onValueChange = { editTitle = it }, label = { Text("Title") })
                    OutlinedTextField(value = editWhen, onValueChange = { editWhen = it }, label = { Text("New time (optional)") }, placeholder = { Text("e.g. tomorrow 10 am") })
                    err?.let { Text(it, color = NovaErrorSoft, style = MaterialTheme.typography.bodyMedium) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (editWhen.isBlank()) {
                        onUpdate(rem.copy(title = editTitle))
                        editing = null
                    } else {
                        when (val p = BilingualDateParser.parse(editTitle, editWhen)) {
                            is ReminderParseResult.Parsed -> {
                                onUpdate(rem.copy(title = p.title, triggerAtMillis = p.triggerAtMillis, isCompleted = false))
                                editing = null
                            }
                            is ReminderParseResult.Ambiguous -> err = p.reason
                        }
                    }
                }) { Text("Save") }
            },
            dismissButton = { OutlinedButton(onClick = { editing = null }) { Text("Cancel") } }
        )
    }
}

@Composable
fun CalculatorPanel(
    output: String,
    error: String?,
    onEvaluate: (String) -> Unit,
    onFinanceResult: (output: String?, error: String?) -> Unit
) {
    var expr by rememberSaveable { mutableStateOf("") }
    var principal by rememberSaveable { mutableStateOf("") }
    var rate by rememberSaveable { mutableStateOf("") }
    var term by rememberSaveable { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("Safe Expression & % Calculator", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = expr,
                onValueChange = { expr = it },
                placeholder = { Text("e.g. (250 + 18%) * 2 or 15% of 1200") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("calc_expression_input")
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = { onEvaluate(expr) },
                enabled = expr.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                modifier = Modifier.fillMaxWidth().testTag("calc_evaluate_button")
            ) {
                Text("Calculate")
            }
            if (output.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(output, style = MaterialTheme.typography.titleLarge, color = NovaCyan)
            }
            if (!error.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(error, style = MaterialTheme.typography.bodyMedium, color = NovaErrorSoft)
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Text("Financial Calculators", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = principal, onValueChange = { principal = it }, label = { Text("Amount") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = rate, onValueChange = { rate = it }, label = { Text("Rate %") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = term, onValueChange = { term = it }, label = { Text("Yr / Mo") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val p = principal.toDoubleOrNull() ?: return@OutlinedButton onFinanceResult(null, "Enter a valid amount.")
                        val r = rate.toDoubleOrNull() ?: return@OutlinedButton onFinanceResult(null, "Enter a valid discount %.")
                        SafeExpressionEvaluator.calculateDiscount(p, r).fold(
                            onSuccess = { onFinanceResult(it, null) },
                            onFailure = { onFinanceResult(null, it.message) }
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Discount") }

                OutlinedButton(
                    onClick = {
                        val p = principal.toDoubleOrNull() ?: return@OutlinedButton onFinanceResult(null, "Enter a valid principal.")
                        val r = rate.toDoubleOrNull() ?: return@OutlinedButton onFinanceResult(null, "Enter a valid annual rate.")
                        val y = term.toDoubleOrNull() ?: return@OutlinedButton onFinanceResult(null, "Enter years.")
                        SafeExpressionEvaluator.calculateSimpleInterest(p, r, y).fold(
                            onSuccess = { onFinanceResult(it, null) },
                            onFailure = { onFinanceResult(null, it.message) }
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Interest") }

                OutlinedButton(
                    onClick = {
                        val p = principal.toDoubleOrNull() ?: return@OutlinedButton onFinanceResult(null, "Enter loan amount.")
                        val r = rate.toDoubleOrNull() ?: return@OutlinedButton onFinanceResult(null, "Enter annual rate.")
                        val m = term.toIntOrNull() ?: return@OutlinedButton onFinanceResult(null, "Enter months.")
                        SafeExpressionEvaluator.calculateMonthlyEmi(p, r, m).fold(
                            onSuccess = { onFinanceResult(it, null) },
                            onFailure = { onFinanceResult(null, it.message) }
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("EMI") }
            }
        }
    }
}

@Composable
fun NotesPanel(
    notes: List<NoteItem>,
    onAdd: (title: String, content: String) -> Unit,
    onUpdate: (NoteItem) -> Unit,
    onDelete: (Long) -> Unit
) {
    var search by rememberSaveable { mutableStateOf("") }
    var editorNote by remember { mutableStateOf<NoteItem?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    val filtered = remember(notes, search) {
        if (search.isBlank()) notes
        else notes.filter { it.title.contains(search, true) || it.content.contains(search, true) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search saved notes...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { editorNote = null; showEditor = true },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                modifier = Modifier.testTag("add_note_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add note")
            }
        }

        if (filtered.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("No notes yet. Create one above or tell NOVA \"Take a note...\"", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            filtered.forEach { note ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(note.title, style = MaterialTheme.typography.titleMedium.copy(fontFamily = fontFamilyForText(note.title)))
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(note.content, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = fontFamilyForText(note.content)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { editorNote = note; showEditor = true }) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit note")
                        }
                        IconButton(onClick = { onDelete(note.id) }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete note", tint = NovaError)
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        var title by remember(editorNote) { mutableStateOf(editorNote?.title.orEmpty()) }
        var body by remember(editorNote) { mutableStateOf(editorNote?.content.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showEditor = false },
            containerColor = NovaSurfaceElevated,
            title = { Text(if (editorNote == null) "New Note" else "Edit Note") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Note content") }, minLines = 3, maxLines = 6)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (editorNote == null) onAdd(title, body) else onUpdate(editorNote!!.copy(title = title, content = body))
                        showEditor = false
                    },
                    enabled = title.isNotBlank() || body.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = { OutlinedButton(onClick = { showEditor = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun QuickAppActionCard(
    contactsGranted: Boolean,
    onRequestContactsPermission: () -> Unit,
    onRunAction: (actionType: String, contact: String, message: String, appName: String, onFeedback: (String, Boolean) -> Unit) -> Unit
) {
    val actions = listOf(
        "whatsapp_message" to "WhatsApp Msg",
        "whatsapp_call" to "WhatsApp Call",
        "phone_call" to "Phone Call",
        "sms" to "SMS",
        "youtube_search" to "YouTube",
        "google_search" to "Google",
        "email" to "Email",
        "maps" to "Maps",
        "share_text" to "Share"
    )
    var selectedAction by rememberSaveable { mutableStateOf("whatsapp_message") }
    var contactInput by rememberSaveable { mutableStateOf("") }
    var messageInput by rememberSaveable { mutableStateOf("") }
    var feedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    val needsContact = selectedAction in listOf("whatsapp_message", "whatsapp_call", "phone_call", "sms", "email")
    val needsMessage = selectedAction in listOf("whatsapp_message", "sms", "youtube_search", "google_search", "email", "maps", "share_text")

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColor = ElectricViolet.copy(alpha = 0.5f)
    ) {
        Text("Connected App Actions", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Call or message a saved contact on WhatsApp, Dialer, SMS, or search YouTube, Google & Maps — by tap or voice.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            actions.forEach { (id, label) ->
                FilterChip(
                    selected = selectedAction == id,
                    onClick = { selectedAction = id; feedback = null },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ElectricViolet,
                        selectedLabelColor = Color.White,
                        labelColor = NovaCyan
                    )
                )
            }
        }

        if (!contactsGranted && needsContact) {
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = onRequestContactsPermission,
                modifier = Modifier.fillMaxWidth().testTag("grant_contacts_button")
            ) {
                Text("Allow Contacts to find saved names")
            }
        }

        if (needsContact) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = contactInput,
                onValueChange = { contactInput = it },
                label = { Text(if (selectedAction == "email") "Email address" else "Saved contact name or number") },
                placeholder = { Text(if (selectedAction == "email") "name@example.com" else "e.g. Rahim or 017...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("app_action_contact_input")
            )
        }

        if (needsMessage) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = messageInput,
                onValueChange = { messageInput = it },
                label = {
                    Text(
                        when (selectedAction) {
                            "maps" -> "Place or address"
                            "youtube_search" -> "Video or topic to find"
                            "google_search" -> "Search query on Google"
                            else -> "Message text"
                        }
                    )
                },
                placeholder = {
                    Text(
                        when (selectedAction) {
                            "maps" -> "e.g. Dhanmondi, Dhaka"
                            "youtube_search" -> "e.g. Bangla natok / lofi music"
                            "google_search" -> "e.g. today gold price in Bangladesh"
                            else -> "e.g. Ami 10 min e aschi"
                        }
                    )
                },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth().testTag("app_action_message_input")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = {
                onRunAction(selectedAction, contactInput, messageInput, "") { msg, ok ->
                    feedback = Pair(msg, ok)
                }
            },
            enabled = (if (needsContact) contactInput.isNotBlank() else messageInput.isNotBlank()),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
            modifier = Modifier.fillMaxWidth().testTag("run_app_action_button")
        ) {
            Text(actions.firstOrNull { it.first == selectedAction }?.second ?: "Run Action")
        }

        feedback?.let { (msg, ok) ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = fontFamilyForText(msg)),
                color = if (ok) NovaCyan else NovaErrorSoft
            )
        }
    }
}

@Composable
fun AppLauncherPanel(
    apps: List<LaunchableApp>,
    connectedApps: List<ConnectedApp>,
    eventCounts: Map<String, Int> = emptyMap(),
    onRefresh: () -> Unit,
    onLaunch: (LaunchableApp) -> Unit,
    onConnect: (LaunchableApp, String) -> Unit,
    onDisconnect: (ConnectedApp) -> Unit,
    onInspectConnectedApp: (ConnectedApp) -> Unit = {}
) {
    var filter by rememberSaveable { mutableStateOf("") }
    val connectedPackages = remember(connectedApps) { connectedApps.map { it.packageName }.toSet() }
    val shown = remember(apps, filter) {
        if (filter.isBlank()) apps else apps.filter { it.appName.contains(filter, true) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (connectedApps.isNotEmpty()) {
            Text(
                text = "CONNECTED APPS (${connectedApps.size}) · TAP TO VIEW DATA",
                style = MaterialTheme.typography.labelMedium,
                color = NovaCyan
            )
            connectedApps.forEach { connected ->
                val count = eventCounts[connected.packageName] ?: 0
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = NovaCyan.copy(alpha = 0.45f),
                    onClick = { onInspectConnectedApp(connected) }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppIconImage(
                            packageName = connected.packageName,
                            appName = connected.appName,
                            size = 42.dp,
                            cornerRadius = 11.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(connected.appName, style = MaterialTheme.typography.titleMedium, color = NovaCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val countLabel = if (count > 0) " · $count saved item(s)" else " · Tap to access data"
                            val subtitle = if (connected.alias.isNotBlank()) "Alias: \"${connected.alias}\"$countLabel" else "${connected.packageName}$countLabel"
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { onLaunch(LaunchableApp(connected.appName, connected.packageName)) }) {
                            Icon(Icons.Default.Launch, contentDescription = "Open ${connected.appName}", tint = NovaCyan)
                        }
                        IconButton(onClick = { onDisconnect(connected) }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Disconnect ${connected.appName}", tint = NovaError)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                placeholder = { Text("Filter installed apps...") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh app list")
            }
        }

        if (shown.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text("No launchable apps matched your filter.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            shown.forEach { appItem ->
                val isConnected = appItem.packageName in connectedPackages
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onLaunch(appItem) }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppIconImage(
                            packageName = appItem.packageName,
                            appName = appItem.appName,
                            size = 42.dp,
                            cornerRadius = 11.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(appItem.appName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(appItem.packageName, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (isConnected) {
                            Icon(Icons.Default.CheckCircle, contentDescription = "Connected", tint = NovaCyan, modifier = Modifier.padding(end = 8.dp).size(20.dp))
                        } else {
                            IconButton(onClick = { onConnect(appItem, "") }) {
                                Icon(Icons.Default.Add, contentDescription = "Connect ${appItem.appName}", tint = ElectricViolet)
                            }
                        }
                        Icon(Icons.Default.Launch, contentDescription = "Open ${appItem.appName}", tint = NovaCyan)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectAppDialog(
    installedApps: List<LaunchableApp>,
    isLoadingApps: Boolean = false,
    connectedApps: List<ConnectedApp>,
    onRefresh: () -> Unit,
    onConnect: (LaunchableApp, String) -> Unit,
    onDisconnect: (ConnectedApp) -> Unit,
    onInspectConnectedApp: (ConnectedApp) -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var voiceAlias by rememberSaveable { mutableStateOf("") }
    var showOnlyConnected by rememberSaveable { mutableStateOf(false) }

    val connectedByPackage = remember(connectedApps) { connectedApps.associateBy { it.packageName } }
    val filteredApps = remember(installedApps, connectedApps, searchQuery, showOnlyConnected) {
        val base = if (showOnlyConnected) {
            connectedApps.map { LaunchableApp(it.appName, it.packageName) }
        } else {
            installedApps
        }
        if (searchQuery.isBlank()) base
        else base.filter {
            it.appName.contains(searchQuery, ignoreCase = true) ||
                it.packageName.contains(searchQuery, ignoreCase = true) ||
                connectedByPackage[it.packageName]?.alias?.contains(searchQuery, ignoreCase = true) == true
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NovaSurfaceElevated,
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Connect Mobile Apps", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = if (isLoadingApps && installedApps.isEmpty()) {
                            "Scanning installed apps..."
                        } else {
                            "${installedApps.size} installed · ${connectedApps.size} connected"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = NovaCyan
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("refresh_installed_apps_button")
                ) {
                    if (isLoadingApps) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = NovaCyan
                        )
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh installed apps", tint = NovaCyan)
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search WhatsApp, ChatGPT, Gemini, FB...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("connect_app_search_input")
            )

            OutlinedTextField(
                value = voiceAlias,
                onValueChange = { voiceAlias = it },
                label = { Text("Voice alias (optional before tapping Connect)") },
                placeholder = { Text("e.g. chat, ai, music, অফিস") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !showOnlyConnected,
                    onClick = { showOnlyConnected = false },
                    label = { Text("All (${installedApps.size})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ElectricViolet,
                        selectedLabelColor = Color.White,
                        labelColor = NovaCyan
                    )
                )
                FilterChip(
                    selected = showOnlyConnected,
                    onClick = { showOnlyConnected = true },
                    label = { Text("Connected (${connectedApps.size})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ElectricViolet,
                        selectedLabelColor = Color.White,
                        labelColor = NovaCyan
                    )
                )
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    isLoadingApps && installedApps.isEmpty() -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(color = NovaCyan)
                            Text(
                                text = "Loading all apps from your phone...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    filteredApps.isEmpty() -> {
                        Text(
                            text = if (showOnlyConnected && connectedApps.isEmpty()) {
                                "No apps connected yet. Switch to All to connect your installed apps."
                            } else {
                                "No installed apps found matching \"$searchQuery\"."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filteredApps, key = { it.packageName }) { appItem ->
                                val existing = connectedByPackage[appItem.packageName]
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = NovaSurfaceGlass,
                                    border = BorderStroke(
                                        1.dp,
                                        if (existing != null) NovaCyan.copy(alpha = 0.65f) else NovaSurfaceBorder
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        AppIconImage(
                                            packageName = appItem.packageName,
                                            appName = appItem.appName,
                                            size = 44.dp,
                                            cornerRadius = 11.dp
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = appItem.appName,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = existing?.alias?.takeIf { it.isNotBlank() }?.let { "Voice alias: \"$it\"" }
                                                    ?: appItem.packageName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (existing != null) NovaCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (existing != null) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                OutlinedButton(
                                                    onClick = {
                                                        onDismiss()
                                                        onInspectConnectedApp(existing)
                                                    },
                                                    border = BorderStroke(1.dp, NovaCyan.copy(alpha = 0.7f)),
                                                    modifier = Modifier.testTag("view_data_${appItem.packageName}")
                                                ) {
                                                    Text("Data", color = NovaCyan)
                                                }
                                                IconButton(
                                                    onClick = { onDisconnect(existing) },
                                                    modifier = Modifier.testTag("disconnect_app_${appItem.packageName}")
                                                ) {
                                                    Icon(
                                                        Icons.Default.DeleteOutline,
                                                        contentDescription = "Remove ${appItem.appName}",
                                                        tint = NovaError
                                                    )
                                                }
                                            }
                                        } else {
                                            Button(
                                                onClick = {
                                                    onConnect(appItem, voiceAlias.trim())
                                                    voiceAlias = ""
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                                                modifier = Modifier.testTag("connect_app_${appItem.packageName}")
                                            ) {
                                                Text("Connect")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
                    .testTag("connect_app_done_button")
            ) {
                Text("Done")
            }
        }
    }
}

@Composable
fun DeviceSettingsPanel(
    shortcuts: List<SettingShortcut>,
    onOpenShortcut: (SettingShortcut) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        shortcuts.forEach { item ->
            val icon = when (item.id) {
                "wifi" -> Icons.Default.Wifi
                "bluetooth" -> Icons.Default.Bluetooth
                "display" -> Icons.Default.Brightness6
                "sound" -> Icons.Default.VolumeUp
                "battery" -> Icons.Default.BatterySaver
                "notifications" -> Icons.Default.Notifications
                "accessibility" -> Icons.Outlined.AccessibilityNew
                else -> Icons.Default.Settings
            }
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                onClick = { onOpenShortcut(item) }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(icon, contentDescription = null, tint = NovaCyan, modifier = Modifier.size(22.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                        Text(item.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open ${item.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
