package com.aria.nav

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.core.app.ActivityCompat
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style

class MainActivity : android.app.Activity(), LocationListener {
    private lateinit var mapView: MapView
    private lateinit var status: TextView
    private lateinit var locationManager: LocationManager
    private var map: MapLibreMap? = null
    private val permissionCode = 410

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(246, 248, 250))
            setPadding(12, 10, 12, 8)
        }
        val header = TextView(this).apply {
            text = "아리아 내비게이션"
            textSize = 24f
            setTextColor(Color.rgb(20, 43, 60))
            setPadding(4, 2, 4, 8)
        }
        root.addView(header)

        val search = EditText(this).apply {
            hint = "목적지 또는 주소 검색 (검색 기능 준비 중)"
            singleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            textSize = 16f
            setPadding(14, 8, 14, 8)
            setBackgroundColor(Color.WHITE)
        }
        root.addView(search, LinearLayout.LayoutParams(-1, 52))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun action(label: String, onTap: () -> Unit) {
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                setOnClickListener { onTap() }
            }
            actions.addView(b, LinearLayout.LayoutParams(0, 48, 1f).apply {
                setMargins(2, 5, 2, 5)
            })
        }
        action("현재 위치") { requestCurrentLocation() }
        action("모의 주행") {
            status.text = "모의 주행은 실제 도로 경로 연결 후 활성화됩니다."
            Toast.makeText(this, "경로 엔진 연결이 필요합니다.", Toast.LENGTH_SHORT).show()
        }
        action("실제 주행") { requestCurrentLocation() }
        action("아리아 듣기") {
            status.text = "아리아 음성 명령 기능은 다음 개발 단계에서 연결됩니다."
            Toast.makeText(this, "음성 비서 기능 준비 중입니다.", Toast.LENGTH_SHORT).show()
        }
        root.addView(actions)

        status = TextView(this).apply {
            text = "온라인 지도 연결 중…"
            textSize = 13f
            setTextColor(Color.rgb(50, 67, 80))
            setPadding(5, 5, 5, 5)
        }
        root.addView(status)

        mapView = MapView(this)
        root.addView(mapView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { mapInstance ->
            map = mapInstance
            mapInstance.setStyle(Style.Builder().fromUri("asset://styles/osm-raster.json")) { style ->
                mapInstance.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(37.5665, 126.9780))
                    .zoom(12.0)
                    .build()
                status.text = "지도 스타일 준비 완료 · OpenStreetMap 타일을 불러오는 중"
            }
        }
    }

    private fun requestCurrentLocation() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), permissionCode)
            return
        }
        try {
            val provider = when {
                locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> null
            }
            if (provider == null) {
                status.text = "위치 서비스가 꺼져 있습니다. 태블릿 위치 설정을 확인하세요."
                return
            }
            locationManager.getLastKnownLocation(provider)?.let { onLocationChanged(it) }
            locationManager.requestLocationUpdates(provider, 2000L, 2f, this)
            status.text = "현재 위치를 확인하고 있습니다…"
        } catch (e: SecurityException) {
            status.text = "위치 권한이 필요합니다."
        } catch (e: Exception) {
            status.text = "위치 확인 실패: ${e.localizedMessage ?: "알 수 없는 오류"}"
        }
    }

    override fun onLocationChanged(location: Location) {
        val target = LatLng(location.latitude, location.longitude)
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 16.0))
        status.text = "현재 위치 수신 · 정확도 약 ${location.accuracy.toInt()}m"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionCode && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) requestCurrentLocation()
        else status.text = "현재 위치를 사용하려면 위치 권한을 허용해야 합니다."
    }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); mapView.onResume() }
    override fun onPause() { mapView.onPause(); super.onPause() }
    override fun onStop() { mapView.onStop(); super.onStop() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); mapView.onSaveInstanceState(outState) }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onDestroy() { mapView.onDestroy(); try { locationManager.removeUpdates(this) } catch (_: Exception) {}; super.onDestroy() }
}
