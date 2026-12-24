package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ConversationEntity): Long

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateTitleAndTime(id: Long, title: String, updatedAt: Long)

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: Long, updatedAt: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM conversations")
    suspend fun deleteAll()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC, id ASC")
    fun observeForConversation(conversationId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun getRecent(conversationId: Long, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<MessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: MessageEntity): Long

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteForConversation(conversationId: Long)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE isEnabled = 1 ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun getActive(limit: Int): List<MemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: MemoryEntity): Long

    @Update
    suspend fun update(entity: MemoryEntity)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM memories")
    suspend fun deleteAll()
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' ORDER BY updatedAt DESC")
    suspend fun search(query: String): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): NoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: NoteEntity): Long

    @Update
    suspend fun update(entity: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY isCompleted ASC, triggerAtMillis ASC")
    fun observeAll(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ReminderEntity): Long

    @Update
    suspend fun update(entity: ReminderEntity)

    @Query("UPDATE reminders SET isCompleted = :completed WHERE id = :id")
    suspend fun setCompleted(id: Long, completed: Boolean)

    @Query("UPDATE reminders SET workRequestId = :workId WHERE id = :id")
    suspend fun setWorkRequestId(id: Long, workId: String?)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ConnectedAppDao {
    @Query("SELECT * FROM connected_apps ORDER BY connectedAt DESC")
    fun observeAll(): Flow<List<ConnectedAppEntity>>

    @Query("SELECT * FROM connected_apps ORDER BY connectedAt DESC")
    suspend fun getAll(): List<ConnectedAppEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConnectedAppEntity)

    @Query("DELETE FROM connected_apps WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)
}

@Dao
interface ConnectedAppEventDao {
    @Query("SELECT * FROM connected_app_events ORDER BY timestamp DESC LIMIT 200")
    fun observeAll(): Flow<List<ConnectedAppEventEntity>>

    @Query("SELECT * FROM connected_app_events WHERE packageName = :packageName ORDER BY timestamp DESC LIMIT 100")
    fun observeForPackage(packageName: String): Flow<List<ConnectedAppEventEntity>>

    @Query("SELECT * FROM connected_app_events WHERE packageName = :packageName ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentForPackage(packageName: String, limit: Int): List<ConnectedAppEventEntity>

    @Query("SELECT * FROM connected_app_events WHERE packageName = :packageName AND title = :title AND content = :content AND timestamp >= :sinceMillis LIMIT 1")
    suspend fun findRecentDuplicate(
        packageName: String,
        title: String,
        content: String,
        sinceMillis: Long
    ): ConnectedAppEventEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ConnectedAppEventEntity): Long

    @Query("DELETE FROM connected_app_events WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM connected_app_events WHERE packageName = :packageName")
    suspend fun deleteForPackage(packageName: String)

    @Query(
        """
        DELETE FROM connected_app_events
        WHERE packageName = :packageName AND id NOT IN (
            SELECT id FROM connected_app_events
            WHERE packageName = :packageName
            ORDER BY timestamp DESC
            LIMIT :keepLimit
        )
        """
    )
    suspend fun trimOldForPackage(packageName: String, keepLimit: Int = 60)
}
