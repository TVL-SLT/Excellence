package com.excellence.assistant.memory

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val createdAt: Long
)

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val dueAt: Long?,
    val done: Boolean = false,
    val createdAt: Long
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val body: String,
    val createdAt: Long
)

@Entity(tableName = "chats")
data class ChatEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String,
    val text: String,
    @ColumnInfo(defaultValue = "'default'")
    val conversationId: String = "default",
    val createdAt: Long
)

/** A user-built Skill: saved instructions/workflow EX follows. Stored as data, never code. */
@Entity(tableName = "skills")
data class SkillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val triggerPhrase: String = "",
    val prompt: String = "",
    /** JSON array of step strings, e.g. ["open_app:WhatsApp","rewrite:professional"] */
    val steps: String = "[]",
    val buttonLabel: String = "",
    /** prompt | workflow | command */
    val type: String = "prompt",
    val createdAt: Long
)

/** Recent notifications kept on-device only (Notification Access, optional). */
@Entity(tableName = "notifications")
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postedAt: Long
)

@Entity(tableName = "gallery")
data class GalleryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val caption: String,
    val keywords: String,
    val date: Long,
    val createdAt: Long
)
