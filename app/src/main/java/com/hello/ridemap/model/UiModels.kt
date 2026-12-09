package com.hello.ridemap.model

import com.amap.api.maps.model.LatLng

data class PoiPlace(
    val name: String,
    val address: String,
    val lat: Double,
    val lng: Double,
    val distance: Int
)

data class RouteStepInfo(
    val instruction: String,
    val road: String,
    val action: String,
    val lengthMeters: Float,
    val startIndex: Int,
    val endIndex: Int
)

data class RouteInfo(
    val points: List<LatLng>,
    val distanceMeters: Float,
    val durationSeconds: Long,
    val steps: List<RouteStepInfo>
)

enum class Maneuver {
    TURN_LEFT, TURN_RIGHT, STRAIGHT, UTURN, ARRIVE, DEPART
}

/** 顶部导航卡所需的下一段指令 */
data class NavInstruction(
    val maneuver: Maneuver,
    val distanceMeters: Int,
    val actionText: String,
    val road: String,
    val nextText: String
)

/** 一次骑行结束后的统计数据 */
data class RideSummary(
    val recordId: Long,
    val distanceMeters: Double,
    val durationSeconds: Long,
    val avgSpeedKmh: Float,
    val maxSpeedKmh: Float
)
