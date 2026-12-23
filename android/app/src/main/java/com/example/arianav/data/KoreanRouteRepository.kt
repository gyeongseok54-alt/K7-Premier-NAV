package com.example.arianav.data

import com.example.arianav.util.GeoMath
import com.example.arianav.util.ManeuverFormatter
import com.example.arianav.util.ManeuverKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** v1.2.3: 설정에서 고르는 길찾기 제공자. 키가 없거나 실패하면 무료 OSRM으로 자동 폴백합니다. */
enum class RouteProvider(val id: String, val label: String) {
    OSRM("osrm", "무료 기본 (OSRM)"),
    KAKAO("kakao", "카카오모빌리티 (REST API 키)"),
    TMAP("tmap", "TMAP (AppKey)");

    companion object {
        fun fromId(id: String): RouteProvider =
            entries.firstOrNull { it.id == id.trim().lowercase() } ?: OSRM
    }
}

data class RouteFetchResult(
    val options: List<RouteOption>,
    /** 대표 출처: "카카오" | "TMAP" | "OSRM" */
    val source: String,
    /** 폴백 안내 등 사용자에게 투명하게 알려 줄 문구. 없으면 null */
    val notice: String? = null
)

/**
 * 한국형 실시간 길찾기 API 연동.
 *  - 카카오모빌리티: https://apis-navi.kakaomobility.com/v1/directions (Authorization: KakaoAK {key})
 *  - TMAP: https://apis.openapi.sk.com/tmap/routes?version=1 (appKey: {key})
 *  - 키가 없거나 호출 실패/타임아웃 시 RouteRepository(OSRM)로 자동 폴백합니다.
 * 키 값은 절대 로그·리소스·BuildConfig에 남기지 않습니다.
 */
class KoreanRouteRepository(
    private val osrm: RouteRepository = RouteRepository()
) {

    suspend fun fetchRoutes(origin: Pt, destination: Pt, prefs: AppPreferences): Result<RouteFetchResult> =
        withContext(Dispatchers.IO) {
            val provider = RouteProvider.fromId(prefs.routeProvider)
            val key = try {
                prefs.routeApiKey
            } catch (_: Throwable) {
                ""
            }
            var notice: String? = null
            if (provider != RouteProvider.OSRM) {
                if (key.isBlank()) {
                    notice = "${provider.label} 키가 설정되지 않아 무료 OSRM 경로를 표시합니다."
                } else {
                    val providerRoutes = try {
                        when (provider) {
                            RouteProvider.KAKAO -> fetchKakao(origin, destination, key)
                            RouteProvider.TMAP -> fetchTmap(origin, destination, key)
                            RouteProvider.OSRM -> emptyList()
                        }
                    } catch (t: Throwable) {
                        notice = "${providerName(provider)} API 호출 실패(${t.message ?: t.javaClass.simpleName}) — 무료 OSRM으로 대체했습니다."
                        emptyList()
                    }
                    if (providerRoutes.isNotEmpty()) {
                        val filled = fillMissingWithOsrm(origin, destination, providerRoutes)
                        return@withContext Result.success(RouteFetchResult(filled, providerName(provider), null))
                    } else if (notice == null) {
                        notice = "${providerName(provider)} API에서 경로를 받지 못했습니다 — 무료 OSRM으로 대체했습니다."
                    }
                }
            }
            val fallback = osrm.fetchRoutes(origin, destination)
            fallback.map { list ->
                RouteFetchResult(list, "OSRM", notice)
            }
        }

    private fun providerName(provider: RouteProvider): String = when (provider) {
        RouteProvider.KAKAO -> "카카오"
        RouteProvider.TMAP -> "TMAP"
        RouteProvider.OSRM -> "OSRM"
    }

    /** 제공자 응답 중 빠진 카드만 OSRM 경로로 채웁니다(각 카드에 자기 출처가 표시됨). */
    private suspend fun fillMissingWithOsrm(
        origin: Pt,
        destination: Pt,
        providerRoutes: List<RouteOption>
    ): List<RouteOption> {
        val byKind = providerRoutes.associateBy { it.kind }.toMutableMap()
        val missing = RouteKind.ordered.filter { it !in byKind.keys }
        if (missing.isNotEmpty()) {
            try {
                val osrmList = osrm.fetchRoutes(origin, destination).getOrNull().orEmpty()
                for (kind in missing) {
                    osrmList.firstOrNull { it.kind == kind }?.let { byKind[kind] = it }
                }
            } catch (_: Throwable) {
            }
        }
        val anyRoute = providerRoutes.firstOrNull()
            ?: return byKind.values.toList()
        return RouteKind.ordered.mapIndexed { idx, kind ->
            val r = byKind[kind] ?: anyRoute
            r.copy(index = idx, kind = kind, summary = kind.label)
        }
    }

    // ------------------------------------------------------------------ 카카오모빌리티

    private fun fetchKakao(origin: Pt, destination: Pt, key: String): List<RouteOption> {
        val results = mutableListOf<RouteOption>()
        var lastError: Throwable? = null
        fun run(priority: String, avoid: String?, alternatives: Boolean, tag: String): List<RouteOption> {
            return try {
                kakaoRequest(origin, destination, key, priority, avoid, alternatives, tag)
            } catch (t: Throwable) {
                lastError = t
                emptyList()
            }
        }
        // 1) 추천(대안 포함) — 첫 번째가 아리아추천
        val recommend = run("RECOMMEND", null, true, "카카오 RECOMMEND")
        // 2) 최단거리 우선
        val fastestDist = run("DISTANCE", null, false, "카카오 DISTANCE")
        // 3) 유료도로 회피(무료도로)
        val free = run("RECOMMEND", "toll", false, "카카오 무료도로")
        if (recommend.isEmpty() && fastestDist.isEmpty() && free.isEmpty()) {
            throw lastError ?: IllegalStateException("카카오 경로 결과 없음")
        }
        val rec = recommend.firstOrNull() ?: fastestDist.firstOrNull() ?: free.first()
        val pool = mutableListOf<RouteOption>()
        pool.addAll(recommend.drop(1))
        pool.addAll(fastestDist)
        pool.addAll(free)
        val distinctPool = dedupeRoutes(pool, exclude = listOf(rec))

        val shortest = fastestDist.firstOrNull { it !== rec }
            ?: distinctPool.minByOrNull { it.distanceMeters }
        if (shortest != null) distinctPool.removeAll { it === shortest }
        val highway = distinctPool.maxByOrNull { it.highwayMeters * 1000.0 - it.durationSeconds }
        if (highway != null) distinctPool.removeAll { it === highway }
        val freeRoute = free.firstOrNull { it !== rec && it !== shortest && it !== highway }
            ?: distinctPool.firstOrNull { it.tollWon == 0 }
            ?: distinctPool.minByOrNull { it.highwayMeters }

        results.add(rec.asKind(RouteKind.RECOMMEND, 0, "카카오"))
        results.add((highway ?: rec).asKind(RouteKind.HIGHWAY, 1, "카카오"))
        results.add((shortest ?: highway ?: rec).asKind(RouteKind.SHORTEST, 2, "카카오"))
        results.add((freeRoute ?: shortest ?: highway ?: rec).asKind(RouteKind.FREEROAD, 3, "카카오"))
        return results
    }

    private fun kakaoRequest(
        origin: Pt,
        destination: Pt,
        key: String,
        priority: String,
        avoid: String?,
        alternatives: Boolean,
        tag: String
    ): List<RouteOption> {
        val url = buildString {
            append("https://apis-navi.kakaomobility.com/v1/directions")
            append("?origin=").append(fmt(origin.lon)).append(",").append(fmt(origin.lat))
            append("&destination=").append(fmt(destination.lon)).append(",").append(fmt(destination.lat))
            append("&priority=").append(priority)
            append("&alternatives=").append(alternatives)
            append("&summary=true")
            if (!avoid.isNullOrBlank()) append("&avoid=").append(avoid)
        }
        val body = httpGet(url, mapOf("Authorization" to "KakaoAK $key"))
        val root = JSONObject(body)
        val routes = root.optJSONArray("routes") ?: JSONArray()
        val out = mutableListOf<RouteOption>()
        for (i in 0 until routes.length()) {
            val r = routes.optJSONObject(i) ?: continue
            val code = r.optInt("result_code", 0)
            if (code != 0) continue
            val parsed = parseKakaoRoute(r, tag, i)
            if (parsed != null) out.add(parsed)
        }
        return out
    }

    private fun parseKakaoRoute(r: JSONObject, tag: String, index: Int): RouteOption? {
        val summary = r.optJSONObject("summary") ?: return null
        val sections = r.optJSONArray("sections") ?: return null
        val points = mutableListOf<Pt>()
        val rawGuides = mutableListOf<JSONObject>()
        val viaNames = mutableListOf<String>()
        var highwayMeters = 0.0
        for (si in 0 until sections.length()) {
            val section = sections.optJSONObject(si) ?: continue
            val roads = section.optJSONArray("roads")
            if (roads != null) {
                for (ri in 0 until roads.length()) {
                    val road = roads.optJSONObject(ri) ?: continue
                    val roadName = road.optString("name").trim()
                    if (roadName.isNotEmpty() && viaNames.none { it == roadName }) viaNames.add(roadName)
                    if (isHighwayRoad(roadName)) highwayMeters += road.optDouble("distance", 0.0)
                    val vertexes = road.optJSONArray("vertexes") ?: continue
                    var k = 0
                    while (k + 1 < vertexes.length()) {
                        val lon = vertexes.optDouble(k, Double.NaN)
                        val lat = vertexes.optDouble(k + 1, Double.NaN)
                        if (!lat.isNaN() && !lon.isNaN()) {
                            val p = Pt(lat, lon)
                            if (points.isEmpty() || GeoMath.haversine(points.last(), p) > 0.4) points.add(p)
                        }
                        k += 2
                    }
                }
            }
            val guides = section.optJSONArray("guides")
            if (guides != null) {
                for (gi in 0 until guides.length()) {
                    guides.optJSONObject(gi)?.let { rawGuides.add(it) }
                }
            }
        }
        if (points.size < 2) return null
        val cumulative = GeoMath.cumulativeDistances(points)
        var highwayFromGuides = 0.0
        val steps = mutableListOf<RouteStep>()
        rawGuides.forEachIndexed { i, g ->
            val x = g.optDouble("x", Double.NaN)
            val y = g.optDouble("y", Double.NaN)
            val startPt = if (!x.isNaN() && !y.isNaN()) Pt(y, x) else points.first()
            val type = g.optInt("type", 0)
            val guidance = g.optString("guidance").trim()
            val roadName = g.optString("name").trim()
            val kind = kakaoKind(type, guidance)
            val guideDistance = g.optDouble("distance", 0.0)
            if (isHighwayRoad(roadName)) highwayFromGuides += guideDistance
            val instruction = when {
                kind == ManeuverKind.ARRIVE -> "목적지에 도착합니다"
                guidance.isNotEmpty() -> guidance
                else -> ManeuverFormatter.actionFor(kind) + if (roadName.isNotEmpty()) " · $roadName" else ""
            }
            val projection = GeoMath.projectToPolyline(startPt, points, cumulative)
            steps.add(
                RouteStep(
                    index = i,
                    instruction = instruction,
                    kind = kind,
                    roadName = roadName,
                    distanceMeters = guideDistance,
                    durationSeconds = g.optDouble("duration", 0.0),
                    start = startPt,
                    alongStartMeters = projection?.alongMeters ?: 0.0
                )
            )
        }
        val distance = summary.optDouble("distance", cumulative.last())
        val duration = summary.optDouble("duration", 0.0)
        val fare = summary.optJSONObject("fare")
        val toll: Int? = if (fare != null && fare.has("toll")) fare.optInt("toll", 0) else null
        val via = viaNames.filter { it != "출발" && it != "도착" }.distinct().take(2).joinToString(" · ")
        return RouteOption(
            index = index,
            points = points,
            cumulative = cumulative,
            distanceMeters = if (distance > 0) distance else cumulative.last(),
            durationSeconds = duration,
            steps = steps,
            summary = tag,
            via = via,
            kind = RouteKind.RECOMMEND,
            tollWon = toll,
            source = "카카오",
            highwayMeters = maxOf(highwayMeters, highwayFromGuides)
        )
    }

    private fun kakaoKind(type: Int, guidance: String): ManeuverKind = when (type) {
        1 -> ManeuverKind.DEPART
        2 -> ManeuverKind.ARRIVE
        3 -> ManeuverKind.STRAIGHT
        4 -> ManeuverKind.LEFT
        5 -> ManeuverKind.RIGHT
        6 -> ManeuverKind.UTURN
        7 -> ManeuverKind.SLIGHT_LEFT
        8 -> ManeuverKind.SLIGHT_RIGHT
        9 -> ManeuverKind.SHARP_LEFT
        10 -> ManeuverKind.SHARP_RIGHT
        11 -> ManeuverKind.STRAIGHT
        12 -> ManeuverKind.LEFT
        13 -> ManeuverKind.RIGHT
        14 -> ManeuverKind.UTURN
        15, 16 -> ManeuverKind.ROUNDABOUT
        18 -> ManeuverKind.MERGE
        19 -> ManeuverKind.RAMP
        else -> kindFromText(guidance)
    }

    // ------------------------------------------------------------------ TMAP

    private fun fetchTmap(origin: Pt, destination: Pt, key: String): List<RouteOption> {
        var lastError: Throwable? = null
        fun run(option: Int): RouteOption? {
            return try {
                tmapRequest(origin, destination, key, option)
            } catch (t: Throwable) {
                lastError = t
                null
            }
        }
        // brief: 0=교통최적+추천, 1=무료우선, 2=최단거리, 12=고속도로우선
        val rec = run(0)
        val free = run(1)
        val shortest = run(2)
        val highway = run(12)
        val any = rec ?: highway ?: shortest ?: free
            ?: throw (lastError ?: IllegalStateException("TMAP 경로 결과 없음"))
        val list = listOf(
            (rec ?: any).asKind(RouteKind.RECOMMEND, 0, "TMAP"),
            (highway ?: rec ?: any).asKind(RouteKind.HIGHWAY, 1, "TMAP"),
            (shortest ?: rec ?: any).asKind(RouteKind.SHORTEST, 2, "TMAP"),
            (free ?: rec ?: any).asKind(RouteKind.FREEROAD, 3, "TMAP")
        )
        return list
    }

    private fun tmapRequest(origin: Pt, destination: Pt, key: String, searchOption: Int): RouteOption? {
        val url = "https://apis.openapi.sk.com/tmap/routes?version=1"
        val body = JSONObject()
            .put("startX", fmt(origin.lon))
            .put("startY", fmt(origin.lat))
            .put("endX", fmt(destination.lon))
            .put("endY", fmt(destination.lat))
            .put("reqCoordType", "WGS84GEO")
            .put("resCoordType", "WGS84GEO")
            .put("searchOption", searchOption.toString())
            .put("trafficInfo", "Y")
            .put("startName", "출발")
            .put("endName", "도착")
            .toString()
        val text = httpPostJson(url, body, mapOf("appKey" to key))
        val root = JSONObject(text)
        val features = root.optJSONArray("features") ?: return null
        val points = mutableListOf<Pt>()
        val rawPoints = mutableListOf<JSONObject>()
        var totalDistance = 0.0
        var totalTime = 0.0
        var totalFare: Int? = null
        var via = ""
        val viaNames = mutableListOf<String>()
        var highwayMeters = 0.0
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val geometry = f.optJSONObject("geometry") ?: continue
            val props = f.optJSONObject("properties") ?: JSONObject()
            when (geometry.optString("type")) {
                "LineString" -> {
                    val coords = geometry.optJSONArray("coordinates") ?: continue
                    for (ci in 0 until coords.length()) {
                        val pair = coords.optJSONArray(ci) ?: continue
                        if (pair.length() >= 2) {
                            val p = Pt(pair.optDouble(1), pair.optDouble(0))
                            if (points.isEmpty() || GeoMath.haversine(points.last(), p) > 0.4) points.add(p)
                        }
                    }
                }
                "Point" -> {
                    rawPoints.add(f)
                    if (props.has("totalDistance")) totalDistance = props.optDouble("totalDistance", totalDistance)
                    if (props.has("totalTime")) totalTime = props.optDouble("totalTime", totalTime)
                    if (props.has("totalFare")) {
                        val fare = props.optInt("totalFare", 0)
                        totalFare = if (fare >= 0) fare else null
                    }
                    val roadName = props.optString("roadName").trim()
                    if (roadName.isNotEmpty() && viaNames.none { it == roadName }) viaNames.add(roadName)
                }
            }
        }
        if (points.size < 2) return null
        val cumulative = GeoMath.cumulativeDistances(points)
        val steps = mutableListOf<RouteStep>()
        rawPoints.forEachIndexed { i, f ->
            val geometry = f.optJSONObject("geometry") ?: return@forEachIndexed
            val coords = geometry.optJSONArray("coordinates") ?: return@forEachIndexed
            if (coords.length() < 2) return@forEachIndexed
            val startPt = Pt(coords.optDouble(1), coords.optDouble(0))
            val props = f.optJSONObject("properties") ?: JSONObject()
            val desc = props.optString("description").trim()
            val roadName = props.optString("roadName").trim()
            val pointType = props.optString("pointType").uppercase(Locale.US)
            val dist = props.optDouble("distance", 0.0)
            val time = props.optDouble("time", 0.0)
            if (isHighwayRoad(roadName)) highwayMeters += dist
            val kind = when (pointType) {
                "S" -> ManeuverKind.DEPART
                "E" -> ManeuverKind.ARRIVE
                else -> kindFromText(desc)
            }
            val instruction = when {
                kind == ManeuverKind.ARRIVE -> "목적지에 도착합니다"
                desc.isNotEmpty() -> desc
                roadName.isNotEmpty() -> roadName
                else -> ManeuverFormatter.actionFor(kind)
            }
            val projection = GeoMath.projectToPolyline(startPt, points, cumulative)
            steps.add(
                RouteStep(
                    index = i,
                    instruction = instruction,
                    kind = kind,
                    roadName = roadName,
                    distanceMeters = dist,
                    durationSeconds = time,
                    start = startPt,
                    alongStartMeters = projection?.alongMeters ?: 0.0
                )
            )
        }
        if (steps.isNotEmpty()) {
            val lastPoint = points.last()
            val lastProj = GeoMath.projectToPolyline(lastPoint, points, cumulative)
            val lastIndex = steps.size
            if (steps.last().kind != ManeuverKind.ARRIVE) {
                steps.add(
                    RouteStep(
                        index = lastIndex,
                        instruction = "목적지에 도착합니다",
                        kind = ManeuverKind.ARRIVE,
                        roadName = "",
                        distanceMeters = 0.0,
                        durationSeconds = 0.0,
                        start = lastPoint,
                        alongStartMeters = lastProj?.alongMeters ?: cumulative.last()
                    )
                )
            }
        }
        via = viaNames.filter { it != "출발" && it != "도착" }.distinct().take(2).joinToString(" · ")
        return RouteOption(
            index = 0,
            points = points,
            cumulative = cumulative,
            distanceMeters = if (totalDistance > 0) totalDistance else cumulative.last(),
            durationSeconds = totalTime,
            steps = steps,
            summary = "TMAP",
            via = via,
            kind = RouteKind.RECOMMEND,
            tollWon = totalFare,
            source = "TMAP",
            highwayMeters = highwayMeters
        )
    }

    // ------------------------------------------------------------------ 공통 유틸

    private fun RouteOption.asKind(kind: RouteKind, index: Int, source: String): RouteOption =
        copy(index = index, kind = kind, summary = kind.label, source = source)

    private fun dedupeRoutes(list: List<RouteOption>, exclude: List<RouteOption>): MutableList<RouteOption> {
        val out = mutableListOf<RouteOption>()
        for (r in list) {
            if (exclude.any { it === r }) continue
            val key = "${(r.distanceMeters / 80).toInt()}|${(r.durationSeconds / 60).toInt()}|${r.points.size}"
            if (out.none { "${(it.distanceMeters / 80).toInt()}|${(it.durationSeconds / 60).toInt()}|${it.points.size}" == key }) {
                out.add(r)
            }
        }
        return out
    }

    private fun isHighwayRoad(name: String): Boolean {
        val n = name.replace(" ", "")
        return n.contains("고속도로") || (n.endsWith("고속") && n.length > 2 && !n.contains("국도"))
    }

    private fun kindFromText(text: String): ManeuverKind {
        val t = text.replace(" ", "")
        return when {
            t.contains("도착") -> ManeuverKind.ARRIVE
            t.contains("출발") -> ManeuverKind.DEPART
            t.contains("유턴") || t.contains("유턴") -> ManeuverKind.UTURN
            t.contains("회전교차로") || t.contains("로터리") -> ManeuverKind.ROUNDABOUT
            t.contains("진출") || t.contains("램프") -> ManeuverKind.RAMP
            t.contains("합류") -> ManeuverKind.MERGE
            t.contains("분기") || t.contains("갈림") -> ManeuverKind.FORK
            t.contains("급좌") || t.contains("급히 좌") -> ManeuverKind.SHARP_LEFT
            t.contains("급우") || t.contains("급히 우") -> ManeuverKind.SHARP_RIGHT
            t.contains("좌회전") -> ManeuverKind.LEFT
            t.contains("우회전") -> ManeuverKind.RIGHT
            t.contains("왼쪽") -> ManeuverKind.SLIGHT_LEFT
            t.contains("오른쪽") -> ManeuverKind.SLIGHT_RIGHT
            else -> ManeuverKind.STRAIGHT
        }
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.6f", v)

    private fun httpGet(urlString: String, headers: Map<String, String>): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 12_000
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return readResponse(conn)
    }

    private fun httpPostJson(urlString: String, jsonBody: String, headers: Map<String, String>): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8_000
            readTimeout = 14_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            return readResponse(conn, disconnect = false)
        } finally {
            conn.disconnect()
        }
    }

    private fun readResponse(conn: HttpURLConnection, disconnect: Boolean = true): String {
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use(BufferedReader::readText) ?: ""
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return text
        } finally {
            if (disconnect) conn.disconnect()
        }
    }
}
