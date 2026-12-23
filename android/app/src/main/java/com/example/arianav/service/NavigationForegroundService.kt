package com.example.arianav.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.arianav.MainActivity
import com.example.arianav.R
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Real GPS driving foreground service. Publishes fixes through [NavigationBus]
 * so the activity can run route progress, deviation and reroute logic.
 */
class NavigationForegroundService : Service() {

    private lateinit var fused: FusedLocationProviderClient
    private var destination: String = "목적지"
    private var updating = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location: Location = result.lastLocation ?: return
            NavigationBus.emit(
                NavLocation(
                    lat = location.latitude,
                    lon = location.longitude,
                    speedMps = if (location.hasSpeed()) location.speed else 0f,
                    bearing = if (location.hasBearing()) location.bearing else 0f,
                    accuracy = if (location.hasAccuracy()) location.accuracy else 0f,
                    timestamp = location.time
                )
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopNavigation()
                return START_NOT_STICKY
            }
            else -> {
                destination = intent?.getStringExtra(EXTRA_DESTINATION)?.takeIf { it.isNotBlank() } ?: "목적지"
                if (!hasLocationPermission()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                    } else {
                        startForeground(NOTIFICATION_ID, buildNotification())
                    }
                } catch (_: Exception) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startLocationUpdates()
            }
        }
        return START_STICKY
    }

    private fun startLocationUpdates() {
        if (updating) return
        if (!hasLocationPermission()) return
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .setMinUpdateDistanceMeters(1f)
            .setWaitForAccurateLocation(false)
            .build()
        try {
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
            updating = true
            NavigationBus.running = true
        } catch (_: SecurityException) {
            stopNavigation()
        }
    }

    private fun stopNavigation() {
        if (updating) {
            try {
                fused.removeLocationUpdates(callback)
            } catch (_: Exception) {
            }
        }
        updating = false
        NavigationBus.running = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.navigation_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "아리아 내비게이션 실제 GPS 주행 안내"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            11,
            Intent(this, NavigationForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_navigation)
            .setContentTitle("아리아 내비 주행 중")
            .setContentText("$destination 방면 · 실제 GPS 위치를 사용합니다")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(open)
            .addAction(R.drawable.ic_stop, "주행 종료", stop)
            .build()
    }

    override fun onDestroy() {
        if (updating) {
            try {
                fused.removeLocationUpdates(callback)
            } catch (_: Exception) {
            }
        }
        updating = false
        NavigationBus.running = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.arianav.action.START_NAVIGATION"
        const val ACTION_STOP = "com.example.arianav.action.STOP_NAVIGATION"
        const val EXTRA_DESTINATION = "destination"
        private const val CHANNEL_ID = "arianav_navigation"
        private const val NOTIFICATION_ID = 1201
    }
}
