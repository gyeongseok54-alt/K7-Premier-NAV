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
import java.net.URLEncoder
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
    val summary: String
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

    suspend fun fetchRoutes(origin: Pt, destination: Pt): Result<List<RouteOption>> =
        withContext(Dispatchers.IO) {
            try {
                val url = "https://router.project-osrm.org/route/v1/driving/" +
                    "${fmt(origin.lon)},${fmt(origin.lat)};" +
                    "${fmt(destination.lon)},${fmt(destination.lat)}" +
                    "?overview=full&geometries=geojson&steps=true&alternatives=true"
                val body = httpGet(url)
                val json = JSONObject(body)
                val code = json.optString("code")
                if (code != "Ok") {
                    return@withContext Result.failure(IllegalStateException("경로 서비스 응답: $code"))
                }
                val arr = json.optJSONArray("routes") ?: return@withContext Result.failure(
                    IllegalStateException("경로 결과가 없습니다.")
                )
                val routes = mutableListOf<RouteOption>()
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i) ?: continue
                    val parsed = parseRoute(r, i)
                    if (parsed != null) routes.add(parsed)
                    if (routes.size >= 3) break
                }
                if (routes.isEmpty()) {
                    Result.failure(IllegalStateException("도로 경로를 찾지 못했습니다."))
                } else {
                    Result.success(routes)
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException("경로를 불러오지 못했습니다: ${e.message ?: "네트워크 오류"}", e))
            }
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
        val summary = when (index) {
            0 -> "추천 경로"
            else -> "대안 경로 $index"
        }
        return RouteOption(
            index = index,
            points = points,
            cumulative = cumulative,
            distanceMeters = distance,
            durationSeconds = duration,
            steps = steps,
            summary = summary
        )
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.6f", v)

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "AriaNav/1.0 (Android navigation app)")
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
}
