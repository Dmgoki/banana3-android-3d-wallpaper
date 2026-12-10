package com.astrae.parallax3d.launcher

import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.astrae.parallax3d.R

data class AppEntry(
    val label: String,
    val packageName: String,
    val activityName: String,
    val icon: Drawable
)

class AppDrawerAdapter(
    private val onAppClick: (AppEntry) -> Unit
) : RecyclerView.Adapter<AppDrawerAdapter.VH>() {

    private var allItems: List<AppEntry> = emptyList()
    private var visibleItems: List<AppEntry> = emptyList()

    fun submitList(items: List<AppEntry>) {
        allItems = items
        visibleItems = items
        notifyDataSetChanged()
    }

    fun filter(query: String) {
        val q = query.trim().lowercase()
        visibleItems = if (q.isEmpty()) {
            allItems
        } else {
            allItems.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_app_drawer, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = visibleItems[position]
        holder.icon.setImageDrawable(item.icon)
        holder.label.text = item.label
        holder.itemView.setOnClickListener { onAppClick(item) }
    }

    override fun getItemCount(): Int = visibleItems.size

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.appIcon)
        val label: TextView = view.findViewById(R.id.appLabel)
    }
}
