package com.example.arianav.util

import com.example.arianav.data.Pt
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class Projection(
    val distanceMeters: Double,
    val segmentIndex: Int,
    val segmentT: Double,
    val point: Pt,
    val alongMeters: Double
)

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val M_PER_DEG_LAT = 110_540.0
    private const val M_PER_DEG_LON_EQ = 111_320.0

    fun haversine(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLat = Math.toRadians(bLat - aLat)
        val dLon = Math.toRadians(bLon - aLon)
        val lat1 = Math.toRadians(aLat)
        val lat2 = Math.toRadians(bLat)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
    }

    fun haversine(a: Pt, b: Pt): Double = haversine(a.lat, a.lon, b.lat, b.lon)

    /** Clockwise bearing from north in degrees, 0..360. */
    fun bearing(from: Pt, to: Pt): Double {
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(to.lat)
        val dLon = Math.toRadians(to.lon - from.lon)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun cumulativeDistances(route: List<Pt>): DoubleArray {
        if (route.isEmpty()) return DoubleArray(0)
        val out = DoubleArray(route.size)
        for (i in 1 until route.size) {
            out[i] = out[i - 1] + haversine(route[i - 1], route[i])
        }
        return out
    }

    fun totalDistance(route: List<Pt>): Double =
        if (route.size < 2) 0.0 else cumulativeDistances(route).last()

    /** Nearest point on a polyline using local equirectangular projection per segment. */
    fun projectToPolyline(point: Pt, route: List<Pt>, cumulative: DoubleArray = cumulativeDistances(route)): Projection? {
        if (route.isEmpty()) return null
        if (route.size == 1) {
            return Projection(haversine(point, route[0]), 0, 0.0, route[0], 0.0)
        }
        var best: Projection? = null
        for (i in 0 until route.size - 1) {
            val a = route[i]
            val b = route[i + 1]
            val latMid = Math.toRadians((a.lat + b.lat) / 2.0)
            val kx = cos(latMid) * M_PER_DEG_LON_EQ
            val ky = M_PER_DEG_LAT
            val ax = (a.lon - point.lon) * kx
            val ay = (a.lat - point.lat) * ky
            val bx = (b.lon - point.lon) * kx
            val by = (b.lat - point.lat) * ky
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 <= 1e-9) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val pLat = a.lat + (b.lat - a.lat) * t
            val pLon = a.lon + (b.lon - a.lon) * t
            val p = Pt(pLat, pLon)
            val dist = haversine(point, p)
            if (best == null || dist < best!!.distanceMeters) {
                val segLen = cumulative[i + 1] - cumulative[i]
                best = Projection(
                    distanceMeters = dist,
                    segmentIndex = i,
                    segmentT = t,
                    point = p,
                    alongMeters = cumulative[i] + segLen * t
                )
            }
        }
        return best
    }

    fun distanceToPolyline(point: Pt, route: List<Pt>): Double =
        projectToPolyline(point, route)?.distanceMeters ?: Double.POSITIVE_INFINITY

    /** Interpolates a point and bearing at a cumulative distance along the route. */
    fun pointAtDistance(route: List<Pt>, cumulative: DoubleArray, distance: Double): Pt? {
        if (route.isEmpty()) return null
        if (route.size == 1 || distance <= 0.0) return route.first()
        val total = cumulative.last()
        if (distance >= total) return route.last()
        var lo = 0
        var hi = cumulative.size - 1
        while (lo + 1 < hi) {
            val mid = (lo + hi) / 2
            if (cumulative[mid] <= distance) lo = mid else hi = mid
        }
        val segLen = cumulative[lo + 1] - cumulative[lo]
        val t = if (segLen <= 1e-9) 0.0 else ((distance - cumulative[lo]) / segLen).coerceIn(0.0, 1.0)
        val a = route[lo]
        val b = route[lo + 1]
        return Pt(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
    }

    fun formatDistance(meters: Double): String {
        if (meters.isNaN() || meters.isInfinite()) return "—"
        val m = meters.coerceAtLeast(0.0)
        return when {
            m < 1000 -> "${(m / 10.0).toInt().coerceAtLeast(0) * 10} m"
            else -> "%.1f km".format(m / 1000.0)
        }
    }

    fun formatDistancePrecise(meters: Double): String {
        val m = meters.coerceAtLeast(0.0)
        return if (m < 1000) "${m.toInt()} m" else "%.1f km".format(m / 1000.0)
    }

    fun formatDuration(seconds: Double): String {
        if (seconds.isNaN() || seconds.isInfinite()) return "—"
        val s = seconds.toInt().coerceAtLeast(0)
        return when {
            s < 60 -> "1분 미만"
            s < 3600 -> "${s / 60}분"
            else -> "${s / 3600}시간 ${(s % 3600) / 60}분"
        }
    }

    fun formatEta(secondsRemaining: Double): String {
        val etaMs = System.currentTimeMillis() + (secondsRemaining * 1000).toLong()
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.KOREA)
        return fmt.format(java.util.Date(etaMs))
    }
}
