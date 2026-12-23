package com.example.arianav

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.arianav.data.AppPreferences
import com.example.arianav.data.FuelPriceRepository
import com.example.arianav.data.HighwayItem
import com.example.arianav.data.HighwayRepository
import com.example.arianav.data.HighwayType
import com.example.arianav.data.KoreanRouteRepository
import com.example.arianav.data.NearbyCategory
import com.example.arianav.data.Place
import com.example.arianav.data.Pt
import com.example.arianav.data.RouteFetchResult
import com.example.arianav.data.RouteKind
import com.example.arianav.data.RouteOption
import com.example.arianav.data.RouteRepository
import com.example.arianav.data.RouteStep
import com.example.arianav.data.SafetyPoint
import com.example.arianav.data.SafetyRepository
import com.example.arianav.data.SafetyType
import com.example.arianav.data.SavedPlace
import com.example.arianav.data.SearchRepository
import com.example.arianav.data.WeatherNow
import com.example.arianav.data.WeatherRepository
import com.example.arianav.databinding.ActivityMainBinding
import com.example.arianav.nav.SimulationEngine
import com.example.arianav.nav.SimulationState
import com.example.arianav.service.AriaWakeService
import com.example.arianav.service.NavLocation
import com.example.arianav.service.NavigationBus
import com.example.arianav.service.NavigationForegroundService
import com.example.arianav.ui.OfflineMapActivity
import com.example.arianav.ui.SearchAdapter
import com.example.arianav.ui.SettingsActivity
import com.example.arianav.util.ChosungMatcher
import com.example.arianav.util.GeoMath
import com.example.arianav.util.MapStyleStyler
import com.example.arianav.util.ManeuverFormatter
import com.example.arianav.util.ManeuverKind
import com.example.arianav.voice.AriaAssistant
import com.example.arianav.voice.AriaCommandParser
import com.example.arianav.voice.AriaLlmClient
import com.example.arianav.voice.GuidanceSpeaker
import com.example.arianav.voice.LlmAskResult
import com.example.arianav.voice.VoiceCommand
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.WellKnownTileServer
import org.maplibre.android.annotations.Icon
import org.maplibre.android.annotations.IconFactory
import org.maplibre.android.annotations.Marker
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineBlur
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolPlacement
import org.maplibre.android.style.layers.PropertyFactory.symbolSpacing
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: AppPreferences
    private val searchRepository = SearchRepository()
    private val routeRepository = RouteRepository()
    private val koreanRouteRepository = KoreanRouteRepository(routeRepository)
    private val safetyRepository = SafetyRepository()
    private val fuelPriceRepository = FuelPriceRepository()
    private val highwayRepository = HighwayRepository()
    private val weatherRepository = WeatherRepository()

    // v1.2.3 state: route source/notice, Gen5W home overlay, highway mode
    private var routeSource: String = "OSRM"
    private var routeNotice: String? = null
    private var roadLabelsPref: Boolean = false
    private var homeVisible = false
    private var homeClockJob: Job? = null
    private var weatherJob: Job? = null
    private var weatherCache: WeatherNow? = null
    private var weatherCacheAt = 0L
    private var weatherCacheLat = 0.0
    private var weatherCacheLon = 0.0
    private var highwayItems: List<HighwayItem> = emptyList()
    private var highwayJob: Job? = null
    private var highwayMode = false
    private var highwayRestOnly = false
    private var highwayCurrentAlong = 0.0
    private var highwayLastRenderKey = ""
    private var highwayLastRenderAt = 0L
    private var highwayLoading = false

    private lateinit var speaker: GuidanceSpeaker
    private lateinit var aria: AriaAssistant
    private lateinit var llmClient: AriaLlmClient
    private lateinit var searchAdapter: SearchAdapter

    private var map: MapLibreMap? = null
    private var mapReady = false
    private var styleReady = false
    private var styleIsNight = false

    private var is3D = true
    private var northLocked = false

    private var currentLat: Double? = null
    private var currentLon: Double? = null
    private var simLat: Double? = null
    private var simLon: Double? = null

    private var currentLocationMarker: Marker? = null
    private var originMarker: Marker? = null
    private var destinationMarker: Marker? = null
    private val iconCache = mutableMapOf<Int, Icon>()

    private var selectedDestination: Place? = null
    private var selectedOrigin: Pt? = null
    private var routes: List<RouteOption> = emptyList()
    private var selectedRouteIndex = 0
    private var routeLoading = false
    private val selectedRoute: RouteOption? get() = routes.getOrNull(selectedRouteIndex)

    private var searchPanelOpen = false
    private var searchJob: Job? = null
    private var activeQuery: String = ""
    private var activeCategory: NearbyCategory? = null
    private var categoryCenter: Pt? = null
    private var assignmentMode: AssignmentSlot? = null
    private var currentResults: List<Place> = emptyList()

    private var simulationEngine: SimulationEngine? = null
    private var navigationActive = false
    private var simulationMode = false
    private var rerouting = false
    private var lastRerouteAt = 0L
    private var pendingOriginCallback: ((Pt) -> Unit)? = null
    private var pendingLocate = false
    private var pendingStartReal = false
    private var pendingRealAfterNotif = false
    private var pendingStartAria = false
    private var wakeReceiverRegistered = false

    // Aria AI (LLM) state
    private var llmJob: Job? = null
    private var assistantBannerJob: Job? = null
    private var statusBarInset = 0
    private var currentAreaSummary: String? = null
    private var areaSummaryAt: Pt? = null
    private var lastRemainingMeters: Double? = null
    private var lastRemainingSeconds: Double? = null

    // v1.2.0 state: origin description, safety alerts, nav map style, heading
    private var originLabel: String = "지도 중심"
    private var navStylePref: Boolean = true
    private var safetyAlertsPref: Boolean = true
    private var currentHeading: Float = 0f
    private var safetyPoints: List<SafetyPoint> = emptyList()
    private val safetyMarkers = mutableListOf<Marker>()
    private val alertedSafetyKeys = mutableSetOf<String>()
    private var safetyJob: Job? = null
    private var safetyBannerJob: Job? = null
    private var speedLimitJob: Job? = null
    private var clockJob: Job? = null
    private var currentSpeedLimit: Int? = null
    private var lastSpeedLimitAt: Long = 0L

    private enum class AssignmentSlot { HOME, COMPANY }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true || hasLocationPermission()
        val originCallback = pendingOriginCallback
        pendingOriginCallback = null
        if (granted) {
            if (pendingLocate) {
                pendingLocate = false
                locateMe()
            }
            originCallback?.let { fetchLocationForOrigin(it) }
            if (pendingStartReal) {
                pendingStartReal = false
                startRealDriving()
            }
        } else {
            pendingLocate = false
            if (originCallback != null) {
                originLabel = mapCenterLabel()
                originCallback.invoke(mapCenter())
                toast("위치 권한이 없어 $originLabel 을 출발지로 사용합니다.")
            }
            if (pendingStartReal) {
                pendingStartReal = false
                showLocationPermissionDialog()
            }
        }
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (pendingStartAria || isFinishing.not()) startAriaListeningInternal()
        } else {
            updateVoiceStatus("마이크 권한 필요")
            toast("아리아 음성 명령에는 마이크 권한이 필요합니다.")
        }
        pendingStartAria = false
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (pendingRealAfterNotif) {
            pendingRealAfterNotif = false
            beginRealDriving()
        }
    }

    private val wakeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action != AriaWakeService.ACTION_WAKE) return
            val extra = intent.getStringExtra(AriaWakeService.EXTRA_COMMAND).orEmpty().trim()
            if (extra.isNotBlank()) {
                val command = AriaCommandParser.parse(extra)
                handleVoiceCommand(command, "아리아 $extra")
            } else {
                startAriaListeningInternal()
            }
        }
    }

    // Startup / crash-safety state
    private var safeMode = false
    private var mapView: MapView? = null
    private var mapViewCreated = false
    private var mapInitError: String? = null
    private var crashDialogShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // If the previous launch died before the map engine finished starting, switch to Safe Mode
        // automatically so the app opens instead of crash-looping.
        val previousPending = AriaApplication.beginStartup(this)
        safeMode = AriaApplication.isSafeMode(this) || previousPending
        if (previousPending && !AriaApplication.isSafeMode(this)) {
            AriaApplication.setSafeMode(this, true)
        }
        try {
            initActivity(savedInstanceState)
        } catch (t: Throwable) {
            AriaApplication.recordStartupError(this, t, "MainActivity 시작 실패")
            try {
                showEmergencyScreen(t)
            } catch (_: Throwable) {
                finish()
            }
            return
        }
        b.root.post { maybeShowCrashDialog() }
    }

    private fun initActivity(savedInstanceState: Bundle?) {
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        prefs = AppPreferences(this)
        llmClient = AriaLlmClient(prefs)
        is3D = prefs.use3D
        styleIsNight = prefs.nightMode
        navStylePref = prefs.navMapStyle
        safetyAlertsPref = prefs.safetyAlerts
        roadLabelsPref = prefs.showRoadLabels
        b.btn3D.text = if (is3D) "3D" else "2D"

        // Restore last known real location (never a fixed demo point).
        if (prefs.lastLat != null && prefs.lastLon != null) {
            currentLat = prefs.lastLat
            currentLon = prefs.lastLon
        }

        setupWindow()
        setupSearch()
        setupListeners()
        setupHome()
        setupBackNavigation()

        speaker = GuidanceSpeaker(this, prefs)
        aria = AriaAssistant(
            this,
            onState = { state -> runOnUiThread { updateVoiceStatus(state) } },
            onResult = { command, heard -> runOnUiThread { handleVoiceCommand(command, heard) } }
        )

        try {
            NavigationBus.listener = { location -> runOnUiThread { handleRealLocation(location) } }
        } catch (_: Throwable) {
        }
        registerWakeReceiver()
        adjustResponsiveWidths()

        if (safeMode) {
            AriaApplication.markStartupComplete(this)
            showMapNotice(
                "안전 모드로 실행 중입니다. 지도 엔진을 건너뛰어 앱이 종료되지 않도록 했습니다.\n" +
                    "아래 버튼을 누르면 정상 모드로 다시 시작합니다."
            )
            b.btnRetryMap.text = "정상 모드로 다시 시작"
        } else {
            setupMap(savedInstanceState)
        }

        // v1.2.3: 설정(기본 ON)에 따라 앱 시작 시 Gen5W 스타일 홈 화면을 먼저 보여 줍니다.
        // 지도는 그대로 뒤에서 초기화되므로 전환은 즉시(뷰 레이어 교체)입니다.
        if (prefs.homeOnStart && savedInstanceState == null) {
            b.root.post {
                if (!isFinishing && !isDestroyed && !navigationActive) showHomeOverlay()
            }
        }
    }

    /** Shows a dismiss-less notice in the map banner area (used for Safe Mode / map failures). */
    private fun showMapNotice(message: String) {
        try {
            b.mapLoadingBanner.visibility = View.GONE
            b.mapErrorBanner.visibility = View.VISIBLE
            b.mapErrorText.text = message
            b.mapErrorText.setTextIsSelectable(true)
        } catch (_: Throwable) {
        }
    }

    private fun onMapInitFailure(prefix: String, t: Throwable) {
        mapReady = false
        styleReady = false
        mapInitError = "$prefix: ${t.javaClass.simpleName}: ${t.message.orEmpty()}"
        AriaApplication.markStartupComplete(this)
        showMapNotice("지도를 시작하지 못했습니다. 앱은 지도 없이 계속 사용할 수 있습니다.\n$mapInitError")
        try {
            b.btnRetryMap.text = "정상 모드로 다시 시작"
        } catch (_: Throwable) {
        }
    }

    private fun onRetryMapClicked() {
        if (safeMode || mapInitError != null || !mapViewCreated) {
            exitSafeModeAndRestart()
        } else {
            loadStyle()
        }
    }

    private fun exitSafeModeAndRestart() {
        AriaApplication.setSafeMode(this, false)
        AriaApplication.markStartupComplete(this)
        AriaApplication.clearCrashReport(this)
        recreate()
    }

    private fun maybeShowCrashDialog() {
        if (crashDialogShown || isFinishing) return
        val report = AriaApplication.readCrashReport(this) ?: return
        crashDialogShown = true
        try {
            val dialog = AlertDialog.Builder(this)
                .setTitle("이전 실행에서 오류가 발생했습니다")
                .setMessage(report)
                .setPositiveButton("안전 모드로 계속") { _, _ ->
                    AriaApplication.setSafeMode(this, true)
                    AriaApplication.markStartupComplete(this)
                    AriaApplication.clearCrashReport(this)
                    recreate()
                }
                .setNeutralButton("오류 내용 복사") { _, _ ->
                    copyToClipboard(report)
                    AriaApplication.clearCrashReport(this)
                    toast("오류 내용을 복사했습니다. 설정에서 확인하세요.")
                }
                .setNegativeButton("닫기") { _, _ ->
                    AriaApplication.clearCrashReport(this)
                }
                .create()
            dialog.show()
            try {
                dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
            } catch (_: Throwable) {
            }
        } catch (_: Throwable) {
            AriaApplication.clearCrashReport(this)
        }
    }

    private fun copyToClipboard(text: String) {
        try {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("AriaNav crash report", text))
        } catch (_: Throwable) {
        }
    }

    /** Last-resort screen shown when the main layout itself cannot be inflated. */
    private fun showEmergencyScreen(error: Throwable) {
        val sw = java.io.StringWriter()
        error.printStackTrace(java.io.PrintWriter(sw))
        val report = sw.toString()
        val scroll = android.widget.ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(48), dp(18), dp(24))
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.surface_soft))
        }
        val title = TextView(this).apply {
            text = "아리아 내비를 시작하지 못했습니다"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val hint = TextView(this).apply {
            text = "아래 오류 내용을 길게 눌러 복사해 보내 주세요. 안전 모드로 다시 시작하면 지도 엔진을 건너뛰고 앱을 열 수 있습니다."
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            setPadding(0, dp(8), 0, dp(8))
        }
        val detail = TextView(this).apply {
            text = report
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val retry = android.widget.Button(this).apply {
            text = "다시 시도"
            setOnClickListener { recreate() }
        }
        val safe = android.widget.Button(this).apply {
            text = "안전 모드로 다시 시작"
            setOnClickListener {
                AriaApplication.setSafeMode(this@MainActivity, true)
                AriaApplication.markStartupComplete(this@MainActivity)
                recreate()
            }
        }
        val copy = android.widget.Button(this).apply {
            text = "오류 내용 복사"
            setOnClickListener { copyToClipboard(report); toast("오류 내용을 복사했습니다.") }
        }
        box.addView(title)
        box.addView(hint)
        box.addView(detail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)))
        box.addView(retry, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(safe, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(copy, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.addView(box)
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        if (::b.isInitialized) mapView?.let { mv -> safeMapCall("시작") { mv.onStart() } }
    }

    override fun onResume() {
        super.onResume()
        if (!::b.isInitialized || !::prefs.isInitialized) return
        mapView?.let { mv -> safeMapCall("재개") { mv.onResume() } }
        try {
            val pref3d = prefs.use3D
            if (pref3d != is3D) {
                is3D = pref3d
                b.btn3D.text = if (is3D) "3D" else "2D"
                if (!navigationActive) map?.animateCamera(CameraUpdateFactory.tiltTo(if (is3D) 52.0 else 0.0))
            }
            if (prefs.nightMode != styleIsNight || prefs.navMapStyle != navStylePref || prefs.showRoadLabels != roadLabelsPref) {
                loadStyle()
            }
            if (prefs.safetyAlerts != safetyAlertsPref) {
                safetyAlertsPref = prefs.safetyAlerts
                if (!safetyAlertsPref) {
                    safetyJob?.cancel()
                    safetyPoints = emptyList()
                    alertedSafetyKeys.clear()
                    hideSafetyBanner()
                } else {
                    loadSafetyPoints()
                }
                refreshMarkers()
            }
            if (prefs.wakeEnabled) ensureWakeService()
            startClockTicker()
            if (homeVisible) {
                updateHomeClock()
                startHomeClockTicker()
                refreshHomeWeather()
            }
        } catch (_: Throwable) {
        }
    }

    override fun onPause() {
        try {
            clockJob?.cancel()
            homeClockJob?.cancel()
        } catch (_: Throwable) {
        }
        mapView?.let { mv ->
            try {
                mv.onPause()
            } catch (_: Throwable) {
            }
        }
        super.onPause()
    }

    override fun onStop() {
        mapView?.let { mv ->
            try {
                mv.onStop()
            } catch (_: Throwable) {
            }
        }
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView?.let { mv ->
            try {
                mv.onLowMemory()
            } catch (_: Throwable) {
            }
        }
    }

    override fun onDestroy() {
        try {
            simulationEngine?.stop()
        } catch (_: Throwable) {
        }
        simulationEngine = null
        try {
            homeClockJob?.cancel()
            weatherJob?.cancel()
            highwayJob?.cancel()
        } catch (_: Throwable) {
        }
        if (::aria.isInitialized) {
            try {
                aria.destroy()
            } catch (_: Throwable) {
            }
        }
        if (::speaker.isInitialized) {
            try {
                speaker.shutdown()
            } catch (_: Throwable) {
            }
        }
        try {
            if (NavigationBus.listener != null) NavigationBus.listener = null
        } catch (_: Throwable) {
        }
        if (wakeReceiverRegistered) {
            try {
                unregisterReceiver(wakeReceiver)
            } catch (_: Exception) {
            }
            wakeReceiverRegistered = false
        }
        mapView?.let { mv ->
            try {
                mv.onDestroy()
            } catch (_: Throwable) {
            }
        }
        mapView = null
        mapViewCreated = false
        // A normal finish (user closed the app after startup) should not trigger Safe Mode next time.
        if (isFinishing && !isChangingConfigurations) {
            AriaApplication.markStartupComplete(this)
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView?.let { mv ->
            try {
                mv.onSaveInstanceState(outState)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::b.isInitialized) {
            try {
                adjustResponsiveWidths()
            } catch (_: Throwable) {
            }
        }
    }

    private fun safeMapCall(label: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            mapViewCreated = false
            onMapInitFailure("지도 $label 처리 오류", t)
        }
    }

    private fun registerWakeReceiver() {
        if (wakeReceiverRegistered) return
        try {
            ContextCompat.registerReceiver(
                this,
                wakeReceiver,
                IntentFilter(AriaWakeService.ACTION_WAKE),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            wakeReceiverRegistered = true
        } catch (_: Throwable) {
            wakeReceiverRegistered = false
        }
    }

    // ---------------------------------------------------------------- Window / layout

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            statusBarInset = bars.top
            b.topContainer.setPadding(dp(12), dp(10) + bars.top, dp(12), 0)
            applyTopOffsets()
            b.routePreviewCard.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = dp(14) + bars.bottom
            }
            b.navBottomBar.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = 0
                marginStart = 0
                marginEnd = 0
            }
            b.navBottomBar.setPadding(dp(6), dp(6), dp(6), dp(6) + bars.bottom)
            b.slimTopBar.setPadding(dp(12), dp(6) + bars.top, dp(12), dp(6))
            b.mapLocationPill.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = dp(72) + bars.bottom
            }
            b.rightControls.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                marginEnd = dp(12) + bars.right
            }
            b.searchPanel.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                topMargin = dp(12) + bars.top
                bottomMargin = dp(12) + bars.bottom
                marginEnd = dp(12) + bars.right
            }
            try {
                b.homeContent.setPadding(dp(20), dp(16) + bars.top, dp(20), dp(16) + bars.bottom)
            } catch (_: Throwable) {
            }
            insets
        }
        ViewCompat.requestApplyInsets(b.root)
    }

    /** Keeps the guidance card and map banners below the top bar and the AI reply card. */
    private fun applyTopOffsets() {
        val extra = if (b.assistantCard.visibility == View.VISIBLE) dp(92) else 0
        b.leftHudStack.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            topMargin = dp(50) + statusBarInset
        }
        b.safetyBanner.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            topMargin = dp(50) + statusBarInset
        }
        b.mapLoadingBanner.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            topMargin = dp(118) + statusBarInset + extra
        }
        b.mapErrorBanner.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            topMargin = dp(112) + statusBarInset + extra
        }
    }

    private fun adjustResponsiveWidths() {
        val screenWidthPx = resources.displayMetrics.widthPixels
        val screenWidthDp = resources.configuration.screenWidthDp
        b.searchPanel.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            width = if (screenWidthDp >= 600) dp(minOf(440, (screenWidthDp * 0.42f).toInt()))
            else screenWidthPx - dp(16)
        }
        b.leftHudStack.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            width = minOf(dp(390), (screenWidthPx * 0.48f).toInt())
        }
        b.routePreviewCard.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            width = minOf(dp(460), screenWidthPx - dp(24))
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    homeVisible -> hideHomeOverlay()
                    searchPanelOpen -> closeSearchPanel()
                    navigationActive -> confirmStopNavigation()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    // ---------------------------------------------------------------- Map

    private fun setupMap(savedInstanceState: Bundle?) {
        // MapLibre must be initialized before a MapView is created. The layout now only has
        // an empty FrameLayout (mapContainer), so binding inflation never touches MapLibre.
        // The 3-arg overload is idempotent: calling it again after an Activity relaunch
        // simply re-applies the tile server options without recreating the engine.
        try {
            MapLibre.getInstance(applicationContext, null, WellKnownTileServer.MapLibre)
        } catch (t: Throwable) {
            onMapInitFailure("지도 엔진을 초기화하지 못했습니다", t)
            return
        }
        try {
            val mv = MapView(this)
            mv.addOnDidFailLoadingMapListener { error ->
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    try {
                        styleReady = false
                        b.mapLoadingBanner.visibility = View.GONE
                        b.mapErrorBanner.visibility = View.VISIBLE
                        b.mapErrorText.text = "지도를 불러오지 못했습니다. 인터넷 연결을 확인한 뒤 재시도해 주세요.\n${error.take(140)}"
                    } catch (_: Throwable) {
                    }
                }
            }
            mv.addOnDidFinishLoadingStyleListener { }
            b.mapContainer.addView(
                mv,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            mapView = mv
            mv.onCreate(savedInstanceState)
            mapViewCreated = true
            mv.getMapAsync { mapLibreMap ->
                try {
                    map = mapLibreMap
                    mapReady = true
                    mapLibreMap.uiSettings.isCompassEnabled = false
                    mapLibreMap.uiSettings.isLogoEnabled = true
                    mapLibreMap.uiSettings.isAttributionEnabled = true
                    mapLibreMap.uiSettings.setAttributionMargins(dp(10), 0, 0, dp(112))
                    mapLibreMap.uiSettings.setLogoMargins(dp(10), 0, 0, dp(58))
                    mapLibreMap.setMinZoomPreference(5.0)
                    mapLibreMap.setMaxZoomPreference(20.0)
                    val hasLast = prefs.lastLat != null && prefs.lastLon != null
                    // GPS 이력이 없으면 기본 위치는 서울시청(37.5665, 126.9780)입니다.
                    val startTarget = if (hasLast) LatLng(prefs.lastLat!!, prefs.lastLon!!) else LatLng(37.5665, 126.9780)
                    val startZoom = if (hasLast) 13.5 else 12.0
                    mapLibreMap.cameraPosition = CameraPosition.Builder()
                        .target(startTarget)
                        .zoom(startZoom)
                        .tilt(if (is3D) 52.0 else 0.0)
                        .bearing(0.0)
                        .build()
                    mapLibreMap.addOnMapClickListener {
                        // Tapping the map dismisses the keyboard but never changes the route.
                        hideKeyboard()
                        false
                    }
                    loadStyle()
                    refreshMarkers()
                    // Map object is up: a later native crash is no longer a startup loop.
                    AriaApplication.markStartupComplete(this)
                } catch (t: Throwable) {
                    onMapInitFailure("지도 초기화 중 오류", t)
                }
            }
        } catch (t: Throwable) {
            mapViewCreated = false
            mapView = null
            onMapInitFailure("지도 화면을 초기화하지 못했습니다", t)
        }
    }

    private fun loadStyle() {
        if (safeMode || mapInitError != null) return
        val m = map ?: return
        try {
            styleReady = false
            styleIsNight = prefs.nightMode
            b.mapLoadingBanner.visibility = View.VISIBLE
            b.mapErrorBanner.visibility = View.GONE
            val url = if (styleIsNight) STYLE_NIGHT else STYLE_DAY
            m.setStyle(Style.Builder().fromUri(url)) { style ->
                try {
                    styleReady = true
                    b.mapLoadingBanner.visibility = View.GONE
                    b.mapErrorBanner.visibility = View.GONE
                    // v1.2.0: 내비게이션 전용 지도 색상/도로 위계 + 한글 지명 우선 (모두 내부 try/catch)
                    // v1.2.3: 도로 시인성 강화 + 도로명 라벨은 설정값(기본 OFF)에 따라 숨김/표시
                    MapStyleStyler.apply(style, styleIsNight, prefs.navMapStyle, prefs.showRoadLabels)
                    navStylePref = prefs.navMapStyle
                    roadLabelsPref = prefs.showRoadLabels
                    setupRouteLayers(style)
                    updateRouteLayers()
                    refreshMarkers()
                    AriaApplication.markStartupComplete(this)
                } catch (t: Throwable) {
                    onMapInitFailure("지도 스타일 적용 중 오류", t)
                }
            }
        } catch (t: Throwable) {
            onMapInitFailure("지도 스타일을 불러오지 못했습니다", t)
        }
    }

    private fun setupRouteLayers(style: Style) {
        if (style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE) == null) {
            style.addSource(GeoJsonSource(ROUTE_SOURCE, emptyFeatureCollection()))
        }
        if (style.getSourceAs<GeoJsonSource>(ROUTE_ALT_SOURCE) == null) {
            style.addSource(GeoJsonSource(ROUTE_ALT_SOURCE, emptyFeatureCollection()))
        }
        // 대안 경로: 부드러운 슬레이트 그레이 + 얇은 흰 외곽선 (활성 경로 아래에 깔림)
        if (style.getLayer(ROUTE_ALT_CASING_LAYER) == null) {
            style.addLayer(
                LineLayer(ROUTE_ALT_CASING_LAYER, ROUTE_ALT_SOURCE).withProperties(
                    lineColor("#FFFFFF"),
                    lineWidth(zoomWidth(10 to 4.0, 14 to 7.0, 17 to 10.0, 19 to 13.0)),
                    lineOpacity(0.85f),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
        }
        if (style.getLayer(ROUTE_ALT_LAYER) == null) {
            style.addLayer(
                LineLayer(ROUTE_ALT_LAYER, ROUTE_ALT_SOURCE).withProperties(
                    lineColor("#8B98A9"),
                    lineWidth(zoomWidth(10 to 2.0, 14 to 4.5, 17 to 6.5, 19 to 9.0)),
                    lineOpacity(0.94f),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
        }
        // 활성 경로 (v1.2.0 사진 기준): 넓은 반투명 블루 글로우 → 진한 블루 바디(#007BFF) → 밝은 시안 코어(#58C4FF)
        if (style.getLayer(ROUTE_GLOW_LAYER) == null) {
            style.addLayer(
                LineLayer(ROUTE_GLOW_LAYER, ROUTE_SOURCE).withProperties(
                    lineColor("#1A73FF"),
                    lineWidth(zoomWidth(10 to 10.0, 14 to 20.0, 17 to 30.0, 19 to 38.0)),
                    lineOpacity(0.35f),
                    lineBlur(zoomWidth(10 to 3.0, 14 to 7.0, 17 to 11.0, 19 to 14.0)),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
        }
        if (style.getLayer(ROUTE_CASING_LAYER) == null) {
            style.addLayer(
                LineLayer(ROUTE_CASING_LAYER, ROUTE_SOURCE).withProperties(
                    lineColor("#0048B5"),
                    lineWidth(zoomWidth(10 to 5.0, 14 to 10.5, 17 to 16.0, 19 to 20.5)),
                    lineOpacity(2f.coerceAtMost(1f)),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
        }
        if (style.getLayer(ROUTE_LAYER) == null) {
            style.addLayer(
                LineLayer(ROUTE_LAYER, ROUTE_SOURCE).withProperties(
                    lineColor("#007BFF"),
                    lineWidth(zoomWidth(10 to 4.0, 14 to 8.5, 17 to 13.0, 19 to 17.0)),
                    lineOpacity(1f),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
        }
        if (style.getLayer(ROUTE_CORE_LAYER) == null) {
            style.addLayer(
                LineLayer(ROUTE_CORE_LAYER, ROUTE_SOURCE).withProperties(
                    lineColor("#58C4FF"),
                    lineWidth(zoomWidth(10 to 1.2, 14 to 2.8, 17 to 4.6, 19 to 6.2)),
                    lineOpacity(0.95f),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
        }
        // v1.2.3: 활성 블루 경로선 위에 은은한 흰색 진행 방향 셰브론 (모두 try/catch 보호)
        try {
            addRouteArrowLayer(style)
        } catch (_: Throwable) {
        }
    }

    /**
     * MapLibre SymbolLayer(line 배치)로 경로선을 따라 흐르는 진행 방향 화살표를 그립니다.
     * 아이콘은 +x(오른쪽) 방향 셰브론이므로 icon-rotation-alignment=map에서 선 방향과 정렬됩니다.
     */
    private fun addRouteArrowLayer(style: Style) {
        try {
            if (style.getImage(ROUTE_ARROW_IMAGE) == null) {
                val drawable = ContextCompat.getDrawable(this, R.drawable.ic_route_chevron) ?: return
                val px = dp(24)
                val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                drawable.setBounds(0, 0, px, px)
                drawable.draw(c)
                style.addImage(ROUTE_ARROW_IMAGE, bmp)
            }
            if (style.getLayer(ROUTE_ARROW_LAYER) != null) return
            val layer = SymbolLayer(ROUTE_ARROW_LAYER, ROUTE_SOURCE).withProperties(
                symbolPlacement("line"),
                symbolSpacing(86f),
                iconImage(ROUTE_ARROW_IMAGE),
                iconRotationAlignment("map"),
                iconSize(zoomIconSize(11 to 0.6, 14 to 0.78, 17 to 0.95, 19 to 1.05)),
                iconOpacity(0.88f),
                iconAllowOverlap(true),
                iconIgnorePlacement(true)
            )
            style.addLayer(layer)
        } catch (_: Throwable) {
        }
    }

    private fun zoomIconSize(vararg stops: Pair<Number, Number>): org.maplibre.android.style.expressions.Expression =
        org.maplibre.android.style.expressions.Expression.interpolate(
            org.maplibre.android.style.expressions.Expression.exponential(1.3),
            org.maplibre.android.style.expressions.Expression.zoom(),
            *stops.map {
                org.maplibre.android.style.expressions.Expression.stop(it.first, it.second)
            }.toTypedArray()
        )

    /** 줌 레벨별 선 두께 보간식 (저줌 얇게 → 고줌 굵게). */
    private fun zoomWidth(vararg stops: Pair<Number, Number>): org.maplibre.android.style.expressions.Expression =
        org.maplibre.android.style.expressions.Expression.interpolate(
            org.maplibre.android.style.expressions.Expression.exponential(1.35),
            org.maplibre.android.style.expressions.Expression.zoom(),
            *stops.map {
                org.maplibre.android.style.expressions.Expression.stop(it.first, it.second)
            }.toTypedArray()
        )

    private fun updateRouteLayers() {
        if (!styleReady) return
        val style = map?.style ?: return
        val selected = selectedRoute
        val alternatives = if (selected != null) routes.filterIndexed { index, _ -> index != selectedRouteIndex } else emptyList()
        style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)?.setGeoJson(
            if (selected != null) lineCollection(listOf(selected)) else emptyFeatureCollection()
        )
        style.getSourceAs<GeoJsonSource>(ROUTE_ALT_SOURCE)?.setGeoJson(
            if (alternatives.isNotEmpty()) lineCollection(alternatives) else emptyFeatureCollection()
        )
    }

    private fun emptyFeatureCollection(): String =
        JSONObject().put("type", "FeatureCollection").put("features", JSONArray()).toString()

    private fun lineCollection(lines: List<RouteOption>): String {
        val features = JSONArray()
        lines.forEach { route ->
            val coords = JSONArray()
            route.points.forEach { p -> coords.put(JSONArray().put(p.lon).put(p.lat)) }
            val geometry = JSONObject().put("type", "LineString").put("coordinates", coords)
            features.put(
                JSONObject()
                    .put("type", "Feature")
                    .put("properties", JSONObject())
                    .put("geometry", geometry)
            )
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString()
    }

    private fun refreshMarkers() {
        val m = map ?: return
        if (!mapReady) return
        (listOfNotNull(currentLocationMarker, originMarker, destinationMarker) + safetyMarkers).forEach {
            try {
                m.removeMarker(it)
            } catch (_: Exception) {
            }
        }
        safetyMarkers.clear()
        currentLocationMarker = null
        originMarker = null
        destinationMarker = null

        currentLat?.let { lat ->
            currentLon?.let { lon ->
                val icon = if (navigationActive) headingIconFor(currentHeading) else iconFor(R.drawable.ic_marker_location, 48)
                currentLocationMarker = m.addMarker(
                    MarkerOptions()
                        .position(LatLng(lat, lon))
                        .icon(icon)
                )
            }
        }
        selectedOrigin?.let { origin ->
            val sameAsCurrent = currentLat != null && currentLon != null &&
                GeoMath.haversine(origin.lat, origin.lon, currentLat!!, currentLon!!) < 18.0
            if (!sameAsCurrent) {
                originMarker = m.addMarker(
                    MarkerOptions()
                        .position(LatLng(origin.lat, origin.lon))
                        .icon(iconFor(R.drawable.ic_marker_origin, 28))
                )
            }
        }
        selectedDestination?.let { dest ->
            destinationMarker = m.addMarker(
                MarkerOptions()
                    .position(LatLng(dest.lat, dest.lon))
                    .title(dest.name)
                    .icon(iconFor(R.drawable.ic_marker_dest, 42))
            )
        }
        // v1.2.0: 과속 단속 카메라 / 어린이 보호구역 마커 (OSM 공개 데이터 참고용)
        if (prefs.safetyAlerts) {
            safetyPoints.take(80).forEach { p ->
                try {
                    val isCamera = p.type == SafetyType.CAMERA
                    val resId = if (isCamera) R.drawable.ic_safety_camera else R.drawable.ic_safety_school
                    val marker = m.addMarker(
                        MarkerOptions()
                            .position(LatLng(p.lat, p.lon))
                            .title(p.name)
                            .icon(iconFor(resId, if (isCamera) 30 else 28))
                    )
                    safetyMarkers.add(marker)
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** 진행 방향(bearing)에 맞춰 회전한 파란 화살표 위치 마커 아이콘. 10° 단위로 캐시합니다. */
    private fun headingIconFor(bearing: Float): Icon {
        val bucket = ((((bearing % 360f) + 360f) % 360f + 5f) / 10f).toInt() * 10 % 360
        val key = -100000 - bucket
        return iconCache.getOrPut(key) {
            val drawable = ContextCompat.getDrawable(this, R.drawable.ic_marker_location)!!
            val px = dp(54)
            val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.rotate(bucket.toFloat(), px / 2f, px / 2f)
            drawable.setBounds(0, 0, px, px)
            drawable.draw(canvas)
            IconFactory.getInstance(this).fromBitmap(bitmap)
        }
    }

    private fun iconFor(resId: Int, sizeDp: Int): Icon {
        val key = resId * 1000 + sizeDp
        return iconCache.getOrPut(key) {
            val drawable = ContextCompat.getDrawable(this, resId)!!
            val px = dp(sizeDp)
            val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, px, px)
            drawable.draw(canvas)
            IconFactory.getInstance(this).fromBitmap(bitmap)
        }
    }

    private fun fitSelectedRoute() {
        val m = map ?: return
        val route = selectedRoute ?: return
        if (route.points.isEmpty()) return
        val builder = LatLngBounds.Builder()
        route.points.forEach { builder.include(LatLng(it.lat, it.lon)) }
        try {
            m.animateCamera(CameraUpdateFactory.newLatLngBounds(builder.build(), dp(84)))
        } catch (_: Exception) {
            val first = route.points[route.points.size / 2]
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(first.lat, first.lon), 13.0))
        }
    }

    private fun mapCenter(): Pt {
        val target = map?.cameraPosition?.target
        return if (target != null) Pt(target.latitude, target.longitude) else DEFAULT_ORIGIN
    }

    private fun mapCenterLabel(): String = if (mapReady) "지도 중심" else "서울시청(기본 위치)"

    // ---------------------------------------------------------------- Search UI

    private fun setupSearch() {
        b.searchResults.layoutManager = LinearLayoutManager(this)
        searchAdapter = SearchAdapter(
            centerProvider = { searchCenter() },
            iconProvider = { SearchAdapter.defaultIcon(it) },
            favoriteChecker = { prefs.isFavorite(it) },
            onClick = { place -> onPlaceSelected(place) },
            onFavoriteClick = { place -> onFavoriteClicked(place) }
        )
        // setHasStableIds must be called BEFORE attaching the adapter to the RecyclerView,
        // otherwise RecyclerView throws IllegalStateException (observers are already registered).
        searchAdapter.setHasStableIds(false)
        b.searchResults.adapter = searchAdapter
    }

    private fun searchCenter(): Pt? {
        activeCategory?.let { if (categoryCenter != null) return categoryCenter }
        val lat = currentLat
        val lon = currentLon
        if (lat != null && lon != null) return Pt(lat, lon)
        return map?.cameraPosition?.target?.let { Pt(it.latitude, it.longitude) }
    }

    private fun setupListeners() {
        b.searchBarCard.setOnClickListener { openSearchPanel() }
        b.voiceStatusPill.setOnClickListener { startAriaListening() }
        b.btnCloseSearch.setOnClickListener { closeSearchPanel() }
        b.searchScrim.setOnClickListener { closeSearchPanel() }
        b.btnClearSearch.setOnClickListener {
            b.searchInput.setText("")
            b.searchInput.requestFocus()
        }
        b.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString().orEmpty()
                b.btnClearSearch.visibility = if (query.isBlank()) View.GONE else View.VISIBLE
                if (searchPanelOpen) onSearchQueryChanged(query)
            }
        })
        b.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                val q = b.searchInput.text.toString().trim()
                if (q.isNotEmpty()) {
                    searchJob?.cancel()
                    activeQuery = q
                    searchJob = lifecycleScope.launch { runRemoteSearch(q, emptyList(), false) }
                }
                true
            } else false
        }

        b.chipHome.setOnClickListener { quickPlaceOrAssign(AssignmentSlot.HOME) }
        b.chipWork.setOnClickListener { quickPlaceOrAssign(AssignmentSlot.COMPANY) }
        b.chipHome.setOnLongClickListener {
            prefs.clearHome()
            assignmentMode = AssignmentSlot.HOME
            openSearchPanel()
            b.searchInput.setText("")
            showLocalSearchHome()
            true
        }
        b.chipWork.setOnLongClickListener {
            prefs.clearCompany()
            assignmentMode = AssignmentSlot.COMPANY
            openSearchPanel()
            b.searchInput.setText("")
            showLocalSearchHome()
            true
        }
        b.chipFavorites.setOnClickListener { showFavoritesList() }
        b.chipRecent.setOnClickListener { showRecentList() }
        b.chipFuel.setOnClickListener { performCategorySearch(NearbyCategory.FUEL) }
        b.chipParking.setOnClickListener { performCategorySearch(NearbyCategory.PARKING) }
        b.chipRestaurant.setOnClickListener { performCategorySearch(NearbyCategory.RESTAURANT) }
        b.chipCafe.setOnClickListener { performCategorySearch(NearbyCategory.CAFE) }
        b.chipConvenience.setOnClickListener { performCategorySearch(NearbyCategory.CONVENIENCE) }

        b.btnHomeTop.setOnClickListener { confirmLeaveNav { quickPlaceOrAssign(AssignmentSlot.HOME) } }
        b.dockMenu.setOnClickListener { showNavMenu() }
        b.dockSearch.setOnClickListener { confirmLeaveNav { openSearchPanel() } }
        b.dockFavorites.setOnClickListener { confirmLeaveNav { showFavoritesList() } }
        b.dockRecent.setOnClickListener { confirmLeaveNav { showRecentList() } }

        b.btnRetryMap.setOnClickListener { onRetryMapClicked() }
        b.btn3D.setOnClickListener { set3DState(!is3D) }
        b.btnNorth.setOnClickListener { toggleNorthLock() }
        b.btnZoomIn.setOnClickListener { zoomBy(true) }
        b.btnZoomOut.setOnClickListener { zoomBy(false) }
        b.btnLocate.setOnClickListener { locateMe() }
        b.btnSettings.setOnClickListener { openSettingsSafely() }
        b.btnAria.setOnClickListener { startAriaListening() }
        b.btnAssistantClose.setOnClickListener { hideAssistantCard() }

        b.btnClosePreview.setOnClickListener {
            if (!navigationActive) {
                selectedDestination = null
                selectedOrigin = null
                routes = emptyList()
                routeLoading = false
                b.routePreviewCard.visibility = View.GONE
                safetyJob?.cancel()
                safetyPoints = emptyList()
                alertedSafetyKeys.clear()
                hideSafetyBanner()
                updateRouteLayers()
                refreshMarkers()
            }
        }
        b.btnStartSimulation.setOnClickListener { startSimulation() }
        b.btnStartReal.setOnClickListener { startRealDriving() }
        b.btnPauseResume.setOnClickListener { toggleSimulationPause() }
        b.btnSpeed1.setOnClickListener { setSimulationMultiplier(1) }
        b.btnSpeed2.setOnClickListener { setSimulationMultiplier(2) }
        b.btnSpeed5.setOnClickListener { setSimulationMultiplier(5) }
        b.btnSpeed10.setOnClickListener { setSimulationMultiplier(10) }
        b.btnEndNav.setOnClickListener { confirmStopNavigation() }
    }

    private fun openSearchPanel() {
        searchPanelOpen = true
        adjustResponsiveWidths()
        b.searchScrim.visibility = View.VISIBLE
        b.searchPanel.visibility = View.VISIBLE
        if (b.searchInput.text.isNullOrBlank()) showLocalSearchHome()
        b.searchInput.requestFocus()
        b.searchInput.post { showKeyboard() }
    }

    private fun openSearchPanelWithoutKeyboard() {
        searchPanelOpen = true
        adjustResponsiveWidths()
        b.searchScrim.visibility = View.VISIBLE
        b.searchPanel.visibility = View.VISIBLE
        hideKeyboard()
    }

    private fun closeSearchPanel() {
        searchJob?.cancel()
        searchPanelOpen = false
        assignmentMode = null
        activeCategory = null
        categoryCenter = null
        activeQuery = ""
        b.searchScrim.visibility = View.GONE
        b.searchPanel.visibility = View.GONE
        b.searchProgress.visibility = View.GONE
        hideKeyboard()
        b.searchInput.clearFocus()
        if (!b.searchInput.text.isNullOrEmpty()) b.searchInput.setText("")
        currentResults = emptyList()
        searchAdapter.submit(emptyList())
        b.searchStatusText.text = "가까운 지하철역이나 검색 기록을 보여드립니다."
    }

    private fun assignmentPrefix(base: String): String = when (assignmentMode) {
        AssignmentSlot.HOME -> "집으로 저장할 장소를 선택하세요 · $base"
        AssignmentSlot.COMPANY -> "회사로 저장할 장소를 선택하세요 · $base"
        null -> base
    }

    private fun showLocalSearchHome() {
        searchJob?.cancel()
        activeCategory = null
        categoryCenter = null
        activeQuery = ""
        b.searchProgress.visibility = View.GONE
        val list = searchRepository.localSuggestions("", prefs).take(18)
        currentResults = list
        searchAdapter.submit(list)
        b.searchStatusText.text = assignmentPrefix(
            if (list.isEmpty()) "검색어를 입력해 전국 장소를 찾아보세요."
            else "최근·즐겨찾기·주요 거점 ${list.size}곳 · 검색어나 초성을 입력하세요"
        )
    }

    private fun onSearchQueryChanged(query: String) {
        searchJob?.cancel()
        activeCategory = null
        categoryCenter = null
        activeQuery = query.trim()
        if (activeQuery.isEmpty()) {
            showLocalSearchHome()
            return
        }
        val local = searchRepository.localSuggestions(activeQuery, prefs)
        currentResults = local
        searchAdapter.submit(local)
        if (ChosungMatcher.isChosungOnly(activeQuery)) {
            b.searchProgress.visibility = View.GONE
            b.searchStatusText.text = assignmentPrefix(
                if (local.isEmpty()) "초성과 일치하는 저장 장소·최근 기록·주요 거점이 없습니다."
                else "초성 로컬 검색 ${local.size}곳 · 즐겨찾기·최근·주요 거점"
            )
            return
        }
        b.searchProgress.visibility = View.VISIBLE
        b.searchStatusText.text = assignmentPrefix("‘$activeQuery’ 검색 중…")
        searchJob = lifecycleScope.launch {
            delay(280)
            runRemoteSearch(activeQuery, local, false)
        }
    }

    private suspend fun runRemoteSearch(
        query: String,
        local: List<Place>,
        autoSelect: Boolean,
        speakSelection: Boolean = true
    ) {
        if (!searchPanelOpen && !autoSelect) return
        if (!autoSelect) b.searchProgress.visibility = View.VISIBLE
        val center = searchCenter()
        val result = searchRepository.searchPlaces(query, center?.lat, center?.lon)
        if (activeQuery != query && !autoSelect) return
        if (!autoSelect) b.searchProgress.visibility = View.GONE
        result.onSuccess { remote ->
            val merged = dedupePlaces(local + remote)
            if (autoSelect) {
                val place = merged.firstOrNull()
                if (place != null) {
                    if (speakSelection) speaker.speak("${place.name}(으)로 목적지를 설정합니다.")
                    if (searchPanelOpen) closeSearchPanel()
                    planRoute(place)
                } else {
                    if (speakSelection) speaker.speak("$query 검색 결과를 찾지 못했습니다.")
                    openSearchPanel()
                    b.searchInput.setText(query)
                }
            } else {
                if (activeQuery != query) return
                currentResults = merged
                searchAdapter.submit(merged)
                b.searchStatusText.text = assignmentPrefix(
                    if (merged.isEmpty()) "검색 결과가 없습니다. 다른 이름이나 주소로 시도해 보세요."
                    else "검색 결과 ${merged.size}곳 · OpenStreetMap / Photon / Nominatim"
                )
            }
        }.onFailure { error ->
            if (autoSelect) {
                val fallback = local.firstOrNull()
                if (fallback != null) {
                    if (speakSelection) speaker.speak("${fallback.name}(으)로 목적지를 설정합니다.")
                    planRoute(fallback)
                } else {
                    if (speakSelection) speaker.speak("$query 검색 결과를 찾지 못했습니다.")
                    openSearchPanel()
                    b.searchInput.setText(query)
                }
            } else if (activeQuery == query) {
                b.searchProgress.visibility = View.GONE
                if (local.isEmpty()) {
                    searchAdapter.submit(emptyList())
                    b.searchStatusText.text = assignmentPrefix(error.message ?: "검색 서비스에 연결하지 못했습니다.")
                } else {
                    b.searchStatusText.text = assignmentPrefix(
                        "로컬 주요 거점·즐겨찾기·최근 ${local.size}곳 · ${error.message ?: "온라인 검색 연결 실패"}"
                    )
                }
            }
        }
    }

    private fun performCategorySearch(category: NearbyCategory) {
        openSearchPanelWithoutKeyboard()
        searchJob?.cancel()
        assignmentMode = null
        if (!b.searchInput.text.isNullOrEmpty()) b.searchInput.setText("")
        activeQuery = ""
        activeCategory = category
        categoryCenter = currentPt() ?: mapCenter()
        val center = categoryCenter!!
        currentResults = emptyList()
        searchAdapter.submit(emptyList())
        b.searchProgress.visibility = View.VISIBLE
        b.searchStatusText.text = "주변 ${category.label} 검색 중… (반경 4km)"
        b.searchInput.clearFocus()
        searchJob = lifecycleScope.launch {
            val result = searchRepository.searchNearby(category, center.lat, center.lon)
            if (activeCategory != category) return@launch
            b.searchProgress.visibility = View.GONE
            result.onSuccess { list ->
                // v1.2.3: 주유소 검색 + 오피넷 실시간 유가(키가 있을 때만 실제 가격 표시, 없으면 솔직 안내)
                var enriched = list
                var status = "주변 ${category.label} ${list.size}곳 · 가까운 순"
                if (category == NearbyCategory.FUEL) {
                    val opinetKey = try {
                        prefs.opinetApiKey
                    } catch (_: Throwable) {
                        ""
                    }
                    if (opinetKey.isBlank()) {
                        status += "\n오피넷 API 키를 설정에 입력하면 실시간 유가가 표시됩니다"
                    } else {
                        val priceResult = try {
                            fuelPriceRepository.fetchNearby(center.lat, center.lon, opinetKey)
                        } catch (t: Throwable) {
                            Result.failure(t)
                        }
                        if (activeCategory != category) return@launch
                        priceResult.onSuccess { stations ->
                            enriched = FuelPriceRepository.attachPrices(list, stations)
                            val matched = enriched.count { it.extra.isNotBlank() }
                            status += if (matched > 0) "\n오피넷 실시간 유가: ${stations.size}곳 조회 · ${matched}곳 가격 표시"
                            else "\n오피넷 ${stations.size}곳 조회 · 카드와 일치하는 주유소 이름 없음"
                        }.onFailure { err ->
                            status += "\n오피넷 유가 조회 실패: ${err.message ?: "네트워크 오류"}"
                        }
                    }
                }
                if (activeCategory != category) return@launch
                currentResults = enriched
                searchAdapter.submit(enriched)
                b.searchStatusText.text = status
            }.onFailure { error ->
                searchAdapter.submit(emptyList())
                b.searchStatusText.text = "주변 ${category.label} 검색 실패: ${error.message ?: "네트워크 오류"}"
            }
        }
    }

    private fun showFavoritesList() {
        openSearchPanelWithoutKeyboard()
        searchJob?.cancel()
        assignmentMode = null
        activeCategory = null
        categoryCenter = null
        activeQuery = ""
        if (!b.searchInput.text.isNullOrEmpty()) b.searchInput.setText("")
        b.searchInput.clearFocus()
        b.searchProgress.visibility = View.GONE
        val list = prefs.getFavorites().map { it.toPlace() }
        currentResults = list
        searchAdapter.submit(list)
        b.searchStatusText.text = if (list.isEmpty()) "즐겨찾기가 없습니다. 검색 결과의 별을 눌러 추가하세요."
        else "즐겨찾기 ${list.size}곳 · 별을 눌러 해제할 수 있습니다"
    }

    private fun showRecentList() {
        openSearchPanelWithoutKeyboard()
        searchJob?.cancel()
        assignmentMode = null
        activeCategory = null
        categoryCenter = null
        activeQuery = ""
        if (!b.searchInput.text.isNullOrEmpty()) b.searchInput.setText("")
        b.searchInput.clearFocus()
        b.searchProgress.visibility = View.GONE
        val list = prefs.getRecents().mapNotNull { it.toPlace() }
        currentResults = list
        searchAdapter.submit(list)
        b.searchStatusText.text = if (list.isEmpty()) "최근 목적지가 없습니다. 장소를 검색해 안내를 시작해 보세요."
        else "최근 목적지 ${list.size}곳 · 최대 ${AppPreferences.MAX_RECENTS}건 보관"
    }

    private fun onFavoriteClicked(place: Place) {
        val nowFavorite = prefs.toggleFavorite(place)
        toast(if (nowFavorite) "${place.name} 즐겨찾기에 추가했습니다." else "${place.name} 즐겨찾기에서 해제했습니다.")
        if (searchPanelOpen) searchAdapter.notifyDataSetChanged()
    }

    private fun onPlaceSelected(place: Place) {
        val mode = assignmentMode
        if (mode != null) {
            val saved = SavedPlace(place.name, place.address, place.lat, place.lon)
            when (mode) {
                AssignmentSlot.HOME -> prefs.setHome(saved)
                AssignmentSlot.COMPANY -> prefs.setCompany(saved)
            }
            assignmentMode = null
            closeSearchPanel()
            val label = if (mode == AssignmentSlot.HOME) "집" else "회사"
            toast("$label: ${place.name}(으)로 설정했습니다.")
            speaker.announce("$label 을 ${place.name} 으로 설정했습니다.")
            return
        }
        closeSearchPanel()
        planRoute(place)
    }

    private fun quickPlaceOrAssign(slot: AssignmentSlot) {
        val saved = if (slot == AssignmentSlot.HOME) prefs.getHome() else prefs.getCompany()
        if (saved != null) {
            planRoute(saved.toPlace())
        } else {
            assignmentMode = slot
            openSearchPanel()
            b.searchInput.setText("")
            showLocalSearchHome()
            val label = if (slot == AssignmentSlot.HOME) "집" else "회사"
            toast("$label 으로 저장할 장소를 검색해 선택하세요. (길게 눌러 변경)")
        }
    }

    private fun dedupePlaces(list: List<Place>): List<Place> {
        val out = mutableListOf<Place>()
        for (p in list) {
            if (out.none {
                    (it.name == p.name && GeoMath.haversine(it.lat, it.lon, p.lat, p.lon) < 80.0) ||
                        GeoMath.haversine(it.lat, it.lon, p.lat, p.lon) < 12.0
                }) out.add(p)
            if (out.size >= 20) break
        }
        return out
    }

    // ---------------------------------------------------------------- Route planning

    private fun planRoute(destination: Place) {
        if (routeLoading) return
        showRouteLoading(destination)
        resolveOrigin { origin ->
            runRouteRequest(origin, destination, false)
        }
    }

    private fun showRouteLoading(destination: Place) {
        routeLoading = true
        b.routePreviewCard.visibility = View.VISIBLE
        b.navBottomBar.visibility = View.GONE
        b.previewDestination.text = destination.name
        b.previewOrigin.text = "출발: $originLabel"
        b.previewSummary.text = "실제 도로 경로를 계산하는 중…"
        b.previewDetail.text = destination.address
        try {
            b.previewSourceBadge.visibility = View.GONE
            b.previewNoticeText.visibility = View.GONE
        } catch (_: Throwable) {
        }
        b.alternativeContainer.removeAllViews()
    }

    /**
     * 출발지 우선순위: 실제/최근 GPS 위치 → 현재 지도 중심 → 기본 위치(서울시청 37.5665, 126.9780).
     * 어떤 출발지를 썼는지 originLabel 로 미리보기 카드와 토스트에 명확히 표시합니다.
     */
    private fun resolveOrigin(callback: (Pt) -> Unit) {
        val lat = currentLat
        val lon = currentLon
        if (lat != null && lon != null) {
            originLabel = "최근 확인 위치(GPS)"
            callback(Pt(lat, lon))
            return
        }
        if (hasLocationPermission()) {
            fetchLocationForOrigin(callback)
        } else {
            pendingOriginCallback = callback
            requestLocationPermissions()
        }
    }

    private fun fetchLocationForOrigin(callback: (Pt) -> Unit) {
        val fused = LocationServices.getFusedLocationProviderClient(this)
        if (!hasLocationPermission()) {
            callback(mapCenter())
            return
        }
        try {
            fused.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) {
                    originLabel = "현재 위치(GPS)"
                    setCurrentLocation(loc.latitude, loc.longitude, moveCamera = false)
                    callback(Pt(loc.latitude, loc.longitude))
                } else {
                    fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                        .addOnSuccessListener { fresh ->
                            if (fresh != null) {
                                originLabel = "현재 위치(GPS)"
                                setCurrentLocation(fresh.latitude, fresh.longitude, moveCamera = false)
                                callback(Pt(fresh.latitude, fresh.longitude))
                            } else {
                                originLabel = mapCenterLabel()
                                callback(mapCenter())
                            }
                        }
                        .addOnFailureListener {
                            originLabel = mapCenterLabel()
                            callback(mapCenter())
                        }
                }
            }.addOnFailureListener {
                originLabel = mapCenterLabel()
                callback(mapCenter())
            }
        } catch (_: SecurityException) {
            originLabel = mapCenterLabel()
            callback(mapCenter())
        }
    }

    private fun runRouteRequest(origin: Pt, destination: Place, isReroute: Boolean) {
        lifecycleScope.launch {
            // v1.2.3: 설정된 카카오/TMAP 키가 있으면 실시간 한국형 API 우선, 없거나 실패하면 OSRM 자동 폴백
            val result = koreanRouteRepository.fetchRoutes(origin, destination.toPt(), prefs)
            result.onSuccess { fetched ->
                val list = fetched.options
                routeLoading = false
                rerouting = false
                routes = list
                routeSource = fetched.source
                routeNotice = fetched.notice
                selectedRouteIndex = 0
                selectedDestination = destination
                selectedOrigin = origin
                prefs.addRecent(destination)
                updateRouteLayers()
                refreshMarkers()
                loadSafetyPoints(selectedRoute)
                loadHighwayItems(selectedRoute)
                if (isReroute && navigationActive && !simulationMode) {
                    speaker.speak("새 경로로 다시 안내합니다.", force = true)
                    val step = selectedRoute?.nextStep(0.0)
                    updatePreviewCard()
                    updateGuidance(step, step?.alongStartMeters ?: 0.0, "실제주행", nextAfter(selectedRoute, step))
                    return@launch
                }
                updatePreviewCard()
                if (!navigationActive) {
                    fitSelectedRoute()
                    if (originLabel != "현재 위치(GPS)" && originLabel != "최근 확인 위치(GPS)") {
                        toast("출발지: $originLabel 기준으로 경로를 계산했습니다.")
                    }
                }
            }.onFailure { error ->
                routeLoading = false
                rerouting = false
                if (isReroute) {
                    speaker.speak("새 경로를 찾지 못했습니다. 기존 경로를 유지합니다.", force = true)
                } else {
                    b.previewSummary.text = "경로를 찾지 못했습니다"
                    b.previewDetail.text = error.message ?: "네트워크 연결을 확인해 주세요."
                    toast((error.message ?: "경로를 불러오지 못했습니다.") + " 모의주행/안내 시작을 다시 눌러 재시도할 수 있습니다.")
                }
            }
        }
    }

    private fun updatePreviewCard() {
        val route = selectedRoute ?: return
        val dest = selectedDestination ?: return
        routeLoading = false
        b.routePreviewCard.visibility = if (navigationActive) View.GONE else View.VISIBLE
        b.previewDestination.text = dest.name
        b.previewOrigin.text = "출발: $originLabel"
        b.previewSummary.text = "${route.kind.label} · ${GeoMath.formatDuration(route.durationSeconds)} · ${GeoMath.formatDistance(route.distanceMeters)}"
        val first = route.steps.drop(1).firstOrNull { it.kind != ManeuverKind.ARRIVE } ?: route.steps.lastOrNull()
        b.previewDetail.text = "첫 안내: ${first?.instruction ?: "경로를 따라 이동"}"
        try {
            if (routeSource.isNotBlank()) {
                b.previewSourceBadge.text = routeSource
                b.previewSourceBadge.visibility = View.VISIBLE
            } else {
                b.previewSourceBadge.visibility = View.GONE
            }
            val notice = routeNotice
            if (!notice.isNullOrBlank()) {
                b.previewNoticeText.text = notice
                b.previewNoticeText.visibility = View.VISIBLE
            } else {
                b.previewNoticeText.visibility = View.GONE
            }
        } catch (_: Throwable) {
        }
        // v1.2.3: 경로 옵션 4종 카드 [아리아추천, 고속도로 우선, 최단거리, 무료도로]
        b.alternativeContainer.removeAllViews()
        routes.forEachIndexed { index, option ->
            val card = makeRouteCard(option, index == selectedRouteIndex) {
                if (!navigationActive) selectRoute(index)
            }
            val lp = LinearLayout.LayoutParams(dp(152), ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = dp(6)
            b.alternativeContainer.addView(card, lp)
        }
    }

    /** 경로 옵션 카드 1장: 옵션명 · 소요 시간 · 거리 · 경유 도로 · 하이패스/통행료 · 출처 */
    private fun makeRouteCard(option: RouteOption, selected: Boolean, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), dp(9), dp(11), dp(10))
            minimumHeight = dp(118)
            setBackgroundResource(if (selected) R.drawable.bg_alt_selected else R.drawable.bg_alt_normal)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        fun addLine(text: String, size: Float, colorRes: Int, bold: Boolean = false, topDp: Int = 0, lines: Int = 1) {
            val tv = TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(ContextCompat.getColor(this@MainActivity, colorRes))
                if (bold) setTypeface(null, Typeface.BOLD)
                setLineSpacing(dp(1).toFloat(), 1.03f)
                maxLines = lines
                if (lines > 1 || text.length > 14) ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(topDp)
            card.addView(tv, lp)
        }
        addLine(option.kind.label, 11.5f, if (selected) R.color.start_blue else R.color.text_secondary, bold = true)
        addLine(GeoMath.formatDuration(option.durationSeconds), 16f, R.color.text_primary, bold = true, topDp = 3)
        addLine(GeoMath.formatDistance(option.distanceMeters), 12f, R.color.text_primary)
        addLine(option.via.ifBlank { "경유 도로 정보 없음" }, 10.5f, R.color.text_muted, topDp = 2, lines = 2)
        val tollColor = when {
            option.tollWon == null -> R.color.text_muted
            option.tollWon <= 0 -> R.color.emerald_600
            else -> R.color.start_blue
        }
        addLine(RouteRepository.formatToll(option.tollWon), 11.5f, tollColor, bold = true, topDp = 4)
        addLine("출처 ${option.source}", 9.5f, R.color.text_muted, topDp = 3)
        return card
    }

    private fun selectRoute(index: Int) {
        if (index !in routes.indices || index == selectedRouteIndex) return
        selectedRouteIndex = index
        updateRouteLayers()
        updatePreviewCard()
        fitSelectedRoute()
        val route = routes[index]
        loadHighwayItems(route)
        speaker.speak("${route.summary}, ${GeoMath.formatDuration(route.durationSeconds)} 경로를 선택했습니다.", force = true)
    }

    // ---------------------------------------------------------------- Map controls

    private fun set3DState(enabled: Boolean, speak: Boolean = true) {
        is3D = enabled
        prefs.use3D = enabled
        b.btn3D.text = if (enabled) "3D" else "2D"
        map?.animateCamera(CameraUpdateFactory.tiltTo(if (enabled) 52.0 else 0.0))
        if (speak) speaker.speak(if (enabled) "3D 보기로 전환했습니다." else "2D 보기로 전환했습니다.", force = false)
    }

    private fun toggleNorthLock() {
        northLocked = !northLocked
        if (northLocked) {
            map?.animateCamera(CameraUpdateFactory.bearingTo(0.0))
            b.btnNorth.alpha = 1.0f
            toast("북쪽 고정")
            speaker.speak("북쪽을 화면 위로 고정했습니다.", force = true)
        } else {
            b.btnNorth.alpha = 0.72f
            toast("진행 방향 회전")
            speaker.speak("진행 방향에 맞춰 화면을 회전합니다.", force = true)
        }
    }

    private fun zoomBy(inward: Boolean) {
        map?.animateCamera(if (inward) CameraUpdateFactory.zoomIn() else CameraUpdateFactory.zoomOut())
        map?.cameraPosition?.zoom?.let { prefs.mapZoom = it.roundToInt() }
    }

    @SuppressLint("MissingPermission")
    private fun locateMe() {
        if (!hasLocationPermission()) {
            pendingLocate = true
            requestLocationPermissions()
            return
        }
        val fused = LocationServices.getFusedLocationProviderClient(this)
        try {
            fused.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) applyLocated(loc) else fetchFreshLocation(fused)
            }.addOnFailureListener { fetchFreshLocation(fused) }
        } catch (_: SecurityException) {
            toast("위치 권한이 필요합니다.")
        }
    }

    @SuppressLint("MissingPermission")
    private fun fetchFreshLocation(fused: com.google.android.gms.location.FusedLocationProviderClient) {
        if (!hasLocationPermission()) return
        try {
            fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    if (loc != null) applyLocated(loc)
                    else toast("GPS 위치를 아직 확인하지 못했습니다. 실외에서 잠시 후 다시 시도하세요.")
                }
                .addOnFailureListener { toast("GPS 위치를 확인하지 못했습니다.") }
        } catch (_: SecurityException) {
            toast("위치 권한이 필요합니다.")
        }
    }

    private fun applyLocated(loc: Location) {
        setCurrentLocation(loc.latitude, loc.longitude, moveCamera = true)
    }

    private fun setCurrentLocation(lat: Double, lon: Double, moveCamera: Boolean) {
        currentLat = lat
        currentLon = lon
        prefs.saveLastPosition(lat, lon)
        refreshAreaSummary(lat, lon)
        refreshMarkers()
        if (moveCamera) {
            map?.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(lat, lon))
                        .zoom(prefs.mapZoom.toDouble())
                        .tilt(if (is3D) 52.0 else 0.0)
                        .bearing(if (northLocked) 0.0 else map?.cameraPosition?.bearing ?: 0.0)
                        .build()
                )
            )
        }
    }

    private fun currentPt(): Pt? {
        val lat = currentLat ?: return null
        val lon = currentLon ?: return null
        return Pt(lat, lon)
    }

    // ---------------------------------------------------------------- Simulation & real driving

    private fun startSimulation(announce: Boolean = true) {
        if (routeLoading) {
            toast("경로를 계산 중입니다. 잠시 후 다시 눌러 주세요.")
            return
        }
        val route = selectedRoute
        val dest = selectedDestination
        if (route == null || dest == null) {
            toast("먼저 목적지를 검색해 경로를 선택하세요.")
            return
        }
        if (route.points.size < 2) {
            toast("이 경로는 모의주행에 사용할 수 없습니다.")
            return
        }
        stopRealService()
        simulationEngine?.stop()
        prefs.drivingMode = "simulation"
        simulationMode = true
        navigationActive = true
        currentHeading = 0f
        enterNavigationUi(simulation = true, dest = dest)
        updateSpeedChips(1)
        b.btnPauseResume.setImageResource(R.drawable.ic_pause)
        b.guidanceMode.text = "모의주행"
        selectedOrigin = route.points.first()
        if (safetyPoints.isEmpty()) loadSafetyPoints(route)
        refreshMarkers()
        if (announce) speaker.announceStart(dest.name)

        val engine = SimulationEngine(route, object : SimulationEngine.Listener {
            override fun onTick(state: SimulationState) {
                runOnUiThread { if (isFinishing.not() && simulationMode) applySimulationState(state, dest) }
            }

            override fun onArrived(state: SimulationState) {
                runOnUiThread {
                    if (isFinishing.not()) {
                        applySimulationState(state, dest)
                        speaker.announceArrival(dest.name)
                        toast("목적지에 도착했습니다.")
                        stopNavigation(arrived = true)
                    }
                }
            }
        })
        simulationEngine = engine
        engine.start()
    }

    private fun applySimulationState(state: SimulationState, dest: Place) {
        // Do not overwrite the real GPS fix used as the next route origin.
        simLat = state.lat
        simLon = state.lon
        currentHeading = state.bearing
        updateLocationMarkerOnly(state.lat, state.lon, state.bearing)
        updateLocationPill(state.lat, state.lon)

        b.speedText.text = state.speedKmh.roundToInt().toString()
        lastRemainingMeters = state.remainingMeters
        lastRemainingSeconds = state.remainingSeconds
        b.navRemainingText.text = GeoMath.formatDistance(state.remainingMeters)
        b.navTimeText.text = GeoMath.formatDuration(state.remainingSeconds)
        b.navEtaText.text = GeoMath.formatEta(state.remainingSeconds)
        b.navProgress.progress = (state.progress * 1000f).roundToInt().coerceIn(0, 1000)
        if (simulationEngine?.isPaused != true) b.guidanceMode.text = "모의주행 ${state.multiplier}x"

        // v1.2.3: 고속 모드 타임라인 — 지나간 IC/JC/휴게소 자동 제거·남은 거리 갱신
        highwayCurrentAlong = state.alongMeters
        renderHighwayPanel(state.alongMeters)

        val step = state.nextStep
        updateGuidance(step, state.nextStepDistanceMeters, dest.name, nextAfter(selectedRoute, step))
        if (step != null) {
            speaker.announceApproach(step.instruction, state.nextStepDistanceMeters, step.index)
        }
        checkSafetyAlerts(state.lat, state.lon, state.bearing)
        refreshSpeedLimit(state.lat, state.lon)
        followCamera(state.lat, state.lon, state.bearing)
    }

    private fun toggleSimulationPause() {
        val engine = simulationEngine ?: return
        if (!simulationMode) return
        engine.togglePause()
        b.btnPauseResume.setImageResource(if (engine.isPaused) R.drawable.ic_play else R.drawable.ic_pause)
        if (engine.isPaused) {
            b.guidanceMode.text = "일시정지"
            speaker.speak("모의주행을 일시정지했습니다.", force = true)
        } else {
            b.guidanceMode.text = "모의주행 ${engine.multiplier}x"
            speaker.speak("모의주행을 다시 시작합니다.", force = true)
        }
    }

    private fun setSimulationMultiplier(value: Int) {
        val engine = simulationEngine ?: return
        if (!simulationMode) return
        engine.setMultiplier(value)
        updateSpeedChips(engine.multiplier)
        if (!engine.isPaused) b.guidanceMode.text = "모의주행 ${engine.multiplier}x"
    }

    private fun updateSpeedChips(selected: Int) {
        try {
            val chips = listOf(1 to b.btnSpeed1, 2 to b.btnSpeed2, 5 to b.btnSpeed5, 10 to b.btnSpeed10)
            chips.forEach { (value, chip) ->
                val on = value == selected
                chip.setBackgroundResource(if (on) R.drawable.bg_step_chip_selected else R.drawable.bg_step_chip_dark)
                chip.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xFFE2E8F0.toInt())
            }
        } catch (_: Throwable) {
        }
    }

    private fun updateGuidance(
        step: RouteStep?,
        distanceMeters: Double,
        destinationName: String,
        nextStep: RouteStep? = null
    ) {
        if (step == null) {
            b.guidanceDistance.text = "—"
            b.guidanceInstruction.text = "목적지까지 이동"
            b.guidanceRoad.text = destinationName
            b.guidanceIcon.setImageResource(R.drawable.ic_straight)
            b.guidanceNextBar.visibility = View.GONE
            return
        }
        if (step.kind == ManeuverKind.ARRIVE) {
            b.guidanceDistance.text = GeoMath.formatDistance(distanceMeters.coerceAtLeast(0.0))
            b.guidanceInstruction.text = "목적지에 도착합니다"
            b.guidanceRoad.text = destinationName
        } else {
            b.guidanceDistance.text = GeoMath.formatDistance(distanceMeters.coerceAtLeast(0.0))
            b.guidanceInstruction.text = step.instruction
            b.guidanceRoad.text = step.roadName.ifBlank { "다음 안내" }
        }
        b.guidanceIcon.setImageResource(ManeuverFormatter.iconFor(step.kind))

        // 다음 다음 회전 미리보기: "↳ 300 m 좌회전 · 도로명"
        if (step.kind != ManeuverKind.ARRIVE && nextStep != null) {
            val nextDist = (nextStep.alongStartMeters - step.alongStartMeters).coerceAtLeast(0.0)
            val action = if (nextStep.kind == ManeuverKind.ARRIVE) "목적지 도착" else ManeuverFormatter.actionFor(nextStep.kind)
            val road = nextStep.roadName.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
            b.guidanceNextText.text = "${GeoMath.formatDistance(nextDist)} $action$road"
            b.guidanceNextBar.visibility = View.VISIBLE
        } else {
            b.guidanceNextBar.visibility = View.GONE
        }
    }

    /** 현재 안내 단계 다음에 나올 의미 있는 회전을 찾습니다. */
    private fun nextAfter(route: RouteOption?, step: RouteStep?): RouteStep? {
        if (route == null || step == null) return null
        val after = route.steps.filter { it.index > step.index && it.kind != ManeuverKind.DEPART }
        return after.firstOrNull { it.kind != ManeuverKind.ARRIVE } ?: after.firstOrNull()
    }

    private fun followCamera(lat: Double, lon: Double, bearingDegrees: Float) {
        val m = map ?: return
        if (!mapReady) return
        val cam = CameraPosition.Builder()
            .target(LatLng(lat, lon))
            .zoom(16.3)
            .tilt(if (is3D) 52.0 else 0.0)
            .bearing(if (northLocked) 0.0 else bearingDegrees.toDouble())
            .build()
        m.moveCamera(CameraUpdateFactory.newCameraPosition(cam))
    }

    private fun applyNavigationPadding(active: Boolean) {
        try {
            if (active) map?.setPadding(dp(6), dp(150), dp(6), dp(230)) else map?.setPadding(0, 0, 0, 0)
        } catch (_: Throwable) {
        }
    }

    private fun startRealDriving() {
        if (routeLoading) {
            toast("경로를 계산 중입니다. 잠시 후 다시 눌러 주세요.")
            return
        }
        val route = selectedRoute
        val dest = selectedDestination
        if (route == null || dest == null) {
            toast("먼저 목적지를 검색해 경로를 선택하세요.")
            return
        }
        prefs.drivingMode = "real"
        if (!hasLocationPermission()) {
            pendingStartReal = true
            requestLocationPermissions()
            return
        }
        if (!isGpsEnabled()) {
            AlertDialog.Builder(this)
                .setTitle("GPS가 꺼져 있습니다")
                .setMessage("실제주행 안내를 사용하려면 위치 서비스(GPS)를 켜 주세요.\n지금 모의주행으로 전환할 수도 있습니다.")
                .setPositiveButton("설정 열기") { _, _ -> openLocationSettingsSafely() }
                .setNeutralButton("모의주행 전환") { _, _ -> startSimulation() }
                .setNegativeButton("닫기", null)
                .show()
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingRealAfterNotif = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        beginRealDriving()
    }

    private fun showLocationPermissionDialog() {
        AlertDialog.Builder(this)
            .setTitle("위치 권한이 필요합니다")
            .setMessage("실제주행 안내에는 위치 권한이 필요합니다.\n앱 설정에서 권한을 허용하거나, 지금 모의주행으로 전환할 수 있습니다.")
            .setPositiveButton("설정 열기") { _, _ -> openAppSettingsSafely() }
            .setNeutralButton("모의주행 전환") { _, _ -> startSimulation() }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun openLocationSettingsSafely() {
        try {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } catch (_: Throwable) {
            toast("위치 설정 화면을 열지 못했습니다. 기기 설정에서 위치를 켜 주세요.")
        }
    }

    private fun openAppSettingsSafely() {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Throwable) {
            toast("앱 설정 화면을 열지 못했습니다. 기기 설정에서 위치 권한을 허용해 주세요.")
        }
    }

    private fun beginRealDriving() {
        val route = selectedRoute ?: return
        val dest = selectedDestination ?: return
        simulationEngine?.stop()
        simulationEngine = null
        prefs.drivingMode = "real"
        simulationMode = false
        navigationActive = true
        rerouting = false
        lastRerouteAt = 0L
        currentHeading = 0f
        selectedOrigin = currentPt() ?: route.points.first()
        enterNavigationUi(simulation = false, dest = dest)
        b.guidanceMode.text = "실제주행"
        b.speedText.text = "0"
        lastRemainingMeters = route.distanceMeters
        lastRemainingSeconds = route.durationSeconds
        b.navRemainingText.text = GeoMath.formatDistance(route.distanceMeters)
        b.navTimeText.text = GeoMath.formatDuration(route.durationSeconds)
        b.navEtaText.text = GeoMath.formatEta(route.durationSeconds)
        val firstStep = route.nextStep(0.0)
        updateGuidance(firstStep, route.distanceMeters, dest.name, nextAfter(route, firstStep))
        if (safetyPoints.isEmpty()) loadSafetyPoints(route)
        refreshMarkers()
        currentPt()?.let { p ->
            updateLocationPill(p.lat, p.lon)
            refreshSpeedLimit(p.lat, p.lon, force = true)
        }

        val intent = Intent(this, NavigationForegroundService::class.java).apply {
            action = NavigationForegroundService.ACTION_START
            putExtra(NavigationForegroundService.EXTRA_DESTINATION, dest.name)
        }
        ContextCompat.startForegroundService(this, intent)
        speaker.announceStart(dest.name)
    }

    private fun handleRealLocation(loc: NavLocation) {
        if (!navigationActive || simulationMode) return
        val route = selectedRoute ?: return
        val dest = selectedDestination ?: return
        currentLat = loc.lat
        currentLon = loc.lon
        prefs.saveLastPosition(loc.lat, loc.lon)
        currentHeading = if (loc.bearing > 0f) loc.bearing else currentHeading
        updateLocationMarkerOnly(loc.lat, loc.lon, currentHeading)
        updateLocationPill(loc.lat, loc.lon)

        val here = Pt(loc.lat, loc.lon)
        val projection = GeoMath.projectToPolyline(here, route.points, route.cumulative)
        val total = route.cumulative.lastOrNull() ?: route.distanceMeters
        val along = projection?.alongMeters?.coerceIn(0.0, total) ?: 0.0
        val remainingMeters = (total - along).coerceAtLeast(0.0)
        val remainingSeconds = if (total > 0.0) route.durationSeconds * (remainingMeters / total) else 0.0
        val speedKmh = if (loc.speedMps > 0f) loc.speedMps * 3.6f
        else estimateSpeedKmh(along, loc.timestamp)

        b.speedText.text = speedKmh.roundToInt().toString()
        lastRemainingMeters = remainingMeters
        lastRemainingSeconds = remainingSeconds
        b.navRemainingText.text = GeoMath.formatDistance(remainingMeters)
        b.navTimeText.text = GeoMath.formatDuration(remainingSeconds)
        b.navEtaText.text = GeoMath.formatEta(remainingSeconds)
        b.navProgress.progress = if (total > 0.0) ((along / total) * 1000.0).roundToInt().coerceIn(0, 1000) else 0
        b.guidanceMode.text = "실제주행"
        highwayCurrentAlong = along
        renderHighwayPanel(along)

        val step = route.nextStep(along)
        val stepDist = if (step != null) (step.alongStartMeters - along).coerceAtLeast(0.0) else remainingMeters
        updateGuidance(step, stepDist, dest.name, nextAfter(route, step))
        if (step != null) speaker.announceApproach(step.instruction, stepDist, step.index)
        checkSafetyAlerts(loc.lat, loc.lon, currentHeading)
        refreshSpeedLimit(loc.lat, loc.lon)
        followCamera(loc.lat, loc.lon, currentHeading)

        // 도착 판정
        if (remainingMeters < 35.0 && along > 20.0) {
            speaker.announceArrival(dest.name)
            toast("목적지에 도착했습니다.")
            stopNavigation(arrived = true)
            return
        }

        // Route deviation: > 60 m from polyline, 15 s cooldown.
        if (projection != null && projection.distanceMeters > 60.0 && !rerouting) {
            val now = System.currentTimeMillis()
            if (now - lastRerouteAt >= 15_000L) {
                lastRerouteAt = now
                rerouting = true
                speaker.announceReroute()
                runRouteRequest(here, dest, isReroute = true)
            }
        }
    }

    private var lastSpeedAlong = 0.0
    private var lastSpeedTime = 0L

    private fun estimateSpeedKmh(alongMeters: Double, timestamp: Long): Float {
        val dt = (timestamp - lastSpeedTime) / 1000.0
        val speed = if (dt in 0.4..5.0 && lastSpeedTime > 0L) {
            ((alongMeters - lastSpeedAlong) / dt).coerceAtLeast(0.0) * 3.6
        } else 0.0
        lastSpeedAlong = alongMeters
        lastSpeedTime = timestamp
        return speed.toFloat().coerceIn(0f, 180f)
    }

    private fun updateLocationMarkerOnly(lat: Double, lon: Double, headingDeg: Float? = null) {
        val m = map ?: return
        val icon = if (headingDeg != null && navigationActive) headingIconFor(headingDeg)
        else iconFor(R.drawable.ic_marker_location, 54)
        val marker = currentLocationMarker
        if (marker == null) {
            currentLocationMarker = m.addMarker(
                MarkerOptions()
                    .position(LatLng(lat, lon))
                    .icon(icon)
            )
        } else {
            try {
                marker.setIcon(icon)
                marker.position = LatLng(lat, lon)
                m.updateMarker(marker)
            } catch (_: Exception) {
                refreshMarkers()
            }
        }
    }

    // ---------------------------------------------------------------- v1.2.0 driving HUD / safety

    private fun enterNavigationUi(simulation: Boolean, dest: Place) {
        try {
            b.routePreviewCard.visibility = View.GONE
            b.topContainer.visibility = View.GONE
            b.slimTopBar.visibility = View.VISIBLE
            b.leftHudStack.visibility = View.VISIBLE
            b.guidanceCard.visibility = View.VISIBLE
            b.tripCard.visibility = View.VISIBLE
            b.speedCard.visibility = View.VISIBLE
            b.navBottomBar.visibility = View.VISIBLE
            b.mapLocationPill.visibility = View.VISIBLE
            b.simControls.visibility = if (simulation) View.VISIBLE else View.GONE
            b.realModeBadge.visibility = if (simulation) View.GONE else View.VISIBLE
            b.topStatusText.text = if (simulation) "모의주행" else "GPS"
            b.quickScroll.visibility = View.GONE
            b.navDestinationText.text = dest.name
            b.navProgress.progress = 0
            b.speedLimitText.text = "--"
            b.safetyBanner.visibility = View.GONE
            b.btnHighwayToggle.visibility = View.VISIBLE
            b.btnHighwayToggle.text = "고속 모드"
            b.btnHighwayToggle.setBackgroundResource(R.drawable.bg_filter_chip)
            b.highwayPanel.visibility = View.GONE
        } catch (_: Throwable) {
        }
        highwayMode = false
        highwayRestOnly = false
        highwayCurrentAlong = 0.0
        highwayLastRenderKey = ""
        updateHighwayFilterUi()
        currentSpeedLimit = null
        lastSpeedLimitAt = 0L
        alertedSafetyKeys.clear()
        hideSafetyBanner()
        applyNavigationPadding(true)
        mapLocationPillText("현재 위치 확인 중…")
        updateClock()
    }

    private fun exitNavigationUi() {
        try {
            b.slimTopBar.visibility = View.GONE
            b.leftHudStack.visibility = View.GONE
            b.guidanceCard.visibility = View.GONE
            b.tripCard.visibility = View.GONE
            b.speedCard.visibility = View.GONE
            b.navBottomBar.visibility = View.GONE
            b.mapLocationPill.visibility = View.GONE
            b.simControls.visibility = View.GONE
            b.realModeBadge.visibility = View.GONE
            b.topContainer.visibility = View.VISIBLE
            b.quickScroll.visibility = View.VISIBLE
            b.guidanceNextBar.visibility = View.GONE
            b.btnHighwayToggle.visibility = View.GONE
            b.highwayPanel.visibility = View.GONE
        } catch (_: Throwable) {
        }
        highwayMode = false
        hideSafetyBanner()
        applyNavigationPadding(false)
    }

    private fun updateClock() {
        try {
            val text = java.text.SimpleDateFormat("a h:mm", Locale.KOREA).format(java.util.Date())
            b.topClockText.text = text
        } catch (_: Throwable) {
        }
    }

    private fun startClockTicker() {
        try {
            clockJob?.cancel()
            clockJob = lifecycleScope.launch {
                while (isActive) {
                    updateClock()
                    delay(1000)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun mapLocationPillText(text: String) {
        try {
            b.mapLocationPill.text = text
        } catch (_: Throwable) {
        }
    }

    private fun updateLocationPill(lat: Double, lon: Double) {
        val area = currentAreaSummary
        mapLocationPillText(if (!area.isNullOrBlank()) area else "현재 위치 확인 중…")
        refreshAreaSummary(lat, lon)
    }

    /** 경로 주변의 과속 단속 카메라·어린이 보호구역(OSM) 조회 */
    private fun loadSafetyPoints(route: RouteOption? = selectedRoute) {
        safetyJob?.cancel()
        if (route == null || !prefs.safetyAlerts) {
            safetyPoints = emptyList()
            refreshMarkers()
            return
        }
        val pts = route.points
        if (pts.size < 2) return
        safetyJob = lifecycleScope.launch {
            val result = try {
                safetyRepository.fetchAlongRoute(pts)
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (!isActive) return@launch
            result.onSuccess { list ->
                safetyPoints = list
                alertedSafetyKeys.clear()
                refreshMarkers()
            }.onFailure {
                safetyPoints = emptyList()
            }
        }
    }

    /** 주행 중 전방 450m 이내 단속 카메라/어린이 보호구역 접근 시 배지 + 한국어 TTS 1회 안내 */
    private fun checkSafetyAlerts(lat: Double, lon: Double, heading: Float) {
        if (!navigationActive || !prefs.safetyAlerts || safetyPoints.isEmpty()) return
        var nearest: SafetyPoint? = null
        var nearestDist = Double.MAX_VALUE
        for (p in safetyPoints) {
            if (p.key() in alertedSafetyKeys) continue
            val d = GeoMath.haversine(lat, lon, p.lat, p.lon)
            if (d > ALERT_RANGE_METERS) continue
            val brg = GeoMath.bearing(Pt(lat, lon), p.toPt()).toFloat()
            var diff = kotlin.math.abs(brg - heading) % 360f
            if (diff > 180f) diff = 360f - diff
            if (diff > 85f && d > 120.0) continue
            if (d < nearestDist) {
                nearestDist = d
                nearest = p
            }
        }
        val p = nearest ?: return
        alertedSafetyKeys.add(p.key())
        val isCamera = p.type == SafetyType.CAMERA
        val distText = GeoMath.formatDistance(nearestDist)
        try {
            b.safetyAlertIcon.setImageResource(if (isCamera) R.drawable.ic_safety_camera else R.drawable.ic_safety_school)
            b.safetyAlertText.text = (if (isCamera) "과속 단속 주의" else "어린이 보호구역 주의") + " · 전방 $distText"
            b.safetyBanner.visibility = View.VISIBLE
        } catch (_: Throwable) {
        }
        val meters = ((nearestDist / 10.0).toInt() * 10).coerceIn(50, 500)
        val spoken = if (isCamera) {
            "전방 ${meters}미터 앞 과속 단속 주의 구간입니다."
        } else {
            "전방 ${meters}미터 어린이 보호구역입니다. 서행하세요."
        }
        speaker.speak(spoken, force = true, key = "safety:${p.key()}", keyCooldownMs = 60_000L)
        safetyBannerJob?.cancel()
        safetyBannerJob = lifecycleScope.launch {
            delay(9000)
            if (isActive) hideSafetyBanner()
        }
    }

    private fun hideSafetyBanner() {
        safetyBannerJob?.cancel()
        if (!::b.isInitialized) return
        try {
            b.safetyBanner.visibility = View.GONE
        } catch (_: Throwable) {
        }
    }

    /** 현재 위치 주변 OSM maxspeed(제한속도) 조회. 없으면 "--" (가짜 숫자 표시 금지) */
    private fun refreshSpeedLimit(lat: Double, lon: Double, force: Boolean = false) {
        if (!prefs.safetyAlerts) {
            try {
                b.speedLimitText.text = "--"
            } catch (_: Throwable) {
            }
            return
        }
        val now = System.currentTimeMillis()
        if (!force && (now - lastSpeedLimitAt < 12_000L || speedLimitJob?.isActive == true)) return
        lastSpeedLimitAt = now
        speedLimitJob?.cancel()
        speedLimitJob = lifecycleScope.launch {
            val limit = try {
                safetyRepository.fetchSpeedLimitNear(lat, lon)
            } catch (_: Throwable) {
                null
            }
            if (!isActive) return@launch
            currentSpeedLimit = limit
            try {
                b.speedLimitText.text = limit?.toString() ?: "--"
            } catch (_: Throwable) {
            }
        }
    }

    private fun showNavMenu() {
        val options = arrayOf("모의주행으로 전환", "3D/2D 보기 전환", "경로 미리보기로 돌아가기", "설정")
        AlertDialog.Builder(this)
            .setTitle("메뉴")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        stopNavigation(arrived = false)
                        startSimulation()
                    }
                    1 -> set3DState(!is3D)
                    2 -> stopNavigation(arrived = false)
                    3 -> openSettingsSafely()
                }
            }
            .show()
    }

    private fun openSettingsSafely() {
        try {
            startActivity(Intent(this, SettingsActivity::class.java))
        } catch (t: Throwable) {
            AriaApplication.recordStartupError(this, t, "설정 화면 열기 실패")
            toast("설정 화면을 열지 못했습니다: ${t.javaClass.simpleName}")
        }
    }

    private fun confirmLeaveNav(action: () -> Unit) {
        if (!navigationActive) {
            action()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("안내를 종료할까요?")
            .setMessage("새 목적지를 찾으려면 현재 경로 안내를 종료합니다.")
            .setPositiveButton("계속") { _, _ ->
                stopNavigation(arrived = false)
                action()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun confirmStopNavigation() {
        if (!navigationActive) return
        AlertDialog.Builder(this)
            .setTitle("안내를 종료할까요?")
            .setMessage("현재 경로 안내를 종료합니다.")
            .setPositiveButton("종료") { _, _ -> stopNavigation(arrived = false) }
            .setNegativeButton("계속 안내", null)
            .show()
    }

    private fun stopNavigation(arrived: Boolean) {
        simulationEngine?.stop()
        simulationEngine = null
        stopRealService()
        navigationActive = false
        simulationMode = false
        simLat = null
        simLon = null
        rerouting = false
        lastRemainingMeters = null
        lastRemainingSeconds = null
        speedLimitJob?.cancel()
        safetyJob?.cancel()
        exitNavigationUi()
        if (arrived) {
            b.routePreviewCard.visibility = View.GONE
        } else if (selectedRoute != null) {
            updatePreviewCard()
        }
        refreshMarkers()
    }

    private fun stopRealService() {
        try {
            stopService(Intent(this, NavigationForegroundService::class.java).setAction(NavigationForegroundService.ACTION_STOP))
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- Aria voice

    private fun startAriaListening() {
        if (aria.isListening) {
            aria.stopListening()
            updateVoiceStatus("아리아")
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingStartAria = true
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        startAriaListeningInternal()
    }

    private fun startAriaListeningInternal() {
        if (prefs.wakeEnabled) {
            // Ask the wake service to yield the microphone briefly.
            try {
                startService(Intent(this, AriaWakeService::class.java).setAction(AriaWakeService.ACTION_PAUSE))
            } catch (_: Exception) {
            }
        }
        aria.startListening()
    }

    private fun updateVoiceStatus(text: String) {
        val display = if (text.length > 18) text.take(17) + "…" else text
        try {
            b.voiceStatusText.text = display.ifBlank { "아리아" }
        } catch (_: Throwable) {
        }
    }

    private fun handleVoiceCommand(command: VoiceCommand, heard: String) {
        try {
            if (shouldRouteToLlm(command, heard)) {
                askLlm(heard, command)
                return
            }
            updateVoiceStatus("아리아")
            executeVoiceCommand(command)
        } catch (t: Throwable) {
            updateVoiceStatus("아리아")
            toast("음성 명령 처리 오류: ${t.javaClass.simpleName}")
        }
    }

    /**
     * Hybrid routing: clear single commands (the 13 local intents) run immediately on-device at
     * zero cost. Free-form questions (parser returned Unknown) and compound requests go to the
     * configured LLM when AI mode is enabled and a key is stored.
     */
    private fun shouldRouteToLlm(command: VoiceCommand, heard: String): Boolean {
        val ready = try {
            llmClient.isReady()
        } catch (_: Throwable) {
            false
        }
        if (!ready) return false
        if (command is VoiceCommand.Unknown) return true
        val compact = heard.replace(" ", "")
        val compoundTokens = listOf("하고", "한후", "한다음", "그리고", "하면서", "동시에", "같이", "한번에", "이어서")
        return compoundTokens.any { compact.contains(it) }
    }

    private fun askLlm(heard: String, localCommand: VoiceCommand) {
        llmJob?.cancel()
        updateVoiceStatus("AI 답변 중...")
        showAssistantPending(heard)
        llmJob = lifecycleScope.launch {
            val result = try {
                llmClient.ask(heard, buildLlmContext())
            } catch (t: Throwable) {
                LlmAskResult(success = false, error = "AI 요청 오류: ${t.javaClass.simpleName}")
            }
            if (!isActive) return@launch
            val response = result.response
            if (result.success && response != null) {
                applyLlmAction(response.action, response.query)
                showAssistantReply(response.reply)
                updateVoiceStatus("아리아")
                speaker.speak(response.reply, force = true)
            } else {
                val error = result.error ?: "AI 요청에 실패했습니다."
                updateVoiceStatus("아리아")
                if (prefs.llmFallbackToLocal) {
                    showAssistantReply("AI 연결 실패 · 로컬 모드로 처리합니다.\n$error")
                    if (localCommand !is VoiceCommand.Unknown) {
                        try {
                            executeVoiceCommand(localCommand)
                        } catch (_: Throwable) {
                        }
                    } else {
                        speaker.speak("AI 연결에 실패했습니다. $error", force = true)
                    }
                } else {
                    showAssistantReply("AI 연결 실패\n$error")
                    speaker.speak("AI 연결에 실패했습니다. $error", force = true)
                }
            }
        }
    }

    // ---------------------------------------------------------------- Aria AI card

    private fun showAssistantPending(heard: String) {
        try {
            assistantBannerJob?.cancel()
            b.assistantQuestionText.text = "나: $heard"
            b.assistantQuestionText.visibility = View.VISIBLE
            b.assistantTitleText.text = "[AI 답변 중...]"
            b.assistantTitleText.setTextColor(ContextCompat.getColor(this, R.color.amber_500))
            b.assistantReplyText.text = "요청을 이해하고 답을 만드는 중입니다…"
            b.assistantCard.visibility = View.VISIBLE
            applyTopOffsets()
        } catch (_: Throwable) {
        }
    }

    private fun showAssistantReply(reply: String) {
        try {
            assistantBannerJob?.cancel()
            b.assistantTitleText.text = "아리아 · AI"
            b.assistantTitleText.setTextColor(ContextCompat.getColor(this, R.color.teal_600))
            b.assistantReplyText.text = reply
            b.assistantCard.visibility = View.VISIBLE
            applyTopOffsets()
            assistantBannerJob = lifecycleScope.launch {
                delay(9_000)
                hideAssistantCard()
            }
        } catch (_: Throwable) {
        }
    }

    private fun hideAssistantCard() {
        assistantBannerJob?.cancel()
        if (!::b.isInitialized) return
        try {
            if (b.assistantCard.visibility != View.VISIBLE) return
            b.assistantCard.visibility = View.GONE
            applyTopOffsets()
        } catch (_: Throwable) {
        }
    }

    private fun buildLlmContext(): String {
        val sb = StringBuilder()
        val simActive = simulationMode && navigationActive
        val realActive = navigationActive && !simulationMode
        val lat = if (simActive) simLat ?: currentLat else currentLat
        val lon = if (simActive) simLon ?: currentLon else currentLon
        val locationText = if (lat != null && lon != null) {
            val area = currentAreaSummary?.takeIf { it.isNotBlank() }
            val coord = "위도 %.4f, 경도 %.4f".format(Locale.US, lat, lon)
            if (area != null) "$area 근처 ($coord)" else "좌표 $coord (주소 미확인)"
        } else {
            "위치 미확인 (GPS/위치 권한 없음)"
        }
        sb.appendLine("현재 위치: $locationText")
        sb.appendLine(
            "주행 상태: " + when {
                simActive -> "모의주행 중"
                realActive -> "실제주행 안내 중"
                else -> "안내 중 아님"
            }
        )
        val dest = selectedDestination
        val route = selectedRoute
        if (dest != null && route != null) {
            val remainMeters = if (navigationActive) lastRemainingMeters ?: route.distanceMeters else route.distanceMeters
            val remainSeconds = if (navigationActive) lastRemainingSeconds ?: route.durationSeconds else route.durationSeconds
            val prefix = if (navigationActive) "활성 목적지" else "목적지(경로 계산됨, 안내 시작 전)"
            sb.appendLine("$prefix: ${dest.name}" + if (dest.address.isNotBlank()) " (${dest.address})" else "")
            sb.appendLine(
                "남은 거리: 약 %.1fkm, 남은 시간: 약 %d분".format(
                    Locale.US, remainMeters / 1000.0, (remainSeconds / 60.0).roundToInt()
                )
            )
        } else {
            sb.appendLine("목적지/경로: 없음")
        }
        sb.appendLine("지도 보기: " + if (is3D) "3D" else "2D")
        sb.appendLine("집 저장: " + if (prefs.getHome() != null) "설정됨" else "미설정")
        sb.appendLine("회사 저장: " + if (prefs.getCompany() != null) "설정됨" else "미설정")
        sb.appendLine("지도 확대 단계: ${prefs.mapZoom}")
        return sb.toString().trim()
    }

    /** Executes the structured action returned by the LLM without extra TTS (the reply is spoken once). */
    private fun applyLlmAction(action: String, query: String) {
        val q = query.trim()
        try {
            when (action) {
                AriaLlmClient.ACTION_NONE -> Unit
                "search" -> {
                    if (q.isEmpty()) return
                    openSearchPanelWithoutKeyboard()
                    assignmentMode = null
                    if (b.searchInput.text.toString() != q) {
                        b.searchInput.setText(q)
                    } else {
                        onSearchQueryChanged(q)
                    }
                }
                "navigate" -> {
                    if (q.isEmpty()) return
                    activeQuery = q
                    searchJob?.cancel()
                    searchJob = lifecycleScope.launch {
                        val local = searchRepository.localSuggestions(q, prefs)
                        runRemoteSearch(q, local, autoSelect = true, speakSelection = false)
                    }
                }
                "nearby" -> {
                    val category = NearbyCategory.fromQuery(q)
                    if (category != null) {
                        performCategorySearch(category)
                    } else if (q.isNotEmpty()) {
                        activeQuery = q
                        searchJob?.cancel()
                        searchJob = lifecycleScope.launch {
                            val local = searchRepository.localSuggestions(q, prefs)
                            runRemoteSearch(q, local, autoSelect = true, speakSelection = false)
                        }
                    }
                }
                "start_sim" -> if (selectedRoute != null) startSimulation(announce = false)
                "stop_sim" -> if (simulationMode) stopNavigation(arrived = false)
                "zoom_in" -> zoomBy(true)
                "zoom_out" -> zoomBy(false)
                "mode_3d" -> set3DState(true, speak = false)
                "mode_2d" -> set3DState(false, speak = false)
                "go_home" -> navigateToSavedPlace(AssignmentSlot.HOME)
                "go_work" -> navigateToSavedPlace(AssignmentSlot.COMPANY)
                "current_location" -> announceCurrentLocation(speakResult = false)
                "stop_nav" -> if (navigationActive) stopNavigation(arrived = false)
            }
        } catch (t: Throwable) {
            toast("동작 실행 오류: ${t.javaClass.simpleName}")
        }
    }

    private fun navigateToSavedPlace(slot: AssignmentSlot) {
        val saved = if (slot == AssignmentSlot.HOME) prefs.getHome() else prefs.getCompany()
        if (saved != null) {
            planRoute(saved.toPlace())
        } else {
            assignmentMode = slot
            openSearchPanelWithoutKeyboard()
            if (!b.searchInput.text.isNullOrEmpty()) b.searchInput.setText("")
            showLocalSearchHome()
            toast((if (slot == AssignmentSlot.HOME) "집" else "회사") + "으로 저장할 장소를 검색해 선택하세요.")
        }
    }

    private fun refreshAreaSummary(lat: Double, lon: Double) {
        val last = areaSummaryAt
        if (last != null && GeoMath.haversine(last.lat, last.lon, lat, lon) < 300.0) return
        areaSummaryAt = Pt(lat, lon)
        lifecycleScope.launch {
            val area = try {
                searchRepository.reverseGeocode(lat, lon)
            } catch (_: Throwable) {
                null
            }
            if (!area.isNullOrBlank()) {
                val at = areaSummaryAt
                if (at != null && GeoMath.haversine(at.lat, at.lon, lat, lon) < 300.0) {
                    currentAreaSummary = area
                    if (navigationActive) mapLocationPillText(area)
                }
            }
        }
    }

    private fun executeVoiceCommand(command: VoiceCommand) {
        when (command) {
            VoiceCommand.NavigateHome -> {
                val home = prefs.getHome()
                if (home != null) {
                    speaker.speak("집으로 안내를 준비합니다.", force = true)
                    planRoute(home.toPlace())
                } else {
                    speaker.speak("집이 설정되어 있지 않습니다. 검색 결과에서 집으로 저장할 장소를 선택하세요.", force = true)
                    assignmentMode = AssignmentSlot.HOME
                    openSearchPanel()
                    b.searchInput.setText("")
                    showLocalSearchHome()
                }
            }
            VoiceCommand.NavigateWork -> {
                val company = prefs.getCompany()
                if (company != null) {
                    speaker.speak("회사로 안내를 준비합니다.", force = true)
                    planRoute(company.toPlace())
                } else {
                    speaker.speak("회사가 설정되어 있지 않습니다. 검색 결과에서 회사로 저장할 장소를 선택하세요.", force = true)
                    assignmentMode = AssignmentSlot.COMPANY
                    openSearchPanel()
                    b.searchInput.setText("")
                    showLocalSearchHome()
                }
            }
            is VoiceCommand.Nearby -> {
                speaker.speak("가까운 ${command.category.label}을 찾아보겠습니다.", force = true)
                performCategorySearch(command.category)
            }
            is VoiceCommand.SetDestination -> {
                val query = command.query.trim()
                if (query.isEmpty()) {
                    speaker.speak("목적지를 다시 말씀해 주세요.", force = true)
                } else {
                    toast("‘$query’ 목적지 검색 중")
                    updateVoiceStatus("목적지 검색 중")
                    activeQuery = query
                    searchJob?.cancel()
                    searchJob = lifecycleScope.launch {
                        val local = searchRepository.localSuggestions(query, prefs)
                        runRemoteSearch(query, local, autoSelect = true)
                    }
                }
            }
            VoiceCommand.StartNavigation -> {
                if (selectedRoute == null) speaker.speak("먼저 목적지를 검색해 주세요.", force = true)
                else startRealDriving()
            }
            VoiceCommand.StopNavigation -> {
                if (navigationActive) {
                    stopNavigation(arrived = false)
                    speaker.speak("안내를 종료했습니다.", force = true)
                } else speaker.speak("진행 중인 안내가 없습니다.", force = true)
            }
            VoiceCommand.ZoomIn -> {
                zoomBy(true)
                speaker.speak("지도를 확대했습니다.", force = false)
            }
            VoiceCommand.ZoomOut -> {
                zoomBy(false)
                speaker.speak("지도를 축소했습니다.", force = false)
            }
            VoiceCommand.Set3D -> set3DState(true)
            VoiceCommand.Set2D -> set3DState(false)
            VoiceCommand.StartSimulation -> {
                if (selectedRoute == null) speaker.speak("먼저 목적지를 검색해 경로를 선택해 주세요.", force = true)
                else startSimulation()
            }
            VoiceCommand.StopSimulation -> {
                if (simulationMode) {
                    stopNavigation(arrived = false)
                    speaker.speak("모의주행을 종료했습니다.", force = true)
                } else speaker.speak("모의주행 중이 아닙니다.", force = true)
            }
            VoiceCommand.WhereAmI -> announceCurrentLocation()
            is VoiceCommand.Unknown -> {
                speaker.speak(
                    "명령을 이해하지 못했습니다. 집으로 안내, 회사로 안내, 가까운 주유소 찾아줘, 경로 안내 시작처럼 말씀해 주세요.\n자유로운 질문은 설정에서 아리아 AI(LLM API)를 켜 주세요.",
                    force = true
                )
            }
        }
    }

    private fun announceCurrentLocation(speakResult: Boolean = true) {
        val lat = if (simulationMode) simLat ?: currentLat else currentLat
        val lon = if (simulationMode) simLon ?: currentLon else currentLon
        if (lat == null || lon == null) {
            speaker.speak("현재 위치를 아직 확인하지 못했습니다. 위치 버튼을 눌러 주세요.", force = true)
            locateMe()
            return
        }
        if (speakResult) updateVoiceStatus("위치 확인 중")
        lifecycleScope.launch {
            val area = try {
                searchRepository.reverseGeocode(lat, lon)
            } catch (_: Throwable) {
                null
            }
            if (!area.isNullOrBlank()) currentAreaSummary = area
            val text = if (!area.isNullOrBlank()) {
                "현재 위치는 $area 근처입니다."
            } else {
                "현재 위치는 북위 ${"%.4f".format(Locale.US, lat)}, 동경 ${"%.4f".format(Locale.US, lon)} 입니다."
            }
            if (speakResult) {
                speaker.speak(text, force = true)
            }
            updateVoiceStatus("아리아")
        }
    }

    private fun ensureWakeService() {
        if (!prefs.wakeEnabled) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, AriaWakeService::class.java).setAction(AriaWakeService.ACTION_START)
            )
        } catch (_: Throwable) {
        }
    }

    // ---------------------------------------------------------------- v1.2.3: Gen5W Home / Highway / Weather

    private fun setupHome() {
        b.btnOpenHome.setOnClickListener { showHomeOverlay() }
        b.btnHomeClose.setOnClickListener { hideHomeOverlay() }
        b.tileNavigation.setOnClickListener { hideHomeOverlay() }
        b.tileSearch.setOnClickListener {
            hideHomeOverlay()
            openSearchPanel()
        }
        b.tileFavorites.setOnClickListener {
            hideHomeOverlay()
            showFavoritesList()
        }
        b.tileRecent.setOnClickListener {
            hideHomeOverlay()
            showRecentList()
        }
        b.tileAria.setOnClickListener {
            hideHomeOverlay()
            startAriaListening()
        }
        b.tileOffline.setOnClickListener {
            hideHomeOverlay()
            try {
                startActivity(Intent(this, OfflineMapActivity::class.java))
            } catch (t: Throwable) {
                toast("오프라인 지도를 열지 못했습니다: ${t.javaClass.simpleName}")
            }
        }
        b.tileSettings.setOnClickListener { openSettingsSafely() }
        b.btnHighwayToggle.setOnClickListener { setHighwayMode(!highwayMode) }
        b.btnHighwayFilter.setOnClickListener {
            highwayRestOnly = !highwayRestOnly
            updateHighwayFilterUi()
            renderHighwayPanel(highwayCurrentAlong, force = true)
        }
        updateHighwayFilterUi()
    }

    /** v1.2.3: MapView 재생성 없이 뷰 레이어만 교체해 0.1초 안에 홈 화면을 보여 줍니다. */
    private fun showHomeOverlay() {
        if (!::b.isInitialized || homeVisible) return
        try {
            if (navigationActive) return
            if (searchPanelOpen) closeSearchPanel()
            homeVisible = true
            b.homeOverlay.visibility = View.VISIBLE
            b.homeOverlay.alpha = 0f
            b.homeOverlay.animate().alpha(1f).setDuration(160L).start()
            try {
                b.mapContainer.visibility = View.INVISIBLE
            } catch (_: Throwable) {
            }
            updateHomeClock()
            startHomeClockTicker()
            refreshHomeWeather()
        } catch (_: Throwable) {
        }
    }

    private fun hideHomeOverlay() {
        if (!::b.isInitialized || !homeVisible) return
        homeVisible = false
        try {
            b.homeOverlay.animate().cancel()
            b.homeOverlay.visibility = View.GONE
        } catch (_: Throwable) {
        }
        try {
            b.mapContainer.visibility = View.VISIBLE
        } catch (_: Throwable) {
        }
        try {
            homeClockJob?.cancel()
        } catch (_: Throwable) {
        }
    }

    private fun updateHomeClock() {
        try {
            val cal = java.util.Calendar.getInstance()
            val hour24 = cal.get(java.util.Calendar.HOUR_OF_DAY)
            val ampm = if (hour24 < 12) "AM" else "PM"
            val h12 = (hour24 % 12).let { if (it == 0) 12 else it }
            val minute = String.format(Locale.US, "%02d", cal.get(java.util.Calendar.MINUTE))
            b.homeClockText.text = "$h12:$minute $ampm"
            val days = arrayOf("일", "월", "화", "수", "목", "금", "토")
            val dow = (cal.get(java.util.Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6)
            b.homeDateText.text = "${cal.get(java.util.Calendar.MONTH) + 1}월 ${cal.get(java.util.Calendar.DAY_OF_MONTH)}일 (${days[dow]})"
        } catch (_: Throwable) {
        }
    }

    private fun startHomeClockTicker() {
        try {
            homeClockJob?.cancel()
            homeClockJob = lifecycleScope.launch {
                while (isActive) {
                    if (!homeVisible) break
                    updateHomeClock()
                    delay(1000)
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** 현재 위치 → 마지막 저장 위치 → 기본 화성시청 순서로 날씨 조회 지점을 정합니다. */
    private fun homeWeatherLocation(): Pt {
        val lat = currentLat
        val lon = currentLon
        if (lat != null && lon != null) return Pt(lat, lon)
        val lastLat = prefs.lastLat
        val lastLon = prefs.lastLon
        if (lastLat != null && lastLon != null) return Pt(lastLat, lastLon)
        return Pt(37.19909, 126.83097)
    }

    private fun refreshHomeWeather() {
        if (!::b.isInitialized) return
        val loc = homeWeatherLocation()
        val cached = weatherCache
        val fresh = cached != null && System.currentTimeMillis() - weatherCacheAt < 10 * 60 * 1000L &&
            GeoMath.haversine(weatherCacheLat, weatherCacheLon, loc.lat, loc.lon) < 5000.0
        if (fresh) {
            cached?.let { renderHomeWeather(it) }
            return
        }
        weatherJob?.cancel()
        weatherJob = lifecycleScope.launch {
            val result = try {
                weatherRepository.fetchCurrent(loc.lat, loc.lon)
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (!isActive) return@launch
            result.onSuccess { w ->
                weatherCache = w
                weatherCacheAt = System.currentTimeMillis()
                weatherCacheLat = loc.lat
                weatherCacheLon = loc.lon
                renderHomeWeather(w)
            }.onFailure {
                if (weatherCache == null) {
                    try {
                        b.homeWeatherText.text = "--°C"
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun renderHomeWeather(w: WeatherNow) {
        try {
            b.homeWeatherText.text = "${w.emoji} ${w.tempC.roundToInt()}°C ${w.label}"
        } catch (_: Throwable) {
        }
    }

    // --- v1.2.3: 고속도로 모드 타임라인 (IC / JC / 휴게소) ---

    private fun loadHighwayItems(route: RouteOption?) {
        highwayJob?.cancel()
        highwayLastRenderKey = ""
        if (route == null) {
            highwayItems = emptyList()
            highwayLoading = false
            renderHighwayPanel(highwayCurrentAlong, force = true)
            return
        }
        highwayItems = emptyList()
        highwayLoading = true
        renderHighwayPanel(highwayCurrentAlong, force = true)
        highwayJob = lifecycleScope.launch {
            val result = try {
                highwayRepository.fetchAlongRoute(route)
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (!isActive) return@launch
            result.onSuccess { list -> highwayItems = list }
                .onFailure { highwayItems = emptyList() }
            highwayLoading = false
            renderHighwayPanel(highwayCurrentAlong, force = true)
        }
    }

    private fun setHighwayMode(on: Boolean) {
        highwayMode = on
        try {
            b.guidanceCard.visibility = if (on) View.GONE else if (navigationActive) View.VISIBLE else View.GONE
            b.highwayPanel.visibility = if (on && navigationActive) View.VISIBLE else View.GONE
            b.btnHighwayToggle.text = if (on) "일반 안내" else "고속 모드"
            b.btnHighwayToggle.setBackgroundResource(if (on) R.drawable.bg_filter_chip_selected else R.drawable.bg_filter_chip)
        } catch (_: Throwable) {
        }
        if (on) renderHighwayPanel(highwayCurrentAlong, force = true)
    }

    private fun updateHighwayFilterUi() {
        try {
            b.btnHighwayFilter.text = if (highwayRestOnly) "전체 보기" else "휴게소만 보기"
            b.btnHighwayFilter.setBackgroundResource(if (highwayRestOnly) R.drawable.bg_filter_chip_selected else R.drawable.bg_filter_chip)
        } catch (_: Throwable) {
        }
    }

    /** 현재 주행 거리 기준으로 남은 IC/JC/휴게소를 다시 그립니다. 지나간 항목은 자동으로 빠집니다. */
    private fun renderHighwayPanel(currentAlong: Double, force: Boolean = false) {
        if (!::b.isInitialized) return
        try {
            if (!navigationActive || !highwayMode) return
            val now = System.currentTimeMillis()
            if (!force && now - highwayLastRenderAt < 450L) return
            val upcoming = highwayItems
                .filter { it.alongMeters > currentAlong + 15.0 }
                .let { list -> if (highwayRestOnly) list.filter { it.type == HighwayType.SERVICE } else list }
                .take(8)
            val key = upcoming.joinToString("|") {
                "${it.type}:${it.name}:${((it.alongMeters - currentAlong) / 100.0).toInt()}"
            } + "|f$highwayRestOnly|h$highwayLoading"
            if (!force && key == highwayLastRenderKey) return
            highwayLastRenderKey = key
            highwayLastRenderAt = now
            val container = b.highwayListContainer
            container.removeAllViews()
            if (upcoming.isEmpty()) {
                b.highwayEmptyText.visibility = View.VISIBLE
                b.highwayEmptyText.text = when {
                    highwayRestOnly && highwayItems.isNotEmpty() -> "앞쪽에 남은 휴게소가 없습니다."
                    highwayItems.isEmpty() && highwayLoading -> "경로 주변 IC/휴게소 정보를 불러오는 중…"
                    highwayItems.isEmpty() -> "경로 주변 IC/휴게소 정보를 불러오지 못했거나 없습니다."
                    else -> "지나갈 남은 IC/휴게소가 없습니다."
                }
                return
            }
            b.highwayEmptyText.visibility = View.GONE
            upcoming.forEach { item ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                val badgeText = when (item.type) {
                    HighwayType.IC -> "IC"
                    HighwayType.JC -> "JC"
                    HighwayType.SERVICE -> "휴게소"
                }
                val badge = TextView(this).apply {
                    text = badgeText
                    textSize = if (item.type == HighwayType.SERVICE) 8.5f else 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setBackgroundResource(
                        when (item.type) {
                            HighwayType.IC -> R.drawable.bg_ic_badge
                            HighwayType.JC -> R.drawable.bg_jc_badge
                            HighwayType.SERVICE -> R.drawable.bg_service_badge
                        }
                    )
                }
                val badgeSize = if (item.type == HighwayType.SERVICE) dp(36) else dp(32)
                row.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))
                val nameView = TextView(this).apply {
                    text = item.name
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                row.addView(nameView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(9)
                })
                val remain = (item.alongMeters - currentAlong).coerceAtLeast(0.0)
                val distText = if (remain >= 1000.0) String.format(Locale.US, "%.1f km", remain / 1000.0)
                else "${((remain / 10.0).toInt() * 10).coerceAtLeast(10)} m"
                val distView = TextView(this).apply {
                    text = distText
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(0xFF8FC4FF.toInt())
                    fontFeatureSettings = "tnum"
                }
                row.addView(distView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                })
                container.addView(row)
            }
        } catch (_: Throwable) {
        }
    }

    // ---------------------------------------------------------------- Helpers

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestLocationPermissions() {
        locationPermissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
    }

    private fun isGpsEnabled(): Boolean {
        val lm = getSystemService(LocationManager::class.java)
        return try {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            true
        }
    }

    private fun showKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.showSoftInput(b.searchInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(b.searchInput.windowToken, 0)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val STYLE_DAY = "https://tiles.openfreemap.org/styles/liberty"
        const val STYLE_NIGHT = "https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json"
        private val DEFAULT_ORIGIN = Pt(37.5665, 126.9780) // 서울시청
        private const val ALERT_RANGE_METERS = 450.0
        private const val ROUTE_SOURCE = "aria-route-source"
        private const val ROUTE_ALT_SOURCE = "aria-route-alt-source"
        private const val ROUTE_GLOW_LAYER = "aria-route-glow-layer"
        private const val ROUTE_LAYER = "aria-route-layer"
        private const val ROUTE_CORE_LAYER = "aria-route-core-layer"
        private const val ROUTE_CASING_LAYER = "aria-route-casing-layer"
        private const val ROUTE_ALT_LAYER = "aria-route-alt-layer"
        private const val ROUTE_ALT_CASING_LAYER = "aria-route-alt-casing-layer"
        private const val ROUTE_ARROW_LAYER = "aria-route-arrow-layer"
        private const val ROUTE_ARROW_IMAGE = "aria-route-arrow"
    }
}
