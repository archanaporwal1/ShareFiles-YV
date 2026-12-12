package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [TransferHistoryEntity::class, TrustedDeviceEntity::class],
    version = 1,
    exportSchema = false
)
abstract class ShareFilesDatabase : RoomDatabase() {
    abstract fun transferHistoryDao(): TransferHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: ShareFilesDatabase? = null

        fun getInstance(context: Context): ShareFilesDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ShareFilesDatabase::class.java,
                    "sharefiles_yv.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
