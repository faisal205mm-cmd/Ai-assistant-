package com.example.ui.screens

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.MemoryItem
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlassCard
import com.example.ui.components.SectionHeader
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.NovaBackground
import com.example.ui.theme.NovaCyan
import com.example.ui.theme.NovaError
import com.example.ui.theme.NovaSurfaceElevated
import com.example.ui.theme.fontFamilyForText

@Composable
fun MemoryScreen(
    memoryEnabled: Boolean,
    memories: List<MemoryItem>,
    onToggleMemoryEnabled: (Boolean) -> Unit,
    onAddMemory: (category: String, content: String) -> Unit,
    onUpdateMemory: (MemoryItem) -> Unit,
    onDeleteMemory: (Long) -> Unit
) {
    var editingItem by remember { mutableStateOf<MemoryItem?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = NovaBackground,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingItem = null
                    showEditor = true
                },
                containerColor = ElectricViolet,
                modifier = Modifier.testTag("add_memory_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add memory")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .widthIn(max = 680.dp)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            SectionHeader(
                title = "Long-Term Memory",
                subtitle = "Only user-approved preferences stored locally in Room"
            )
            Spacer(modifier = Modifier.height(12.dp))

            // Master Memory Toggle
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Use saved memories", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (memoryEnabled) "Active preferences guide NOVA's replies"
                            else "Paused — NOVA won't read long-term memory",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = memoryEnabled,
                        onCheckedChange = onToggleMemoryEnabled,
                        modifier = Modifier.testTag("memory_master_switch"),
                        colors = SwitchDefaults.colors(checkedTrackColor = ElectricViolet)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Privacy guard notice
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = NovaCyan.copy(alpha = 0.35f)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = NovaCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Privacy Guard: Passwords, PINs, OTPs, card numbers, and API keys are automatically blocked from memory.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (memories.isEmpty()) {
                EmptyStatePanel(
                    icon = Icons.Default.Psychology,
                    title = "No saved memories",
                    description = "Approve preferences like your preferred name, tone, or language style so NOVA remembers across chats.",
                    actionLabel = "Add Memory",
                    onAction = {
                        editingItem = null
                        showEditor = true
                    }
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(memories, key = { it.id }) { item ->
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.category.uppercase(),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (item.isEnabled && memoryEnabled) NovaCyan
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = item.content,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            fontFamily = fontFamilyForText(item.content)
                                        ),
                                        color = if (item.isEnabled) MaterialTheme.colorScheme.onSurface
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = {
                                        editingItem = item
                                        showEditor = true
                                    }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit memory")
                                    }
                                    IconButton(onClick = { onDeleteMemory(item.id) }) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Delete memory",
                                            tint = NovaError
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (item.isEnabled) "Active" else "Muted",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.padding(4.dp))
                                Switch(
                                    checked = item.isEnabled,
                                    onCheckedChange = { checked -> onUpdateMemory(item.copy(isEnabled = checked)) },
                                    colors = SwitchDefaults.colors(checkedTrackColor = ElectricViolet)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        var category by remember(editingItem) { mutableStateOf(editingItem?.category ?: "Preference") }
        var content by remember(editingItem) { mutableStateOf(editingItem?.content.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showEditor = false },
            containerColor = NovaSurfaceElevated,
            title = { Text(if (editingItem == null) "Add Memory" else "Edit Memory") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        label = { Text("What should NOVA remember?") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("memory_content_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (editingItem == null) onAddMemory(category, content)
                        else onUpdateMemory(editingItem!!.copy(category = category, content = content))
                        showEditor = false
                    },
                    enabled = content.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricViolet)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showEditor = false }) { Text("Cancel") }
            }
        )
    }
}
