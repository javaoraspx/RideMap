package com.hello.ridemap.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import com.hello.ridemap.R
import com.hello.ridemap.databinding.FragmentRideBinding
import com.hello.ridemap.location.RideLocationService
import com.hello.ridemap.util.GeoUtils
import com.hello.ridemap.util.checkForUpdate
import com.hello.ridemap.util.downloadApk
import com.hello.ridemap.util.isNewerVersion
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RideFragment : Fragment() {

    private var _binding: FragmentRideBinding? = null
    private val binding get() = _binding!!

    private lateinit var viewModel: MainViewModel
    private lateinit var mainMap: AMap
    private lateinit var overviewMap: AMap

    private var routeLine: Polyline? = null
    private var trackLine: Polyline? = null
    private var overviewRouteLine: Polyline? = null
    private var mainMarker: Marker? = null
    private var overviewMarker: Marker? = null
    private var oneShotLocationClient: AMapLocationClient? = null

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
                    viewModel.setCurrentLocation(here, loc.city ?: "")
                    client.stopLocation()
                }
            })
            client.setLocationOption(AMapLocationClientOption().apply {
                locationMode = AMapLocationClientOption.AMapLocationMode.Hight_Accuracy
                isOnceLocation = true
                isNeedAddress = true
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
            isZoomControlsEnabled = true
            isCompassEnabled = true
            isMyLocationButtonEnabled = false
        }
        // 缩略图：轻量、不可交互，只显示全程路线
        overviewMap.uiSettings.apply {
            isZoomControlsEnabled = false
            isScrollGesturesEnabled = false
            isZoomGesturesEnabled = false
            isRotateGesturesEnabled = false
            isTiltGesturesEnabled = false
        }
        mainMap.moveCamera(CameraUpdateFactory.zoomTo(15f))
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
            } else {
                viewModel.startRide()
                if (viewModel.riding.value) RideLocationService.start(requireContext())
            }
        }

        binding.btnLocate.setOnClickListener {
            viewModel.currentLatLng.value?.let {
                mainMap.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 16f))
            }
        }

        binding.btnCheckUpdate.setOnClickListener { checkUpdate() }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(requireContext(), com.hello.ridemap.SettingsActivity::class.java))
        }
    }

    private fun checkUpdate() {
        binding.btnCheckUpdate.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val update = checkForUpdate()
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                binding.btnCheckUpdate.isEnabled = true
                if (update == null) {
                    Toast.makeText(requireContext(), R.string.update_check_failed, Toast.LENGTH_SHORT).show()
                    return@withContext
                }
                val currentVersion = try {
                    @Suppress("DEPRECATION")
                    requireContext().packageManager.getPackageInfo(requireContext().packageName, 0).versionName ?: "1.0.0"
                } catch (_: Exception) {
                    "1.0.0"
                }
                if (isNewerVersion(update.versionName, currentVersion)) {
                    androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle(getString(R.string.update_available, update.tag))
                        .setMessage(update.notes.ifBlank { "发现新版本，是否下载安装？" })
                        .setPositiveButton(R.string.update_confirm) { _, _ ->
                            ensureInstallPermission()
                            downloadApk(requireContext(), update)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                } else {
                    Toast.makeText(requireContext(), R.string.update_latest, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** Android 8+ 需要授予安装未知来源应用权限 */
    private fun ensureInstallPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !requireContext().packageManager.canRequestPackageInstalls()) {
            Toast.makeText(requireContext(), R.string.need_install_permission, Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${requireContext().packageName}")))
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
        val icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)
        if (mainMarker == null) {
            mainMarker = mainMap.addMarker(
                MarkerOptions().position(latLng).title("当前位置").icon(icon)
            )
        } else {
            mainMarker?.position = latLng
        }
        if (overviewMarker == null) {
            overviewMarker = overviewMap.addMarker(
                MarkerOptions().position(latLng).title("当前位置").icon(icon)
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
