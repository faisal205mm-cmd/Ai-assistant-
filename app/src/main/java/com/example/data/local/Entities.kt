package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.ChatMessage
import com.example.domain.model.ConnectedApp
import com.example.domain.model.ConnectedAppEvent
import com.example.domain.model.MemoryItem
import com.example.domain.model.NoteItem
import com.example.domain.model.ReminderItem
import com.example.domain.model.SourceLink
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val detectedLanguage: String = "en",
    val toolName: String? = null,
    val sourcesJson: String = "[]",
    val isError: Boolean = false,
    val imagePath: String? = null
)

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val isEnabled: Boolean = true
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val triggerAtMillis: Long,
    val isCompleted: Boolean = false,
    val workRequestId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

object SourceJsonCodec {
    fun encode(sources: List<SourceLink>): String {
        val arr = JSONArray()
        sources.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("title", s.title)
                    put("url", s.url)
                    put("snippet", s.snippet)
                }
            )
        }
        return arr.toString()
    }

    fun decode(json: String): List<SourceLink> {
        if (json.isBlank() || json == "[]") return emptyList()
        return try {
            val arr = JSONArray(json)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                SourceLink(
                    title = obj.optString("title", "Source"),
                    url = obj.optString("url", ""),
                    snippet = obj.optString("snippet", "")
                )
            }.filter { it.url.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

fun MessageEntity.toDomain() = ChatMessage(
    id = id,
    conversationId = conversationId,
    role = role,
    content = content,
    timestamp = timestamp,
    detectedLanguage = detectedLanguage,
    toolName = toolName,
    sources = SourceJsonCodec.decode(sourcesJson),
    isError = isError,
    imagePath = imagePath
)

fun MemoryEntity.toDomain() = MemoryItem(
    id = id,
    category = category,
    content = content,
    updatedAt = updatedAt,
    isEnabled = isEnabled
)

fun NoteEntity.toDomain() = NoteItem(
    id = id,
    title = title,
    content = content,
    updatedAt = updatedAt
)

@Entity(tableName = "connected_apps")
data class ConnectedAppEntity(
    @PrimaryKey val packageName: String,
    val appName: String,
    val alias: String = "",
    val connectedAt: Long = System.currentTimeMillis()
)

fun ReminderEntity.toDomain() = ReminderItem(
    id = id,
    title = title,
    triggerAtMillis = triggerAtMillis,
    isCompleted = isCompleted,
    workRequestId = workRequestId,
    createdAt = createdAt
)

@Entity(
    tableName = "connected_app_events",
    indices = [Index("packageName"), Index("timestamp")]
)
data class ConnectedAppEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val appName: String,
    val source: String, // "notification", "shared", "manual"
    val title: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val notificationKey: String? = null
)

fun ConnectedAppEntity.toDomain() = ConnectedApp(
    packageName = packageName,
    appName = appName,
    alias = alias,
    connectedAt = connectedAt
)

fun ConnectedAppEventEntity.toDomain() = ConnectedAppEvent(
    id = id,
    packageName = packageName,
    appName = appName,
    source = source,
    title = title,
    content = content,
    timestamp = timestamp,
    notificationKey = notificationKey
)
