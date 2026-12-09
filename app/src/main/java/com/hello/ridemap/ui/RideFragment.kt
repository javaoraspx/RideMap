package com.hello.ridemap.ui

import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import com.amap.api.location.AMapLocationListener
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.LocationSource
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.MyLocationStyle
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import com.hello.ridemap.R
import com.hello.ridemap.databinding.FragmentRideBinding
import com.hello.ridemap.location.RideLocationService
import com.hello.ridemap.model.Maneuver
import com.hello.ridemap.util.AppPrefs
import com.hello.ridemap.util.GeoUtils
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import java.util.Locale

class RideFragment : Fragment(), LocationSource {

    private var _binding: FragmentRideBinding? = null
    private val binding get() = _binding!!

    private lateinit var viewModel: MainViewModel
    private lateinit var mainMap: AMap
    private lateinit var overviewMap: AMap

    private var routeLine: Polyline? = null
    private var trackLine: Polyline? = null
    private var overviewRouteLine: Polyline? = null
    private var overviewMarker: Marker? = null
    private var oneShotLocationClient: AMapLocationClient? = null

    // 导航态：方向扇形、路线流向箭头、语音播报
    private var coneMarker: Marker? = null
    private val routeArrowMarkers = mutableListOf<Marker>()
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var voiceEnabled = true
    private var lastSpokenInstruction = ""
    private var lastSpeakAt = 0L

    // true = 正北朝上（地图不旋转）；false = 车头/线路朝上跟随
    private var northUp = false
    // true = 倾斜俯视（3D）；false = 正俯视（2D）
    private var tilted = true

    // 高德原生定位图层回调，用于把定位点喂给地图（含方向角）
    private var locationListener: LocationSource.OnLocationChangedListener? = null

    private val poiAdapter = PoiAdapter { place ->
        viewModel.selectDestination(place)
        binding.recyclerPoi.visibility = View.GONE
        binding.editSearch.setText(place.name)
        hideKeyboard()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentRideBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(requireActivity())[MainViewModel::class.java]

        binding.mapView.onCreate(savedInstanceState)
        binding.overviewMapView.onCreate(savedInstanceState)
        mainMap = binding.mapView.map
        overviewMap = binding.overviewMapView.map

        setupMaps()
        setupViews()
        setupTts()
        observeState()
        locateOnce()
        applyDisplaySettings()
    }

    /** 初始化系统语音合成：设置中文，初始化完成后才允许播报 */
    private fun setupTts() {
        textToSpeech = TextToSpeech(requireContext().applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val r = textToSpeech?.setLanguage(Locale.CHINA)
                ttsReady = r != TextToSpeech.LANG_MISSING_DATA &&
                    r != TextToSpeech.LANG_NOT_SUPPORTED
            } else {
                ttsReady = false
            }
        }
    }

    /** 应用显示设置：全程预览开关（规划态与导航态都生效） */
    private fun applyDisplaySettings() {
        binding.overviewCard.visibility =
            if (AppPrefs.showOverview(requireContext())) View.VISIBLE else View.GONE
    }

    /** 收起软键盘并放弃输入框焦点 */
    private fun hideKeyboard() {
        binding.editSearch.clearFocus()
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.editSearch.windowToken, 0)
    }

    /** 进入界面先做一次定位，把地图移到当前位置 */
    private fun locateOnce() {
        try {
            val client = AMapLocationClient(requireContext().applicationContext)
            oneShotLocationClient = client
            client.setLocationListener(AMapLocationListener { loc ->
                if (loc != null && loc.errorCode == 0) {
                    val here = LatLng(loc.latitude, loc.longitude)
                    mainMap.animateCamera(CameraUpdateFactory.newLatLngZoom(here, 16f))
                    // 全程预览默认落在当前城市，避免未规划路线时显示默认的北京
                    overviewMap.moveCamera(CameraUpdateFactory.newLatLngZoom(here, 12f))
                    updateCurrentMarker(here)
                    viewModel.setCurrentLocation(here, loc.city ?: "", loc.bearing)
                    feedMyLocation(loc.latitude, loc.longitude, loc.bearing)
                    client.stopLocation()
                }
            })
            client.setLocationOption(AMapLocationClientOption().apply {
                locationMode = AMapLocationClientOption.AMapLocationMode.Hight_Accuracy
                isOnceLocation = true
                isNeedAddress = true
                isSensorEnable = true
            })
            client.startLocation()
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        oneShotLocationClient?.let {
            try { it.stopLocation(); it.onDestroy() } catch (_: Exception) {}
        }
        oneShotLocationClient = null
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    private fun setupMaps() {
        mainMap.uiSettings.apply {
            isZoomControlsEnabled = false
            isCompassEnabled = true
            isMyLocationButtonEnabled = false
        }
        // 原生定位图层：规划态跟随位置不旋转；导航态由 startNavigation 切换为车头朝上
        mainMap.setLocationSource(this)
        mainMap.setMyLocationStyle(
            MyLocationStyle().apply {
                myLocationType(MyLocationStyle.LOCATION_TYPE_FOLLOW)
                interval(1000L)
                radiusFillColor(0x3364B5F6.toInt())
                strokeColor(0xFFFFFFFF.toInt())
                myLocationIcon(
                    BitmapDescriptorFactory.fromResource(com.hello.ridemap.R.drawable.ic_nav_arrow)
                )
                anchor(0.5f, 0.5f)
            }
        )
        mainMap.isMyLocationEnabled = true
        // 缩略图：轻量、不可交互，只显示全程路线
        overviewMap.uiSettings.apply {
            isZoomControlsEnabled = false
            isScrollGesturesEnabled = false
            isZoomGesturesEnabled = false
            isRotateGesturesEnabled = false
            isTiltGesturesEnabled = false
            isCompassEnabled = false
        }
        mainMap.moveCamera(CameraUpdateFactory.zoomTo(15f))
    }

    // ---- LocationSource：把定位点（含方向）喂给高德定位图层 ----
    override fun activate(listener: LocationSource.OnLocationChangedListener) {
        locationListener = listener
    }

    override fun deactivate() {
        locationListener = null
    }

    /** 构造带方向角的 android.location.Location 供地图定位图层使用 */
    private fun feedMyLocation(lat: Double, lng: Double, bearing: Float) {
        val listener = locationListener ?: return
        val loc = Location("ridemap").apply {
            latitude = lat
            longitude = lng
            this.bearing = bearing
            accuracy = 5f
            time = System.currentTimeMillis()
        }
        listener.onLocationChanged(loc)
    }

    private fun setupViews() {
        binding.recyclerPoi.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerPoi.adapter = poiAdapter
        binding.recyclerPoi.visibility = View.GONE

        fun doSearch() {
            val keyword = binding.editSearch.text?.toString()?.trim().orEmpty()
            if (keyword.isEmpty()) {
                Toast.makeText(requireContext(), "请输入目的地名称", Toast.LENGTH_SHORT).show()
                return
            }
            viewModel.search(keyword)
            binding.recyclerPoi.visibility = View.VISIBLE
            hideKeyboard()
        }
        binding.btnSearch.setOnClickListener { doSearch() }
        binding.editSearch.setOnEditorActionListener { _, _, _ ->
            doSearch()
            true
        }
        binding.editSearch.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) hideKeyboard()
        }

        binding.btnHistory.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.container, HistoryFragment())
                .addToBackStack(null)
                .commit()
        }

        binding.btnRide.setOnClickListener { startNavigation() }
        binding.btnCloseNav.setOnClickListener { confirmStopRide() }

        // 罗盘：车头朝上 / 正北朝上；3D/2D：倾斜俯视 / 正俯视
        binding.btnCompass.setOnClickListener { toggleCompass() }
        binding.btnMapMode.setOnClickListener { toggleTilt() }
        binding.btnSteps.setOnClickListener { showRouteSteps() }
        binding.btnMute.setOnClickListener { toggleVoice() }
        binding.btnVoice.setOnClickListener { toggleVoice() }

        binding.btnLocate.setOnClickListener {
            viewModel.currentLatLng.value?.let {
                mainMap.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 16f))
            }
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(requireContext(), com.hello.ridemap.SettingsActivity::class.java))
        }
    }

    /** 开始导航：收起键盘、隐藏规划态 UI、车头朝上 + 放大俯视，进入"线路朝前" */
    private fun startNavigation() {
        hideKeyboard()
        viewModel.startRide()
        if (!viewModel.riding.value) return
        RideLocationService.start(requireContext())
        northUp = false
        tilted = true
        mainMap.mapType = com.amap.api.maps.AMap.MAP_TYPE_NIGHT
        // LOCATION_ROTATE：地图随定位方向旋转，车头（导航朝向）始终朝上
        mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE)
        val heading = viewModel.navigationBearing.value
        mainMap.moveCamera(CameraUpdateFactory.changeBearing(heading))
        binding.btnCompass.rotation = -heading
        binding.tvMapMode.text = getString(R.string.map_3d)
        lastSpokenInstruction = ""
        lastSpeakAt = 0L
        viewModel.currentLatLng.value?.let {
            // 导航放大 + 倾斜俯视，转弯/直行看得更清楚（骑行无真车道级，用放大俯视替代）
            mainMap.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    com.amap.api.maps.model.CameraPosition.builder()
                        .target(it).zoom(19f).tilt(50f).bearing(heading).build()
                )
            )
            updateConeMarker(it, heading)
        }
        setNavigationUi(true)
        updateNavStatus()
    }

    /** 结束骑行二次确认，防误触 */
    private fun confirmStopRide() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.stop_ride_confirm_title)
            .setMessage(R.string.stop_ride_confirm_msg)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.stop_ride) { _, _ -> stopNavigation() }
            .show()
    }

    /** 结束导航：恢复规划态 UI 与正北朝上 */
    private fun stopNavigation() {
        viewModel.stopRide()
        viewModel.resetGuidance()
        RideLocationService.stop(requireContext())
        mainMap.mapType = com.amap.api.maps.AMap.MAP_TYPE_NORMAL
        mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_FOLLOW)
        mainMap.animateCamera(
            CameraUpdateFactory.newCameraPosition(
                com.amap.api.maps.model.CameraPosition.builder()
                    .target(viewModel.currentLatLng.value ?: mainMap.cameraPosition.target)
                    .zoom(16f).tilt(0f).bearing(0f).build()
            )
        )
        clearNavigationMarkers()
        // TTS 实例复用，不 shutdown，否则结束一次后语音永久失效
        northUp = false
        tilted = true
        setNavigationUi(false)
    }

    /** 规划态 / 导航态界面切换 */
    private fun setNavigationUi(active: Boolean) {
        binding.searchCard.visibility = if (active) View.GONE else View.VISIBLE
        binding.planBottomBar.visibility = if (active) View.GONE else View.VISIBLE
        binding.dataCard.visibility = if (active) View.GONE else View.VISIBLE
        binding.tvPlanStatus.visibility = if (active) View.GONE else View.VISIBLE

        binding.navStatusBar.visibility = if (active) View.VISIBLE else View.GONE
        binding.navStatusCard.visibility = if (active) View.VISIBLE else View.GONE
        binding.navStatsBar.visibility = if (active) View.VISIBLE else View.GONE
        binding.navSideActions.visibility = if (active) View.VISIBLE else View.GONE
        binding.navBottomCard.visibility = if (active) View.VISIBLE else View.GONE
        binding.btnCompass.visibility = if (active) View.VISIBLE else View.GONE

        binding.recyclerPoi.visibility =
            if (active || viewModel.poiList.value.isEmpty()) View.GONE else View.VISIBLE
        // 全程预览：两种状态都遵守设置开关
        binding.overviewCard.visibility =
            if (AppPrefs.showOverview(requireContext())) View.VISIBLE else View.GONE
    }

    /** 罗盘点击：正北朝上 <-> 车头/线路朝上。两种模式都保持位置跟随，不再卡住地图 */
    private fun toggleCompass() {
        northUp = !northUp
        if (northUp) {
            // 跟随位置但地图不旋转，bearing 归正北
            mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_FOLLOW)
            mainMap.moveCamera(CameraUpdateFactory.changeBearing(0f))
            binding.btnCompass.rotation = 0f
            Toast.makeText(requireContext(), R.string.north_up, Toast.LENGTH_SHORT).show()
        } else {
            // 恢复车头朝上：地图随导航朝向旋转
            mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE)
            val heading = viewModel.navigationBearing.value
            mainMap.moveCamera(CameraUpdateFactory.changeBearing(heading))
            binding.btnCompass.rotation = -heading
            Toast.makeText(requireContext(), R.string.follow_heading, Toast.LENGTH_SHORT).show()
        }
    }

    /** 3D/2D 视角按钮：倾斜俯视 <-> 正俯视 */
    private fun toggleTilt() {
        tilted = !tilted
        mainMap.animateCamera(CameraUpdateFactory.changeTilt(if (tilted) 50f else 0f))
        binding.tvMapMode.text = getString(if (tilted) R.string.map_3d else R.string.map_2d)
        Toast.makeText(
            requireContext(),
            if (tilted) R.string.tilt_3d_on else R.string.tilt_2d_on,
            Toast.LENGTH_SHORT
        ).show()
    }

    /** 语音播报开关 */
    private fun toggleVoice() {
        voiceEnabled = !voiceEnabled
        val icon = if (voiceEnabled) R.drawable.ic_volume else R.drawable.ic_volume_off
        binding.btnMute.setImageResource(icon)
        binding.ivVoice.setImageResource(icon)
        Toast.makeText(
            requireContext(),
            if (voiceEnabled) R.string.voice_on else R.string.voice_off,
            Toast.LENGTH_SHORT
        ).show()
    }

    /** 顶部状态：状态条 + 定位质量 + 转向指令 */
    private fun updateNavStatus() {
        // 骑行状态条：到达后切换文案与指示点颜色
        if (viewModel.arrived.value) {
            binding.tvNavState.text = getString(R.string.status_arrived)
            binding.viewStatusDot.setBackgroundResource(R.drawable.bg_dot_arrived)
        } else {
            binding.tvNavState.text = getString(R.string.status_riding)
            binding.viewStatusDot.setBackgroundResource(R.drawable.bg_dot_recording)
        }
        val accuracy = viewModel.accuracy.value.toInt()
        binding.tvGpsState.text = getString(
            if (viewModel.poorGps.value) R.string.gps_weak_value else R.string.gps_good_value,
            accuracy
        )

        if (viewModel.poorGps.value) {
            binding.tvNavStatus.text = getString(R.string.outdoor_tip)
            binding.ivNavStatusIcon.setImageResource(R.drawable.ic_nav_arrow)
            return
        }
        val info = viewModel.navInstruction.value
        if (info == null) {
            binding.tvNavStatus.text = getString(R.string.nav_ready)
            return
        }
        // 图标：转向 / 到达
        binding.ivNavStatusIcon.setImageResource(
            when (info.maneuver) {
                Maneuver.TURN_LEFT -> R.drawable.ic_turn_left
                Maneuver.TURN_RIGHT -> R.drawable.ic_turn_right
                Maneuver.UTURN -> R.drawable.ic_uturn
                Maneuver.ARRIVE -> R.drawable.ic_arrive
                Maneuver.STRAIGHT, Maneuver.DEPART -> R.drawable.ic_nav_arrow
            }
        )
        if (viewModel.arrived.value) {
            binding.tvNavStatus.text = "${info.actionText}\n${info.nextText}"
            speak(getString(R.string.arrived_speak))
            return
        }
        val distance = if (info.distanceMeters >= 1000) {
            String.format(Locale.getDefault(), "%.1f 公里", info.distanceMeters / 1000f)
        } else {
            "${info.distanceMeters} 米"
        }
        binding.tvNavStatus.text = "$distance 后${info.actionText}\n${info.nextText}"
        speak("前方$distance${info.actionText}")
    }

    /** 剩余秒数 → 主流导航式 "X 分钟" */
    private fun formatRemain(seconds: Long): String {
        val minutes = (seconds + 59) / 60
        return if (minutes >= 60) {
            String.format(Locale.getDefault(), "%d 小时 %d 分", minutes / 60, minutes % 60)
        } else {
            "$minutes 分钟"
        }
    }

    /** 底部行程摘要：剩余距离 + 预计用时 */
    private fun updateNavSummary() {
        val meters = viewModel.remainMeters.value
        val distance = if (meters >= 1000) {
            String.format(Locale.getDefault(), "%.1f 公里", meters / 1000.0)
        } else {
            "${meters.toInt()} 米"
        }
        binding.tvNavSummary.text = "剩余 $distance · 约 ${formatRemain(viewModel.remainSeconds.value)}"
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.poiList.collect { list ->
                        poiAdapter.submitList(list)
                        binding.recyclerPoi.visibility =
                            if (list.isEmpty()) View.GONE else View.VISIBLE
                    }
                }
                launch {
                    viewModel.route.collect { info ->
                        if (info == null) {
                            binding.tvPlanStatus.text = getString(R.string.status_idle)
                            return@collect
                        }
                        binding.tvPlanStatus.text = getString(R.string.status_ready)
                        drawRoute(info.points)
                    }
                }
                launch {
                    viewModel.currentLatLng.collect { latLng ->
                        if (latLng == null) return@collect
                        updateCurrentMarker(latLng)
                        val heading = viewModel.navigationBearing.value
                        feedMyLocation(latLng.latitude, latLng.longitude, heading)
                        if (viewModel.riding.value) updateConeMarker(latLng, heading)
                    }
                }
                launch {
                    viewModel.navigationBearing.collect { heading ->
                        val latLng = viewModel.currentLatLng.value ?: return@collect
                        feedMyLocation(latLng.latitude, latLng.longitude, heading)
                        if (!northUp) binding.btnCompass.rotation = -heading
                        if (viewModel.riding.value) updateConeMarker(latLng, heading)
                    }
                }
                launch {
                    viewModel.speed.collect {
                        binding.tvSpeed.text = GeoUtils.formatSpeed(it)
                        binding.tvNavSpeed.text = it.toInt().toString()
                    }
                }
                launch {
                    viewModel.avgSpeed.collect { binding.tvNavAvg.text = it.toInt().toString() }
                }
                launch {
                    viewModel.maxSpeed.collect { binding.tvNavMax.text = it.toInt().toString() }
                }
                launch {
                    viewModel.arrived.collect { updateNavStatus() }
                }
                launch {
                    viewModel.rideSummary.collect { showRideSummary(it) }
                }
                launch {
                    viewModel.durationSeconds.collect {
                        binding.tvDuration.text = GeoUtils.formatDuration(it)
                        binding.tvNavElapsed.text = GeoUtils.formatDuration(it)
                    }
                }
                launch {
                    viewModel.distanceMeters.collect {
                        binding.tvDistance.text = GeoUtils.formatDistance(it)
                    }
                }
                launch {
                    viewModel.guidance.collect { binding.tvGuidance.text = it }
                }
                launch {
                    viewModel.navInstruction.collect { updateNavStatus() }
                }
                launch {
                    viewModel.poorGps.collect { updateNavStatus() }
                }
                launch {
                    viewModel.accuracy.collect { updateNavStatus() }
                }
                launch {
                    viewModel.arrived.collect { arrived ->
                        if (arrived && viewModel.riding.value) {
                            speak(getString(R.string.arrived_speak))
                        }
                    }
                }
                launch {
                    viewModel.remainSeconds.collect { updateNavSummary() }
                }
                launch {
                    viewModel.remainMeters.collect { updateNavSummary() }
                }
                launch {
                    viewModel.toast.collect {
                        Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show()
                    }
                }
                launch {
                    viewModel.riding.collect { riding ->
                        // 规划态主按钮：开始骑行；导航态另有结束按钮
                        binding.btnRide.visibility =
                            if (riding) View.GONE else View.VISIBLE
                    }
                }
                launch {
                    viewModel.trackPath.collect { drawTrack(it) }
                }
            }
        }
    }

    /** 在主地图与缩略图同时绘制全程路线 */
    private fun drawRoute(points: List<LatLng>) {
        routeLine?.remove()
        overviewRouteLine?.remove()
        if (points.size < 2) return

        val mainOptions = PolylineOptions()
            .addAll(points)
            .color(0xFF1976D2.toInt())
            .width(10f)
            .geodesic(true)
        routeLine = mainMap.addPolyline(mainOptions)
        addRouteArrows(points)

        val overviewOptions = PolylineOptions()
            .addAll(points)
            .color(0xFF1976D2.toInt())
            .width(6f)
            .geodesic(true)
        overviewRouteLine = overviewMap.addPolyline(overviewOptions)

        // 缩略图缩放到全程范围，保证整条路线可见
        binding.overviewMapView.post {
            val builder = LatLngBounds.Builder()
            points.forEach { builder.include(it) }
            try {
                overviewMap.moveCamera(
                    CameraUpdateFactory.newLatLngBounds(builder.build(), 24)
                )
            } catch (_: Exception) {
                // 地图尚未完成布局时忽略，下一次定位刷新会重试
            }
        }

        mainMap.animateCamera(
            CameraUpdateFactory.newLatLngZoom(points.first(), 15f)
        )
    }

    /** 沿路线铺白色流向箭头，接近主流导航的路线表现 */
    private fun addRouteArrows(points: List<LatLng>) {
        routeArrowMarkers.forEach { it.remove() }
        routeArrowMarkers.clear()
        val icon = BitmapDescriptorFactory.fromResource(R.drawable.ic_route_arrow)
        var accumulated = 0.0
        var previous: LatLng? = null
        for (point in points) {
            val prev = previous
            if (prev == null) {
                previous = point
                continue
            }
            accumulated += GeoUtils.distance(
                prev.latitude, prev.longitude, point.latitude, point.longitude
            )
            if (accumulated >= 90.0) {
                accumulated = 0.0
                routeArrowMarkers.add(
                    mainMap.addMarker(
                        MarkerOptions()
                            .position(point)
                            .icon(icon)
                            .anchor(0.5f, 0.5f)
                            .rotateAngle(bearingDegrees(prev, point))
                    )
                )
            }
            previous = point
        }
    }

    private fun bearingDegrees(a: LatLng, b: LatLng): Float {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLng = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)).toFloat() + 360f) % 360f
    }

    /** 当前位置的方向扇形：始终指向车头（屏幕上方） */
    private fun updateConeMarker(latLng: LatLng, bearing: Float) {
        val icon = BitmapDescriptorFactory.fromResource(R.drawable.ic_nav_cone)
        if (coneMarker == null) {
            coneMarker = mainMap.addMarker(
                MarkerOptions()
                    .position(latLng)
                    .icon(icon)
                    .anchor(0.5f, 0.9f)
                    .rotateAngle(bearing)
            )
        } else {
            coneMarker?.position = latLng
            coneMarker?.rotateAngle = bearing
        }
    }

    private fun clearNavigationMarkers() {
        coneMarker?.remove()
        coneMarker = null
        routeArrowMarkers.forEach { it.remove() }
        routeArrowMarkers.clear()
    }

    private fun speak(text: String) {
        if (!voiceEnabled || !ttsReady || text.isBlank()) return
        val now = System.currentTimeMillis()
        // 同一指令 8 秒内不重复播报，避免定位抖动导致一直念
        if (text == lastSpokenInstruction && now - lastSpeakAt < 8000L) return
        lastSpokenInstruction = text
        lastSpeakAt = now
        try {
            textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ridemap_nav")
        } catch (_: Exception) {
        }
    }

    /** 骑行结束：弹出本次统计卡，可进入回放 */
    private fun showRideSummary(summary: com.hello.ridemap.model.RideSummary) {
        val view = layoutInflater.inflate(R.layout.dialog_ride_summary, null)
        view.findViewById<android.widget.TextView>(R.id.tvTotalDistance).text =
            String.format(Locale.getDefault(), "%.2f", summary.distanceMeters / 1000.0)
        view.findViewById<android.widget.TextView>(R.id.tvTotalDuration).text =
            GeoUtils.formatDuration(summary.durationSeconds)
        view.findViewById<android.widget.TextView>(R.id.tvAvgSpeed).text =
            summary.avgSpeedKmh.toInt().toString()
        view.findViewById<android.widget.TextView>(R.id.tvMaxSpeed).text =
            summary.maxSpeedKmh.toInt().toString()
        val dialog = AlertDialog.Builder(requireContext())
            .setView(view)
            .setCancelable(false)
            .setNegativeButton(R.string.finish, null)
            .create()
        view.findViewById<android.widget.Button>(R.id.btnReplay).setOnClickListener {
            dialog.dismiss()
            openReplay(summary.recordId)
        }
        dialog.show()
    }

    /** 打开历史详情（回放轨迹） */
    private fun openReplay(recordId: Long) {
        parentFragmentManager.beginTransaction()
            .replace(R.id.container, RideDetailFragment.newInstance(recordId))
            .addToBackStack(null)
            .commit()
    }

    private fun showRouteSteps() {
        val steps = viewModel.route.value?.steps.orEmpty()
        if (steps.isEmpty()) {
            Toast.makeText(requireContext(), "暂无路线步骤", Toast.LENGTH_SHORT).show()
            return
        }
        val items = steps.mapIndexed { index, step ->
            "${index + 1}. ${step.instruction}（${step.lengthMeters.toInt()} 米）"
        }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.route_steps)
            .setItems(items, null)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun updateCurrentMarker(latLng: LatLng) {
        // 主地图当前位置由高德原生定位图层（蓝色方向箭头）显示，无需自定义 marker
        val icon = BitmapDescriptorFactory.fromResource(com.hello.ridemap.R.drawable.ic_nav_arrow)
        if (overviewMarker == null) {
            overviewMarker = overviewMap.addMarker(
                MarkerOptions().position(latLng).title("当前位置").icon(icon)
                    .anchor(0.5f, 0.5f)
            )
        } else {
            overviewMarker?.position = latLng
        }
    }

    /** 骑行中在主地图绘制已走过的轨迹（绿色） */
    private fun drawTrack(points: List<LatLng>) {
        trackLine?.remove()
        trackLine = null
        if (points.size < 2) return
        trackLine = mainMap.addPolyline(
            PolylineOptions()
                .addAll(points)
                .color(0xFF388E3C.toInt())
                .width(8f)
                .geodesic(true)
        )
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
        binding.overviewMapView.onResume()
        applyDisplaySettings()
    }

    override fun onPause() {
        super.onPause()
        binding.mapView.onPause()
        binding.overviewMapView.onPause()
    }

    override fun onDestroyView() {
        binding.mapView.onDestroy()
        binding.overviewMapView.onDestroy()
        _binding = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (_binding != null) {
            binding.mapView.onSaveInstanceState(outState)
            binding.overviewMapView.onSaveInstanceState(outState)
        }
    }
}
