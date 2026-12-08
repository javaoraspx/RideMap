package com.hello.ridemap.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.hello.ridemap.model.RideRecord
import com.hello.ridemap.model.TrackPoint
import kotlinx.coroutines.flow.Flow

@Dao
interface RideDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecord(record: RideRecord): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPoints(points: List<TrackPoint>)

    @Query("SELECT * FROM ride_records ORDER BY startTime DESC")
    fun allRecords(): Flow<List<RideRecord>>

    @Query("SELECT * FROM ride_records WHERE id = :id LIMIT 1")
    suspend fun recordById(id: Long): RideRecord?

    @Query("SELECT * FROM track_points WHERE recordId = :recordId ORDER BY time ASC")
    suspend fun pointsOf(recordId: Long): List<TrackPoint>

    @Delete
    suspend fun deleteRecord(record: RideRecord)
}
