package com.example.arianav.data

import com.example.arianav.util.ChosungMatcher
import com.example.arianav.util.GeoMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Free, key-less search sources:
 *  - Photon (Komoot) for fast Korean autocomplete and nearby fallback
 *  - Nominatim (OpenStreetMap) for Korean addresses
 *  - Overpass (OpenStreetMap) for actual nearby amenities
 * Public community endpoints are rate-limited; calls are debounced in the UI.
 */
class SearchRepository {

    private val localHubs = listOf(
        Place("서울역", "서울특별시 중구 한강대로 405", 37.5547, 126.9707, "hub", "local"),
        Place("강남역", "서울특별시 강남구 강남대로 396", 37.4979, 127.0276, "hub", "local"),
        Place("여의도역", "서울특별시 영등포구 여의도동", 37.5219, 126.9245, "hub", "local"),
        Place("판교역", "경기도 성남시 분당구 판교역로 160", 37.3948, 127.1112, "hub", "local"),
        Place("수원역", "경기도 수원시 팔달구 덕영대로 924", 37.2658, 126.9997, "hub", "local"),
        Place("인천국제공항", "인천광역시 중구 공항로 272", 37.4602, 126.4407, "hub", "local"),
        Place("부산역", "부산광역시 동구 중앙대로 206", 35.1152, 129.0420, "hub", "local"),
        Place("대전역", "대전광역시 동구 중앙로 215", 36.3326, 127.4340, "hub", "local"),
        Place("동대구역", "대구광역시 동구 동대구로 550", 35.8797, 128.6281, "hub", "local"),
        Place("광주송정역", "광주광역시 광산구 광주송정역로 10", 35.1376, 126.7913, "hub", "local"),
        Place("제주국제공항", "제주특별자치도 제주시 공항로 2", 33.5070, 126.4933, "hub", "local"),
        Place("서울시청", "서울특별시 중구 세종대로 110", 37.5665, 126.9780, "hub", "local"),
        Place("기흥동탄IC", "경부고속도로 기흥동탄나들목, 화성시", 37.21706, 127.09759, "hub", "local"),
        Place("기흥IC", "경부고속도로 기흥나들목, 용인시 기흥구", 37.22171, 127.10385, "hub", "local"),
        Place("동탄역", "경기도 화성시 동탄역로 151", 37.20036, 127.09558, "hub", "local"),
        Place("화성시청", "경기도 화성시 시청로 159", 37.19909, 126.83097, "hub", "local"),
        Place("화성시 기산동", "경기도 화성시 기산동", 37.22078, 127.04751, "hub", "local")
    )

    /** Local favorites, recent destinations and major hubs with initial-consonant matching. */
    fun localSuggestions(query: String, prefs: AppPreferences): List<Place> {
        val q = query.trim()
        val favorites = prefs.getFavorites().map { it.toPlace() }
        val recents = prefs.getRecents().mapNotNull { it.toPlace() }
        val pool = mutableListOf<Place>()
        pool.addAll(favorites)
        pool.addAll(recents)
        pool.addAll(localHubs)
        if (q.isEmpty()) return dedupe(pool.take(18))
        return dedupe(pool.filter { ChosungMatcher.matches(q, it.name) || ChosungMatcher.matches(q, it.address) }).take(15)
    }

    suspend fun searchPlaces(query: String, biasLat: Double? = null, biasLon: Double? = null): Result<List<Place>> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext Result.success(emptyList())
            val errors = mutableListOf<String>()
            var photon: List<Place> = emptyList()
            try {
                photon = searchPhoton(q, biasLat, biasLon)
            } catch (e: Exception) {
                errors.add("Photon ${e.message ?: e.javaClass.simpleName}")
            }
            // Photon이 0건이거나 적으면(또는 오류면) Nominatim 한국 주소 검색으로 자동 폴백
            var address: List<Place> = emptyList()
            if (photon.size < 4) {
                try {
                    address = searchNominatim(q)
                } catch (e: Exception) {
                    errors.add("Nominatim ${e.message ?: e.javaClass.simpleName}")
                }
            }
            val merged = dedupe(photon + address)
            if (merged.isNotEmpty()) {
                Result.success(merged.take(15))
            } else {
                val detail = if (errors.isEmpty()) "검색 결과가 없습니다." else
                    "온라인 검색 실패(${errors.joinToString(" · ")}). 내장 주요 거점·즐겨찾기·최근 검색으로 대신 찾아보세요."
                Result.failure(IllegalStateException(detail))
            }
        }

    private fun searchPhoton(query: String, biasLat: Double?, biasLon: Double?): List<Place> {
        val sb = StringBuilder("https://photon.komoot.io/api/?q=")
        sb.append(URLEncoder.encode(query, "UTF-8"))
        sb.append("&lang=default&limit=10&bbox=124.5,33.0,132.0,38.7")
        if (biasLat != null && biasLon != null) {
            sb.append("&lat=").append(biasLat).append("&lon=").append(biasLon)
        }
        val root = JSONObject(httpGet(sb.toString()))
        val features = root.optJSONArray("features") ?: JSONArray()
        val out = mutableListOf<Place>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val props = f.optJSONObject("properties") ?: JSONObject()
            val geom = f.optJSONObject("geometry") ?: continue
            val coords = geom.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue
            val lon = coords.optDouble(0)
            val lat = coords.optDouble(1)
            if (lat !in 32.0..39.5 || lon !in 124.0..133.0) continue
            val country = props.optString("countrycode")
            if (country.isNotEmpty() && country != "KR" && country != "kp") continue

            val street = buildString {
                append(props.optString("street"))
                val house = props.optString("housenumber")
                if (house.isNotBlank()) append(" ").append(house)
            }.trim()
            val name = props.optString("name").ifBlank { street }.ifBlank {
                props.optString("city").ifBlank { query }
            }
            val addressParts = listOf(
                props.optString("district"),
                props.optString("city"),
                props.optString("state"),
                props.optString("postcode")
            ).filter { it.isNotBlank() }
            val address = (listOf(street) + addressParts)
                .filter { it.isNotBlank() && it != name }
                .distinct()
                .joinToString(" ")
                .ifBlank { props.optString("country", "대한민국") }
            out.add(
                Place(
                    name = name,
                    address = address,
                    lat = lat,
                    lon = lon,
                    category = props.optString("osm_value").ifBlank { props.optString("osm_key") },
                    source = "photon"
                )
            )
        }
        return out
    }

    private fun searchNominatim(query: String): List<Place> {
        val url = "https://nominatim.openstreetmap.org/search?q=" +
            URLEncoder.encode(query, "UTF-8") +
            "&format=json&countrycodes=kr&accept-language=ko&addressdetails=1&limit=5"
        val arr = JSONArray(
            httpGet(
                url,
                userAgent = USER_AGENT
            )
        )
        val out = mutableListOf<Place>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lat = o.optString("lat").toDoubleOrNull() ?: continue
            val lon = o.optString("lon").toDoubleOrNull() ?: continue
            val display = o.optString("display_name")
            val name = o.optString("name").ifBlank { display.substringBefore(",").trim() }
            if (name.isBlank()) continue
            out.add(
                Place(
                    name = name,
                    address = display,
                    lat = lat,
                    lon = lon,
                    category = o.optString("type"),
                    source = "nominatim"
                )
            )
        }
        return out
    }

    /** Searches actual nearby amenities via Overpass, falling back to Photon. */
    suspend fun searchNearby(
        category: NearbyCategory,
        lat: Double,
        lon: Double
    ): Result<List<Place>> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Place>()
        try {
            results.addAll(overpassNearby(category, lat, lon))
        } catch (_: Exception) {
        }
        if (results.size < 2) {
            try {
                val fallback = searchPhoton(category.queryWord, lat, lon)
                fallback.forEach { p ->
                    if (results.none { it.name == p.name && GeoMath.haversine(it.lat, it.lon, p.lat, p.lon) < 30 }) {
                        results.add(p.copy(category = category.label, source = "photon-nearby"))
                    }
                }
            } catch (_: Exception) {
            }
        }
        if (results.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("주변 ${category.label} 검색 결과가 없습니다."))
        }
        val center = Pt(lat, lon)
        val sorted = dedupe(results.sortedBy { GeoMath.haversine(center, it.toPt()) }).take(25)
        Result.success(sorted)
    }

    private fun overpassNearby(category: NearbyCategory, lat: Double, lon: Double): List<Place> {
        val filter = "[\"amenity\"=\"${category.osmValue}\"]"
        val around = "(around:4000,$lat,$lon)"
        val q = "[out:json][timeout:20];(" +
            "node$filter$around;" +
            "way$filter$around;" +
            ");out center tags 35;"
        val body = "data=" + URLEncoder.encode(q, "UTF-8")
        val text = httpPost("https://overpass-api.de/api/interpreter", body)
        val root = JSONObject(text)
        val elements = root.optJSONArray("elements") ?: JSONArray()
        val out = mutableListOf<Place>()
        for (i in 0 until elements.length()) {
            val e = elements.optJSONObject(i) ?: continue
            val tags = e.optJSONObject("tags") ?: JSONObject()
            val name = tags.optString("name").ifBlank { tags.optString("name:ko") }
            if (name.isBlank()) continue
            var pLat = e.optDouble("lat", Double.NaN)
            var pLon = e.optDouble("lon", Double.NaN)
            if (pLat.isNaN() || pLon.isNaN()) {
                val center = e.optJSONObject("center") ?: continue
                pLat = center.optDouble("lat", Double.NaN)
                pLon = center.optDouble("lon", Double.NaN)
            }
            if (pLat.isNaN() || pLon.isNaN()) continue
            val road = buildString {
                append(tags.optString("addr:street"))
                val hn = tags.optString("addr:housenumber")
                if (hn.isNotBlank()) append(" ").append(hn)
            }.trim()
            val addr = listOf(
                tags.optString("addr:city"),
                tags.optString("addr:district"),
                road
            ).filter { it.isNotBlank() }.distinct().joinToString(" ").ifBlank { "주변 ${category.label}" }
            out.add(
                Place(
                    name = name,
                    address = addr,
                    lat = pLat,
                    lon = pLon,
                    category = category.label,
                    source = "overpass"
                )
            )
        }
        return out
    }

    suspend fun reverseGeocode(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        try {
            val url = "https://photon.komoot.io/reverse?lat=$lat&lon=$lon&lang=default"
            val root = JSONObject(httpGet(url))
            val features = root.optJSONArray("features") ?: return@withContext null
            val props = features.optJSONObject(0)?.optJSONObject("properties") ?: return@withContext null
            listOf(
                props.optString("name"),
                props.optString("street"),
                props.optString("district"),
                props.optString("city")
            ).filter { it.isNotBlank() }.distinct().joinToString(" ").ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    private fun dedupe(list: List<Place>): List<Place> {
        val out = mutableListOf<Place>()
        for (p in list) {
            val duplicate = out.any {
                (it.name == p.name && GeoMath.haversine(it.lat, it.lon, p.lat, p.lon) < 80.0) ||
                    (GeoMath.haversine(it.lat, it.lon, p.lat, p.lon) < 12.0)
            }
            if (!duplicate) out.add(p)
        }
        return out
    }

    private fun httpGet(urlString: String, userAgent: String = USER_AGENT): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "application/json")
        }
        return readResponse(conn)
    }

    private fun httpPost(urlString: String, formBody: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
        }
        conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
        return readResponse(conn)
    }

    private fun readResponse(conn: HttpURLConnection): String {
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use(BufferedReader::readText) ?: ""
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return text
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val USER_AGENT = "AriaNav/1.2 (Android)"
    }
}
