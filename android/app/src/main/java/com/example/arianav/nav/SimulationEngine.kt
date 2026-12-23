package com.example.arianav.nav

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.arianav.data.Pt
import com.example.arianav.data.RouteOption
import com.example.arianav.data.RouteStep
import com.example.arianav.util.GeoMath

data class SimulationState(
    val lat: Double,
    val lon: Double,
    val bearing: Float,
    val alongMeters: Double,
    val remainingMeters: Double,
    val remainingSeconds: Double,
    val speedKmh: Float,
    val progress: Float,
    val nextStep: RouteStep?,
    val nextStepDistanceMeters: Double,
    val multiplier: Int,
    val finished: Boolean
)

/**
 * Moves along the actual OSRM route polyline by interpolating distance, instead of
 * teleporting through a fixed demo point. Supports pause/resume and 1x/2x/5x/10x.
 */
class SimulationEngine(
    private val route: RouteOption,
    private val listener: Listener
) {
    interface Listener {
        fun onTick(state: SimulationState)
        fun onArrived(state: SimulationState)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val baseSpeedMps: Double = run {
        if (route.durationSeconds > 1.0 && route.distanceMeters > 1.0) {
            (route.distanceMeters / route.durationSeconds).coerceIn(6.5, 22.0)
        } else 11.1
    }
    private val totalMeters = route.cumulative.lastOrNull() ?: 0.0

    private var along = 0.0
    private var running = false
    private var paused = false
    private var finished = false
    private var lastUptime = 0L
    var multiplier: Int = 1
        private set

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running || paused || finished) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastUptime).coerceIn(0L, 250L)) / 1000.0
            lastUptime = now
            along += baseSpeedMps * multiplier * dt
            if (along >= totalMeters) {
                along = totalMeters
                finished = true
                running = false
                val state = buildState(finished = true)
                listener.onTick(state)
                listener.onArrived(state)
                return
            }
            listener.onTick(buildState(false))
            handler.postDelayed(this, 100L)
        }
    }

    val isRunning: Boolean get() = running
    val isPaused: Boolean get() = paused
    val isFinished: Boolean get() = finished

    fun start() {
        along = 0.0
        finished = false
        paused = false
        running = true
        lastUptime = SystemClock.uptimeMillis()
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    fun pause() {
        if (!running || finished) return
        paused = true
        handler.removeCallbacks(tickRunnable)
        listener.onTick(buildState(false))
    }

    fun resume() {
        if (!running || finished || !paused) return
        paused = false
        lastUptime = SystemClock.uptimeMillis()
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    fun togglePause() {
        if (paused) resume() else pause()
    }

    fun stop() {
        running = false
        paused = false
        handler.removeCallbacks(tickRunnable)
    }

    fun setMultiplier(value: Int) {
        multiplier = when {
            value <= 1 -> 1
            value <= 2 -> 2
            value <= 5 -> 5
            else -> 10
        }
        if (running && !paused && !finished) listener.onTick(buildState(false))
    }

    fun cycleMultiplier() {
        setMultiplier(
            when (multiplier) {
                1 -> 2
                2 -> 5
                5 -> 10
                else -> 1
            }
        )
    }

    fun currentState(): SimulationState = buildState(finished)

    private fun buildState(finished: Boolean): SimulationState {
        val d = along.coerceIn(0.0, totalMeters)
        val p = route.pointAt(d) ?: route.points.first()
        val ahead = route.pointAt((d + 8.0).coerceAtMost(totalMeters)) ?: p
        val behind = route.pointAt((d - 8.0).coerceAtLeast(0.0)) ?: p
        var bearing = GeoMath.bearing(behind, ahead).toFloat()
        if (GeoMath.haversine(behind, ahead) < 0.5) bearing = 0f
        val remaining = (totalMeters - d).coerceAtLeast(0.0)
        val remainingSeconds = if (baseSpeedMps > 0) remaining / baseSpeedMps else 0.0
        val step = route.nextStep(d)
        val stepDist = if (step != null) (step.alongStartMeters - d).coerceAtLeast(0.0) else remaining
        val speedKmh = if (finished) 0f else (baseSpeedMps * multiplier * 3.6).toFloat()
        return SimulationState(
            lat = p.lat,
            lon = p.lon,
            bearing = bearing.coerceIn(0f, 360f),
            alongMeters = d,
            remainingMeters = remaining,
            remainingSeconds = remainingSeconds,
            speedKmh = speedKmh,
            progress = if (totalMeters <= 0) 1f else (d / totalMeters).toFloat().coerceIn(0f, 1f),
            nextStep = step,
            nextStepDistanceMeters = stepDist,
            multiplier = multiplier,
            finished = finished
        )
    }
}
