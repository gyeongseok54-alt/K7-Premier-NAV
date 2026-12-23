package com.example.arianav.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Small persistent store backed by SharedPreferences + JSON.
 * Everything here is app-private; no account or cloud sync is involved.
 */
class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // --- Home / Company -----------------------------------------------------
    fun getHome(): SavedPlace? = readPlace(KEY_HOME)
    fun setHome(place: SavedPlace) = writePlace(KEY_HOME, place)
    fun clearHome() = prefs.edit().remove(KEY_HOME).apply()

    fun getCompany(): SavedPlace? = readPlace(KEY_COMPANY)
    fun setCompany(place: SavedPlace) = writePlace(KEY_COMPANY, place)
    fun clearCompany() = prefs.edit().remove(KEY_COMPANY).apply()

    private fun readPlace(key: String): SavedPlace? {
        val raw = prefs.getString(key, null) ?: return null
        return try {
            val o = JSONObject(raw)
            SavedPlace(
                name = o.optString("name"),
                address = o.optString("address"),
                lat = o.optDouble("lat"),
                lon = o.optDouble("lon")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun writePlace(key: String, place: SavedPlace) {
        val o = JSONObject()
            .put("name", place.name)
            .put("address", place.address)
            .put("lat", place.lat)
            .put("lon", place.lon)
        prefs.edit().putString(key, o.toString()).apply()
    }

    // --- Favorites ----------------------------------------------------------
    fun getFavorites(): MutableList<SavedPlace> {
        val raw = prefs.getString(KEY_FAVORITES, "[]") ?: "[]"
        val out = mutableListOf<SavedPlace>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    SavedPlace(
                        o.optString("name"),
                        o.optString("address"),
                        o.optDouble("lat"),
                        o.optDouble("lon")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun saveFavorites(list: List<SavedPlace>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("name", it.name)
                    .put("address", it.address)
                    .put("lat", it.lat)
                    .put("lon", it.lon)
            )
        }
        prefs.edit().putString(KEY_FAVORITES, arr.toString()).apply()
    }

    fun isFavorite(place: Place): Boolean =
        getFavorites().any { it.key() == place.key() || (it.name == place.name && it.address == place.address) }

    /** Adds or removes the place. Returns true when it is now a favorite. */
    @Synchronized
    fun toggleFavorite(place: Place): Boolean {
        val list = getFavorites()
        val idx = list.indexOfFirst {
            it.key() == place.key() || (it.name == place.name && it.address == place.address)
        }
        return if (idx >= 0) {
            list.removeAt(idx)
            saveFavorites(list)
            false
        } else {
            list.add(0, SavedPlace(place.name, place.address, place.lat, place.lon))
            if (list.size > MAX_FAVORITES) {
                while (list.size > MAX_FAVORITES) list.removeAt(list.lastIndex)
            }
            saveFavorites(list)
            true
        }
    }

    fun removeFavorite(item: SavedPlace) {
        val list = getFavorites()
        list.removeAll { it.key() == item.key() && it.name == item.name }
        saveFavorites(list)
    }

    // --- Recent destinations / searches ------------------------------------
    fun getRecents(): MutableList<RecentItem> {
        val raw = prefs.getString(KEY_RECENTS, "[]") ?: "[]"
        val out = mutableListOf<RecentItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val lat = if (o.has("lat") && !o.isNull("lat")) o.optDouble("lat") else null
                val lon = if (o.has("lon") && !o.isNull("lon")) o.optDouble("lon") else null
                out.add(
                    RecentItem(
                        title = o.optString("title"),
                        address = o.optString("address"),
                        lat = lat,
                        lon = lon,
                        query = o.optString("query"),
                        timestamp = o.optLong("timestamp", 0L)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    fun addRecent(place: Place) {
        val list = getRecents()
        list.removeAll {
            (it.lat != null && it.lon != null &&
                "%.5f,%.5f".format(it.lat, it.lon) == place.key()) ||
                (it.title == place.name && it.address == place.address)
        }
        list.add(
            0,
            RecentItem(
                title = place.name,
                address = place.address,
                lat = place.lat,
                lon = place.lon,
                query = place.name,
                timestamp = System.currentTimeMillis()
            )
        )
        trimAndSave(list)
    }

    @Synchronized
    fun addRecentQuery(query: String) {
        val text = query.trim()
        if (text.isEmpty()) return
        val list = getRecents()
        list.removeAll { it.lat == null && it.query.equals(text, ignoreCase = true) }
        list.add(
            0,
            RecentItem(
                title = text,
                address = "",
                lat = null,
                lon = null,
                query = text,
                timestamp = System.currentTimeMillis()
            )
        )
        trimAndSave(list)
    }

    private fun trimAndSave(list: MutableList<RecentItem>) {
        while (list.size > MAX_RECENTS) list.removeAt(list.lastIndex)
        val arr = JSONArray()
        list.forEach {
            val o = JSONObject()
                .put("title", it.title)
                .put("address", it.address)
                .put("query", it.query)
                .put("timestamp", it.timestamp)
            if (it.lat != null) o.put("lat", it.lat)
            if (it.lon != null) o.put("lon", it.lon)
            arr.put(o)
        }
        prefs.edit().putString(KEY_RECENTS, arr.toString()).apply()
    }

    fun clearRecents() = prefs.edit().remove(KEY_RECENTS).apply()

    // --- Settings -----------------------------------------------------------
    var voiceEnabled: Boolean
        get() = prefs.getBoolean(KEY_VOICE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_VOICE_ENABLED, value).apply()

    /** Guidance volume, 0..100. */
    var voiceVolume: Int
        get() = prefs.getInt(KEY_VOICE_VOLUME, 85).coerceIn(0, 100)
        set(value) = prefs.edit().putInt(KEY_VOICE_VOLUME, value.coerceIn(0, 100)).apply()

    var wakeEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_WAKE_ENABLED, value).apply()

    var use3D: Boolean
        get() = prefs.getBoolean(KEY_USE_3D, true)
        set(value) = prefs.edit().putBoolean(KEY_USE_3D, value).apply()

    /** true = 밝은 주간 지도 테마(Liberty), false = 기본 다크 3D 내비 지도(Dark Matter + 내비 스타일) */
    var nightMode: Boolean
        get() = prefs.getBoolean(KEY_NIGHT_MODE, true)
        set(value) = prefs.edit().putBoolean(KEY_NIGHT_MODE, value).apply()

    /** v1.2.0: 한국형 내비게이션 전용 지도 색상/도로 위계 스타일 (기본 켜짐) */
    var navMapStyle: Boolean
        get() = prefs.getBoolean(KEY_NAV_MAP_STYLE, true)
        set(value) = prefs.edit().putBoolean(KEY_NAV_MAP_STYLE, value).apply()

    /** v1.2.0: 과속 단속 카메라·어린이 보호구역 경고/음성 안내 (OSM 참고용, 기본 켜짐) */
    var safetyAlerts: Boolean
        get() = prefs.getBoolean(KEY_SAFETY_ALERTS, true)
        set(value) = prefs.edit().putBoolean(KEY_SAFETY_ALERTS, value).apply()

    /** v1.2.3: 지도 위 도로명 글씨 라벨 표시 (기본 OFF). 도로명은 하단 알약·회전 안내 카드에 계속 표시됩니다. */
    var showRoadLabels: Boolean
        get() = prefs.getBoolean(KEY_SHOW_ROAD_LABELS, false)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_ROAD_LABELS, value).apply()

    var mapZoom: Int
        get() = prefs.getInt(KEY_MAP_ZOOM, 15).coerceIn(10, 19)
        set(value) = prefs.edit().putInt(KEY_MAP_ZOOM, value.coerceIn(10, 19)).apply()

    var drivingMode: String
        get() = prefs.getString(KEY_DRIVING_MODE, "simulation") ?: "simulation"
        set(value) = prefs.edit().putString(KEY_DRIVING_MODE, value).apply()

    var lastLat: Double?
        get() = if (prefs.contains(KEY_LAST_LAT)) prefs.getFloat(KEY_LAST_LAT, 0f).toDouble() else null
        set(value) {
            if (value == null) prefs.edit().remove(KEY_LAST_LAT).apply()
            else prefs.edit().putFloat(KEY_LAST_LAT, value.toFloat()).apply()
        }

    var lastLon: Double?
        get() = if (prefs.contains(KEY_LAST_LON)) prefs.getFloat(KEY_LAST_LON, 0f).toDouble() else null
        set(value) {
            if (value == null) prefs.edit().remove(KEY_LAST_LON).apply()
            else prefs.edit().putFloat(KEY_LAST_LON, value.toFloat()).apply()
        }

    fun saveLastPosition(lat: Double, lon: Double) {
        prefs.edit()
            .putFloat(KEY_LAST_LAT, lat.toFloat())
            .putFloat(KEY_LAST_LON, lon.toFloat())
            .apply()
    }

    // --- Aria AI (LLM API) -------------------------------------------------
    // The API key is entered by the user in Settings, encrypted with an Android Keystore
    // AES-256-GCM key (see ApiKeyCipher) and kept only in this app's private prefs file.
    // It is never hardcoded, written to BuildConfig/resources, or printed to logcat.

    var llmEnabled: Boolean
        get() = prefs.getBoolean(KEY_LLM_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_LLM_ENABLED, value).apply()

    /** One of "openai" | "gemini" | "custom". */
    var llmProvider: String
        get() = prefs.getString(KEY_LLM_PROVIDER, "openai") ?: "openai"
        set(value) = prefs.edit().putString(KEY_LLM_PROVIDER, value.trim().lowercase()).apply()

    /** Chat-completions endpoint. Blank uses the selected preset's default URL. */
    var llmBaseUrl: String
        get() = prefs.getString(KEY_LLM_BASE_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LLM_BASE_URL, value.trim()).apply()

    /** Model name. Blank uses the selected preset's default model. */
    var llmModel: String
        get() = prefs.getString(KEY_LLM_MODEL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LLM_MODEL, value.trim()).apply()

    /** Decrypted API key. Stored only as Keystore-encrypted ciphertext. Never log this value. */
    var llmApiKey: String
        get() = ApiKeyCipher.decrypt(prefs.getString(KEY_LLM_API_KEY_ENC, "") ?: "").orEmpty()
        set(value) {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) {
                prefs.edit().remove(KEY_LLM_API_KEY_ENC).apply()
                return
            }
            val encrypted = ApiKeyCipher.encrypt(trimmed)
            if (encrypted != null) {
                prefs.edit().putString(KEY_LLM_API_KEY_ENC, encrypted).apply()
            }
        }

    val hasLlmApiKey: Boolean get() = llmApiKey.isNotBlank()

    /** When an LLM request fails, fall back to the built-in rule parser (default true). */
    var llmFallbackToLocal: Boolean
        get() = prefs.getBoolean(KEY_LLM_FALLBACK, true)
        set(value) = prefs.edit().putBoolean(KEY_LLM_FALLBACK, value).apply()

    fun clearLlmApiKey() = prefs.edit().remove(KEY_LLM_API_KEY_ENC).apply()

    // --- v1.2.3: Gen5W 스타일 홈 화면 -----------------------------------------
    /** true면 앱을 새로 열 때 지도 대신 Gen5W 스타일 홈 화면을 먼저 보여 줍니다. */
    var homeOnStart: Boolean
        get() = prefs.getBoolean(KEY_HOME_ON_START, true)
        set(value) = prefs.edit().putBoolean(KEY_HOME_ON_START, value).apply()

    // --- v1.2.3: 실시간 길찾기 API (선택) ------------------------------------
    /** "osrm" | "kakao" | "tmap" */
    var routeProvider: String
        get() = prefs.getString(KEY_ROUTE_PROVIDER, "osrm") ?: "osrm"
        set(value) = prefs.edit().putString(KEY_ROUTE_PROVIDER, value.trim().lowercase()).apply()

    /** 카카오모빌리티 REST API 키 또는 TMAP AppKey. Keystore AES-256-GCM 암호문으로만 저장. */
    var routeApiKey: String
        get() = ApiKeyCipher.decrypt(prefs.getString(KEY_ROUTE_API_KEY_ENC, "") ?: "").orEmpty()
        set(value) {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) {
                prefs.edit().remove(KEY_ROUTE_API_KEY_ENC).apply()
                return
            }
            val encrypted = ApiKeyCipher.encrypt(trimmed)
            if (encrypted != null) prefs.edit().putString(KEY_ROUTE_API_KEY_ENC, encrypted).apply()
        }

    val hasRouteApiKey: Boolean get() = routeApiKey.isNotBlank()

    fun clearRouteApiKey() = prefs.edit().remove(KEY_ROUTE_API_KEY_ENC).apply()

    // --- v1.2.3: 오피넷 실시간 주유소 유가 API (선택) -------------------------
    var opinetApiKey: String
        get() = ApiKeyCipher.decrypt(prefs.getString(KEY_OPINET_API_KEY_ENC, "") ?: "").orEmpty()
        set(value) {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) {
                prefs.edit().remove(KEY_OPINET_API_KEY_ENC).apply()
                return
            }
            val encrypted = ApiKeyCipher.encrypt(trimmed)
            if (encrypted != null) prefs.edit().putString(KEY_OPINET_API_KEY_ENC, encrypted).apply()
        }

    val hasOpinetApiKey: Boolean get() = opinetApiKey.isNotBlank()

    fun clearOpinetApiKey() = prefs.edit().remove(KEY_OPINET_API_KEY_ENC).apply()

    companion object {
        private const val PREFS_NAME = "aria_nav_prefs"
        private const val KEY_HOME = "home_place"
        private const val KEY_COMPANY = "company_place"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_RECENTS = "recents"
        private const val KEY_VOICE_ENABLED = "voice_enabled"
        private const val KEY_VOICE_VOLUME = "voice_volume"
        private const val KEY_WAKE_ENABLED = "wake_enabled"
        private const val KEY_USE_3D = "use_3d"
        private const val KEY_NIGHT_MODE = "night_mode"
        private const val KEY_NAV_MAP_STYLE = "nav_map_style"
        private const val KEY_SAFETY_ALERTS = "safety_alerts"
        private const val KEY_SHOW_ROAD_LABELS = "show_road_labels"
        private const val KEY_MAP_ZOOM = "map_zoom"
        private const val KEY_DRIVING_MODE = "driving_mode"
        private const val KEY_LAST_LAT = "last_lat"
        private const val KEY_LAST_LON = "last_lon"
        private const val KEY_LLM_ENABLED = "llm_enabled"
        private const val KEY_LLM_PROVIDER = "llm_provider"
        private const val KEY_LLM_BASE_URL = "llm_base_url"
        private const val KEY_LLM_MODEL = "llm_model"
        private const val KEY_LLM_API_KEY_ENC = "llm_api_key_enc"
        private const val KEY_LLM_FALLBACK = "llm_fallback_to_local"
        private const val KEY_HOME_ON_START = "home_on_start"
        private const val KEY_ROUTE_PROVIDER = "route_provider"
        private const val KEY_ROUTE_API_KEY_ENC = "route_api_key_enc"
        private const val KEY_OPINET_API_KEY_ENC = "opinet_api_key_enc"
        const val MAX_RECENTS = 30
        const val MAX_FAVORITES = 50
    }
}
