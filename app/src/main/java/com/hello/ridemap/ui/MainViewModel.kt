package com.hello.ridemap.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amap.api.maps.model.LatLng
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.poisearch.PoiResult
import com.amap.api.services.poisearch.PoiSearch
import com.amap.api.services.route.RideRouteResult
import com.amap.api.services.route.RouteSearch
import com.hello.ridemap.data.RideDatabase
import com.hello.ridemap.data.RideRepository
import com.hello.ridemap.location.LocationSample
import com.hello.ridemap.location.RideLocationBus
import com.hello.ridemap.model.PoiPlace
import com.hello.ridemap.model.Maneuver
import com.hello.ridemap.model.NavInstruction
import com.hello.ridemap.model.RideRecord
import com.hello.ridemap.model.RouteInfo
import com.hello.ridemap.model.RouteStepInfo
import com.hello.ridemap.model.RideSummary
import com.hello.ridemap.model.TrackPoint
import com.hello.ridemap.util.GeoUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 骑行定位采信阈值：抑制室内 WiFi/基站定位漂移造成的虚假速度与里程 */
private const val GPS_ACCURACY_LIMIT = 35f      // 精度优于 35m 的坐标才计入里程/速度
private const val MIN_MOVE_METERS = 2.0         // 相邻点位移小于 2m 视为静止抖动
private const val MAX_RIDE_SPEED_MPS = 16.7f    // 位移合理性上限 60km/h
private const val MAX_RIDE_SPEED_KMH = 60f
private const val MIN_SPEED_KMH = 3f            // 速度死区：低于 3km/h 归零

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = RideRepository(RideDatabase.get(app).rideDao())
    val allRecords = repository.allRecords

    private val _poiList = MutableStateFlow<List<PoiPlace>>(emptyList())
    val poiList: StateFlow<List<PoiPlace>> = _poiList.asStateFlow()

    private val _route = MutableStateFlow<RouteInfo?>(null)
    val route: StateFlow<RouteInfo?> = _route.asStateFlow()

    private val _destination = MutableStateFlow<PoiPlace?>(null)
    val destination: StateFlow<PoiPlace?> = _destination.asStateFlow()

    private val _currentLatLng = MutableStateFlow<LatLng?>(null)
    val currentLatLng: StateFlow<LatLng?> = _currentLatLng.asStateFlow()

    private val _currentCity = MutableStateFlow("")
    val currentCity: StateFlow<String> = _currentCity.asStateFlow()

    private val _bearing = MutableStateFlow(0f)
    val bearing: StateFlow<Float> = _bearing.asStateFlow()

    /** 导航朝向：移动中用车头方向，静止时沿路线前进方向（实现"线路朝前"） */
    private val _navigationBearing = MutableStateFlow(0f)
    val navigationBearing: StateFlow<Float> = _navigationBearing.asStateFlow()

    /** 当前定位精度（米），供界面显示真实 GPS 质量 */
    private val _accuracy = MutableStateFlow(0f)
    val accuracy: StateFlow<Float> = _accuracy.asStateFlow()

    private val _speed = MutableStateFlow(0f)
    val speed: StateFlow<Float> = _speed.asStateFlow()

    private val _durationSeconds = MutableStateFlow(0L)
    val durationSeconds: StateFlow<Long> = _durationSeconds.asStateFlow()

    private val _distanceMeters = MutableStateFlow(0.0)
    val distanceMeters: StateFlow<Double> = _distanceMeters.asStateFlow()

    private val _riding = MutableStateFlow(false)
    val riding: StateFlow<Boolean> = _riding.asStateFlow()

    private val _trackPath = MutableStateFlow<List<LatLng>>(emptyList())
    val trackPath: StateFlow<List<LatLng>> = _trackPath.asStateFlow()

    private val _guidance = MutableStateFlow("搜索目的地后开始骑行")
    val guidance: StateFlow<String> = _guidance.asStateFlow()

    /** 顶部导航卡：下一段转向指令 */
    private val _navInstruction = MutableStateFlow<NavInstruction?>(null)
    val navInstruction: StateFlow<NavInstruction?> = _navInstruction.asStateFlow()

    /** 剩余时间（秒） */
    private val _remainSeconds = MutableStateFlow(0L)
    val remainSeconds: StateFlow<Long> = _remainSeconds.asStateFlow()

    /** 距目的地剩余距离（米） */
    private val _remainMeters = MutableStateFlow(0.0)
    val remainMeters: StateFlow<Double> = _remainMeters.asStateFlow()

    /** 平均速度 km/h */
    private val _avgSpeed = MutableStateFlow(0f)
    val avgSpeed: StateFlow<Float> = _avgSpeed.asStateFlow()

    /** 本次最高速度 km/h */
    private val _maxSpeed = MutableStateFlow(0f)
    val maxSpeed: StateFlow<Float> = _maxSpeed.asStateFlow()

    /** 是否已到达目的地 */
    private val _arrived = MutableStateFlow(false)
    val arrived: StateFlow<Boolean> = _arrived.asStateFlow()

    /** 定位精度差，需要提示到室外 */
    private val _poorGps = MutableStateFlow(false)
    val poorGps: StateFlow<Boolean> = _poorGps.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    /** 骑行结束统计事件（供界面弹出统计卡） */
    private val _rideSummary = MutableSharedFlow<RideSummary>(extraBufferCapacity = 2)
    val rideSummary: SharedFlow<RideSummary> = _rideSummary.asSharedFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private val trackPoints = mutableListOf<TrackPoint>()
    private var lastSample: LocationSample? = null
    private var timerJob: Job? = null
    private var rideStartTime = 0L
    private var smoothedSpeed = 0f
    private var arrivalAnnounced = false

    init {
        viewModelScope.launch {
            RideLocationBus.locations.collect { sample -> onLocation(sample) }
        }
    }

    fun search(keyword: String) {
        val text = keyword.trim()
        if (text.isEmpty()) return
        _searching.value = true
        val city = _currentCity.value
        val query = PoiSearch.Query(text, "", city)
        query.pageSize = 20
        query.pageNum = 0
        query.cityLimit = city.isNotBlank()
        val search = PoiSearch(getApplication(), query)
        search.setOnPoiSearchListener(object : PoiSearch.OnPoiSearchListener {
            override fun onPoiSearched(result: PoiResult?, rcode: Int) {
                _searching.value = false
                if (rcode == 1000 && result != null) {
                    val list = result.pois?.map { poi ->
                        val p = poi.latLonPoint
                        PoiPlace(
                            name = poi.title ?: "",
                            address = poi.snippet ?: "",
                            lat = p?.latitude ?: 0.0,
                            lng = p?.longitude ?: 0.0,
                            distance = poi.distance
                        )
                    }?.filter { it.lat != 0.0 || it.lng != 0.0 }.orEmpty()
                    _poiList.value = list
                    if (list.isEmpty()) _toast.tryEmit("没有找到相关地点")
                } else {
                    _poiList.value = emptyList()
                    _toast.tryEmit("搜索失败，请检查网络或高德 Key（错误码 $rcode）")
                }
            }

            override fun onPoiItemSearched(poi: com.amap.api.services.core.PoiItem?, rcode: Int) {
                _searching.value = false
            }
        })
        search.searchPOIAsyn()
    }

    fun clearSearch() {
        _poiList.value = emptyList()
    }

    /** 由界面单次定位结果设置当前位置，作为骑行路线起点与搜索城市 */
    fun setCurrentLocation(latLng: LatLng, city: String = "", bearing: Float = 0f) {
        _currentLatLng.value = latLng
        if (city.isNotBlank()) _currentCity.value = city
        _bearing.value = bearing
    }

    fun delete(record: com.hello.ridemap.model.RideRecord) {
        viewModelScope.launch { repository.delete(record) }
    }

    suspend fun getRide(id: Long) = repository.getRide(id)

    fun selectDestination(place: PoiPlace) {
        _destination.value = place
        _poiList.value = emptyList()
        _guidance.value = "正在规划骑行路线…"
        planRoute(place)
    }

    private fun planRoute(place: PoiPlace) {
        val from = _currentLatLng.value
        if (from == null) {
            _toast.tryEmit("正在定位，请稍候再试")
            _guidance.value = "正在定位…"
            return
        }
        val routeSearch = RouteSearch(getApplication())
        val fromAndTo = RouteSearch.FromAndTo(
            LatLonPoint(from.latitude, from.longitude),
            LatLonPoint(place.lat, place.lng)
        )
        val query = RouteSearch.RideRouteQuery(fromAndTo)
        routeSearch.setRouteSearchListener(object : RouteSearch.OnRouteSearchListener {
            override fun onBusRouteSearched(result: com.amap.api.services.route.BusRouteResult?, code: Int) {}
            override fun onDriveRouteSearched(result: com.amap.api.services.route.DriveRouteResult?, code: Int) {}
            override fun onWalkRouteSearched(result: com.amap.api.services.route.WalkRouteResult?, code: Int) {}

            override fun onRideRouteSearched(result: RideRouteResult?, code: Int) {
                if (code != 1000 || result == null || result.paths.isNullOrEmpty()) {
                    _guidance.value = "骑行路线规划失败"
                    _toast.tryEmit("骑行路线规划失败（错误码 $code）")
                    return
                }
                val path = result.paths[0]
                val points = mutableListOf<LatLng>()
                val steps = mutableListOf<RouteStepInfo>()
                path.steps?.forEach { step ->
                    val stepPoints = step.polyline?.map { LatLng(it.latitude, it.longitude) }.orEmpty()
                    val start = points.size
                    points.addAll(stepPoints)
                    steps.add(
                        RouteStepInfo(
                            instruction = step.instruction ?: "继续骑行",
                            road = step.road ?: "",
                            action = step.action ?: "",
                            lengthMeters = step.distance,
                            startIndex = start,
                            endIndex = points.size - 1
                        )
                    )
                }
                if (points.size < 2) {
                    _guidance.value = "骑行路线规划失败"
                    return
                }
                val info = RouteInfo(
                    points = points,
                    distanceMeters = path.distance,
                    durationSeconds = path.duration,
                    steps = steps
                )
                _route.value = info
                _navInstruction.value = buildInitialInstruction(info)
                _remainSeconds.value = path.duration
                _remainMeters.value = path.distance.toDouble()
                _guidance.value = "路线已规划，点击「开始骑行」出发"
                _toast.tryEmit("路线已规划：${GeoUtils.formatDistance(path.distance.toDouble())} km")
            }
        })
        routeSearch.calculateRideRouteAsyn(query)
    }

    fun startRide() {
        if (_riding.value) return
        if (_destination.value == null) {
            _toast.tryEmit("请先搜索并选择目的地")
            return
        }
        trackPoints.clear()
        _trackPath.value = emptyList()
        lastSample = null
        smoothedSpeed = 0f
        _speed.value = 0f
        _avgSpeed.value = 0f
        _maxSpeed.value = 0f
        _poorGps.value = false
        _arrived.value = false
        arrivalAnnounced = false
        _durationSeconds.value = 0L
        _distanceMeters.value = 0.0
        _route.value?.let {
            _remainSeconds.value = it.durationSeconds
            _remainMeters.value = it.distanceMeters.toDouble()
            // 出发瞬间即让地图沿路线方向朝前，避免静止时朝北分不清左右
            val heading = routeHeadingAt(it.points, 0)
            if (heading != null) _navigationBearing.value = heading
        }
        rideStartTime = System.currentTimeMillis()
        _riding.value = true
        _guidance.value = "骑行已开始，正在记录轨迹"
        timerJob = viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(1000)
                _durationSeconds.value = (System.currentTimeMillis() - rideStartTime) / 1000
            }
        }
    }

    /** 结束导航后恢复规划态提示 */
    fun resetGuidance() {
        _guidance.value = if (_destination.value != null) {
            "路线已规划，点击「开始骑行」出发"
        } else {
            "搜索目的地后开始骑行"
        }
    }

    fun stopRide() {
        if (!_riding.value) return
        _riding.value = false
        timerJob?.cancel()
        timerJob = null

        val distance = _distanceMeters.value
        val durationSec = (System.currentTimeMillis() - rideStartTime) / 1000
        val avg = if (durationSec > 0) (distance / durationSec * 3.6).toFloat() else 0f
        val max = maxOf(_maxSpeed.value, avg)

        if (trackPoints.size < 2 || distance < 10.0) {
            _toast.tryEmit("距离过短，本次未保存")
            return
        }
        val dest = _destination.value
        val first = trackPoints.first()
        val last = trackPoints.last()
        val record = RideRecord(
            startTime = rideStartTime,
            endTime = System.currentTimeMillis(),
            durationMillis = durationSec * 1000,
            distanceMeters = distance,
            startLat = first.lat,
            startLng = first.lng,
            endLat = last.lat,
            endLng = last.lng,
            destination = dest?.name ?: "未命名目的地",
            maxSpeedKmh = max,
            avgSpeedKmh = avg
        )
        viewModelScope.launch {
            val id = repository.saveRide(record, trackPoints)
            _rideSummary.tryEmit(
                RideSummary(id, distance, durationSec, avg, max)
            )
        }
    }

    private fun onLocation(sample: LocationSample) {
        if (sample.errorCode != 0) {
            if (_currentLatLng.value == null) _toast.tryEmit("定位失败，请检查定位权限与 GPS")
            return
        }
        val here = LatLng(sample.lat, sample.lng)
        _currentLatLng.value = here
        if (sample.city.isNotBlank()) _currentCity.value = sample.city
        _bearing.value = sample.bearing
        _accuracy.value = sample.accuracy
        _poorGps.value = sample.accuracy > GPS_ACCURACY_LIMIT

        if (!_riding.value) return

        // 精度过差的坐标（室内 WiFi/基站定位常达 30~100m）会随机漂移，
        // 这类点只用于地图上显示位置，绝不用于里程/速度，否则室内调试会凭空产生速度和里程。
        if (sample.accuracy > GPS_ACCURACY_LIMIT) return

        val previous = lastSample
        var trustedDelta = 0.0
        var dt = 0f
        if (previous != null) {
            val delta = GeoUtils.distance(previous.lat, previous.lng, sample.lat, sample.lng)
            dt = ((sample.time - previous.time) / 1000.0).toFloat()
            // 位移合理性：按骑行上限 60km/h + 5m 容差，超时或超距视为跳点；
            // 小于 2m 视为静止抖动，均不计入里程
            val maxDelta = MAX_RIDE_SPEED_MPS * dt + 5.0
            if (dt in 0.2f..5f && delta in MIN_MOVE_METERS..maxDelta) {
                trustedDelta = delta
                _distanceMeters.value += delta
            }
        }
        lastSample = sample

        // 速度以高德多普勒测速为准（漂移坐标几乎不影响它，室内静止时接近 0）；
        // 位移推算仅在位移可信时兜底（高德低速偶发返回 0 的情况）
        val gpsSpeedKmh = (sample.speed * 3.6f).coerceIn(0f, MAX_RIDE_SPEED_KMH)
        val displacementSpeedKmh = if (trustedDelta > 0.0 && dt > 0.2f) {
            (trustedDelta.toFloat() / dt * 3.6f).coerceIn(0f, MAX_RIDE_SPEED_KMH)
        } else 0f
        val targetSpeed = maxOf(gpsSpeedKmh, displacementSpeedKmh)
        // 静止死区：两者都低于 3km/h 直接归零，抑制抖动造成的非零速度
        val rawSpeed = if (targetSpeed < MIN_SPEED_KMH) 0f else targetSpeed
        smoothedSpeed = when {
            rawSpeed == 0f -> 0f
            smoothedSpeed == 0f -> rawSpeed
            else -> smoothedSpeed * 0.7f + rawSpeed * 0.3f
        }
        _speed.value = smoothedSpeed
        if (smoothedSpeed > _maxSpeed.value) _maxSpeed.value = smoothedSpeed
        val elapsedSec = _durationSeconds.value
        if (elapsedSec > 0) {
            val avg = (_distanceMeters.value / elapsedSec * 3.6).toFloat()
            _avgSpeed.value = avg
            if (avg > _maxSpeed.value) _maxSpeed.value = avg
        }

        trackPoints.add(
            TrackPoint(
                recordId = 0L,
                lat = sample.lat,
                lng = sample.lng,
                time = sample.time,
                speed = sample.speed,
                accuracy = sample.accuracy
            )
        )
        _trackPath.value = trackPoints.map { LatLng(it.lat, it.lng) }
        updateGuidance(here)
    }

    private fun updateGuidance(here: LatLng) {
        val info = _route.value ?: return
        val points = info.points
        var nearest = 0
        var minDist = Double.MAX_VALUE
        for (i in points.indices) {
            val p = points[i]
            val d = GeoUtils.distance(here.latitude, here.longitude, p.latitude, p.longitude)
            if (d < minDist) {
                minDist = d
                nearest = i
            }
        }

        var remaining = 0.0
        for (i in nearest until points.size - 1) {
            remaining += GeoUtils.distance(
                points[i].latitude, points[i].longitude,
                points[i + 1].latitude, points[i + 1].longitude
            )
        }

        // 导航朝向：移动中用车头方向（真实 GPS bearing），静止/低速时沿路线前方朝前
        val currentSpeed = _speed.value
        val routeHeading = routeHeadingAt(info.points, nearest)
        if (currentSpeed >= MIN_SPEED_KMH && _bearing.value in 0f..360f) {
            _navigationBearing.value = _bearing.value
        } else if (routeHeading != null) {
            _navigationBearing.value = routeHeading
        }

        val stepIndex = info.steps.indexOfFirst { nearest in it.startIndex..it.endIndex }
            .let { if (it >= 0) it else 0 }
        val step = info.steps.getOrNull(stepIndex)

        // 到下一次动作还有多远：本段剩余长度
        var actionDistance = 0.0
        if (step != null) {
            if (step.endIndex > nearest) {
                for (i in nearest until step.endIndex) {
                    actionDistance += GeoUtils.distance(
                        points[i].latitude, points[i].longitude,
                        points[i + 1].latitude, points[i + 1].longitude
                    )
                }
            } else {
                actionDistance = step.lengthMeters.toDouble()
            }
        }

        val nextStep = info.steps.getOrNull(stepIndex + 1)
        val actionText = listOf(step?.action.orEmpty(), step?.instruction.orEmpty())
            .filter { it.isNotBlank() }.joinToString(" ")
        val maneuver = parseManeuver(actionText)
        val road = nextStep?.road?.takeIf { it.isNotBlank() } ?: step?.road.orEmpty()
        val nextText = if (nextStep != null) {
            "随后 ${maneuverLabel(parseManeuver(nextStep.action.ifBlank { nextStep.instruction }))}" +
                nextStep.road.takeIf { it.isNotBlank() }?.let { " 进入 $it" }.orEmpty()
        } else {
            "随后到达目的地"
        }
        _navInstruction.value = NavInstruction(
            maneuver = maneuver,
            distanceMeters = actionDistance.toInt(),
            actionText = maneuverLabel(maneuver) + road.takeIf { it.isNotBlank() }?.let { " 进入 $it" }.orEmpty(),
            road = road,
            nextText = nextText
        )

        // 剩余时间：行进中按当前速度估算，静止时用规划时长减已用时
        val speedMps = _speed.value / 3.6f
        val estimate = if (speedMps > 2f) (remaining / speedMps * 1.15).toLong()
        else (info.durationSeconds - _durationSeconds.value)
        _remainSeconds.value = estimate.coerceAtLeast(0)

        _remainMeters.value = remaining

        // 到达检测：距终点 30 米内播报一次「已到达」
        if (remaining <= 30.0 && !arrivalAnnounced) {
            arrivalAnnounced = true
            _arrived.value = true
            _navInstruction.value = NavInstruction(
                maneuver = Maneuver.ARRIVE,
                distanceMeters = 0,
                actionText = "已到达目的地",
                road = _destination.value?.name.orEmpty(),
                nextText = "本次骑行 ${GeoUtils.formatDistance(_distanceMeters.value)} km"
            )
            _toast.tryEmit("已到达目的地")
            return
        }

        _guidance.value = "剩余 ${GeoUtils.formatDistance(remaining)} km"
    }

    /** 取路线在 index 处向前看若干点的方向角；不足则顺延到末点，无法计算返回 null */
    private fun routeHeadingAt(points: List<LatLng>, index: Int): Float? {
        if (points.size < 2) return null
        val from = points[index.coerceIn(0, points.size - 1)]
        var target = index + 4
        if (target >= points.size) target = points.size - 1
        if (target == index) return null
        val to = points[target]
        return GeoUtils.bearing(from.latitude, from.longitude, to.latitude, to.longitude)
    }

    private fun buildInitialInstruction(info: RouteInfo): NavInstruction? {
        val step = info.steps.firstOrNull() ?: return null
        val nextStep = info.steps.getOrNull(1)
        val maneuver = parseManeuver(
            listOf(step.action, step.instruction).filter { it.isNotBlank() }.joinToString(" ")
        )
        val road = nextStep?.road?.takeIf { it.isNotBlank() } ?: step.road
        return NavInstruction(
            maneuver = maneuver,
            distanceMeters = step.lengthMeters.toInt(),
            actionText = maneuverLabel(maneuver) + road.takeIf { it.isNotBlank() }?.let { " 进入 $it" }.orEmpty(),
            road = road,
            nextText = nextStep?.let {
                "随后 ${maneuverLabel(parseManeuver(it.action.ifBlank { it.instruction }))}"
            } ?: "随后到达目的地"
        )
    }

    private fun parseManeuver(text: String): Maneuver {
        val s = text.lowercase()
        return when {
            s.contains("到达") || s.contains("终点") || s.contains("结束") -> Maneuver.ARRIVE
            s.contains("掉头") || s.contains("回转") -> Maneuver.UTURN
            s.contains("左转") || s.contains("左拐") || s.contains("向左") -> Maneuver.TURN_LEFT
            s.contains("右转") || s.contains("右拐") || s.contains("向右") -> Maneuver.TURN_RIGHT
            s.contains("出发") || s.contains("起点") -> Maneuver.DEPART
            else -> Maneuver.STRAIGHT
        }
    }

    private fun maneuverLabel(maneuver: Maneuver): String = when (maneuver) {
        Maneuver.TURN_LEFT -> "左转"
        Maneuver.TURN_RIGHT -> "右转"
        Maneuver.STRAIGHT -> "直行"
        Maneuver.UTURN -> "掉头"
        Maneuver.ARRIVE -> "到达目的地"
        Maneuver.DEPART -> "出发"
    }
}
