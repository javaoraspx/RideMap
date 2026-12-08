package com.hello.ridemap.ui

import android.content.Intent
import android.location.Location
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
import com.hello.ridemap.util.AppPrefs
import com.hello.ridemap.util.GeoUtils
import kotlinx.coroutines.launch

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

    // 高德原生定位图层回调，用于把定位点喂给地图（含方向角）
    private var locationListener: LocationSource.OnLocationChangedListener? = null

    private val poiAdapter = PoiAdapter { place ->
        viewModel.selectDestination(place)
        binding.recyclerPoi.visibility = View.GONE
        binding.editSearch.setText(place.name)
        binding.editSearch.clearFocus()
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

    /** 应用显示设置：全程预览开关 */
    private fun applyDisplaySettings() {
        binding.overviewCard.visibility =
            if (AppPrefs.showOverview(requireContext())) View.VISIBLE else View.GONE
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
        }
        binding.btnSearch.setOnClickListener { doSearch() }
        binding.editSearch.setOnEditorActionListener { _, _, _ ->
            doSearch()
            true
        }

        binding.btnHistory.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.container, HistoryFragment())
                .addToBackStack(null)
                .commit()
        }

        binding.btnRide.setOnClickListener {
            if (viewModel.riding.value) {
                viewModel.stopRide()
                RideLocationService.stop(requireContext())
                // 结束骑行：恢复正北朝上
                mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_SHOW)
                mainMap.moveCamera(CameraUpdateFactory.changeBearing(0f))
            } else {
                viewModel.startRide()
                if (viewModel.riding.value) {
                    RideLocationService.start(requireContext())
                    // 开始骑行：车头朝上跟随
                    mainMap.setMyLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE)
                }
            }
        }

        // 罗盘按钮：地图归位正北
        binding.btnCompass.setOnClickListener {
            mainMap.moveCamera(CameraUpdateFactory.changeBearing(0f))
        }

        binding.btnLocate.setOnClickListener {
            viewModel.currentLatLng.value?.let {
                mainMap.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 16f))
            }
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(requireContext(), com.hello.ridemap.SettingsActivity::class.java))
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
