package com.hello.ridemap.ui

import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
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
import java.text.SimpleDateFormat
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

    // true = 正北朝上（不跟随车头）；false = 车头朝上跟随
    private var northUp = false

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
        observeState()
        locateOnce()
        applyDisplaySettings()
    }

    /** 应用显示设置：全程预览开关（骑行导航时强制隐藏） */
    private fun applyDisplaySettings() {
        val riding = ::viewModel.isInitialized && viewModel.riding.value
        binding.overviewCard.visibility =
            if (!riding && AppPrefs.showOverview(requireContext())) View.VISIBLE else View.GONE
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
        super.onDestroy()
    }

    private fun setupMaps() {
        mainMap.uiSettings.apply {
            isZoomControlsEnabled = false
            isCompassEnabled = true
            isMyLocationButtonEnabled = false
        }
        // 原生定位图层：蓝色箭头 + 车头朝上（LOCATION_TYPE_LOCATION_ROTATE）
        mainMap.setLocationSource(this)
        mainMap.setMyLocationStyle(
            MyLocationStyle().apply {
                myLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE)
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
        binding.btnStopRide.setOnClickListener { stopNavigation() }

        // 罗盘：车头朝上 / 正北朝上 互相切换
        binding.btnCompass.setOnClickListener { toggleCompass() }

        binding.btnLocate.setOnClickListener {
            viewModel.currentLatLng.value?.let {
                mainMap.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 16f))
            }
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(requireContext(), com.hello.ridemap.SettingsActivity::class.java))
        }
    }

    /** 开始导航：收起键盘、隐藏规划态 UI、切到车头朝上并放大地图 */
    private fun startNavigation() {
        hideKeyboard()
        viewModel.startRide()
        if (!viewModel.riding.value) return
        RideLocationService.start(requireContext())
        northUp = false
        mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE)
        binding.btnCompass.rotation = 0f
        viewModel.currentLatLng.value?.let {
            mainMap.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 17f))
        }
        setNavigationUi(true)
        viewModel.navInstruction.value?.let { renderInstruction(it) }
    }

    /** 结束导航：恢复规划态 UI 与正北朝上 */
    private fun stopNavigation() {
        viewModel.stopRide()
        viewModel.resetGuidance()
        RideLocationService.stop(requireContext())
        mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_SHOW)
        mainMap.moveCamera(CameraUpdateFactory.changeBearing(0f))
        northUp = false
        setNavigationUi(false)
    }

    /** 规划态 / 导航态界面切换 */
    private fun setNavigationUi(active: Boolean) {
        binding.searchCard.visibility = if (active) View.GONE else View.VISIBLE
        binding.planBottomBar.visibility = if (active) View.GONE else View.VISIBLE
        binding.dataCard.visibility = if (active) View.GONE else View.VISIBLE
        binding.navHeaderCard.visibility = if (active) View.VISIBLE else View.GONE
        binding.navBottomCard.visibility = if (active) View.VISIBLE else View.GONE
        binding.btnCompass.visibility = if (active) View.VISIBLE else View.GONE
        binding.recyclerPoi.visibility =
            if (active || viewModel.poiList.value.isEmpty()) View.GONE else View.VISIBLE
        binding.overviewCard.visibility =
            if (!active && AppPrefs.showOverview(requireContext())) View.VISIBLE else View.GONE
    }

    /** 罗盘点击：正北朝上 <-> 车头朝上 */
    private fun toggleCompass() {
        northUp = !northUp
        if (northUp) {
            mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_SHOW)
            mainMap.moveCamera(CameraUpdateFactory.changeBearing(0f))
            binding.btnCompass.rotation = 0f
            Toast.makeText(requireContext(), R.string.north_up, Toast.LENGTH_SHORT).show()
        } else {
            mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE)
            binding.btnCompass.rotation = -viewModel.bearing.value
            Toast.makeText(requireContext(), R.string.follow_heading, Toast.LENGTH_SHORT).show()
        }
    }

    /** 渲染顶部转向卡 */
    private fun renderInstruction(info: com.hello.ridemap.model.NavInstruction) {
        val kilometers = info.distanceMeters >= 1000
        binding.tvManeuverDistance.text = if (kilometers) {
            String.format(Locale.getDefault(), "%.1f", info.distanceMeters / 1000f)
        } else {
            info.distanceMeters.toString()
        }
        binding.tvManeuverUnit.text =
            if (kilometers) getString(R.string.km) else getString(R.string.meter)
        binding.tvManeuverAction.text = info.actionText
        binding.tvNextManeuver.text = info.nextText
        binding.ivManeuver.setImageResource(
            when (info.maneuver) {
                Maneuver.TURN_LEFT -> R.drawable.ic_turn_left
                Maneuver.TURN_RIGHT -> R.drawable.ic_turn_right
                Maneuver.UTURN -> R.drawable.ic_uturn
                Maneuver.ARRIVE -> R.drawable.ic_arrive
                Maneuver.STRAIGHT, Maneuver.DEPART -> R.drawable.ic_nav_arrow
            }
        )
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
                        if (info == null) return@collect
                        drawRoute(info.points)
                    }
                }
                launch {
                    viewModel.currentLatLng.collect { latLng ->
                        if (latLng == null) return@collect
                        updateCurrentMarker(latLng)
                        feedMyLocation(latLng.latitude, latLng.longitude, viewModel.bearing.value)
                    }
                }
                launch {
                    viewModel.bearing.collect { bearing ->
                        val latLng = viewModel.currentLatLng.value ?: return@collect
                        feedMyLocation(latLng.latitude, latLng.longitude, bearing)
                        if (!northUp) binding.btnCompass.rotation = -bearing
                    }
                }
                launch {
                    viewModel.speed.collect {
                        binding.tvSpeed.text = GeoUtils.formatSpeed(it)
                    }
                }
                launch {
                    viewModel.durationSeconds.collect {
                        binding.tvDuration.text = GeoUtils.formatDuration(it)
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
                    viewModel.navInstruction.collect { info ->
                        if (info != null) renderInstruction(info)
                    }
                }
                launch {
                    viewModel.remainSeconds.collect { sec ->
                        binding.tvRemainTime.text = formatRemain(sec)
                        binding.tvEta.text = SimpleDateFormat("HH:mm", Locale.getDefault())
                            .format(java.util.Date(System.currentTimeMillis() + sec * 1000))
                    }
                }
                launch {
                    viewModel.remainMeters.collect { meters ->
                        binding.tvRemainDistance.text = if (meters >= 1000) {
                            String.format(Locale.getDefault(), "%.1f km", meters / 1000.0)
                        } else {
                            "${meters.toInt()} m"
                        }
                    }
                }
                launch {
                    viewModel.toast.collect {
                        Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show()
                    }
                }
                launch {
                    viewModel.riding.collect { riding ->
                        binding.btnRide.setImageResource(
                            if (riding) com.hello.ridemap.R.drawable.ic_stop
                            else com.hello.ridemap.R.drawable.ic_play
                        )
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
