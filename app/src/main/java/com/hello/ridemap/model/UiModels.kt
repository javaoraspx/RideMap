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
