package com.hello.ridemap.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.hello.ridemap.databinding.ItemPoiBinding
import com.hello.ridemap.model.PoiPlace

class PoiAdapter(
    private val onClick: (PoiPlace) -> Unit
) : ListAdapter<PoiPlace, PoiAdapter.VH>(Diff) {

    object Diff : DiffUtil.ItemCallback<PoiPlace>() {
        override fun areItemsTheSame(a: PoiPlace, b: PoiPlace) =
            a.name == b.name && a.lat == b.lat && a.lng == b.lng

        override fun areContentsTheSame(a: PoiPlace, b: PoiPlace) = a == b
    }

    inner class VH(val binding: ItemPoiBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemPoiBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        holder.binding.tvName.text = item.name
        holder.binding.tvAddress.text = item.address
        holder.binding.tvDistance.text = if (item.distance > 0) "${item.distance} m" else ""
        holder.itemView.setOnClickListener { onClick(item) }
    }
}
