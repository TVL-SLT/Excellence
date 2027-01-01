package com.excellence.assistant.memory

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MemoryEntity::class,
        TaskEntity::class,
        NoteEntity::class,
        ChatEntity::class,
        SkillEntity::class,
        NotificationEntity::class,
        GalleryEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class ExDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao
    abstract fun taskDao(): TaskDao
    abstract fun noteDao(): NoteDao
    abstract fun chatDao(): ChatDao
    abstract fun skillDao(): SkillDao
    abstract fun notificationDao(): NotificationDao
    abstract fun galleryDao(): GalleryDao

    companion object {
        /** v1 → v2: conversation ids on chats, plus skills + notifications tables. Data is kept. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE chats ADD COLUMN conversationId TEXT NOT NULL DEFAULT 'default'"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS skills (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "name TEXT NOT NULL, " +
                        "triggerPhrase TEXT NOT NULL, " +
                        "prompt TEXT NOT NULL, " +
                        "steps TEXT NOT NULL, " +
                        "buttonLabel TEXT NOT NULL, " +
                        "type TEXT NOT NULL, " +
                        "createdAt INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS notifications (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "pkg TEXT NOT NULL, " +
                        "appLabel TEXT NOT NULL, " +
                        "title TEXT NOT NULL, " +
                        "text TEXT NOT NULL, " +
                        "postedAt INTEGER NOT NULL)"
                )
            }
        }

        @Volatile
        private var INSTANCE: ExDatabase? = null

        fun get(context: Context): ExDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ExDatabase::class.java,
                    "ex_db"
                ).addMigrations(MIGRATION_1_2).build().also { INSTANCE = it }
            }
        }
    }
}
