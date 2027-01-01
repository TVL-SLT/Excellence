package com.excellence.assistant.memory

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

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

    @Query("DELETE FROM chats")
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
