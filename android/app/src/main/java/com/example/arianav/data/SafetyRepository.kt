package com.example.arianav.data

import com.example.arianav.util.GeoMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

enum class SafetyType { CAMERA, SCHOOL_ZONE }

data class SafetyPoint(
    val lat: Double,
    val lon: Double,
    val type: SafetyType,
    val name: String
) {
    fun key(): String = "%.5f,%.5f".format(lat, lon)
    fun toPt(): Pt = Pt(lat, lon)
}

/**
 * 과속 단속 카메라·어린이 보호구역(학교) 안내 지점.
 *
 * 출처: OpenStreetMap 공개 데이터를 Overpass API로 조회합니다.
 *   - 과속 단속 카메라: node["highway"="speed_camera"]
 *   - 어린이 보호구역/학교: node/way["amenity"="school"], ["school"="yes"], way["zone:school"="yes"]
 * OSM은 사용자 기여 지도이므로 실제 단속 카메라·어린이 보호구역과 다를 수 있고, 실시간 단속 정보가
 * 아닙니다. 앱은 이 점을 설정 화면과 주행 안내에 함께 표시합니다.
 */
class SafetyRepository {

    suspend fun fetchAlongRoute(routePoints: List<Pt>): Result<List<SafetyPoint>> =
        withContext(Dispatchers.IO) {
            if (routePoints.isEmpty()) return@withContext Result.success(emptyList())
            val minLat = routePoints.minOf { it.lat } - PAD_DEG
            val maxLat = routePoints.maxOf { it.lat } + PAD_DEG
            val minLon = routePoints.minOf { it.lon } - PAD_DEG
            val maxLon = routePoints.maxOf { it.lon } + PAD_DEG
            val bbox = "%.5f,%.5f,%.5f,%.5f".format(minLat, minLon, maxLat, maxLon)
            val query = buildString {
                append("[out:json][timeout:20];(")
                append("node[\"highway\"=\"speed_camera\"]($bbox);")
                append("node[\"amenity\"=\"school\"]($bbox);")
                append("way[\"amenity\"=\"school\"]($bbox);")
                append("node[\"school\"=\"yes\"]($bbox);")
                append("way[\"school\"=\"yes\"]($bbox);")
                append("way[\"zone:school\"=\"yes\"]($bbox);")
                append("node[\"zone:traffic\"=\"school\"]($bbox);")
                append(");out center tags 150;")
            }
            val body = "data=" + URLEncoder.encode(query, "UTF-8")
            var lastError: String? = null
            for (endpoint in ENDPOINTS) {
                try {
                    val text = httpPost(endpoint, body)
                    val parsed = parse(text).filter { nearRoute(it, routePoints) }
                    return@withContext Result.success(parsed)
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                }
            }
            Result.failure(IllegalStateException("주변 안전 지점 조회 실패: ${lastError ?: "네트워크 오류"}"))
        }

    /**
     * 현재 위치 주변(약 45m) 도로의 OSM maxspeed 를 조회합니다. 없으면 null.
     * 표지에 임의의 숫자를 표시하지 않기 위해, 실제 OSM maxspeed 를 찾은 경우에만 값을 돌려줍니다.
     */
    suspend fun fetchSpeedLimitNear(lat: Double, lon: Double): Int? = withContext(Dispatchers.IO) {
        val query = "[out:json][timeout:10];" +
            "way(around:45,$lat,$lon)" +
            "[\"highway\"~\"motorway|trunk|primary|secondary|tertiary|residential|unclassified|living_street|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link\"]" +
            "[\"maxspeed\"];out tags geom 8;"
        val body = "data=" + URLEncoder.encode(query, "UTF-8")
        for (endpoint in ENDPOINTS) {
            try {
                val root = JSONObject(httpPost(endpoint, body))
                val elements = root.optJSONArray("elements") ?: continue
                var bestLimit: Int? = null
                var bestDist = Double.MAX_VALUE
                val here = Pt(lat, lon)
                for (i in 0 until elements.length()) {
                    val e = elements.optJSONObject(i) ?: continue
                    val limit = parseMaxspeed(e.optJSONObject("tags")?.optString("maxspeed").orEmpty()) ?: continue
                    val geom = e.optJSONArray("geometry") ?: continue
                    val pts = mutableListOf<Pt>()
                    for (j in 0 until geom.length()) {
                        val g = geom.optJSONObject(j) ?: continue
                        pts.add(Pt(g.optDouble("lat", Double.NaN), g.optDouble("lon", Double.NaN)))
                    }
                    pts.removeAll { it.lat.isNaN() || it.lon.isNaN() }
                    if (pts.isEmpty()) continue
                    val d = GeoMath.projectToPolyline(here, pts)?.distanceMeters ?: continue
                    if (d <= 45.0 && d < bestDist) {
                        bestDist = d
                        bestLimit = limit
                    }
                }
                return@withContext bestLimit
            } catch (_: Exception) {
            }
        }
        null
    }

    private fun parseMaxspeed(raw: String): Int? {
        val text = raw.trim().lowercase()
        if (text.isEmpty()) return null
        val num = Regex("(\\d+(?:\\.\\d+)?)").find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return null
        val kmh = if (text.contains("mph")) num * 1.609344 else num
        val rounded = kmh.roundToInt()
        return if (rounded in 5..200) rounded else null
    }

    private fun parse(text: String): List<SafetyPoint> {
        val root = JSONObject(text)
        val elements = root.optJSONArray("elements") ?: JSONArray()
        val out = mutableListOf<SafetyPoint>()
        for (i in 0 until elements.length()) {
            val e = elements.optJSONObject(i) ?: continue
            val tags = e.optJSONObject("tags") ?: JSONObject()
            val isCamera = tags.optString("highway") == "speed_camera"
            var lat = e.optDouble("lat", Double.NaN)
            var lon = e.optDouble("lon", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) {
                val center = e.optJSONObject("center") ?: continue
                lat = center.optDouble("lat", Double.NaN)
                lon = center.optDouble("lon", Double.NaN)
            }
            if (lat.isNaN() || lon.isNaN()) continue
            val name = tags.optString("name:ko").ifBlank { tags.optString("name") }
            val point = SafetyPoint(
                lat = lat,
                lon = lon,
                type = if (isCamera) SafetyType.CAMERA else SafetyType.SCHOOL_ZONE,
                name = name.ifBlank { if (isCamera) "과속 단속 카메라" else "어린이 보호구역" }
            )
            if (out.none { it.type == point.type && GeoMath.haversine(it.lat, it.lon, lat, lon) < 15.0 }) {
                out.add(point)
            }
        }
        return out
    }

    /** 경로 폴리라인에서 1.5km 이내의 지점만 남깁니다(먼 지역 노이즈 제거). */
    private fun nearRoute(point: SafetyPoint, routePoints: List<Pt>): Boolean {
        var i = 0
        while (i < routePoints.size) {
            val r = routePoints[i]
            if (GeoMath.haversine(r.lat, r.lon, point.lat, point.lon) < 1500.0) return true
            i += 3
        }
        return false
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
        try {
            conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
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
        private const val USER_AGENT = "AriaNav/1.2 (Android)"
        private const val PAD_DEG = 0.006
        private val ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter"
        )
    }
}
