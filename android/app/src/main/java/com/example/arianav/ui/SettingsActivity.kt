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
import com.example.arianav.BuildConfig
import com.example.arianav.R
import com.example.arianav.data.AppPreferences
import com.example.arianav.data.SavedPlace
import com.example.arianav.databinding.ActivitySettingsBinding
import com.example.arianav.service.AriaWakeService
import kotlin.math.roundToInt

class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding
    private lateinit var prefs: AppPreferences
    private var updatingUi = false
    private var pendingWakeEnable = false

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
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = AppPreferences(this)

        setupWindow()
        setupListeners()
        bindValues()
        updatePermissionSummary()
        updateWakeStatus()
        renderFavorites()
        updateRecentsCount()
        b.versionText.text = "아리아 내비 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n패키지: com.example.arianav\nAndroid SDK 35 / 최소 26 (Android 8.0)"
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
        bindValues()
        updatePermissionSummary()
        updateWakeStatus()
        renderFavorites()
        updateRecentsCount()
    }

    private fun bindValues() {
        updatingUi = true
        b.switchVoiceEnabled.isChecked = prefs.voiceEnabled
        b.seekVoiceVolume.progress = prefs.voiceVolume
        b.voiceVolumeValue.text = "${prefs.voiceVolume}%"
        b.switchWake.isChecked = prefs.wakeEnabled
        b.switch3D.isChecked = prefs.use3D
        b.switchNight.isChecked = prefs.nightMode
        b.seekMapZoom.progress = (prefs.mapZoom - 10).coerceIn(0, 9)
        b.mapZoomValue.text = "${prefs.mapZoom}단계"
        updatingUi = false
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
            prefs.nightMode = checked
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
        } catch (e: Exception) {
            prefs.wakeEnabled = false
            setWakeSwitchSilently(false)
            Toast.makeText(this, "상시 듣기 서비스를 시작하지 못했습니다: ${e.message}", Toast.LENGTH_LONG).show()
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
