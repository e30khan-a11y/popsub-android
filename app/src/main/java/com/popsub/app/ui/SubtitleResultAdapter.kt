package com.popsub.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.popsub.app.R
import com.popsub.app.data.SubtitleResult

class SubtitleResultAdapter(
    private val onSelect: (SubtitleResult) -> Unit
) : RecyclerView.Adapter<SubtitleResultAdapter.ViewHolder>() {

    private val items = mutableListOf<SubtitleResult>()

    fun submitList(newItems: List<SubtitleResult>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_subtitle_result, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.title.text = item.title
        holder.release.text = item.releaseName
        val hiTag = if (item.hearingImpaired) " • SDH/HI" else ""
        val dlTag = if (item.downloadCount > 0) " • Downloads: ${item.downloadCount}" else " • Free"
        holder.meta.text = "Lang: ${item.language.uppercase()}$dlTag$hiTag"
        holder.itemView.setOnClickListener { onSelect(item) }
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.tvItemTitle)
        val release: TextView = view.findViewById(R.id.tvItemRelease)
        val meta: TextView = view.findViewById(R.id.tvItemMeta)
    }
}
