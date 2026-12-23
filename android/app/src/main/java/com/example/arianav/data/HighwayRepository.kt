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
import java.util.Locale

/** v1.2.3: 고속도로 모드 타임라인 항목 종류. */
enum class HighwayType { IC, JC, SERVICE }

data class HighwayItem(
    val name: String,
    val type: HighwayType,
    val lat: Double,
    val lon: Double,
    /** 경로 출발점 기준 거리(미터) */
    val alongMeters: Double,
    /** 타임라인에 함께 표시할 도로/메모 */
    val hint: String = ""
)

/**
 * 경로 주변의 실제 OSM 고속도로 IC/JC 와 휴게소.
 *  - node["highway"="motorway_junction"] → IC 또는 JC (이름에 JC/분기 포함 시 JC)
 *  - node/way["highway"="services"] → 휴게소
 * Overpass 공개 미러를 순서대로 시도하고, 모두 실패하면 경로 OSRM 스텝의
 * 고속도로 진입/진출 지점으로 안전하게 대체 생성합니다.
 */
class HighwayRepository {

    suspend fun fetchAlongRoute(route: RouteOption): Result<List<HighwayItem>> =
        withContext(Dispatchers.IO) {
            val pts = route.points
            if (pts.size < 2) return@withContext Result.failure(IllegalStateException("경로가 없습니다."))
            val minLat = pts.minOf { it.lat } - PAD_DEG
            val maxLat = pts.maxOf { it.lat } + PAD_DEG
            val minLon = pts.minOf { it.lon } - PAD_DEG
            val maxLon = pts.maxOf { it.lon } + PAD_DEG
            val bbox = String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", minLat, minLon, maxLat, maxLon)
            val query = buildString {
                append("[out:json][timeout:22];(")
                append("node[\"highway\"=\"motorway_junction\"]($bbox);")
                append("node[\"highway\"=\"services\"]($bbox);")
                append("way[\"highway\"=\"services\"]($bbox);")
                append(");out center tags 180;")
            }
            val body = "data=" + URLEncoder.encode(query, "UTF-8")
            var lastError: String? = null
            for (endpoint in ENDPOINTS) {
                try {
                    val text = httpPost(endpoint, body)
                    val parsed = parse(text, route)
                    if (parsed.isNotEmpty()) {
                        return@withContext Result.success(parsed)
                    }
                    lastError = "주변 IC/휴게소 없음"
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                }
            }
            val fallback = fallbackFromSteps(route)
            if (fallback.isNotEmpty()) {
                return@withContext Result.success(fallback)
            }
            Result.failure(IllegalStateException("고속도로 안내 정보를 불러오지 못했습니다: ${lastError ?: "네트워크 오류"}"))
        }

    private fun parse(text: String, route: RouteOption): List<HighwayItem> {
        val root = JSONObject(text)
        val elements = root.optJSONArray("elements") ?: JSONArray()
        val total = route.cumulative.lastOrNull() ?: route.distanceMeters
        val out = mutableListOf<HighwayItem>()
        for (i in 0 until elements.length()) {
            val e = elements.optJSONObject(i) ?: continue
            val tags = e.optJSONObject("tags") ?: JSONObject()
            var lat = e.optDouble("lat", Double.NaN)
            var lon = e.optDouble("lon", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) {
                val center = e.optJSONObject("center") ?: continue
                lat = center.optDouble("lat", Double.NaN)
                lon = center.optDouble("lon", Double.NaN)
            }
            if (lat.isNaN() || lon.isNaN()) continue

            val highway = tags.optString("highway")
            val rawName = tags.optString("name:ko").ifBlank { tags.optString("name") }.trim()
            val ref = tags.optString("ref").trim()
            val type: HighwayType
            val name: String
            if (highway == "services") {
                type = HighwayType.SERVICE
                name = rawName.ifBlank { "휴게소" }
            } else {
                val isJc = rawName.contains("JC", ignoreCase = true) || rawName.contains("분기")
                type = if (isJc) HighwayType.JC else HighwayType.IC
                name = when {
                    rawName.isNotEmpty() -> rawName
                    ref.isNotEmpty() -> (if (isJc) "JC " else "IC ") + ref
                    else -> continue
                }
            }
            val projection = GeoMath.projectToPolyline(Pt(lat, lon), route.points, route.cumulative)
            if (projection == null) continue
            if (projection.distanceMeters > MAX_OFF_ROUTE_METERS) continue
            if (projection.alongMeters < 0 || projection.alongMeters > total + 50) continue
            val item = HighwayItem(
                name = name,
                type = type,
                lat = lat,
                lon = lon,
                alongMeters = projection.alongMeters,
                hint = if (type == HighwayType.SERVICE) "휴게소" else ""
            )
            val duplicate = out.any { existing ->
                existing.type == item.type && existing.name == item.name &&
                    kotlin.math.abs(existing.alongMeters - item.alongMeters) < 200.0
            }
            if (!duplicate) out.add(item)
        }
        return out.sortedBy { it.alongMeters }.take(MAX_ITEMS)
    }

    /** Overpass 실패 시: 경로 단계에서 고속도로 진입/진출 지점을 IC 항목으로 대체 생성. */
    private fun fallbackFromSteps(route: RouteOption): List<HighwayItem> {
        val out = mutableListOf<HighwayItem>()
        val steps = route.steps
        for (i in 1 until steps.size) {
            val step = steps[i]
            val prev = steps[i - 1]
            val onHw = step.roadName.contains("고속도로")
            val prevOnHw = prev.roadName.contains("고속도로")
            if (onHw && !prevOnHw) {
                out.add(
                    HighwayItem(
                        name = "${step.roadName.ifBlank { "고속도로" }} 진입",
                        type = HighwayType.IC,
                        lat = step.start.lat,
                        lon = step.start.lon,
                        alongMeters = step.alongStartMeters,
                        hint = "진입"
                    )
                )
            } else if (!onHw && prevOnHw) {
                out.add(
                    HighwayItem(
                        name = "${prev.roadName.ifBlank { "고속도로" }} 진출",
                        type = HighwayType.IC,
                        lat = step.start.lat,
                        lon = step.start.lon,
                        alongMeters = step.alongStartMeters,
                        hint = "진출"
                    )
                )
            }
            if (out.size >= MAX_ITEMS) break
        }
        return out.filter { it.alongMeters > 0 }.distinctBy { "${it.name}|${(it.alongMeters / 200).toInt()}" }
    }

    private fun httpPost(urlString: String, formBody: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8_000
            readTimeout = 16_000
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
        private const val USER_AGENT = "AriaNav/1.3 (Android)"
        private const val PAD_DEG = 0.008
        private const val MAX_OFF_ROUTE_METERS = 1200.0
        private const val MAX_ITEMS = 60
        private val ENDPOINTS = listOf(
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter"
        )
    }
}
