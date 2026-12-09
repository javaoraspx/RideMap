package com.hello.ridemap.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.hello.ridemap.model.RideRecord
import com.hello.ridemap.model.TrackPoint

@Database(
    entities = [RideRecord::class, TrackPoint::class],
    version = 2,
    exportSchema = false
)
abstract class RideDatabase : RoomDatabase() {
    abstract fun rideDao(): RideDao

    companion object {
        @Volatile
        private var INSTANCE: RideDatabase? = null

        /** v1 -> v2：骑行记录增加最高/平均时速 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_records ADD COLUMN maxSpeedKmh REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ride_records ADD COLUMN avgSpeedKmh REAL NOT NULL DEFAULT 0")
            }
        }

        fun get(context: Context): RideDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    RideDatabase::class.java,
                    "ridemap.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build().also { INSTANCE = it }
            }
    }
}
