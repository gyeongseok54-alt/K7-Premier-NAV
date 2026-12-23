package com.example.arianav.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.annotation.DrawableRes
import androidx.recyclerview.widget.RecyclerView
import com.example.arianav.R
import com.example.arianav.data.Place
import com.example.arianav.data.Pt
import com.example.arianav.databinding.ItemSearchResultBinding
import com.example.arianav.util.GeoMath

class SearchAdapter(
    private val centerProvider: () -> Pt?,
    private val iconProvider: (Place) -> Int = { defaultIcon(it) },
    private val favoriteChecker: (Place) -> Boolean,
    private val onClick: (Place) -> Unit,
    private val onFavoriteClick: (Place) -> Unit
) : RecyclerView.Adapter<SearchAdapter.VH>() {

    private val items = mutableListOf<Place>()

    fun submit(list: List<Place>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun remove(place: Place) {
        val index = items.indexOfFirst { it.key() == place.key() }
        if (index >= 0) {
            items.removeAt(index)
            notifyItemRemoved(index)
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemSearchResultBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    inner class VH(private val b: ItemSearchResultBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(place: Place) {
            b.resultName.text = place.name
            b.resultAddress.text = place.address.ifBlank { "주소 정보 없음" }
            if (place.extra.isNotBlank()) {
                b.resultExtra.text = place.extra
                b.resultExtra.visibility = android.view.View.VISIBLE
            } else {
                b.resultExtra.visibility = android.view.View.GONE
            }
            b.resultIcon.setImageResource(iconProvider(place))
            val center = centerProvider()
            if (center != null) {
                val dist = GeoMath.haversine(center, place.toPt())
                b.resultDistance.text = GeoMath.formatDistance(dist)
                b.resultDistance.visibility = android.view.View.VISIBLE
            } else {
                b.resultDistance.visibility = android.view.View.GONE
            }
            b.btnFavorite.setImageResource(
                if (favoriteChecker(place)) R.drawable.ic_star else R.drawable.ic_star_outline
            )
            b.root.setOnClickListener { onClick(place) }
            b.btnFavorite.setOnClickListener { onFavoriteClick(place) }
        }
    }

    companion object {
        @DrawableRes
        fun defaultIcon(place: Place): Int = when {
            place.category == "주유소" || place.category == "fuel" -> R.drawable.ic_fuel
            place.category == "주차장" || place.category == "parking" -> R.drawable.ic_parking
            place.category == "음식점" || place.category == "restaurant" -> R.drawable.ic_restaurant
            place.category == "카페" || place.category == "cafe" -> R.drawable.ic_cafe
            place.category == "편의점" || place.category == "convenience" || place.category == "store" -> R.drawable.ic_store
            place.source == "recent" -> R.drawable.ic_history
            place.source == "favorite" -> R.drawable.ic_star
            place.category == "hub" -> R.drawable.ic_navigation
            else -> R.drawable.ic_arrive
        }
    }
}
