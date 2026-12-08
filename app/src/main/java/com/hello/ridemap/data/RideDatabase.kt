package com.hello.ridemap.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.hello.ridemap.model.RideRecord
import com.hello.ridemap.model.TrackPoint

@Database(
    entities = [RideRecord::class, TrackPoint::class],
    version = 1,
    exportSchema = false
)
abstract class RideDatabase : RoomDatabase() {
    abstract fun rideDao(): RideDao

    companion object {
        @Volatile
        private var INSTANCE: RideDatabase? = null

        fun get(context: Context): RideDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    RideDatabase::class.java,
                    "ridemap.db"
                ).build().also { INSTANCE = it }
            }
    }
}
