package com.offlineradar.app.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [PeerEntity::class, ChatMessageEntity::class, TransferChunkEntity::class],
    version = 1,
    exportSchema = false
)
abstract class OfflineRadarDatabase : RoomDatabase() {
    abstract fun offlineDao(): OfflineDao

    companion object {
        @Volatile
        private var INSTANCE: OfflineRadarDatabase? = null

        fun getInstance(context: Context): OfflineRadarDatabase {
            return INSTANCE ?: synchronized(this) {
                Room.databaseBuilder(
                    context.applicationContext,
                    OfflineRadarDatabase::class.java,
                    "offline_radar_local.db"
                ).fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
