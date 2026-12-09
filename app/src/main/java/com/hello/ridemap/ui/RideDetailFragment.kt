package com.hello.ridemap.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import com.hello.ridemap.R
import com.hello.ridemap.databinding.FragmentRideDetailBinding
import com.hello.ridemap.model.TrackPoint
import com.hello.ridemap.util.GeoUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class RideDetailFragment : Fragment() {

    private var _binding: FragmentRideDetailBinding? = null
    private val binding get() = _binding!!
    private lateinit var viewModel: MainViewModel

    private var points: List<TrackPoint> = emptyList()
    private var fullLine: Polyline? = null
    private var progressLine: Polyline? = null
    private var carMarker: Marker? = null

    private var replayJob: Job? = null
    private var playing = false
    private var speedFactor = 1f
    private var progress = 0f  // 0..1

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentRideDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(requireActivity())[MainViewModel::class.java]
        binding.mapView.onCreate(savedInstanceState)

        binding.btnBack.setOnClickListener { parentFragmentManager.popBackStack() }
        binding.btnReplayToggle.setOnClickListener { toggleReplay() }
        binding.tvReplaySpeed.setOnClickListener { cycleSpeed() }
        binding.seekReplay.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                progress = p / 1000f
                renderAt(progress)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val recordId = arguments?.getLong(ARG_ID, -1L) ?: -1L
        viewLifecycleOwner.lifecycleScope.launch {
            val ride = viewModel.getRide(recordId)
            if (ride == null) {
                binding.tvSummary.text = "记录不存在"
                return@launch
            }
            val r = ride.record
            points = ride.points
            binding.tvTitle.text = "前往 ${r.destination}"
            binding.tvSummary.text =
                "${GeoUtils.formatDistance(r.distanceMeters)} km · " +
                "${GeoUtils.formatDuration(r.durationMillis / 1000)} · " +
                "均速 ${r.avgSpeedKmh.toInt()} · 最高 ${r.maxSpeedKmh.toInt()} km/h"

            val latlngs = points.map { LatLng(it.lat, it.lng) }
            if (latlngs.size >= 2) {
                fullLine = binding.mapView.map.addPolyline(
                    PolylineOptions()
                        .addAll(latlngs)
                        .color(0x66FFFFFF.toInt())
                        .width(8f)
                        .geodesic(true)
                )
                val builder = LatLngBounds.Builder()
                latlngs.forEach { builder.include(it) }
                binding.mapView.post {
                    try {
                        binding.mapView.map.moveCamera(
                            CameraUpdateFactory.newLatLngBounds(builder.build(), 48)
                        )
                    } catch (_: Exception) {
                        binding.mapView.map.animateCamera(
                            CameraUpdateFactory.newLatLngZoom(latlngs.first(), 14f)
                        )
                    }
                }
            } else if (latlngs.size == 1) {
                binding.mapView.map.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(latlngs.first(), 15f)
                )
            }
            renderAt(0f)
        }
    }

    /** 按进度 0..1 渲染：车标位置、已走过轨迹、相机跟随、信息 */
    private fun renderAt(p: Float) {
        if (points.isEmpty()) return
        val exact = p * (points.size - 1)
        val index = exact.toInt().coerceIn(0, points.size - 1)
        val frac = exact - index
        val cur = points[index]
        val next = points.getOrNull(index + 1) ?: cur
        val lat = cur.lat + (next.lat - cur.lat) * frac
        val lng = cur.lng + (next.lng - cur.lng) * frac

        if (carMarker == null) {
            carMarker = binding.mapView.map.addMarker(
                MarkerOptions()
                    .position(LatLng(lat, lng))
                    .icon(BitmapDescriptorFactory.fromResource(R.drawable.ic_nav_arrow))
                    .anchor(0.5f, 0.5f)
                    .rotateAngle(bearingDegrees(cur, next))
            )
        } else {
            carMarker?.position = LatLng(lat, lng)
            carMarker?.rotateAngle = bearingDegrees(cur, next)
        }

        progressLine?.remove()
        if (index >= 1) {
            val walked = points.subList(0, index + 1).map { LatLng(it.lat, it.lng) }
            if (walked.size >= 2) {
                progressLine = binding.mapView.map.addPolyline(
                    PolylineOptions()
                        .addAll(walked)
                        .color(0xFF1976D2.toInt())
                        .width(10f)
                        .geodesic(true)
                )
            }
        }

        binding.seekReplay.progress = (p * 1000).toInt()
        val elapsed = ((points.lastOrNull()?.time ?: 0L) - (points.firstOrNull()?.time ?: 0L))
        binding.tvReplayInfo.text =
            "速度 ${cur.speed.toInt()} km/h  ·  " +
            "已回放 ${GeoUtils.formatDuration((elapsed * p / 1000).toLong())}"
    }

    /** 播放/暂停：每 50ms 推进，总时长按真实时间 / 倍速 */
    private fun toggleReplay() {
        if (points.size < 2) return
        if (playing) {
            playing = false
            replayJob?.cancel()
            replayJob = null
            binding.btnReplayToggle.setImageResource(R.drawable.ic_play)
            return
        }
        playing = true
        binding.btnReplayToggle.setImageResource(R.drawable.ic_pause)
        val durationMs = ((points.last().time - points.first().time)).coerceAtLeast(1000L)
        replayJob = viewLifecycleOwner.lifecycleScope.launch {
            val stepMs = 50L
            val increment = (stepMs.toFloat() * speedFactor) / durationMs
            while (playing && progress < 1f) {
                delay(stepMs)
                progress = (progress + increment).coerceAtMost(1f)
                renderAt(progress)
                if (progress >= 1f) {
                    playing = false
                    binding.btnReplayToggle.setImageResource(R.drawable.ic_play)
                }
            }
        }
    }

    private fun cycleSpeed() {
        speedFactor = when (speedFactor) {
            1f -> 2f
            2f -> 4f
            else -> 1f
        }
        binding.tvReplaySpeed.text = "${speedFactor}x"
    }

    private fun bearingDegrees(a: TrackPoint, b: TrackPoint): Float {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)).toFloat() + 360f) % 360f
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        binding.mapView.onPause()
        playing = false
        replayJob?.cancel()
        replayJob = null
    }

    override fun onDestroyView() {
        playing = false
        replayJob?.cancel()
        replayJob = null
        binding.mapView.onDestroy()
        _binding = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (_binding != null) binding.mapView.onSaveInstanceState(outState)
    }

    companion object {
        private const val ARG_ID = "record_id"

        fun newInstance(id: Long): RideDetailFragment = RideDetailFragment().apply {
            arguments = Bundle().apply { putLong(ARG_ID, id) }
        }
    }
}
