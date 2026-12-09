package com.hello.ridemap.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.hello.ridemap.databinding.ItemHistoryBinding
import com.hello.ridemap.model.RideRecord
import com.hello.ridemap.util.GeoUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryAdapter(
    private val onClick: (RideRecord) -> Unit,
    private val onDelete: (RideRecord) -> Unit
) : ListAdapter<RideRecord, HistoryAdapter.VH>(Diff) {

    object Diff : DiffUtil.ItemCallback<RideRecord>() {
        override fun areItemsTheSame(a: RideRecord, b: RideRecord) = a.id == b.id
        override fun areContentsTheSame(a: RideRecord, b: RideRecord) = a == b
    }

    inner class VH(val binding: ItemHistoryBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        holder.binding.tvTitle.text = "前往 ${item.destination}"
        holder.binding.tvSummary.text = "${fmt.format(Date(item.startTime))} · " +
            "${GeoUtils.formatDistance(item.distanceMeters)} km · " +
            "${GeoUtils.formatDuration(item.durationMillis / 1000)} · " +
            "均速 ${item.avgSpeedKmh.toInt()} km/h"
        holder.itemView.setOnClickListener { onClick(item) }
        holder.binding.btnDelete.setOnClickListener { onDelete(item) }
    }
}
