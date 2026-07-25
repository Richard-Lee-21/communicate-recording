package com.labours.communicaterecording.uploadqueue

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [UploadTaskEntity::class],
    version = 1,
    exportSchema = true
)
@TypeConverters(UploadQueueConverters::class)
abstract class UploadDatabase : RoomDatabase() {

    abstract fun uploadTaskDao(): UploadTaskDao

    companion object {
        private const val DATABASE_NAME = "communicate_recording.db"

        @Volatile
        private var INSTANCE: UploadDatabase? = null

        fun getInstance(context: Context): UploadDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    UploadDatabase::class.java,
                    DATABASE_NAME
                ).build()
                INSTANCE = instance
                instance
            }
        }
    }
}
