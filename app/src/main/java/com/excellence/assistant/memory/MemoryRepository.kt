package com.excellence.assistant.memory

import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Memories, tasks, notes, chat history (now per-conversation).
 * Tasks/notes tables are legacy storage only — the app UI no longer offers
 * in-app notes/tasks; it opens the user's real Notes/Calendar apps instead.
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

    /** Deletes the first memory whose text contains [needle] (case-insensitive). Returns count deleted. */
    suspend fun clearMemories() = memoryDao.clear()

    suspend fun deleteMemoryContaining(needle: String): Int {
        val n = needle.trim().lowercase()
        if (n.isEmpty()) return 0
        val hit = memoryDao.all().firstOrNull { it.text.lowercase().contains(n) } ?: return 0
        memoryDao.delete(hit.id)
        return 1
    }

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

    // ---- tasks (legacy storage, no UI) ----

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

    // ---- notes (legacy storage, no UI) ----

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

    // ---- chat conversations ----

    suspend fun saveChat(role: String, text: String, conversationId: String = "default") {
        if (text.isBlank()) return
        chatDao.insert(
            ChatEntity(
                role = role,
                text = text,
                conversationId = conversationId.ifBlank { "default" },
                createdAt = System.currentTimeMillis()
            )
        )
    }

    /** Newest-first history for one conversation (caller reverses if needed). */
    suspend fun chatHistory(conversationId: String = "default", limit: Int = 10): List<ChatEntity> =
        chatDao.recentFor(conversationId, limit).reversed()

    suspend fun conversationMessages(conversationId: String): List<ChatEntity> =
        chatDao.allFor(conversationId)

    suspend fun searchChats(query: String, limit: Int = 60): List<ChatEntity> {
        val q = query.trim()
        return if (q.isEmpty()) emptyList() else chatDao.search(q, limit)
    }

    data class ConversationSummary(
        val id: String,
        val title: String,
        val lastAt: Long,
        val count: Int
    )

    suspend fun conversations(): List<ConversationSummary> {
        val ids = chatDao.conversationIds()
        if (ids.isEmpty()) return emptyList()
        val recent = chatDao.latest(600)
        val byConversation = recent.groupBy { it.conversationId }
        return ids.mapNotNull { cid ->
            val msgs = byConversation[cid].orEmpty()
            if (msgs.isEmpty()) {
                null
            } else {
                val firstUser = msgs.sortedBy { it.createdAt }.firstOrNull { it.role == "user" }
                    ?: msgs.minByOrNull { it.createdAt }
                ConversationSummary(
                    id = cid,
                    title = firstUser?.text?.take(60) ?: "Chat",
                    lastAt = msgs.maxOf { it.createdAt },
                    count = msgs.size
                )
            }
        }.sortedByDescending { it.lastAt }
    }

    suspend fun clearConversation(conversationId: String) =
        chatDao.deleteConversation(conversationId)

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

        fun endOfToday(): Long = startOfToday() + TimeUnit.DAYS.toMillis(1) - 1

        fun startOfDayPlus(days: Int): Long =
            startOfToday() + TimeUnit.DAYS.toMillis(days.toLong())

        fun daysFromNow(days: Int): Long =
            System.currentTimeMillis() + TimeUnit.DAYS.toMillis(days.toLong())
    }
}
