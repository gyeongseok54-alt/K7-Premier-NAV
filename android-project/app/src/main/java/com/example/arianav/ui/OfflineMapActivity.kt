package com.example.arianav.ui

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.arianav.databinding.ActivityOfflineMapBinding
import com.example.arianav.offline.OfflineEntry
import com.example.arianav.offline.OfflineMapManager
import com.example.arianav.offline.RegionSpec
import androidx.recyclerview.widget.LinearLayoutManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionStatus

class OfflineMapActivity : AppCompatActivity() {

    private lateinit var b: ActivityOfflineMapBinding
    private lateinit var manager: OfflineMapManager
    private lateinit var adapter: OfflineRegionAdapter
    private val current = linkedMapOf<String, OfflineEntry>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            b = ActivityOfflineMapBinding.inflate(layoutInflater)
            setContentView(b.root)
            try {
                org.maplibre.android.MapLibre.getInstance(
                    applicationContext,
                    null,
                    org.maplibre.android.WellKnownTileServer.MapLibre
                )
                manager = OfflineMapManager(this)
            } catch (t: Throwable) {
                Toast.makeText(this, "오프라인 지도 엔진을 시작하지 못했습니다: ${t.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                finish()
                return
            }

            setupWindow()
            b.btnBack.setOnClickListener { finish() }

            b.offlineRecycler.layoutManager = LinearLayoutManager(this)
            adapter = OfflineRegionAdapter(
                onDownload = { spec -> beginDownload(spec) },
                onTogglePause = { entry -> togglePause(entry) },
                onDelete = { entry -> confirmDelete(entry) }
            )
            b.offlineRecycler.adapter = adapter
            loadEntries()
        } catch (t: Throwable) {
            Toast.makeText(this, "오프라인 지도 화면 오류: ${t.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.offlineTopBar.setPadding(dp(10), dp(10) + bars.top, dp(14), dp(10))
            insets
        }
        ViewCompat.requestApplyInsets(b.root)
    }

    private fun loadEntries() {
        b.offlineStatusText.text = "지역 목록을 불러오는 중…"
        manager.loadEntries(
            onResult = { list ->
                current.clear()
                list.forEach { current[it.spec.id] = it }
                adapter.submit(list)
                updateTotalStorage()
                b.offlineStatusText.text = "권역 ${list.size}곳 · 다운로드한 지도는 오프라인에서 표시됩니다."
                list.forEach { entry ->
                    val region = entry.region
                    if (region != null) observeRegion(entry.spec, region)
                }
            },
            onError = { error ->
                b.offlineStatusText.text = "오프라인 지도 목록 오류: $error"
            }
        )
    }

    private fun observeRegion(spec: RegionSpec, region: OfflineRegion) {
        manager.observe(
            region = region,
            onStatus = { status ->
                applyEntry(
                    spec,
                    OfflineEntry(spec, region, status, null)
                )
            },
            onError = { message ->
                val old = current[spec.id]
                val updated = (old ?: OfflineEntry(spec, region, null)).copy(error = message)
                applyEntry(spec, updated)
                b.offlineStatusText.text = "${spec.name}: $message"
            }
        )
    }

    private fun applyEntry(spec: RegionSpec, entry: OfflineEntry) {
        current[spec.id] = entry
        adapter.update(spec.id) { entry }
        updateTotalStorage()
    }

    private fun updateTotalStorage() {
        val totalBytes = current.values.sumOf { it.status?.completedResourceSize ?: 0L }
        b.totalStorageText.text = "저장 ${OfflineMapManager.formatBytes(totalBytes)}"
    }

    private fun beginDownload(spec: RegionSpec) {
        b.offlineStatusText.text = "${spec.name} 오프라인 타일 다운로드를 시작합니다…"
        manager.startDownload(
            spec = spec,
            onReady = { region ->
                val entry = OfflineEntry(spec, region, null, null)
                applyEntry(spec, entry)
                observeRegion(spec, region)
                b.offlineStatusText.text = "${spec.name} 다운로드 중 · Wi-Fi 연결을 권장합니다."
            },
            onError = { error ->
                b.offlineStatusText.text = "${spec.name} 다운로드 오류: $error"
                Toast.makeText(this, "다운로드 오류: $error", Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun togglePause(entry: OfflineEntry) {
        val region = entry.region ?: return
        val status: OfflineRegionStatus = entry.status ?: return
        if (status.downloadState == OfflineRegion.STATE_ACTIVE && !status.isComplete) {
            manager.pause(region)
            b.offlineStatusText.text = "${entry.spec.name} 다운로드를 일시정지했습니다."
        } else {
            manager.resume(region)
            b.offlineStatusText.text = "${entry.spec.name} 다운로드를 계속합니다."
        }
    }

    private fun confirmDelete(entry: OfflineEntry) {
        val region = entry.region ?: return
        AlertDialog.Builder(this)
            .setTitle("${entry.spec.name} 오프라인 지도 삭제")
            .setMessage("내려받은 지도 타일을 기기에서 삭제합니다. 필요하면 다시 받을 수 있습니다.")
            .setPositiveButton("삭제") { _, _ ->
                manager.pause(region)
                manager.delete(
                    region = region,
                    onDeleted = {
                        val cleared = OfflineEntry(entry.spec, null, null, null)
                        applyEntry(entry.spec, cleared)
                        b.offlineStatusText.text = "${entry.spec.name} 오프라인 지도를 삭제했습니다."
                    },
                    onError = { error ->
                        b.offlineStatusText.text = "${entry.spec.name} 삭제 오류: $error"
                        Toast.makeText(this, "삭제 오류: $error", Toast.LENGTH_LONG).show()
                    }
                )
            }
            .setNegativeButton("취소", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        // Refresh once after returning so external storage changes are reflected.
        if (current.isNotEmpty()) loadEntries()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
