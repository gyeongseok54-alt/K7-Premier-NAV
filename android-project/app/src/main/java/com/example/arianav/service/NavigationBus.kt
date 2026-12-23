package com.example.arianav.service

/** Lightweight same-process bridge between foreground services and the visible activity. */
data class NavLocation(
    val lat: Double,
    val lon: Double,
    val speedMps: Float,
    val bearing: Float,
    val accuracy: Float,
    val timestamp: Long = System.currentTimeMillis()
)

object NavigationBus {
    @Volatile
    var running: Boolean = false

    @Volatile
    var listener: ((NavLocation) -> Unit)? = null

    fun emit(location: NavLocation) {
        listener?.invoke(location)
    }
}
