package com.example.arianav.data

import com.example.arianav.util.GeoMath
import com.example.arianav.util.ManeuverFormatter
import com.example.arianav.util.ManeuverKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class RouteStep(
    val index: Int,
    val instruction: String,
    val kind: ManeuverKind,
    val roadName: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val start: Pt,
    val alongStartMeters: Double
)

data class RouteOption(
    val index: Int,
    val points: List<Pt>,
    val cumulative: DoubleArray,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val steps: List<RouteStep>,
    val summary: String,
    val via: String = ""
) {
    fun pointAt(distance: Double): Pt? = GeoMath.pointAtDistance(points, cumulative, distance)

    /** First actionable maneuver ahead, skipping the initial "depart" step. */
    fun nextStep(alongMeters: Double): RouteStep? {
        val actions = steps.drop(1)
        return actions.firstOrNull { it.alongStartMeters > alongMeters + 2.5 }
            ?: steps.lastOrNull()
    }

    fun guidanceFor(alongMeters: Double): RouteStep? = nextStep(alongMeters)
}

class RouteRepository {

    /**
     * OSRM 실제 도로 경로. 1차 router.project-osrm.org → 실패 시 FOSSGIS 공개 OSRM
     * (routing.openstreetmap.de/routed-car)으로 자동 폴백합니다.
     * alternatives=true&overview=full&geometries=geojson&steps=true 로 최대 3개 경로와 단계 안내를 받습니다.
     */
    suspend fun fetchRoutes(origin: Pt, destination: Pt): Result<List<RouteOption>> =
        withContext(Dispatchers.IO) {
            val errors = mutableListOf<String>()
            for (base in ROUTERS) {
                try {
                    val url = "$base/" +
                        "${fmt(origin.lon)},${fmt(origin.lat)};" +
                        "${fmt(destination.lon)},${fmt(destination.lat)}" +
                        "?overview=full&geometries=geojson&steps=true&alternatives=true"
                    val body = httpGet(url)
                    val json = JSONObject(body)
                    val code = json.optString("code")
                    if (code != "Ok") {
                        errors.add("응답 $code")
                        continue
                    }
                    val arr = json.optJSONArray("routes")
                    if (arr == null || arr.length() == 0) {
                        errors.add("경로 결과 없음")
                        continue
                    }
                    val routes = mutableListOf<RouteOption>()
                    for (i in 0 until arr.length()) {
                        val r = arr.optJSONObject(i) ?: continue
                        val parsed = parseRoute(r, i)
                        if (parsed != null) routes.add(parsed)
                        if (routes.size >= 3) break
                    }
                    if (routes.isNotEmpty()) return@withContext Result.success(routes)
                    errors.add("도로 경로를 찾지 못했습니다")
                } catch (e: Exception) {
                    errors.add(e.message ?: e.javaClass.simpleName)
                }
            }
            Result.failure(
                IllegalStateException(
                    "경로를 불러오지 못했습니다: ${errors.firstOrNull() ?: "네트워크 오류"}"
                )
            )
        }

    private fun parseRoute(r: JSONObject, index: Int): RouteOption? {
        val geometry = r.optJSONObject("geometry") ?: return null
        val coords = geometry.optJSONArray("coordinates") ?: return null
        if (coords.length() < 2) return null
        val points = ArrayList<Pt>(coords.length())
        for (i in 0 until coords.length()) {
            val pair = coords.optJSONArray(i) ?: continue
            if (pair.length() >= 2) {
                points.add(Pt(pair.optDouble(1), pair.optDouble(0)))
            }
        }
        if (points.size < 2) return null
        val cumulative = GeoMath.cumulativeDistances(points)

        val rawSteps = mutableListOf<JSONObject>()
        val legs = r.optJSONArray("legs")
        if (legs != null) {
            for (li in 0 until legs.length()) {
                val leg = legs.optJSONObject(li) ?: continue
                val steps = leg.optJSONArray("steps") ?: continue
                for (si in 0 until steps.length()) {
                    steps.optJSONObject(si)?.let { rawSteps.add(it) }
                }
            }
        }

        val steps = mutableListOf<RouteStep>()
        rawSteps.forEachIndexed { i, step ->
            val maneuver = step.optJSONObject("maneuver") ?: JSONObject()
            val loc = maneuver.optJSONArray("location")
            val startPt = if (loc != null && loc.length() >= 2) {
                Pt(loc.optDouble(1), loc.optDouble(0))
            } else points.first()
            val type = maneuver.optString("type", "continue")
            val modifier = maneuver.optString("modifier", "")
            val road = step.optString("name").ifBlank { step.optString("ref") }
            val exit = maneuver.optInt("exit", -1).let { if (it >= 0) it else null }
            val formatted = ManeuverFormatter.format(type, modifier, road, exit)
            val projection = GeoMath.projectToPolyline(startPt, points, cumulative)
            steps.add(
                RouteStep(
                    index = i,
                    instruction = formatted.fullText,
                    kind = formatted.kind,
                    roadName = formatted.roadName,
                    distanceMeters = step.optDouble("distance", 0.0),
                    durationSeconds = step.optDouble("duration", 0.0),
                    start = startPt,
                    alongStartMeters = projection?.alongMeters ?: 0.0
                )
            )
        }

        val distance = r.optDouble("distance", cumulative.last())
        val duration = r.optDouble("duration", 0.0)
        val summary = if (index == 0) "추천" else "대안 $index"
        // 경유 도로명 요약: 단계에서 주요 도로명 상위 2개
        val via = rawSteps
            .mapNotNull { s ->
                s.optString("name").ifBlank { s.optString("ref") }.trim().takeIf { it.isNotBlank() }
            }
            .filter { it != "출발" }
            .distinct()
            .take(2)
            .joinToString(" · ")
        return RouteOption(
            index = index,
            points = points,
            cumulative = cumulative,
            distanceMeters = distance,
            durationSeconds = duration,
            steps = steps,
            summary = summary,
            via = via
        )
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.6f", v)

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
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
        private val ROUTERS = listOf(
            "https://router.project-osrm.org/route/v1/driving",
            "https://routing.openstreetmap.de/routed-car/route/v1/driving"
        )
    }
}
