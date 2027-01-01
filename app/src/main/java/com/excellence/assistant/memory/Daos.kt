package com.excellence.assistant.memory

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

@Dao
interface MemoryDao {
    @Insert
    suspend fun insert(memory: MemoryEntity): Long

    @Query("SELECT * FROM memories ORDER BY createdAt DESC")
    suspend fun all(): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE text LIKE '%' || :q || '%' ORDER BY createdAt DESC")
    suspend fun search(q: String): List<MemoryEntity>

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM memories")
    suspend fun clear()

    @Query("SELECT * FROM memories ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE createdAt >= :since")
    suspend fun since(since: Long): List<MemoryEntity>
}

@Dao
interface TaskDao {
    @Insert
    suspend fun insert(task: TaskEntity): Long

    @Query("SELECT * FROM tasks ORDER BY done ASC, createdAt ASC")
    suspend fun all(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE done = 0 ORDER BY createdAt ASC")
    suspend fun pending(): List<TaskEntity>

    @Query("UPDATE tasks SET done = :done WHERE id = :id")
    suspend fun setDone(id: Long, done: Boolean)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM tasks")
    suspend fun clear()
}

@Dao
interface NoteDao {
    @Insert
    suspend fun insert(note: NoteEntity): Long

    @Query("SELECT * FROM notes ORDER BY createdAt DESC")
    suspend fun all(): List<NoteEntity>

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM notes")
    suspend fun clear()
}

@Dao
interface ChatDao {
    @Insert
    suspend fun insert(chat: ChatEntity): Long

    @Query("SELECT * FROM chats ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ChatEntity>

    @Query("SELECT * FROM chats WHERE conversationId = :conversationId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recentFor(conversationId: String, limit: Int): List<ChatEntity>

    @Query("SELECT * FROM chats WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    suspend fun allFor(conversationId: String): List<ChatEntity>

    @Query("SELECT * FROM chats WHERE text LIKE '%' || :q || '%' ORDER BY createdAt DESC LIMIT :limit")
    suspend fun search(q: String, limit: Int): List<ChatEntity>

    @Query("SELECT * FROM chats ORDER BY createdAt DESC LIMIT :limit")
    suspend fun latest(limit: Int): List<ChatEntity>

    @Query("SELECT DISTINCT conversationId FROM chats ORDER BY conversationId DESC")
    suspend fun conversationIds(): List<String>

    @Query("DELETE FROM chats WHERE conversationId = :conversationId")
    suspend fun deleteConversation(conversationId: String)

    @Query("DELETE FROM chats")
    suspend fun clear()
}

@Dao
interface SkillDao {
    @Insert
    suspend fun insert(skill: SkillEntity): Long

    @Update
    suspend fun update(skill: SkillEntity)

    @Query("SELECT * FROM skills ORDER BY createdAt ASC")
    suspend fun all(): List<SkillEntity>

    @Query("SELECT COUNT(*) FROM skills")
    suspend fun count(): Int

    @Query("DELETE FROM skills WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM skills")
    suspend fun clear()
}

@Dao
interface NotificationDao {
    @Insert
    suspend fun insert(notification: NotificationEntity): Long

    @Query("SELECT * FROM notifications ORDER BY postedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<NotificationEntity>

    @Query("SELECT * FROM notifications WHERE postedAt >= :since ORDER BY postedAt DESC LIMIT :limit")
    suspend fun since(since: Long, limit: Int): List<NotificationEntity>

    @Query("SELECT * FROM notifications WHERE pkg = :pkg ORDER BY postedAt DESC LIMIT :limit")
    suspend fun forPackage(pkg: String, limit: Int): List<NotificationEntity>

    @Query("SELECT * FROM notifications WHERE title LIKE '%' || :q || '%' OR text LIKE '%' || :q || '%' ORDER BY postedAt DESC LIMIT :limit")
    suspend fun search(q: String, limit: Int): List<NotificationEntity>

    @Query("DELETE FROM notifications WHERE id NOT IN (SELECT id FROM notifications ORDER BY postedAt DESC LIMIT :keep)")
    suspend fun trim(keep: Int)

    @Query("DELETE FROM notifications WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM notifications")
    suspend fun clear()
}

@Dao
interface GalleryDao {
    @Insert
    suspend fun insert(item: GalleryEntity): Long

    @Query("SELECT * FROM gallery ORDER BY date DESC")
    suspend fun all(): List<GalleryEntity>

    @Query("SELECT uri FROM gallery")
    suspend fun allUris(): List<String>

    @Query("SELECT COUNT(*) FROM gallery")
    suspend fun count(): Int

    @Query("DELETE FROM gallery WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM gallery")
    suspend fun clear()
}
