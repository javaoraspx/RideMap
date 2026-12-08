package com.hello.ridemap.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.PolylineOptions
import com.hello.ridemap.databinding.FragmentRideDetailBinding
import com.hello.ridemap.util.GeoUtils
import kotlinx.coroutines.launch

class RideDetailFragment : Fragment() {

    private var _binding: FragmentRideDetailBinding? = null
    private val binding get() = _binding!!
    private lateinit var viewModel: MainViewModel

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

        val recordId = arguments?.getLong(ARG_ID, -1L) ?: -1L
        viewLifecycleOwner.lifecycleScope.launch {
            val ride = viewModel.getRide(recordId)
            if (ride == null) {
                binding.tvSummary.text = "记录不存在"
                return@launch
            }
            val r = ride.record
            binding.tvTitle.text = "前往 ${r.destination}"
            binding.tvSummary.text =
                "里程 ${GeoUtils.formatDistance(r.distanceMeters)} km ｜ " +
                "时长 ${GeoUtils.formatDuration(r.durationMillis / 1000)}"

            val points = ride.points.map { LatLng(it.lat, it.lng) }
            if (points.size >= 2) {
                binding.mapView.map.addPolyline(
                    PolylineOptions()
                        .addAll(points)
                        .color(0xFF1976D2.toInt())
                        .width(10f)
                        .geodesic(true)
                )
                val builder = LatLngBounds.Builder()
                points.forEach { builder.include(it) }
                binding.mapView.post {
                    try {
                        binding.mapView.map.moveCamera(
                            CameraUpdateFactory.newLatLngBounds(builder.build(), 32)
                        )
                    } catch (_: Exception) {
                        binding.mapView.map.animateCamera(
                            CameraUpdateFactory.newLatLngZoom(points.first(), 14f)
                        )
                    }
                }
            } else if (points.size == 1) {
                binding.mapView.map.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(points.first(), 15f)
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        binding.mapView.onPause()
    }

    override fun onDestroyView() {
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
