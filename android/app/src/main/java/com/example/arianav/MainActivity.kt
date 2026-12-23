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
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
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
import com.example.arianav.data.NearbyCategory
import com.example.arianav.data.Place
import com.example.arianav.data.Pt
import com.example.arianav.data.RouteOption
import com.example.arianav.data.RouteRepository
import com.example.arianav.data.RouteStep
import com.example.arianav.data.SavedPlace
import com.example.arianav.data.SearchRepository
import com.example.arianav.databinding.ActivityMainBinding
import com.example.arianav.nav.SimulationEngine
import com.example.arianav.nav.SimulationState
import com.example.arianav.service.AriaWakeService
import com.example.arianav.service.NavLocation
import com.example.arianav.service.NavigationBus
import com.example.arianav.service.NavigationForegroundService
import com.example.arianav.ui.SearchAdapter
import com.example.arianav.ui.SettingsActivity
import com.example.arianav.util.ChosungMatcher
import com.example.arianav.util.GeoMath
import com.example.arianav.util.ManeuverFormatter
import com.example.arianav.util.ManeuverKind
import com.example.arianav.voice.AriaAssistant
import com.example.arianav.voice.AriaCommandParser
import com.example.arianav.voice.GuidanceSpeaker
import com.example.arianav.voice.VoiceCommand
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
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
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: AppPreferences
    private val searchRepository = SearchRepository()
    private val routeRepository = RouteRepository()

    private lateinit var speaker: GuidanceSpeaker
    private lateinit var aria: AriaAssistant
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
            originCallback?.invoke(mapCenter())
            if (pendingStartReal) {
                pendingStartReal = false
                toast("실제주행 안내에는 위치 권한이 필요합니다.")
            }
            if (originCallback != null) {
                toast("위치 권한이 없어 지도 중심을 출발지로 사용합니다.")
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        prefs = AppPreferences(this)
        is3D = prefs.use3D
        styleIsNight = prefs.nightMode
        b.btn3D.text = if (is3D) "3D" else "2D"

        // Restore last known real location (never a fixed demo point).
        if (prefs.lastLat != null && prefs.lastLon != null) {
            currentLat = prefs.lastLat
            currentLon = prefs.lastLon
        }

        setupWindow()
        setupMap(savedInstanceState)
        setupSearch()
        setupListeners()
        setupBackNavigation()

        speaker = GuidanceSpeaker(this, prefs)
        aria = AriaAssistant(
            this,
            onState = { state -> runOnUiThread { updateVoiceStatus(state) } },
            onResult = { command, heard -> runOnUiThread { handleVoiceCommand(command, heard) } }
        )

        NavigationBus.listener = { location -> runOnUiThread { handleRealLocation(location) } }
        registerWakeReceiver()
        adjustResponsiveWidths()
    }

    override fun onStart() {
        super.onStart()
        b.mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        b.mapView.onResume()
        val pref3d = prefs.use3D
        if (pref3d != is3D) {
            is3D = pref3d
            b.btn3D.text = if (is3D) "3D" else "2D"
            if (!navigationActive) map?.animateCamera(CameraUpdateFactory.tiltTo(if (is3D) 50.0 else 0.0))
        }
        if (prefs.nightMode != styleIsNight) {
            loadStyle()
        }
        if (prefs.wakeEnabled) ensureWakeService()
    }

    override fun onPause() {
        b.mapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        b.mapView.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        b.mapView.onLowMemory()
    }

    override fun onDestroy() {
        simulationEngine?.stop()
        simulationEngine = null
        aria.destroy()
        speaker.shutdown()
        if (NavigationBus.listener != null) NavigationBus.listener = null
        if (wakeReceiverRegistered) {
            try {
                unregisterReceiver(wakeReceiver)
            } catch (_: Exception) {
            }
            wakeReceiverRegistered = false
        }
        b.mapView.onDestroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        b.mapView.onSaveInstanceState(outState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        adjustResponsiveWidths()
    }

    private fun registerWakeReceiver() {
        if (wakeReceiverRegistered) return
        ContextCompat.registerReceiver(
            this,
            wakeReceiver,
            IntentFilter(AriaWakeService.ACTION_WAKE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        wakeReceiverRegistered = true
    }

    // ---------------------------------------------------------------- Window / layout

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.topContainer.setPadding(dp(12), dp(10) + bars.top, dp(12), 0)
            b.guidanceCard.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                topMargin = dp(116) + bars.top
            }
            b.mapLoadingBanner.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                topMargin = dp(118) + bars.top
            }
            b.mapErrorBanner.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                topMargin = dp(112) + bars.top
            }
            b.routePreviewCard.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = dp(14) + bars.bottom
            }
            b.navBottomBar.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = dp(10) + bars.bottom
            }
            b.rightControls.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                marginEnd = dp(12) + bars.right
            }
            b.searchPanel.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                topMargin = dp(12) + bars.top
                bottomMargin = dp(12) + bars.bottom
                marginEnd = dp(12) + bars.right
            }
            insets
        }
        ViewCompat.requestApplyInsets(b.root)
    }

    private fun adjustResponsiveWidths() {
        val screenWidthPx = resources.displayMetrics.widthPixels
        val screenWidthDp = resources.configuration.screenWidthDp
        b.searchPanel.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            width = if (screenWidthDp >= 600) dp(minOf(440, (screenWidthDp * 0.42f).toInt()))
            else screenWidthPx - dp(16)
        }
        b.guidanceCard.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            width = minOf(dp(380), screenWidthPx - dp(24))
        }
        b.routePreviewCard.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
            width = minOf(dp(440), screenWidthPx - dp(24))
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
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
        b.mapView.addOnDidFailLoadingMapListener { error ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                styleReady = false
                b.mapLoadingBanner.visibility = View.GONE
                b.mapErrorBanner.visibility = View.VISIBLE
                b.mapErrorText.text = "지도를 불러오지 못했습니다. 인터넷 연결을 확인한 뒤 재시도해 주세요.\n${error.take(140)}"
            }
        }
        b.mapView.addOnDidFinishLoadingStyleListener { }
        b.mapView.onCreate(savedInstanceState)
        b.mapView.getMapAsync { mapLibreMap ->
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
            val startTarget = if (hasLast) LatLng(prefs.lastLat!!, prefs.lastLon!!) else LatLng(36.3, 127.8)
            val startZoom = if (hasLast) 13.5 else 6.5
            mapLibreMap.cameraPosition = CameraPosition.Builder()
                .target(startTarget)
                .zoom(startZoom)
                .tilt(if (is3D) 50.0 else 0.0)
                .bearing(0.0)
                .build()
            mapLibreMap.addOnMapClickListener {
                // Tapping the map dismisses the keyboard but never changes the route.
                hideKeyboard()
                false
            }
            loadStyle()
            refreshMarkers()
        }
    }

    private fun loadStyle() {
        val m = map ?: return
        styleReady = false
        styleIsNight = prefs.nightMode
        b.mapLoadingBanner.visibility = View.VISIBLE
        b.mapErrorBanner.visibility = View.GONE
        val url = if (styleIsNight) STYLE_NIGHT else STYLE_DAY
        m.setStyle(Style.Builder().fromUri(url)) { style ->
            styleReady = true
            b.mapLoadingBanner.visibility = View.GONE
            b.mapErrorBanner.visibility = View.GONE
            setupRouteLayers(style)
            updateRouteLayers()
            refreshMarkers()
        }
    }

    private fun setupRouteLayers(style: Style) {
        if (style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE) == null) {
            style.addSource(GeoJsonSource(ROUTE_SOURCE, emptyFeatureCollection()))
        }
        if (style.getSourceAs<GeoJsonSource>(ROUTE_ALT_SOURCE) == null) {
            style.addSource(GeoJsonSource(ROUTE_ALT_SOURCE, emptyFeatureCollection()))
        }
        if (style.getLayer(ROUTE_CASING_LAYER) == null) {
            style.addLayer(
                LineLayer(ROUTE_CASING_LAYER, ROUTE_SOURCE).withProperties(
                    lineColor("#FFFFFF"),
                    lineWidth(13f),
                    lineOpacity(0.92f),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
        }
        if (style.getLayer(ROUTE_ALT_LAYER) == null) {
            style.addLayer(
                LineLayer(ROUTE_ALT_LAYER, ROUTE_ALT_SOURCE).withProperties(
                    lineColor("#8FA3B8"),
                    lineWidth(7f),
                    lineOpacity(0.88f),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
        }
        if (style.getLayer(ROUTE_LAYER) == null) {
            style.addLayer(
                LineLayer(ROUTE_LAYER, ROUTE_SOURCE).withProperties(
                    lineColor("#1D6FF2"),
                    lineWidth(8f),
                    lineOpacity(1f),
                    lineCap("round"),
                    lineJoin("round")
                )
            )
        }
    }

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
        listOfNotNull(currentLocationMarker, originMarker, destinationMarker).forEach {
            try {
                m.removeMarker(it)
            } catch (_: Exception) {
            }
        }
        currentLocationMarker = null
        originMarker = null
        destinationMarker = null

        currentLat?.let { lat ->
            currentLon?.let { lon ->
                currentLocationMarker = m.addMarker(
                    MarkerOptions()
                        .position(LatLng(lat, lon))
                        .icon(iconFor(R.drawable.ic_marker_location, 30))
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
                        .icon(iconFor(R.drawable.ic_marker_origin, 26))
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
        return if (target != null) Pt(target.latitude, target.longitude) else Pt(36.3, 127.8)
    }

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
        b.searchResults.adapter = searchAdapter
        searchAdapter.setHasStableIds(false)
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

        b.btnRetryMap.setOnClickListener { loadStyle() }
        b.btn3D.setOnClickListener { set3DState(!is3D) }
        b.btnNorth.setOnClickListener { toggleNorthLock() }
        b.btnZoomIn.setOnClickListener { zoomBy(true) }
        b.btnZoomOut.setOnClickListener { zoomBy(false) }
        b.btnLocate.setOnClickListener { locateMe() }
        b.btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        b.btnAria.setOnClickListener { startAriaListening() }

        b.btnClosePreview.setOnClickListener {
            if (!navigationActive) {
                selectedDestination = null
                selectedOrigin = null
                routes = emptyList()
                routeLoading = false
                b.routePreviewCard.visibility = View.GONE
                updateRouteLayers()
                refreshMarkers()
            }
        }
        b.btnStartSimulation.setOnClickListener { startSimulation() }
        b.btnStartReal.setOnClickListener { startRealDriving() }
        b.btnPauseResume.setOnClickListener { toggleSimulationPause() }
        b.btnSpeed.setOnClickListener { cycleSimulationSpeed() }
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

    private suspend fun runRemoteSearch(query: String, local: List<Place>, autoSelect: Boolean) {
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
                    speaker.speak("${place.name}(으)로 목적지를 설정합니다.")
                    if (searchPanelOpen) closeSearchPanel()
                    planRoute(place)
                } else {
                    speaker.speak("$query 검색 결과를 찾지 못했습니다.")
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
                    speaker.speak("${fallback.name}(으)로 목적지를 설정합니다.")
                    planRoute(fallback)
                } else {
                    speaker.speak("$query 검색 결과를 찾지 못했습니다.")
                    openSearchPanel()
                    b.searchInput.setText(query)
                }
            } else if (activeQuery == query) {
                b.searchProgress.visibility = View.GONE
                if (local.isEmpty()) {
                    searchAdapter.submit(emptyList())
                    b.searchStatusText.text = assignmentPrefix(error.message ?: "검색 서비스에 연결하지 못했습니다.")
                } else {
                    b.searchStatusText.text = assignmentPrefix("로컬 검색 ${local.size}곳 · 온라인 검색은 연결하지 못했습니다.")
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
                currentResults = list
                searchAdapter.submit(list)
                b.searchStatusText.text = "주변 ${category.label} ${list.size}곳 · 가까운 순"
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
        b.previewSummary.text = "실제 도로 경로를 계산하는 중…"
        b.previewDetail.text = destination.address
        b.alternativeContainer.removeAllViews()
        b.btnStartSimulation.isEnabled = false
        b.btnStartReal.isEnabled = false
    }

    private fun resolveOrigin(callback: (Pt) -> Unit) {
        val lat = currentLat
        val lon = currentLon
        if (lat != null && lon != null) {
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
                    setCurrentLocation(loc.latitude, loc.longitude, moveCamera = false)
                    callback(Pt(loc.latitude, loc.longitude))
                } else {
                    fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                        .addOnSuccessListener { fresh ->
                            if (fresh != null) {
                                setCurrentLocation(fresh.latitude, fresh.longitude, moveCamera = false)
                                callback(Pt(fresh.latitude, fresh.longitude))
                            } else callback(mapCenter())
                        }
                        .addOnFailureListener { callback(mapCenter()) }
                }
            }.addOnFailureListener { callback(mapCenter()) }
        } catch (_: SecurityException) {
            callback(mapCenter())
        }
    }

    private fun runRouteRequest(origin: Pt, destination: Place, isReroute: Boolean) {
        lifecycleScope.launch {
            val result = routeRepository.fetchRoutes(origin, destination.toPt())
            result.onSuccess { list ->
                routeLoading = false
                rerouting = false
                routes = list
                selectedRouteIndex = 0
                selectedDestination = destination
                selectedOrigin = origin
                prefs.addRecent(destination)
                updateRouteLayers()
                refreshMarkers()
                if (isReroute && navigationActive && !simulationMode) {
                    speaker.speak("새 경로로 다시 안내합니다.", force = true)
                    updatePreviewCard()
                    updateGuidance(selectedRoute?.nextStep(0.0), selectedRoute?.nextStep(0.0)?.alongStartMeters ?: 0.0, "실제주행")
                    return@launch
                }
                updatePreviewCard()
                if (!navigationActive) fitSelectedRoute()
                b.btnStartSimulation.isEnabled = true
                b.btnStartReal.isEnabled = true
            }.onFailure { error ->
                routeLoading = false
                rerouting = false
                if (isReroute) {
                    speaker.speak("새 경로를 찾지 못했습니다. 기존 경로를 유지합니다.", force = true)
                } else {
                    b.previewSummary.text = "경로를 찾지 못했습니다"
                    b.previewDetail.text = error.message ?: "네트워크 연결을 확인해 주세요."
                    b.btnStartSimulation.isEnabled = false
                    b.btnStartReal.isEnabled = false
                    toast(error.message ?: "경로를 불러오지 못했습니다.")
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
        b.previewSummary.text = "${route.summary} · ${GeoMath.formatDuration(route.durationSeconds)} · ${GeoMath.formatDistance(route.distanceMeters)}"
        val first = route.steps.drop(1).firstOrNull { it.kind != ManeuverKind.ARRIVE } ?: route.steps.lastOrNull()
        b.previewDetail.text = "첫 안내: ${first?.instruction ?: "경로를 따라 이동"}"
        b.btnStartSimulation.isEnabled = true
        b.btnStartReal.isEnabled = true
        b.alternativeContainer.removeAllViews()
        routes.forEachIndexed { index, option ->
            val selected = index == selectedRouteIndex
            val view = TextView(this).apply {
                text = "${option.summary}\n${GeoMath.formatDuration(option.durationSeconds)} · ${GeoMath.formatDistance(option.distanceMeters)}"
                textSize = 12f
                gravity = Gravity.CENTER
                maxLines = 2
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(ContextCompat.getColor(this@MainActivity, if (selected) R.color.teal_600 else R.color.text_primary))
                setBackgroundResource(if (selected) R.drawable.bg_alt_selected else R.drawable.bg_alt_normal)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (!navigationActive) selectRoute(index)
                }
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = dp(6)
            b.alternativeContainer.addView(view, lp)
        }
    }

    private fun selectRoute(index: Int) {
        if (index !in routes.indices || index == selectedRouteIndex) return
        selectedRouteIndex = index
        updateRouteLayers()
        updatePreviewCard()
        fitSelectedRoute()
        val route = routes[index]
        speaker.speak("${route.summary}, ${GeoMath.formatDuration(route.durationSeconds)} 경로를 선택했습니다.", force = true)
    }

    // ---------------------------------------------------------------- Map controls

    private fun set3DState(enabled: Boolean) {
        is3D = enabled
        prefs.use3D = enabled
        b.btn3D.text = if (enabled) "3D" else "2D"
        map?.animateCamera(CameraUpdateFactory.tiltTo(if (enabled) 50.0 else 0.0))
        speaker.speak(if (enabled) "3D 보기로 전환했습니다." else "2D 보기로 전환했습니다.", force = false)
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
        refreshMarkers()
        if (moveCamera) {
            map?.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(lat, lon))
                        .zoom(prefs.mapZoom.toDouble())
                        .tilt(if (is3D) 50.0 else 0.0)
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

    private fun startSimulation() {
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
        b.routePreviewCard.visibility = View.GONE
        b.navBottomBar.visibility = View.VISIBLE
        b.guidanceCard.visibility = View.VISIBLE
        b.quickScroll.visibility = View.GONE
        b.simControls.visibility = View.VISIBLE
        b.realModeBadge.visibility = View.GONE
        b.btnSpeed.text = "1x"
        b.btnPauseResume.setImageResource(R.drawable.ic_pause)
        b.navDestinationText.text = dest.name
        b.guidanceMode.text = "모의주행"
        selectedOrigin = route.points.first()
        refreshMarkers()
        speaker.announceStart(dest.name)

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
        updateLocationMarkerOnly(state.lat, state.lon)

        b.speedText.text = state.speedKmh.roundToInt().toString()
        b.navRemainingText.text = "남은 거리 ${GeoMath.formatDistance(state.remainingMeters)}"
        b.navTimeText.text = "남은 시간 ${GeoMath.formatDuration(state.remainingSeconds)}"
        b.navEtaText.text = "도착 ${GeoMath.formatEta(state.remainingSeconds)}"
        b.guidanceMode.text = "모의주행 ${state.multiplier}x"
        b.btnSpeed.text = "${state.multiplier}x"

        val step = state.nextStep
        updateGuidance(step, state.nextStepDistanceMeters, dest.name)
        if (step != null) {
            speaker.announceApproach(step.instruction, state.nextStepDistanceMeters, step.index)
        }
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

    private fun cycleSimulationSpeed() {
        val engine = simulationEngine ?: return
        if (!simulationMode) return
        engine.cycleMultiplier()
        b.btnSpeed.text = "${engine.multiplier}x"
        b.guidanceMode.text = "모의주행 ${engine.multiplier}x"
    }

    private fun updateGuidance(step: RouteStep?, distanceMeters: Double, destinationName: String) {
        if (step == null) {
            b.guidanceDistance.text = "—"
            b.guidanceInstruction.text = "목적지까지 이동"
            b.guidanceRoad.text = destinationName
            b.guidanceIcon.setImageResource(R.drawable.ic_straight)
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
    }

    private fun followCamera(lat: Double, lon: Double, bearingDegrees: Float) {
        val m = map ?: return
        if (!mapReady) return
        val cam = CameraPosition.Builder()
            .target(LatLng(lat, lon))
            .zoom(16.3)
            .tilt(if (is3D) 50.0 else 0.0)
            .bearing(if (northLocked) 0.0 else bearingDegrees.toDouble())
            .build()
        m.moveCamera(CameraUpdateFactory.newCameraPosition(cam))
    }

    private fun startRealDriving() {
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
                .setMessage("실제주행 안내를 사용하려면 위치 서비스(GPS)를 켜 주세요.")
                .setPositiveButton("설정 열기") { _, _ ->
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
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
        selectedOrigin = currentPt() ?: route.points.first()
        b.routePreviewCard.visibility = View.GONE
        b.navBottomBar.visibility = View.VISIBLE
        b.guidanceCard.visibility = View.VISIBLE
        b.quickScroll.visibility = View.GONE
        b.simControls.visibility = View.GONE
        b.realModeBadge.visibility = View.VISIBLE
        b.navDestinationText.text = dest.name
        b.guidanceMode.text = "실제주행"
        b.speedText.text = "0"
        b.navRemainingText.text = "남은 거리 ${GeoMath.formatDistance(route.distanceMeters)}"
        b.navTimeText.text = "남은 시간 ${GeoMath.formatDuration(route.durationSeconds)}"
        b.navEtaText.text = "도착 ${GeoMath.formatEta(route.durationSeconds)}"
        updateGuidance(route.nextStep(0.0), route.distanceMeters, dest.name)
        refreshMarkers()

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
        updateLocationMarkerOnly(loc.lat, loc.lon)

        val here = Pt(loc.lat, loc.lon)
        val projection = GeoMath.projectToPolyline(here, route.points, route.cumulative)
        val total = route.cumulative.lastOrNull() ?: route.distanceMeters
        val along = projection?.alongMeters?.coerceIn(0.0, total) ?: 0.0
        val remainingMeters = (total - along).coerceAtLeast(0.0)
        val remainingSeconds = if (total > 0.0) route.durationSeconds * (remainingMeters / total) else 0.0
        val speedKmh = if (loc.speedMps > 0f) loc.speedMps * 3.6f
        else estimateSpeedKmh(along, loc.timestamp)

        b.speedText.text = speedKmh.roundToInt().toString()
        b.navRemainingText.text = "남은 거리 ${GeoMath.formatDistance(remainingMeters)}"
        b.navTimeText.text = "남은 시간 ${GeoMath.formatDuration(remainingSeconds)}"
        b.navEtaText.text = "도착 ${GeoMath.formatEta(remainingSeconds)}"
        b.guidanceMode.text = "실제주행"

        val step = route.nextStep(along)
        val stepDist = if (step != null) (step.alongStartMeters - along).coerceAtLeast(0.0) else remainingMeters
        updateGuidance(step, stepDist, dest.name)
        if (step != null) speaker.announceApproach(step.instruction, stepDist, step.index)
        followCamera(loc.lat, loc.lon, if (loc.bearing > 0f) loc.bearing else 0f)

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

    private fun updateLocationMarkerOnly(lat: Double, lon: Double) {
        val m = map ?: return
        val marker = currentLocationMarker
        if (marker == null) {
            currentLocationMarker = m.addMarker(
                MarkerOptions()
                    .position(LatLng(lat, lon))
                    .icon(iconFor(R.drawable.ic_marker_location, 30))
            )
        } else {
            try {
                marker.position = LatLng(lat, lon)
                m.updateMarker(marker)
            } catch (_: Exception) {
                refreshMarkers()
            }
        }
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
        b.navBottomBar.visibility = View.GONE
        b.guidanceCard.visibility = View.GONE
        b.quickScroll.visibility = View.VISIBLE
        b.simControls.visibility = View.GONE
        b.realModeBadge.visibility = View.GONE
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
        b.voiceStatusText.text = display.ifBlank { "아리아" }
    }

    private fun handleVoiceCommand(command: VoiceCommand, heard: String) {
        updateVoiceStatus("아리아")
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
                    "명령을 이해하지 못했습니다. 집으로 안내, 회사로 안내, 가까운 주유소 찾아줘, 경로 안내 시작처럼 말씀해 주세요.",
                    force = true
                )
            }
        }
    }

    private fun announceCurrentLocation() {
        val lat = if (simulationMode) simLat ?: currentLat else currentLat
        val lon = if (simulationMode) simLon ?: currentLon else currentLon
        if (lat == null || lon == null) {
            speaker.speak("현재 위치를 아직 확인하지 못했습니다. 위치 버튼을 눌러 주세요.", force = true)
            locateMe()
            return
        }
        updateVoiceStatus("위치 확인 중")
        lifecycleScope.launch {
            val area = searchRepository.reverseGeocode(lat, lon)
            val text = if (!area.isNullOrBlank()) {
                "현재 위치는 $area 근처입니다."
            } else {
                "현재 위치는 북위 ${"%.4f".format(Locale.US, lat)}, 동경 ${"%.4f".format(Locale.US, lon)} 입니다."
            }
            speaker.speak(text, force = true)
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
        } catch (_: Exception) {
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
        private const val ROUTE_SOURCE = "aria-route-source"
        private const val ROUTE_ALT_SOURCE = "aria-route-alt-source"
        private const val ROUTE_LAYER = "aria-route-layer"
        private const val ROUTE_CASING_LAYER = "aria-route-casing-layer"
        private const val ROUTE_ALT_LAYER = "aria-route-alt-layer"
    }
}
