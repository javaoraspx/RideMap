package com.hello.ridemap.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** 一次骑行的汇总记录 */
@Entity(tableName = "ride_records")
data class RideRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startTime: Long,
    val endTime: Long,
    val durationMillis: Long,
    val distanceMeters: Double,
    val startLat: Double,
    val startLng: Double,
    val endLat: Double,
    val endLng: Double,
    val destination: String,
    /** 本次最高时速 km/h */
    val maxSpeedKmh: Float = 0f,
    /** 本次平均时速 km/h */
    val avgSpeedKmh: Float = 0f
)

/** 骑行过程中的单个定位点 */
@Entity(
    tableName = "track_points",
    foreignKeys = [
        ForeignKey(
            entity = RideRecord::class,
            parentColumns = ["id"],
            childColumns = ["recordId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("recordId")]
)
data class TrackPoint(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val recordId: Long,
    val lat: Double,
    val lng: Double,
    val time: Long,
    val speed: Float,
    val accuracy: Float
)

data class RideWithPoints(
    val record: RideRecord,
    val points: List<TrackPoint>
)
