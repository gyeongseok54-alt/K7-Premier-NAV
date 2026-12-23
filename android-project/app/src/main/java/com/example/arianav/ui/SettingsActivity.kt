package com.example.arianav.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.example.arianav.AriaApplication
import com.example.arianav.BuildConfig
import com.example.arianav.R
import com.example.arianav.data.AppPreferences
import com.example.arianav.data.RouteProvider
import com.example.arianav.data.SavedPlace
import com.example.arianav.databinding.ActivitySettingsBinding
import com.example.arianav.service.AriaWakeService
import com.example.arianav.voice.AriaLlmClient
import com.example.arianav.voice.LlmProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding
    private lateinit var prefs: AppPreferences
    private lateinit var llmClient: AriaLlmClient
    private var updatingUi = false
    private var pendingWakeEnable = false
    private var llmTestJob: Job? = null
    private var lastSpinnerProviderId: String = ""
    private var lastRouteProviderId: String = ""

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (pendingWakeEnable) {
            pendingWakeEnable = false
            val micGranted = hasPermission(Manifest.permission.RECORD_AUDIO)
            if (micGranted) {
                prefs.wakeEnabled = true
                setWakeSwitchSilently(true)
                startWakeServiceIfAllowed()
            } else {
                prefs.wakeEnabled = false
                setWakeSwitchSilently(false)
                Toast.makeText(this, "마이크 권한이 없어 상시 듣기를 켜지 못했습니다. 버튼 호출은 사용할 수 있습니다.", Toast.LENGTH_LONG).show()
            }
        }
        updatePermissionSummary()
        updateWakeStatus()
        if (prefs.wakeEnabled) startWakeServiceIfAllowed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // v1.2.0: 설정 화면은 단계별로 격리 초기화합니다. 어떤 위젯/테마 문제가 있어도 앱이 통째로
        // 종료되지 않고, 실패 원인을 last_crash.txt에 남긴 뒤 토스트로 알려 줍니다.
        try {
            b = ActivitySettingsBinding.inflate(layoutInflater)
            setContentView(b.root)
        } catch (t: Throwable) {
            AriaApplication.recordStartupError(this, t, "SettingsActivity 레이아웃 인플레이션 실패")
            Toast.makeText(this, "설정 화면을 열지 못했습니다: ${t.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        try {
            prefs = AppPreferences(this)
            llmClient = AriaLlmClient(prefs)
        } catch (t: Throwable) {
            AriaApplication.recordStartupError(this, t, "SettingsActivity 기본 저장소 초기화 실패")
            Toast.makeText(this, "설정을 불러오지 못했습니다: ${t.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        safeSetup("창 설정") { setupWindow() }
        safeSetup("LLM 제공자 목록") { setupLlmSpinner() }
        safeSetup("길찾기 제공자 목록") { setupRouteSpinner() }
        safeSetup("화면 값 표시") { bindValues() }
        safeSetup("리스너 연결") { setupListeners() }
        safeSetup("권한 요약") { updatePermissionSummary() }
        safeSetup("상시 듣기 상태") { updateWakeStatus() }
        safeSetup("즐겨찾기 목록") { renderFavorites() }
        safeSetup("최근 검색 수") { updateRecentsCount() }
        safeSetup("버전 표시") {
            b.versionText.text = "아리아 내비 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n패키지: com.example.arianav\nAndroid SDK 35 / 최소 26 (Android 8.0)"
        }
    }

    /** 개별 초기화 단계를 격리한다. 실패해도 나머지 설정 화면은 계속 동작한다. */
    private fun safeSetup(label: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            try {
                AriaApplication.recordStartupError(this, t, "SettingsActivity $label 실패")
            } catch (_: Throwable) {
            }
            try {
                Toast.makeText(this, "설정 일부를 표시하지 못했습니다: $label (${t.javaClass.simpleName})", Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) {
            }
        }
    }

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.settingsTopBar.setPadding(dp(10), dp(10) + bars.top, dp(14), dp(10))
            insets
        }
        ViewCompat.requestApplyInsets(b.root)
    }

    override fun onResume() {
        super.onResume()
        try {
            if (!::b.isInitialized) return
            bindValues()
            updatePermissionSummary()
            updateWakeStatus()
            renderFavorites()
            updateRecentsCount()
        } catch (_: Throwable) {
        }
    }

    private fun bindValues() {
        updatingUi = true
        b.switchVoiceEnabled.isChecked = prefs.voiceEnabled
        b.seekVoiceVolume.progress = prefs.voiceVolume
        b.voiceVolumeValue.text = "${prefs.voiceVolume}%"
        b.switchWake.isChecked = prefs.wakeEnabled
        b.switch3D.isChecked = prefs.use3D
        b.switchNight.isChecked = !prefs.nightMode
        b.switchNavStyle.isChecked = prefs.navMapStyle
        b.switchSafetyAlerts.isChecked = prefs.safetyAlerts
        b.switchHomeOnStart.isChecked = prefs.homeOnStart
        b.switchRoadLabels.isChecked = prefs.showRoadLabels
        b.seekMapZoom.progress = (prefs.mapZoom - 10).coerceIn(0, 9)
        b.mapZoomValue.text = "${prefs.mapZoom}단계"
        bindLlmValues()
        bindRouteValues()
        bindOpinetValues()
        updatingUi = false
    }

    // --- v1.2.3: 실시간 길찾기 API / 오피넷 유가 설정 --------------------------

    private fun setupRouteSpinner() {
        updatingUi = true
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, RouteProvider.entries.map { it.label })
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        b.spinnerRouteProvider.adapter = adapter
        updatingUi = false
    }

    private fun bindRouteValues() {
        val provider = RouteProvider.fromId(prefs.routeProvider)
        lastRouteProviderId = provider.id
        b.spinnerRouteProvider.setSelection(RouteProvider.entries.indexOf(provider).coerceAtLeast(0))
        b.editRouteApiKey.setText("")
        updateRouteKeyStatus()
    }

    private fun updateRouteKeyStatus() {
        val hasKey = try {
            prefs.hasRouteApiKey
        } catch (_: Throwable) {
            false
        }
        b.routeKeyStatusText.text = if (hasKey) "API 키: 저장됨 (기기에 암호화 보관, 화면에 표시하지 않음)" else "API 키: 없음"
    }

    private fun setRouteStatus(text: String, isError: Boolean) {
        b.routeStatusText.text = text
        b.routeStatusText.setTextColor(
            ContextCompat.getColor(this, if (isError) R.color.red_500 else R.color.text_secondary)
        )
    }

    private fun saveRouteSettings(showToast: Boolean) {
        val provider = RouteProvider.entries.getOrElse(b.spinnerRouteProvider.selectedItemPosition) { RouteProvider.OSRM }
        val keyInput = b.editRouteApiKey.text?.toString()?.trim().orEmpty()
        prefs.routeProvider = provider.id
        if (keyInput.isNotEmpty()) {
            prefs.routeApiKey = keyInput
            b.editRouteApiKey.setText("")
        }
        updateRouteKeyStatus()
        when {
            provider == RouteProvider.OSRM -> setRouteStatus(
                "무료 기본(OSRM)으로 저장했습니다. 키 없이 동작하며 통행료는 '통행료 정보 없음'으로 표시됩니다.",
                isError = false
            )
            !prefs.hasRouteApiKey -> setRouteStatus(
                "${provider.label}을 선택했지만 API 키가 없습니다. 키를 입력해 저장해야 실시간 경로가 동작하며, 키가 없으면 OSRM으로 자동 폴백합니다.",
                isError = true
            )
            else -> setRouteStatus(
                "${provider.label} 설정을 저장했습니다. 경로를 검색하면 실제 통행료와 함께 표시되며, 호출 실패 시 OSRM으로 자동 폴백합니다.",
                isError = false
            )
        }
        if (showToast) Toast.makeText(this, "길찾기 API 설정을 저장했습니다.", Toast.LENGTH_SHORT).show()
    }

    private fun bindOpinetValues() {
        b.editOpinetApiKey.setText("")
        updateOpinetKeyStatus()
    }

    private fun updateOpinetKeyStatus() {
        val hasKey = try {
            prefs.hasOpinetApiKey
        } catch (_: Throwable) {
            false
        }
        b.opinetKeyStatusText.text = if (hasKey) "API 키: 저장됨 (기기에 암호화 보관, 화면에 표시하지 않음)" else "API 키: 없음"
    }

    private fun setOpinetStatus(text: String, isError: Boolean) {
        b.opinetStatusText.text = text
        b.opinetStatusText.setTextColor(
            ContextCompat.getColor(this, if (isError) R.color.red_500 else R.color.text_secondary)
        )
    }

    private fun setupLlmSpinner() {
        updatingUi = true
        val providers = LlmProvider.entries
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, providers.map { it.label })
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        b.spinnerLlmProvider.adapter = adapter
        updatingUi = false
    }

    private fun bindLlmValues() {
        val providers = LlmProvider.entries
        val provider = LlmProvider.fromId(prefs.llmProvider)
        lastSpinnerProviderId = provider.id
        b.spinnerLlmProvider.setSelection(providers.indexOf(provider).coerceAtLeast(0))
        b.editLlmBaseUrl.setText(prefs.llmBaseUrl.ifBlank { provider.defaultBaseUrl })
        b.editLlmModel.setText(prefs.llmModel.ifBlank { provider.defaultModel })
        b.editLlmApiKey.setText("")
        b.switchLlmEnabled.isChecked = prefs.llmEnabled
        b.switchLlmFallback.isChecked = prefs.llmFallbackToLocal
        updateLlmKeyStatus()
    }

    private fun updateLlmKeyStatus() {
        val hasKey = try {
            prefs.hasLlmApiKey
        } catch (_: Throwable) {
            false
        }
        b.llmKeyStatusText.text = if (hasKey) "API 키: 저장됨 (기기에 암호화 보관, 화면에 표시하지 않음)" else "API 키: 없음"
    }

    private fun setLlmStatus(text: String, isError: Boolean) {
        b.llmStatusText.text = text
        b.llmStatusText.setTextColor(
            ContextCompat.getColor(this, if (isError) R.color.red_500 else R.color.text_secondary)
        )
    }

    private fun candidateEndpoint(provider: LlmProvider, rawUrl: String): String? {
        val raw = rawUrl.trim().ifBlank { provider.defaultBaseUrl }.trimEnd('/')
        if (raw.isEmpty()) return null
        return if (raw.endsWith("/chat/completions", ignoreCase = true)) raw else "$raw/chat/completions"
    }

    /** Persists the AI settings shown on screen. Returns false when required values are invalid. */
    private fun saveLlmSettings(showToast: Boolean, fromTest: Boolean = false): Boolean {
        val providers = LlmProvider.entries
        val provider = providers.getOrElse(b.spinnerLlmProvider.selectedItemPosition) { LlmProvider.OPENAI }
        val rawUrl = b.editLlmBaseUrl.text?.toString()?.trim().orEmpty()
        val modelInput = b.editLlmModel.text?.toString()?.trim().orEmpty()
        val keyInput = b.editLlmApiKey.text?.toString()?.trim().orEmpty()
        val enabled = b.switchLlmEnabled.isChecked
        val url = rawUrl.ifBlank { provider.defaultBaseUrl }
        val model = modelInput.ifBlank { provider.defaultModel }

        prefs.llmEnabled = enabled
        prefs.llmProvider = provider.id
        prefs.llmBaseUrl = url
        prefs.llmModel = model
        prefs.llmFallbackToLocal = b.switchLlmFallback.isChecked
        if (keyInput.isNotEmpty()) {
            prefs.llmApiKey = keyInput
            b.editLlmApiKey.setText("")
        }
        updateLlmKeyStatus()

        if (enabled || fromTest) {
            val endpoint = candidateEndpoint(provider, url)
            llmClient.endpointProblem(endpoint)?.let {
                setLlmStatus(it, isError = true)
                return false
            }
            if (model.isBlank()) {
                setLlmStatus("모델명을 입력하세요. (예: gpt-4o-mini, gemini-2.0-flash)", isError = true)
                return false
            }
            if (!prefs.hasLlmApiKey) {
                setLlmStatus("API 키가 없습니다. 키를 입력하고 저장하세요.", isError = true)
                return false
            }
        }
        if (!fromTest) {
            setLlmStatus("저장했습니다. '연결 테스트'를 눌러 실제 응답을 확인하세요.", isError = false)
            if (showToast) Toast.makeText(this, "아리아 AI 설정을 저장했습니다.", Toast.LENGTH_SHORT).show()
        }
        return true
    }

    private fun setupListeners() {
        b.btnBack.setOnClickListener { finish() }

        b.switchVoiceEnabled.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            prefs.voiceEnabled = checked
            b.seekVoiceVolume.isEnabled = checked
        }

        b.seekVoiceVolume.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (updatingUi) return
                b.voiceVolumeValue.text = "$progress%"
                prefs.voiceVolume = progress
            }

            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })

        b.switchWake.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            if (checked) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    pendingWakeEnable = true
                    setWakeSwitchSilently(false)
                    requestRuntimePermissions()
                } else {
                    prefs.wakeEnabled = true
                    startWakeServiceIfAllowed()
                    updateWakeStatus()
                }
            } else {
                prefs.wakeEnabled = false
                try {
                    startService(Intent(this, AriaWakeService::class.java).setAction(AriaWakeService.ACTION_STOP))
                } catch (_: Exception) {
                }
                updateWakeStatus()
            }
        }

        b.switch3D.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            prefs.use3D = checked
        }

        b.switchNight.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            // 스위치 ON = 주간 밝은 테마(nightMode=false), OFF = 기본 다크 3D 내비 지도(nightMode=true)
            prefs.nightMode = !checked
        }

        b.switchNavStyle.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            prefs.navMapStyle = checked
        }

        b.switchSafetyAlerts.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            prefs.safetyAlerts = checked
        }

        b.switchHomeOnStart.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            prefs.homeOnStart = checked
        }

        b.switchRoadLabels.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            prefs.showRoadLabels = checked
        }

        // --- v1.2.3: 실시간 길찾기 API ---
        b.spinnerRouteProvider.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (updatingUi) return
                val provider = RouteProvider.entries.getOrElse(position) { RouteProvider.OSRM }
                if (provider.id == lastRouteProviderId) return
                lastRouteProviderId = provider.id
                prefs.routeProvider = provider.id
                setRouteStatus("제공자를 ${provider.label}(으)로 선택했습니다. '저장'을 눌러 키를 저장하세요.", isError = false)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        b.btnRouteSave.setOnClickListener { saveRouteSettings(showToast = true) }
        b.btnRouteDeleteKey.setOnClickListener {
            prefs.clearRouteApiKey()
            b.editRouteApiKey.setText("")
            updateRouteKeyStatus()
            setRouteStatus("저장된 길찾기 API 키를 삭제했습니다. 이제 무료 OSRM 경로만 사용합니다.", isError = false)
            Toast.makeText(this, "길찾기 API 키를 삭제했습니다.", Toast.LENGTH_SHORT).show()
        }

        // --- v1.2.3: 오피넷 유가 API ---
        b.btnOpinetSave.setOnClickListener {
            val keyInput = b.editOpinetApiKey.text?.toString()?.trim().orEmpty()
            if (keyInput.isNotEmpty()) {
                prefs.opinetApiKey = keyInput
                b.editOpinetApiKey.setText("")
            }
            updateOpinetKeyStatus()
            if (prefs.hasOpinetApiKey) {
                setOpinetStatus("오피넷 API 키를 저장했습니다. 주유소를 검색하면 주변 주유소의 실제 휘발유·경유 가격이 표시됩니다.", isError = false)
            } else {
                setOpinetStatus("키가 없습니다. 주유소 검색 결과에는 '오피넷 API 키를 설정에 입력하면 실시간 유가가 표시됩니다'라고 안내합니다.", isError = true)
            }
            Toast.makeText(this, "오피넷 유가 설정을 저장했습니다.", Toast.LENGTH_SHORT).show()
        }
        b.btnOpinetDeleteKey.setOnClickListener {
            prefs.clearOpinetApiKey()
            b.editOpinetApiKey.setText("")
            updateOpinetKeyStatus()
            setOpinetStatus("저장된 오피넷 키를 삭제했습니다. 이제 유가 없이 주유소 위치만 표시합니다.", isError = false)
            Toast.makeText(this, "오피넷 키를 삭제했습니다.", Toast.LENGTH_SHORT).show()
        }

        b.seekMapZoom.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (updatingUi) return
                val zoom = 10 + progress
                b.mapZoomValue.text = "${zoom}단계"
                prefs.mapZoom = zoom
            }

            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })

        b.btnOfflineMap.setOnClickListener {
            startActivity(Intent(this, OfflineMapActivity::class.java))
        }

        b.btnClearRecents.setOnClickListener {
            prefs.clearRecents()
            updateRecentsCount()
            Toast.makeText(this, "최근 검색 기록을 삭제했습니다.", Toast.LENGTH_SHORT).show()
        }

        b.btnRequestPermissions.setOnClickListener { requestRuntimePermissions() }

        // --- Aria AI (LLM API) ---
        b.spinnerLlmProvider.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (updatingUi) return
                val provider = LlmProvider.entries.getOrElse(position) { LlmProvider.OPENAI }
                // Spinner also fires once on initial layout; only react to a real change.
                if (provider.id == lastSpinnerProviderId) return
                lastSpinnerProviderId = provider.id
                b.editLlmBaseUrl.setText(provider.defaultBaseUrl)
                b.editLlmModel.setText(provider.defaultModel)
                setLlmStatus("제공자를 ${provider.label}(으)로 선택했습니다. '저장'을 눌러 적용하세요.", isError = false)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        b.btnLlmSave.setOnClickListener {
            saveLlmSettings(showToast = true)
        }

        b.btnLlmTest.setOnClickListener {
            if (!saveLlmSettings(showToast = false, fromTest = true)) return@setOnClickListener
            llmTestJob?.cancel()
            b.btnLlmTest.isEnabled = false
            setLlmStatus("연결 테스트 중… (최대 15초)", isError = false)
            llmTestJob = lifecycleScope.launch {
                val result = try {
                    llmClient.testConnection()
                } catch (t: Throwable) {
                    com.example.arianav.voice.LlmConnectionResult(false, "테스트 오류: ${t.javaClass.simpleName}", 0L)
                }
                b.btnLlmTest.isEnabled = true
                setLlmStatus(result.message, isError = !result.success)
            }
        }

        b.btnLlmDeleteKey.setOnClickListener {
            prefs.clearLlmApiKey()
            b.editLlmApiKey.setText("")
            updateLlmKeyStatus()
            setLlmStatus("저장된 API 키를 삭제했습니다. 이제 AI 호출은 하지 않습니다.", isError = false)
            Toast.makeText(this, "API 키를 삭제했습니다.", Toast.LENGTH_SHORT).show()
        }

        b.switchLlmEnabled.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            prefs.llmEnabled = checked
        }

        b.switchLlmFallback.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            prefs.llmFallbackToLocal = checked
        }
    }

    private fun setWakeSwitchSilently(value: Boolean) {
        updatingUi = true
        b.switchWake.isChecked = value
        updatingUi = false
    }

    private fun requestRuntimePermissions() {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        permissionLauncher.launch(permissions.toTypedArray())
    }

    private fun startWakeServiceIfAllowed() {
        if (!prefs.wakeEnabled) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setWakeSwitchSilently(false)
            return
        }
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, AriaWakeService::class.java).setAction(AriaWakeService.ACTION_START)
            )
        } catch (e: Throwable) {
            prefs.wakeEnabled = false
            setWakeSwitchSilently(false)
            Toast.makeText(this, "상시 듣기 서비스를 시작하지 못했습니다: ${e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    private fun updateWakeStatus() {
        val mic = hasPermission(Manifest.permission.RECORD_AUDIO)
        val notif = if (Build.VERSION.SDK_INT >= 33) hasPermission(Manifest.permission.POST_NOTIFICATIONS) else true
        b.wakeStatusText.text = when {
            !prefs.wakeEnabled ->
                "상태: 꺼짐\n버튼 호출은 언제나 사용할 수 있습니다. 상시 듣기를 켜면 마이크를 계속 사용해 배터리 소모가 커집니다."
            !mic ->
                "상태: 마이크 권한이 필요합니다. 권한을 허용하거나 지도 화면의 아리아 버튼을 사용하세요."
            !notif ->
                "상태: 켜짐(알림 권한 없음). Android 13+에서는 포그라운드 알림 권한을 허용하는 것이 좋습니다.\n“아리아”라고 말하면 음성 명령을 받습니다. 일부 제조사·Android 버전에서는 마이크 상시 서비스가 제한될 수 있으며, 그 경우에도 버튼 호출은 정상 동작합니다."
            else ->
                "상태: 켜짐 · “아리아” 호출 대기 중\n상시 듣기는 마이크를 계속 사용해 배터리 소모가 있습니다. 일부 제조사·Android 버전에서는 마이크 포그라운드 서비스가 제한될 수 있으며, 그 경우에도 지도 화면의 아리아 버튼은 항상 정상 동작합니다."
        }
    }

    private fun updatePermissionSummary() {
        b.permissionSummaryText.text = buildString {
            append("위치: ").append(if (hasLocationPermission()) "허용됨" else "필요함")
            append(" · 마이크: ").append(if (hasPermission(Manifest.permission.RECORD_AUDIO)) "허용됨" else "필요함")
            if (Build.VERSION.SDK_INT >= 33) {
                append(" · 알림: ").append(if (hasPermission(Manifest.permission.POST_NOTIFICATIONS)) "허용됨" else "필요함")
            }
            append("\n위치 권한은 현재 위치·실제주행·경로 출발지에, 마이크 권한은 아리아 음성 명령에 사용합니다.")
        }
    }

    private fun renderFavorites() {
        b.favoritesContainer.removeAllViews()
        val favorites = prefs.getFavorites()
        if (favorites.isEmpty()) {
            b.favoritesContainer.addView(makeBodyText("즐겨찾기가 없습니다. 지도 화면에서 장소를 검색하고 별을 눌러 추가하세요."))
            return
        }
        favorites.forEach { place -> b.favoritesContainer.addView(makeFavoriteRow(place)) }
    }

    private fun makeFavoriteRow(place: SavedPlace): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val text = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.text_primary))
            this.text = "${place.name}\n${place.address.ifBlank { "주소 정보 없음" }}"
            setLineSpacing(0f, 1.08f)
        }
        val remove = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(6) }
            setBackgroundResource(R.drawable.bg_round_button)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setImageResource(R.drawable.ic_close)
            setColorFilter(ContextCompat.getColor(this@SettingsActivity, R.color.text_secondary))
            contentDescription = "즐겨찾기 삭제"
            setOnClickListener {
                prefs.removeFavorite(place)
                renderFavorites()
                Toast.makeText(this@SettingsActivity, "${place.name} 즐겨찾기에서 삭제했습니다.", Toast.LENGTH_SHORT).show()
            }
        }
        row.addView(text)
        row.addView(remove)
        return row
    }

    private fun makeBodyText(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.text_secondary))
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun updateRecentsCount() {
        b.recentsCountText.text = "최근 검색 기록 ${prefs.getRecents().size}건 (최대 ${AppPreferences.MAX_RECENTS}건)"
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasLocationPermission(): Boolean =
        hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) || hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
