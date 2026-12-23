package com.example.arianav.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** 오피넷에서 받은 주유소 1곳의 실제 유가(원). 조회 실패한 유종은 null. */
data class FuelStation(
    val uniId: String,
    val name: String,
    val brand: String,
    val distanceMeters: Double,
    val gasolineWon: Int?,
    val dieselWon: Int?
)

/**
 * WGS84 위경도 → KATEC(TM128) 변환.
 * 오피넷 aroundAll.do 의 x/y 는 KATEC 좌표만 받으므로 표준 정의를 그대로 구현합니다.
 *   타원체: Bessel 1841, 위도원점 38°N, 경도원점 128°E, k0=0.9999
 *   False Easting 400000, False Northing 600000
 *   Bessel↔WGS84 7-parameter(towgs84): -115.80, 474.99, 674.11, 1.16, -2.31, -1.63, 6.43
 * 검증: WGS84(123.833463561418, 37.4156067393756) → KATEC(31300, 542990) (공개 변환 예제와 일치)
 */
object KatecConverter {

    fun wgs84ToKatec(lat: Double, lon: Double): Pair<Double, Double> {
        // 1) WGS84 지오데틱 → ECEF
        val aW = 6378137.0
        val fW = 1.0 / 298.257223563
        val e2W = 2 * fW - fW * fW
        val phiW = Math.toRadians(lat)
        val lamW = Math.toRadians(lon)
        val nW = aW / sqrt(1.0 - e2W * sin(phiW) * sin(phiW))
        val xW = nW * cos(phiW) * cos(lamW)
        val yW = nW * cos(phiW) * sin(lamW)
        val zW = nW * (1.0 - e2W) * sin(phiW)

        // 2) Bessel → WGS84 파라미터의 역변환으로 ECEF(WGS84) → ECEF(Bessel)
        val dx = 115.80
        val dy = -474.99
        val dz = -674.11
        val rx = Math.toRadians(-1.16 / 3600.0)
        val ry = Math.toRadians(2.31 / 3600.0)
        val rz = Math.toRadians(1.63 / 3600.0)
        val s = -6.43e-6
        val xB = dx + (1.0 + s) * (xW - rz * yW + ry * zW)
        val yB = dy + (1.0 + s) * (rz * xW + yW - rx * zW)
        val zB = dz + (1.0 + s) * (-ry * xW + rx * yW + zW)

        // 3) ECEF(Bessel) → Bessel 지오데틱
        val aB = 6377397.155
        val fB = 1.0 / 299.1528128
        val e2B = 2 * fB - fB * fB
        var phiB = atan2(zB, hypot(xB, yB) * (1.0 - e2B))
        var nB = aB
        var hB = 0.0
        for (i in 0 until 8) {
            nB = aB / sqrt(1.0 - e2B * sin(phiB) * sin(phiB))
            hB = hypot(xB, yB) / cos(phiB) - nB
            phiB = atan2(zB, hypot(xB, yB) * (1.0 - e2B * nB / (nB + hB)))
        }
        val lamB = atan2(yB, xB)

        // 4) Bessel 지오데틱 → KATEC TM 투영
        val phi0 = Math.toRadians(38.0)
        val lam0 = Math.toRadians(128.0)
        val k0 = 0.9999
        val fe = 400000.0
        val fn = 600000.0
        val e2 = e2B
        val e4 = e2 * e2
        val e6 = e4 * e2

        fun meridianArc(p: Double): Double =
            aB * ((1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256) * p -
                (3 * e2 / 8 + 3 * e4 / 32 + 45 * e6 / 1024) * sin(2 * p) +
                (15 * e4 / 256 + 45 * e6 / 1024) * sin(4 * p) -
                (35 * e6 / 3072) * sin(6 * p))

        val n = aB / sqrt(1.0 - e2 * sin(phiB) * sin(phiB))
        val t = kotlin.math.tan(phiB) * kotlin.math.tan(phiB)
        val c = e2 / (1.0 - e2) * cos(phiB) * cos(phiB)
        val a = cos(phiB) * (lamB - lam0)
        val x = fe + k0 * n * (a + (1 - t + c) * Math.pow(a, 3.0) / 6 +
            (5 - 18 * t + t * t + 72 * c - 58 * e2 / (1 - e2)) * Math.pow(a, 5.0) / 120)
        val y = fn + k0 * (meridianArc(phiB) - meridianArc(phi0) + n * kotlin.math.tan(phiB) * (
            a * a / 2 + (5 - t + 9 * c + 4 * c * c) * Math.pow(a, 4.0) / 24 +
                (61 - 58 * t + t * t + 600 * c - 330 * e2 / (1 - e2)) * Math.pow(a, 6.0) / 720))
        return Pair(x, y)
    }
}

/**
 * 오피넷(Opinet) 실시간 주유소 유가.
 *  - aroundAll.do?code={key}&x={KATEC X}&y={KATEC Y}&radius=3000&prodcd=B027|D047&sort=2&out=json
 *  - 반환: RESULT.OIL[] { UNI_ID, OS_NM, PRICE, DISTANCE, POLL_DIV_CD, ... }
 * 키가 없으면 호출하지 않으며, 가짜 가격을 만들어 내지 않습니다.
 */
class FuelPriceRepository {

    suspend fun fetchNearby(
        lat: Double,
        lon: Double,
        key: String,
        radiusMeters: Int = 3000
    ): Result<List<FuelStation>> = withContext(Dispatchers.IO) {
        val trimmedKey = key.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("오피넷 API 키가 없습니다."))
        }
        val (kx, ky) = KatecConverter.wgs84ToKatec(lat, lon)
        val gasoline = try {
            fetchProduct(trimmedKey, kx, ky, radiusMeters, "B027")
        } catch (_: Throwable) {
            emptyMap()
        }
        val diesel = try {
            fetchProduct(trimmedKey, kx, ky, radiusMeters, "D047")
        } catch (_: Throwable) {
            emptyMap()
        }
        if (gasoline.isEmpty() && diesel.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("오피넷 유가 정보를 받지 못했습니다. 키와 반경을 확인해 주세요.")
            )
        }
        val merged = LinkedHashMap<String, FuelStation>()
        for ((id, row) in gasoline) {
            merged[id] = FuelStation(
                uniId = id,
                name = row.name,
                brand = row.brand,
                distanceMeters = row.distance,
                gasolineWon = row.price,
                dieselWon = null
            )
        }
        for ((id, row) in diesel) {
            val existing = merged[id]
            merged[id] = if (existing != null) {
                existing.copy(dieselWon = row.price, distanceMeters = minOf(existing.distanceMeters, row.distance))
            } else {
                FuelStation(
                    uniId = id,
                    name = row.name,
                    brand = row.brand,
                    distanceMeters = row.distance,
                    gasolineWon = null,
                    dieselWon = row.price
                )
            }
        }
        Result.success(merged.values.sortedBy { it.distanceMeters })
    }

    private data class PriceRow(val name: String, val brand: String, val distance: Double, val price: Int?)

    private fun fetchProduct(
        key: String,
        kx: Double,
        ky: Double,
        radius: Int,
        prodcd: String
    ): Map<String, PriceRow> {
        val url = String.format(
            Locale.US,
            "https://www.opinet.co.kr/api/aroundAll.do?code=%s&x=%.1f&y=%.1f&radius=%d&prodcd=%s&sort=2&out=json",
            key, kx, ky, radius.coerceIn(500, 5000), prodcd
        )
        val body = httpGet(url)
        val root = JSONObject(body)
        val result = root.optJSONObject("RESULT") ?: root.optJSONObject("result") ?: return emptyMap()
        val oil: JSONArray = result.optJSONArray("OIL") ?: result.optJSONArray("oil") ?: return emptyMap()
        val out = LinkedHashMap<String, PriceRow>()
        for (i in 0 until oil.length()) {
            val o = oil.optJSONObject(i) ?: continue
            val id = o.optString("UNI_ID").ifBlank { "row-$i" }
            val name = o.optString("OS_NM").trim()
            if (name.isEmpty()) continue
            val price = o.optString("PRICE").toIntOrNull()?.takeIf { it in 300..5000 }
            val distance = o.optString("DISTANCE").toDoubleOrNull() ?: 0.0
            out[id] = PriceRow(
                name = name,
                brand = o.optString("POLL_DIV_CD").ifBlank { o.optString("POLL_DIV_CO") },
                distance = distance,
                price = price
            )
        }
        return out
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", "AriaNav/1.3 (Android)")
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
        /** 검색 결과(OSM 주유소)에 실제 오피넷 가격을 이름/거리로 매칭해 extra 문구로 붙입니다. */
        fun attachPrices(places: List<Place>, stations: List<FuelStation>): List<Place> {
            if (places.isEmpty() || stations.isEmpty()) return places
            return places.map { place ->
                val station = stations.firstOrNull { s -> nameMatches(place.name, s.name) }
                if (station != null) place.copy(extra = priceText(station)) else place
            }
        }

        fun priceText(s: FuelStation): String {
            val parts = mutableListOf<String>()
            s.gasolineWon?.let { parts.add(String.format(Locale.KOREA, "휘발유 %,d원", it)) }
            s.dieselWon?.let { parts.add(String.format(Locale.KOREA, "경유 %,d원", it)) }
            return parts.joinToString(" · ")
        }

        private fun nameMatches(a: String, b: String): Boolean {
            val na = normalize(a)
            val nb = normalize(b)
            if (na.length < 2 || nb.length < 2) return false
            return na == nb || na.contains(nb) || nb.contains(na)
        }

        private fun normalize(raw: String): String = raw.lowercase(Locale.KOREA)
            .replace(" ", "")
            .replace("(주)", "").replace("㈜", "").replace("주유소", "")
            .replace("셀프", "").replace("self", "")
            .replace(Regex("[^가-힣a-z0-9]"), "")
    }
}
