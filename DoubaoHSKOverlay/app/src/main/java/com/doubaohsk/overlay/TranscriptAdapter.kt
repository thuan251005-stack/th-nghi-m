package com.doubaohsk.overlay

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class TranscriptAdapter(
    private val onSuggestReply: (TranscriptItem) -> Unit,
    private val onSaveWord: (TranscriptItem) -> Unit,
    private val onSaveError: (TranscriptItem) -> Unit
) : RecyclerView.Adapter<TranscriptAdapter.VH>() {

    private val items = mutableListOf<TranscriptItem>()
    var showPinyin: Boolean = true
    var showVi: Boolean = true
    var showHanzi: Boolean = true

    fun submitList(newItems: List<TranscriptItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun refreshVisibility() {
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_transcript_bubble, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tvPinyin.visibility = if (showPinyin) View.VISIBLE else View.GONE
        holder.tvPinyin.text = item.pinyin

        holder.tvHanzi.visibility = if (showHanzi) View.VISIBLE else View.GONE
        holder.tvHanzi.text = item.hanzi

        holder.tvVi.visibility = if (showVi) View.VISIBLE else View.GONE
        holder.tvVi.text = when {
            item.isTranslating -> "Đang dịch (Edge)..."
            item.vietnamese.isNotBlank() -> item.vietnamese
            else -> ""
        }

        holder.btnSuggestReply.setOnClickListener { onSuggestReply(item) }
        holder.btnSaveWord.setOnClickListener { onSaveWord(item) }
        holder.btnSaveError.setOnClickListener { onSaveError(item) }
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvPinyin: TextView = view.findViewById(R.id.tvPinyin)
        val tvHanzi: TextView = view.findViewById(R.id.tvHanzi)
        val tvVi: TextView = view.findViewById(R.id.tvVietnamese)
        val btnSuggestReply: TextView = view.findViewById(R.id.btnSuggestReply)
        val btnSaveWord: TextView = view.findViewById(R.id.btnSaveWord)
        val btnSaveError: TextView = view.findViewById(R.id.btnSaveError)
    }
}
