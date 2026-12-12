package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [StickerPackEntity::class, StickerItemEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class StickerDatabase : RoomDatabase() {
    abstract fun stickerDao(): StickerDao

    companion object {
        @Volatile
        private var INSTANCE: StickerDatabase? = null

        fun getInstance(context: Context): StickerDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    StickerDatabase::class.java,
                    "stikerku_offline.db",
                ).build().also { INSTANCE = it }
            }
        }
    }
}
