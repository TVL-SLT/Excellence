package com.excellence.assistant.memory

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        MemoryEntity::class,
        TaskEntity::class,
        NoteEntity::class,
        ChatEntity::class,
        GalleryEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class ExDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao
    abstract fun taskDao(): TaskDao
    abstract fun noteDao(): NoteDao
    abstract fun chatDao(): ChatDao
    abstract fun galleryDao(): GalleryDao

    companion object {
        @Volatile
        private var INSTANCE: ExDatabase? = null

        fun get(context: Context): ExDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ExDatabase::class.java,
                    "ex_db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
