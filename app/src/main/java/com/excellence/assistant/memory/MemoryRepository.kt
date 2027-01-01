package com.excellence.assistant.memory

import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Memories, tasks, notes and chat history.
 */
class MemoryRepository(private val db: ExDatabase) {

    private val memoryDao = db.memoryDao()
    private val taskDao = db.taskDao()
    private val noteDao = db.noteDao()
    private val chatDao = db.chatDao()

    // ---- memories ----

    suspend fun addMemory(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        memoryDao.insert(MemoryEntity(text = t, createdAt = System.currentTimeMillis()))
    }

    suspend fun memories(): List<MemoryEntity> = memoryDao.all()

    suspend fun searchMemories(q: String): List<MemoryEntity> =
        if (q.isBlank()) memoryDao.all() else memoryDao.search(q.trim())

    suspend fun deleteMemory(id: Long) = memoryDao.delete(id)

    suspend fun recentMemories(limit: Int): List<MemoryEntity> = memoryDao.recent(limit)

    suspend fun memoriesSince(since: Long): List<MemoryEntity> = memoryDao.since(since)

    suspend fun todayMemories(): List<MemoryEntity> = memoryDao.since(startOfToday())

    /**
     * Simple relevance: memories that share a meaningful word with the query,
     * topped up with the most recent ones so EX always has some context.
     */
    suspend fun relevantMemories(query: String, limit: Int = 6): List<MemoryEntity> {
        val all = memoryDao.recent(60)
        if (all.isEmpty()) return emptyList()
        val tokens = query.lowercase()
            .split(Regex("[^a-z0-9']+"))
            .filter { it.length > 3 }
            .toSet()
        if (tokens.isEmpty()) return all.take(limit)
        val scored = all.map { m ->
            val text = m.text.lowercase()
            m to tokens.count { text.contains(it) }
        }
        val matched = scored.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
        val rest = all.filter { a -> matched.none { it.id == a.id } }
        return (matched + rest).take(limit)
    }

    // ---- tasks ----

    suspend fun tasks(): List<TaskEntity> = taskDao.all()

    suspend fun pendingTasks(): List<TaskEntity> = taskDao.pending()

    suspend fun addTask(title: String, dueAt: Long? = null): Long =
        taskDao.insert(
            TaskEntity(
                title = title.trim(),
                dueAt = dueAt,
                createdAt = System.currentTimeMillis()
            )
        )

    suspend fun setTaskDone(id: Long, done: Boolean) = taskDao.setDone(id, done)

    suspend fun deleteTask(id: Long) = taskDao.delete(id)

    // ---- notes ----

    suspend fun addNote(title: String, body: String): Long =
        noteDao.insert(
            NoteEntity(
                title = title.trim().ifEmpty { "Note" },
                body = body,
                createdAt = System.currentTimeMillis()
            )
        )

    suspend fun notes(): List<NoteEntity> = noteDao.all()

    suspend fun deleteNote(id: Long) = noteDao.delete(id)

    // ---- chat ----

    suspend fun saveChat(role: String, text: String) {
        chatDao.insert(ChatEntity(role = role, text = text, createdAt = System.currentTimeMillis()))
    }

    suspend fun chatHistory(limit: Int = 10): List<ChatEntity> =
        chatDao.recent(limit).reversed()

    // ---- wipe ----

    suspend fun clearAll() {
        memoryDao.clear()
        taskDao.clear()
        noteDao.clear()
        chatDao.clear()
    }

    companion object {
        fun startOfToday(): Long {
            val cal = Calendar.getInstance()
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            return cal.timeInMillis
        }

        fun daysFromNow(days: Int): Long =
            System.currentTimeMillis() + TimeUnit.DAYS.toMillis(days.toLong())
    }
}
