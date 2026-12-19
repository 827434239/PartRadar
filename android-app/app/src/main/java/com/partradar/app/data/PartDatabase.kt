package com.partradar.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [PartEntity::class], version = 1, exportSchema = false)
abstract class PartDatabase : RoomDatabase() {
    abstract fun partDao(): PartDao

    companion object {
        @Volatile
        private var INSTANCE: PartDatabase? = null

        fun getInstance(context: Context): PartDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PartDatabase::class.java,
                    "part_radar.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
