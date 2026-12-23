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

/** v1.2.3: 경로 옵션 4종 카드 라벨. */
enum class RouteKind(val label: String) {
    RECOMMEND("아리아추천 (AI)"),
    HIGHWAY("고속도로 우선"),
    SHORTEST("최단거리"),
    FREEROAD("무료도로");

    companion object {
        val ordered = listOf(RECOMMEND, HIGHWAY, SHORTEST, FREEROAD)
    }
}

data class RouteOption(
    val index: Int,
    val points: List<Pt>,
    val cumulative: DoubleArray,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val steps: List<RouteStep>,
    val summary: String,
    val via: String = "",
    /** v1.2.3: 카드 종류(아리아추천/고속도로 우선/최단거리/무료도로) */
    val kind: RouteKind = RouteKind.RECOMMEND,
    /** v1.2.3: 실제 통행료(원). null = API가 알려 주지 않음(무료 OSRM), 0 = 무료 확인됨 */
    val tollWon: Int? = null,
    /** v1.2.3: 경로 출처 "카카오" | "TMAP" | "OSRM" */
    val source: String = "OSRM",
    /** v1.2.3: 고속도로 구간 길이(미터). 카드 분류와 고속 모드 안내에 사용 */
    val highwayMeters: Double = 0.0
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
     * OSRM 실제 도로 경로 (무료, 키 없음). 1차 router.project-osrm.org → 실패 시 FOSSGIS 공개 OSRM
     * (routing.openstreetmap.de/routed-car)으로 자동 폴백합니다.
     *
     * v1.2.3: 기본 대안(최대 3개) + 고속도로/유료도로 제외 경로(exclude=motorway,toll)를 함께 받아
     * [아리아추천, 고속도로 우선, 최단거리, 무료도로] 4장 카드로 정리합니다. OSRM은 통행료를 주지
     * 않으므로 tollWon 은 항상 null("통행료 정보 없음")입니다. 도심 현실 속도에 맞춰 소요 시간을
     * [OSRM_ETA_FACTOR] 배로 보정합니다.
     */
    suspend fun fetchRoutes(origin: Pt, destination: Pt): Result<List<RouteOption>> =
        withContext(Dispatchers.IO) {
            val errors = mutableListOf<String>()
            val main = fetchOsrmRoutes(origin, destination, exclude = null, errors = errors)
            // 공개 OSRM 데모 서버는 exclude 파라미터를 거부(InvalidValue)하므로, 한 번만 시도해
            // 빠르게 포기하고 기본 대안 경로들로 4장 카드를 채웁니다(통행료는 항상 "정보 없음").
            val free = fetchOsrmRoutes(origin, destination, exclude = "motorway,toll", errors = mutableListOf())
            if (main.isEmpty() && free.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "경로를 불러오지 못했습니다: ${errors.firstOrNull() ?: "네트워크 오류"}"
                    )
                )
            }
            Result.success(assembleOsrmOptions(main, free))
        }

    private fun fetchOsrmRoutes(
        origin: Pt,
        destination: Pt,
        exclude: String?,
        errors: MutableList<String>
    ): List<RouteOption> {
        var lastError: String? = null
        for (base in ROUTERS) {
            try {
                val url = buildString {
                    append(base)
                    append("/${fmt(origin.lon)},${fmt(origin.lat)};${fmt(destination.lon)},${fmt(destination.lat)}")
                    append("?overview=full&geometries=geojson&steps=true")
                    append("&alternatives=").append(if (exclude == null) "true" else "false")
                    if (!exclude.isNullOrBlank()) append("&exclude=").append(exclude)
                }
                val body = httpGet(url)
                val json = JSONObject(body)
                val code = json.optString("code")
                if (code != "Ok") {
                    lastError = "응답 $code"
                    // exclude 미지원 서버면 다음 미러도 동일하게 거부하므로 즉시 중단
                    if (code == "InvalidValue" || json.optString("message").contains("exclude", ignoreCase = true)) break
                    continue
                }
                val arr = json.optJSONArray("routes")
                if (arr == null || arr.length() == 0) {
                    lastError = "경로 결과 없음"
                    continue
                }
                val routes = mutableListOf<RouteOption>()
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i) ?: continue
                    val parsed = parseRoute(r, i)
                    if (parsed != null) routes.add(parsed)
                    if (routes.size >= 3) break
                }
                if (routes.isNotEmpty()) return routes
                lastError = "도로 경로를 찾지 못했습니다"
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
        if (exclude == null && lastError != null) errors.add(lastError)
        return emptyList()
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

        var highwayMeters = 0.0
        val steps = mutableListOf<RouteStep>()
        rawSteps.forEachIndexed { i, step ->
            val maneuver = step.optJSONObject("maneuver") ?: JSONObject()
            val loc = maneuver.optJSONArray("location")
            val startPt = if (loc != null && loc.length() >= 2) {
                Pt(loc.optDouble(1), loc.optDouble(0))
            } else points.first()
            val type = maneuver.optString("type", "continue")
            val modifier = maneuver.optString("modifier", "")
            val name = step.optString("name")
            val ref = step.optString("ref")
            val road = name.ifBlank { ref }
            val stepDistance = step.optDouble("distance", 0.0)
            if (isHighwayName(name, ref)) highwayMeters += stepDistance
            val exit = maneuver.optInt("exit", -1).let { if (it >= 0) it else null }
            val formatted = ManeuverFormatter.format(type, modifier, road, exit)
            val projection = GeoMath.projectToPolyline(startPt, points, cumulative)
            steps.add(
                RouteStep(
                    index = i,
                    instruction = formatted.fullText,
                    kind = formatted.kind,
                    roadName = formatted.roadName,
                    distanceMeters = stepDistance,
                    durationSeconds = step.optDouble("duration", 0.0),
                    start = startPt,
                    alongStartMeters = projection?.alongMeters ?: 0.0
                )
            )
        }

        val distance = r.optDouble("distance", cumulative.last())
        val rawDuration = r.optDouble("duration", 0.0)
        val duration = rawDuration * OSRM_ETA_FACTOR
        val summary = if (index == 0) "추천" else "대안 $index"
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
            via = via,
            kind = RouteKind.RECOMMEND,
            tollWon = null,
            source = "OSRM",
            highwayMeters = highwayMeters
        )
    }

    /** [아리아추천, 고속도로 우선, 최단거리, 무료도로] 4장 카드로 정리합니다. */
    private fun assembleOsrmOptions(main: List<RouteOption>, free: List<RouteOption>): List<RouteOption> {
        val all = (main + free).distinctBy { r ->
            "${(r.distanceMeters / 50).toInt()}|${(r.durationSeconds / 30).toInt()}|${r.points.size}|${r.points.firstOrNull()}"
        }
        val rec = main.firstOrNull() ?: all.first()
        val pool = all.filter { it !== rec }.toMutableList()
        val highway = takeBest(pool) { it.highwayMeters * 1000.0 - it.durationSeconds }
        val shortest = takeBest(pool) { -it.distanceMeters }
        val freeRoute = pool.firstOrNull { candidate -> free.any { it === candidate } }
            ?: takeBest(pool) { -it.highwayMeters }
        return listOf(
            rec.copy(index = 0, kind = RouteKind.RECOMMEND, summary = RouteKind.RECOMMEND.label, source = "OSRM", tollWon = null),
            (highway ?: rec).copy(index = 1, kind = RouteKind.HIGHWAY, summary = RouteKind.HIGHWAY.label, source = "OSRM", tollWon = null),
            (shortest ?: highway ?: rec).copy(index = 2, kind = RouteKind.SHORTEST, summary = RouteKind.SHORTEST.label, source = "OSRM", tollWon = null),
            (freeRoute ?: shortest ?: highway ?: rec).copy(index = 3, kind = RouteKind.FREEROAD, summary = RouteKind.FREEROAD.label, source = "OSRM", tollWon = null)
        )
    }

    private fun takeBest(
        pool: MutableList<RouteOption>,
        score: (RouteOption) -> Double
    ): RouteOption? {
        val best = pool.maxByOrNull(score) ?: return null
        pool.remove(best)
        return best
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
        const val USER_AGENT = "AriaNav/1.3 (Android)"
        /** 무료 OSRM의 낙관적인 도심 소요 시간을 국내 실제 주행에 가깝게 보정하는 배율. */
        const val OSRM_ETA_FACTOR = 1.18
        private val ROUTERS = listOf(
            "https://router.project-osrm.org/route/v1/driving",
            "https://routing.openstreetmap.de/routed-car/route/v1/driving"
        )

        /** 도로명·노선번호가 고속도로를 가리키는지 판별합니다. */
        fun isHighwayName(name: String, ref: String = ""): Boolean {
            val n = name.replace(" ", "")
            if (n.contains("고속도로") || n.contains("고속")) return true
            val r = ref.trim()
            return r.isNotEmpty() && Regex("^(\\d{1,3}|\\d+호선?)$").matches(r) && !n.contains("국도")
        }

        /** 카드에 표시할 통행료 문구. 알 수 없으면 가짜 숫자 없이 솔직하게 표시합니다. */
        fun formatToll(tollWon: Int?): String = when {
            tollWon == null -> "통행료 정보 없음"
            tollWon <= 0 -> "무료"
            else -> String.format(Locale.KOREA, "하이패스 %,d원", tollWon)
        }
    }
}
