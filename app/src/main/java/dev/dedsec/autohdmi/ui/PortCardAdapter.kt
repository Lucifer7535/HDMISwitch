package dev.dedsec.autohdmi.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import dev.dedsec.autohdmi.data.PortChoice
import dev.dedsec.autohdmi.databinding.ItemPortBinding

/**
 * Large, D-pad focusable cards, one per HDMI port detected on the device.
 */
class PortCardAdapter(
    private val onClick: (PortChoice) -> Unit
) : RecyclerView.Adapter<PortCardAdapter.PortViewHolder>() {

    private var items: List<PortChoice> = emptyList()
    private var selectedInputId: String? = null
    private var selectedPortNumber: Int = -1

    fun submit(list: List<PortChoice>, inputId: String?, portNumber: Int) {
        items = list
        selectedInputId = inputId
        selectedPortNumber = portNumber
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PortViewHolder {
        val binding = ItemPortBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PortViewHolder(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: PortViewHolder, position: Int) {
        val item = items[position]
        val selected = if (selectedInputId != null) {
            item.inputId == selectedInputId
        } else {
            item.port.number == selectedPortNumber
        }

        holder.binding.portTitle.text = item.port.label
        holder.binding.portSubtitle.text = item.subtitle
        holder.binding.selectedBadge.visibility =
            if (selected) android.view.View.VISIBLE else android.view.View.INVISIBLE

        holder.binding.root.isSelected = selected
        holder.binding.root.setOnClickListener { onClick(item) }
        holder.binding.root.contentDescription = buildString {
            append(item.port.label)
            if (selected) append(", selected")
        }
    }

    class PortViewHolder(val binding: ItemPortBinding) : RecyclerView.ViewHolder(binding.root)
}
