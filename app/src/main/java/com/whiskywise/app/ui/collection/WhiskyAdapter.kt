package com.whiskywise.app.ui.collection

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.whiskywise.app.databinding.ItemWhiskyBinding
import com.whiskywise.app.model.Whisky
import com.whiskywise.app.util.TokenStore
import com.whiskywise.app.util.formatScore
import com.whiskywise.app.util.loadWhiskyPhoto

class WhiskyAdapter(
    private val onClick: (Whisky) -> Unit,
) : ListAdapter<Whisky, WhiskyAdapter.VH>(DIFF) {

    // Read credentials once per adapter instance rather than on every bind call.
    // EncryptedSharedPreferences construction involves Keystore operations and
    // is too expensive to repeat for every visible list item.
    private var serverUrl: String = ""
    private var token: String = ""
    private var currencyCode: String = "EUR"

    fun setCredentials(serverUrl: String, token: String, currencyCode: String = "EUR") {
        this.serverUrl    = serverUrl
        this.token        = token
        this.currencyCode = currencyCode
    }

    inner class VH(private val b: ItemWhiskyBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(whisky: Whisky) {
            b.tvName.text = whisky.name
            val backups = whisky.backupCount ?: 0
            val level = whisky.remainingPercent ?: when (whisky.status) {
                "stashed" -> 100
                "finished" -> 0
                else -> null
            }
            val normalColor = androidx.core.content.ContextCompat.getColor(b.root.context, com.whiskywise.app.R.color.on_surface)
            val nameColor = when {
                whisky.wishlist -> normalColor
                backups > 0 -> android.graphics.Color.rgb(76, 175, 80)
                level != null && level < 15 -> android.graphics.Color.rgb(239, 83, 80)
                whisky.status == "open" && level != null && level > 50 -> android.graphics.Color.rgb(76, 175, 80)
                whisky.status == "open" && level != null && level in 15..50 -> android.graphics.Color.rgb(230, 185, 45)
                else -> normalColor
            }
            b.tvName.setTextColor(nameColor)
            val visibility = if (whisky.wishlist) android.view.View.GONE else android.view.View.VISIBLE
            b.tvStatus.visibility = visibility
            b.tvBackupCount.visibility = visibility
            b.tvScore.visibility = if (!whisky.wishlist && whisky.score != null) android.view.View.VISIBLE else android.view.View.GONE
            b.tvScore.text = whisky.score.formatScore(currencyCode)
            b.tvStatus.text = level?.let { "$it% remaining" } ?: "Level unknown"
            b.tvBackupCount.text = if (backups == 1) "1 backup" else "$backups backups"
            b.ivPhoto.loadWhiskyPhoto(b.root.context, whisky.photoFront, serverUrl, token, updatedAt = whisky.updatedAt)

            b.root.setOnClickListener { onClick(whisky) }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemWhiskyBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) =
        holder.bind(getItem(position))

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<Whisky>() {
            override fun areItemsTheSame(a: Whisky, b: Whisky) = a.id == b.id
            override fun areContentsTheSame(a: Whisky, b: Whisky) = a == b
        }
    }
}
