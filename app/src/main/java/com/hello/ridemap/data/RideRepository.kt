package com.hello.ridemap.data

import com.hello.ridemap.model.RideRecord
import com.hello.ridemap.model.RideWithPoints
import com.hello.ridemap.model.TrackPoint
import kotlinx.coroutines.flow.Flow

class RideRepository(private val dao: RideDao) {
    val allRecords: Flow<List<RideRecord>> = dao.allRecords()

    suspend fun saveRide(record: RideRecord, points: List<TrackPoint>): Long {
        val id = dao.insertRecord(record)
        if (points.isNotEmpty()) {
            dao.insertPoints(points.map { it.copy(recordId = id) })
        }
        return id
    }

    suspend fun getRide(id: Long): RideWithPoints? {
        val record = dao.recordById(id) ?: return null
        return RideWithPoints(record, dao.pointsOf(id))
    }

    suspend fun delete(record: RideRecord) = dao.deleteRecord(record)

    suspend fun deleteById(id: Long) {
        dao.recordById(id)?.let { dao.deleteRecord(it) }
    }
}
