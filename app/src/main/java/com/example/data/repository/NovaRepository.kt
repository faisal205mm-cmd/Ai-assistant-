package com.example.data.repository

import com.example.core.SensitiveDataGuard
import com.example.data.local.ConnectedAppEntity
import com.example.data.local.ConnectedAppEventEntity
import com.example.data.local.ConversationEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.MessageEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NovaDatabase
import com.example.data.local.ReminderEntity
import com.example.data.local.SourceJsonCodec
import com.example.data.local.UserPreferencesStore
import com.example.data.local.toDomain
import com.example.domain.model.ChatMessage
import com.example.domain.model.ConnectedApp
import com.example.domain.model.ConnectedAppEvent
import com.example.domain.model.ConversationSummary
import com.example.domain.model.MemoryItem
import com.example.domain.model.NoteItem
import com.example.domain.model.NovaSettings
import com.example.domain.model.ReminderItem
import com.example.domain.model.SourceLink
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

class NovaRepository(
    private val database: NovaDatabase,
    private val preferencesStore: UserPreferencesStore
) {
    val settingsFlow: Flow<NovaSettings> = preferencesStore.settingsFlow

    val conversationsFlow: Flow<List<ConversationSummary>> = combine(
        database.conversationDao().observeAll(),
        database.messageDao().observeAll()
    ) { convs, msgs ->
        val grouped = msgs.groupBy { it.conversationId }
        convs.map { conv ->
            val convMsgs = grouped[conv.id].orEmpty()
            val latest = convMsgs.maxByOrNull { it.timestamp }
            ConversationSummary(
                id = conv.id,
                title = conv.title,
                lastMessagePreview = latest?.content?.take(96) ?: "New conversation",
                updatedAt = conv.updatedAt,
                messageCount = convMsgs.size
            )
        }
    }

    val memoriesFlow: Flow<List<MemoryItem>> = database.memoryDao().observeAll()
        .map { list -> list.map { it.toDomain() } }

    val notesFlow: Flow<List<NoteItem>> = database.noteDao().observeAll()
        .map { list -> list.map { it.toDomain() } }

    val remindersFlow: Flow<List<ReminderItem>> = database.reminderDao().observeAll()
        .map { list -> list.map { it.toDomain() } }

    val connectedAppsFlow: Flow<List<ConnectedApp>> = database.connectedAppDao().observeAll()
        .map { list -> list.map { it.toDomain() } }

    val connectedAppEventsFlow: Flow<List<ConnectedAppEvent>> = database.connectedAppEventDao().observeAll()
        .map { list -> list.map { it.toDomain() } }

    fun observeAppEvents(packageName: String): Flow<List<ConnectedAppEvent>> =
        database.connectedAppEventDao().observeForPackage(packageName)
            .map { list -> list.map { it.toDomain() } }

    fun observeMessages(conversationId: Long): Flow<List<ChatMessage>> =
        database.messageDao().observeForConversation(conversationId)
            .map { list -> list.map { it.toDomain() } }

    suspend fun createConversation(title: String = "New Conversation"): Long {
        val now = System.currentTimeMillis()
        return database.conversationDao().insert(
            ConversationEntity(title = title.take(64).ifBlank { "New Conversation" }, createdAt = now, updatedAt = now)
        )
    }

    suspend fun addMessage(
        conversationId: Long,
        role: String,
        content: String,
        detectedLanguage: String = "en",
        toolName: String? = null,
        sources: List<SourceLink> = emptyList(),
        isError: Boolean = false,
        imagePath: String? = null
    ): Long {
        val now = System.currentTimeMillis()
        val id = database.messageDao().insert(
            MessageEntity(
                conversationId = conversationId,
                role = role,
                content = content,
                timestamp = now,
                detectedLanguage = detectedLanguage,
                toolName = toolName,
                sourcesJson = SourceJsonCodec.encode(sources),
                isError = isError,
                imagePath = imagePath
            )
        )
        val conv = database.conversationDao().getById(conversationId)
        if (conv != null && conv.title == "New Conversation" && role == "user" && content.isNotBlank()) {
            database.conversationDao().updateTitleAndTime(conversationId, content.trim().take(48), now)
        } else {
            database.conversationDao().touch(conversationId, now)
        }
        return id
    }

    suspend fun getRecentMessages(conversationId: Long, limit: Int): List<ChatMessage> {
        return database.messageDao().getRecent(conversationId, limit)
            .reversed()
            .map { it.toDomain() }
    }

    suspend fun deleteConversation(id: Long) = database.conversationDao().deleteById(id)

    suspend fun clearAllConversations() = database.conversationDao().deleteAll()

    // Long-term memory (privacy-guarded)
    suspend fun getActiveMemories(limit: Int): List<MemoryItem> =
        database.memoryDao().getActive(limit).map { it.toDomain() }

    suspend fun addMemory(category: String, content: String): Result<Long> {
        val trimmed = content.trim()
        if (trimmed.isBlank()) return Result.failure(IllegalArgumentException("Memory entry cannot be empty."))
        SensitiveDataGuard.checkMemorySafety(trimmed)?.let { warning ->
            return Result.failure(SecurityException(warning))
        }
        val id = database.memoryDao().insert(
            MemoryEntity(
                category = category.trim().ifBlank { "Preference" },
                content = trimmed,
                updatedAt = System.currentTimeMillis(),
                isEnabled = true
            )
        )
        return Result.success(id)
    }

    suspend fun updateMemory(item: MemoryItem): Result<Unit> {
        val trimmed = item.content.trim()
        if (trimmed.isBlank()) return Result.failure(IllegalArgumentException("Memory entry cannot be empty."))
        SensitiveDataGuard.checkMemorySafety(trimmed)?.let { warning ->
            return Result.failure(SecurityException(warning))
        }
        database.memoryDao().update(
            MemoryEntity(
                id = item.id,
                category = item.category.trim().ifBlank { "Preference" },
                content = trimmed,
                updatedAt = System.currentTimeMillis(),
                isEnabled = item.isEnabled
            )
        )
        return Result.success(Unit)
    }

    suspend fun deleteMemory(id: Long) = database.memoryDao().deleteById(id)

    suspend fun clearAllMemories() = database.memoryDao().deleteAll()

    // Notes
    suspend fun addNote(title: String, content: String): Long =
        database.noteDao().insert(
            NoteEntity(
                title = title.trim().ifBlank { "Quick Note" },
                content = content.trim(),
                updatedAt = System.currentTimeMillis()
            )
        )

    suspend fun updateNote(item: NoteItem) =
        database.noteDao().update(
            NoteEntity(
                id = item.id,
                title = item.title.trim().ifBlank { "Quick Note" },
                content = item.content.trim(),
                updatedAt = System.currentTimeMillis()
            )
        )

    suspend fun searchNotes(query: String): List<NoteItem> =
        database.noteDao().search(query.trim()).map { it.toDomain() }

    suspend fun deleteNote(id: Long) = database.noteDao().deleteById(id)

    // Reminders
    suspend fun addReminder(title: String, triggerAtMillis: Long, workRequestId: String? = null): Long =
        database.reminderDao().insert(
            ReminderEntity(
                title = title.trim(),
                triggerAtMillis = triggerAtMillis,
                isCompleted = false,
                workRequestId = workRequestId,
                createdAt = System.currentTimeMillis()
            )
        )

    suspend fun updateReminder(item: ReminderItem) =
        database.reminderDao().update(
            ReminderEntity(
                id = item.id,
                title = item.title.trim(),
                triggerAtMillis = item.triggerAtMillis,
                isCompleted = item.isCompleted,
                workRequestId = item.workRequestId,
                createdAt = item.createdAt
            )
        )

    suspend fun setReminderWorkId(id: Long, workId: String?) =
        database.reminderDao().setWorkRequestId(id, workId)

    suspend fun setReminderCompleted(id: Long, completed: Boolean) =
        database.reminderDao().setCompleted(id, completed)

    suspend fun deleteReminder(id: Long) = database.reminderDao().deleteById(id)

    // Connected mobile apps
    suspend fun getConnectedApps(): List<ConnectedApp> =
        database.connectedAppDao().getAll().map { it.toDomain() }

    suspend fun connectApp(packageName: String, appName: String, alias: String = "") {
        database.connectedAppDao().upsert(
            ConnectedAppEntity(
                packageName = packageName.trim(),
                appName = appName.trim(),
                alias = alias.trim(),
                connectedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun disconnectApp(packageName: String) {
        database.connectedAppDao().deleteByPackage(packageName)
        database.connectedAppEventDao().deleteForPackage(packageName)
    }

    suspend fun recordConnectedAppEvent(
        packageName: String,
        appName: String,
        source: String,
        title: String,
        content: String,
        timestamp: Long = System.currentTimeMillis(),
        notificationKey: String? = null
    ): Long? {
        val cleanTitle = title.trim().take(120)
        val cleanContent = content.trim().take(1000)
        if (cleanTitle.isBlank() && cleanContent.isBlank()) return null

        val dao = database.connectedAppEventDao()
        if (source == "notification") {
            val dup = dao.findRecentDuplicate(
                packageName = packageName,
                title = cleanTitle,
                content = cleanContent,
                sinceMillis = timestamp - 120_000L
            )
            if (dup != null) return null
        }

        val id = dao.insert(
            ConnectedAppEventEntity(
                packageName = packageName.trim(),
                appName = appName.trim().ifBlank { packageName },
                source = source,
                title = cleanTitle,
                content = cleanContent,
                timestamp = timestamp,
                notificationKey = notificationKey
            )
        )
        dao.trimOldForPackage(packageName.trim(), keepLimit = 60)
        return id
    }

    suspend fun getRecentAppEvents(packageName: String, limit: Int = 15): List<ConnectedAppEvent> =
        database.connectedAppEventDao().getRecentForPackage(packageName, limit).map { it.toDomain() }

    suspend fun deleteConnectedAppEvent(id: Long) =
        database.connectedAppEventDao().deleteById(id)

    suspend fun clearConnectedAppEvents(packageName: String) =
        database.connectedAppEventDao().deleteForPackage(packageName)

    suspend fun updateSettings(transform: (NovaSettings) -> NovaSettings) =
        preferencesStore.update(transform)
}
