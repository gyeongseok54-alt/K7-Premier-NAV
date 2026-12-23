package com.example.arianav.data

import androidx.annotation.DrawableRes
import com.example.arianav.R

/** A latitude/longitude pair. Named Pt to keep JSON and map code compact. */
data class Pt(val lat: Double, val lon: Double)

data class Place(
    val name: String,
    val address: String,
    val lat: Double,
    val lon: Double,
    val category: String = "",
    val source: String = "",
    /** v1.2.3: 검색 결과 카드에 함께 표시할 실제 데이터(예: 오피넷 휘발유/경유 가격). 비어 있으면 숨김. */
    val extra: String = ""
) {
    fun toPt(): Pt = Pt(lat, lon)
    fun key(): String = "%.5f,%.5f".format(lat, lon)
}

data class SavedPlace(
    val name: String,
    val address: String,
    val lat: Double,
    val lon: Double
) {
    fun toPlace(): Place = Place(name, address, lat, lon)
    fun key(): String = "%.5f,%.5f".format(lat, lon)
}

data class RecentItem(
    val title: String,
    val address: String,
    val lat: Double?,
    val lon: Double?,
    val query: String,
    val timestamp: Long = System.currentTimeMillis()
) {
    fun hasLocation(): Boolean = lat != null && lon != null
    fun toPlace(): Place? {
        val la = lat ?: return null
        val lo = lon ?: return null
        return Place(title, address, la, lo, source = "recent")
    }
}

enum class NearbyCategory(
    val label: String,
    val queryWord: String,
    val osmValue: String,
    @DrawableRes val iconRes: Int
) {
    FUEL("주유소", "주유소", "fuel", R.drawable.ic_fuel),
    PARKING("주차장", "주차장", "parking", R.drawable.ic_parking),
    RESTAURANT("음식점", "음식점", "restaurant", R.drawable.ic_restaurant),
    CAFE("카페", "카페", "cafe", R.drawable.ic_cafe),
    CONVENIENCE("편의점", "편의점", "convenience", R.drawable.ic_store);

    companion object {
        fun fromQuery(query: String): NearbyCategory? =
            entries.firstOrNull { query.contains(it.queryWord) || query.contains(it.label) }
    }
}
