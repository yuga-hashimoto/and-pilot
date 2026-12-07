package com.yugahashimoto.andpilot.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ChatMessageEntity::class,
        SavedWorkflowEntity::class,
        ScheduleEntity::class,
        ExecutionLogEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AndPilotDatabase : RoomDatabase() {
    abstract fun dao(): AndPilotDao

    companion object {
        private const val DB_NAME = "andpilot.db"

        @Volatile
        private var instance: AndPilotDatabase? = null

        fun getInstance(context: Context): AndPilotDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AndPilotDatabase::class.java,
                    DB_NAME,
                ).fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
