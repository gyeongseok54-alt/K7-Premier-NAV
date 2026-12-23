package com.aria.nav

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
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
    private val ink = Color.rgb(28, 39, 52)
    private val blue = Color.rgb(0, 117, 235)

    private fun panel(color: Int = Color.WHITE, radius: Float = 18f): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = radius }

    private fun label(text: String, size: Float, color: Int = ink, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun chip(text: String, action: () -> Unit): TextView =
        label(text, 14f, ink, true).apply {
            gravity = Gravity.CENTER
            background = panel(Color.WHITE, 28f)
            elevation = 5f
            setPadding(18, 10, 18, 10)
            setOnClickListener { action() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.BLACK
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        MapLibre.getInstance(this)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager

        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(235, 240, 244)) }
        mapView = MapView(this)
        root.addView(mapView, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        mapView.onCreate(savedInstanceState)

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 10, 14, 4)
        }
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = panel(Color.WHITE, 16f)
            elevation = 8f
            setPadding(14, 2, 12, 2)
        }
        val mark = label("ARIA", 17f, blue, true)
        searchRow.addView(mark, LinearLayout.LayoutParams(-2, 54))
        val search = EditText(this).apply {
            hint = "어디로 갈까요?"
            textSize = 17f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setTextColor(ink)
            setHintTextColor(Color.GRAY)
            setPadding(12, 0, 8, 0)
        }
        searchRow.addView(search, LinearLayout.LayoutParams(0, 54, 1f))
        val mic = label("🎙", 21f, blue, true).apply {
            gravity = Gravity.CENTER
            setPadding(12, 0, 8, 0)
            setOnClickListener { Toast.makeText(this@MainActivity, "아리아 음성 기능은 개발 중입니다.", Toast.LENGTH_SHORT).show() }
        }
        searchRow.addView(mic, LinearLayout.LayoutParams(-2, 54))
        top.addView(searchRow)

        val shortcuts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 9, 0, 2)
        }
        listOf("집", "회사", "즐겨찾기", "최근 목적지").forEach { title ->
            val v = chip(title) {
                Toast.makeText(this@MainActivity, "${title}: 목적지 기능은 다음 단계에서 연결됩니다.", Toast.LENGTH_SHORT).show()
            }
            shortcuts.addView(v, LinearLayout.LayoutParams(0, 42, 1f).apply { setMargins(3, 0, 3, 0) })
        }
        top.addView(shortcuts)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val rightControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        rightControls.addView(chip("위치") { requestCurrentLocation() }, LinearLayout.LayoutParams(58, 48).apply { setMargins(0, 4, 0, 4) })
        rightControls.addView(chip("3D") {
            Toast.makeText(this@MainActivity, "3D 지도 전환은 다음 단계에서 연결됩니다.", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(58, 48).apply { setMargins(0, 4, 0, 4) })
        root.addView(rightControls, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            setMargins(0, 0, 12, 50)
        })

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = panel(Color.WHITE, 20f)
            elevation = 10f
            setPadding(14, 10, 14, 10)
        }
        status = label("지도 연결 중…", 12f, Color.DKGRAY)
        bottom.addView(status, LinearLayout.LayoutParams(-1, 24))
        val categories = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf("주유소", "주차장", "음식점", "카페", "편의점").forEach { title ->
            val v = label(title, 13f, ink, true).apply {
                gravity = Gravity.CENTER
                setPadding(5, 8, 5, 8)
                setOnClickListener { Toast.makeText(this@MainActivity, "${title} 검색은 장소 검색 API 연결 후 제공됩니다.", Toast.LENGTH_SHORT).show() }
            }
            categories.addView(v, LinearLayout.LayoutParams(0, 42, 1f))
        }
        bottom.addView(categories)
        val navButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val aria = Button(this).apply {
            text = "아리아"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(blue))
            setOnClickListener { Toast.makeText(this@MainActivity, "아리아 음성 기능은 개발 중입니다.", Toast.LENGTH_SHORT).show() }
        }
        navButtons.addView(aria, LinearLayout.LayoutParams(0, 48, 1f).apply { setMargins(4, 2, 4, 2) })
        val drive = Button(this).apply {
            text = "주행 시작"
            isAllCaps = false
            setOnClickListener { requestCurrentLocation() }
        }
        navButtons.addView(drive, LinearLayout.LayoutParams(0, 48, 1f).apply { setMargins(4, 2, 4, 2) })
        bottom.addView(navButtons)
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(10, 0, 10, 10)
        })

        mapView.getMapAsync { mapInstance ->
            map = mapInstance
            mapInstance.setStyle(Style.Builder().fromUri("asset://styles/osm-raster.json")) {
                mapInstance.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(37.5665, 126.9780))
                    .zoom(12.0)
                    .build()
                status.text = "지도 스타일 로드됨 · 온라인 지도 타일 연결 확인 중"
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
            if (provider == null) { status.text = "위치 서비스가 꺼져 있습니다."; return }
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
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), 16.0))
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
    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); mapView.onSaveInstanceState(outState) }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
    override fun onDestroy() { mapView.onDestroy(); try { locationManager.removeUpdates(this) } catch (_: Exception) {}; super.onDestroy() }
}
