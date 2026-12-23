package com.example.arianav.offline

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicInteger

data class RegionSpec(
    val id: String,
    val name: String,
    val description: String,
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
    val minZoom: Double,
    val maxZoom: Double
)

data class OfflineEntry(
    val spec: RegionSpec,
    val region: OfflineRegion?,
    val status: OfflineRegionStatus?,
    val error: String? = null
)

/**
 * Real MapLibre OfflineManager integration for regional vector-tile downloads.
 * The bundled style is OpenFreeMap Liberty; tile counts depend on the provider.
 */
class OfflineMapManager(context: Context) {

    private val appContext = context.applicationContext
    private val manager = OfflineManager.getInstance(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pixelRatio = appContext.resources.displayMetrics.density

    val specs: List<RegionSpec> = listOf(
        RegionSpec("seoul", "서울", "서울특별시 전역 · 도심 상세", 37.42, 126.80, 37.70, 127.20, 10.0, 14.0),
        RegionSpec("gyeonggi_south", "경기 남부·화성·수원", "수원, 화성, 성남, 용인 일대", 36.95, 126.70, 37.35, 127.15, 9.0, 13.0),
        RegionSpec("gyeonggi_north", "경기 북부", "고양, 파주, 의정부, 남양주 일대", 37.55, 126.75, 37.95, 127.35, 9.0, 13.0),
        RegionSpec("incheon", "인천", "인천광역시 및 영종도 일대", 37.32, 126.45, 37.65, 126.85, 10.0, 14.0),
        RegionSpec("busan", "부산", "부산광역시 전역", 35.00, 128.90, 35.30, 129.30, 10.0, 14.0),
        RegionSpec("daejeon", "대전", "대전광역시 전역", 36.20, 127.25, 36.50, 127.55, 10.0, 14.0),
        RegionSpec("daegu", "대구", "대구광역시 전역", 35.75, 128.45, 36.05, 128.75, 10.0, 14.0),
        RegionSpec("gwangju", "광주", "광주광역시 전역", 35.05, 126.70, 35.30, 127.00, 10.0, 14.0),
        RegionSpec("jeju", "제주", "제주도 전역 · 동서 지역 포함", 33.20, 126.15, 33.60, 126.90, 9.0, 13.0)
    )

    fun specById(id: String?): RegionSpec? = specs.firstOrNull { it.id == id }

    fun metadataFor(spec: RegionSpec): ByteArray =
        JSONObject().put("id", spec.id).put("name", spec.name).toString().toByteArray(Charsets.UTF_8)

    fun specFromMetadata(region: OfflineRegion): RegionSpec? {
        return try {
            val json = JSONObject(String(region.metadata, Charsets.UTF_8))
            specById(json.optString("id")) ?: specs.firstOrNull { it.name == json.optString("name") }
        } catch (_: Exception) {
            null
        }
    }

    fun definitionFor(spec: RegionSpec): OfflineTilePyramidRegionDefinition {
        val bounds = LatLngBounds.Builder()
            .include(LatLng(spec.north, spec.west))
            .include(LatLng(spec.south, spec.east))
            .build()
        return OfflineTilePyramidRegionDefinition(
            STYLE_URL,
            bounds,
            spec.minZoom,
            spec.maxZoom,
            pixelRatio
        )
    }

    /**
     * Lists every predefined region with its MapLibre download state. Regions that
     * have not been downloaded have region == null and status == null.
     */
    fun loadEntries(onResult: (List<OfflineEntry>) -> Unit, onError: (String) -> Unit) {
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(regions: Array<OfflineRegion>?) {
                val bySpec = mutableMapOf<String, OfflineRegion>()
                regions?.forEach { region ->
                    specFromMetadata(region)?.let { bySpec[it.id] = region }
                }
                val pending = bySpec.size
                if (pending == 0) {
                    mainHandler.post { onResult(specs.map { OfflineEntry(it, null, null) }) }
                    return
                }
                val answers = arrayOfNulls<OfflineEntry>(specs.size)
                val remaining = AtomicInteger(pending)
                specs.forEachIndexed { index, spec ->
                    val region = bySpec[spec.id]
                    if (region == null) {
                        answers[index] = OfflineEntry(spec, null, null)
                    } else {
                        region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                            override fun onStatus(status: OfflineRegionStatus?) {
                                answers[index] = OfflineEntry(spec, region, status)
                                finish()
                            }

                            override fun onError(error: String?) {
                                answers[index] = OfflineEntry(spec, region, null, error ?: "상태 조회 오류")
                                finish()
                            }

                            private fun finish() {
                                if (remaining.decrementAndGet() == 0) {
                                    val list = answers.mapIndexed { i, entry ->
                                        entry ?: OfflineEntry(specs[i], bySpec[specs[i].id], null, "상태 조회 오류")
                                    }
                                    mainHandler.post { onResult(list) }
                                }
                            }
                        })
                    }
                }
            }

            override fun onError(error: String) {
                mainHandler.post { onError(error.ifBlank { "오프라인 지도 목록을 불러오지 못했습니다." }) }
            }
        })
    }

    fun startDownload(
        spec: RegionSpec,
        onReady: (OfflineRegion) -> Unit,
        onError: (String) -> Unit
    ) {
        // Reuse an existing region if the user already downloaded this area.
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(regions: Array<OfflineRegion>?) {
                val existing = regions?.firstOrNull { specFromMetadata(it)?.id == spec.id }
                if (existing != null) {
                    existing.setDownloadState(OfflineRegion.STATE_ACTIVE)
                    mainHandler.post { onReady(existing) }
                    return
                }
                val definition = definitionFor(spec)
                manager.createOfflineRegion(
                    definition,
                    metadataFor(spec),
                    object : OfflineManager.CreateOfflineRegionCallback {
                        override fun onCreate(region: OfflineRegion) {
                            region.setDownloadState(OfflineRegion.STATE_ACTIVE)
                            mainHandler.post { onReady(region) }
                        }

                        override fun onError(error: String) {
                            mainHandler.post { onError(error.ifBlank { "오프라인 다운로드를 시작하지 못했습니다." }) }
                        }
                    }
                )
            }

            override fun onError(error: String) {
                mainHandler.post { onError(error.ifBlank { "기존 오프라인 영역을 확인하지 못했습니다." }) }
            }
        })
    }

    fun observe(
        region: OfflineRegion,
        onStatus: (OfflineRegionStatus) -> Unit,
        onError: (String) -> Unit
    ) {
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                mainHandler.post { onStatus(status) }
            }

            override fun onError(error: OfflineRegionError) {
                mainHandler.post { onError(error.message.ifBlank { error.reason }) }
            }

            override fun mapboxTileCountLimitExceeded(limit: Long) {
                mainHandler.post { onError("오프라인 타일 한도(${limit}장)에 도달했습니다.") }
            }
        })
        region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
            override fun onStatus(status: OfflineRegionStatus?) {
                if (status != null) mainHandler.post { onStatus(status) }
            }

            override fun onError(error: String?) {
                mainHandler.post { onError(error ?: "오프라인 상태를 읽지 못했습니다.") }
            }
        })
    }

    fun pause(region: OfflineRegion) {
        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
    }

    fun resume(region: OfflineRegion) {
        region.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }

    fun delete(region: OfflineRegion, onDeleted: () -> Unit, onError: (String) -> Unit) {
        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() {
                mainHandler.post(onDeleted)
            }

            override fun onError(error: String) {
                mainHandler.post { onError(error.ifBlank { "오프라인 지도를 삭제하지 못했습니다." }) }
            }
        })
    }

    companion object {
        const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
        fun formatBytes(bytes: Long): String = when {
            bytes <= 0L -> "0 MB"
            bytes < 1024L * 1024L -> "%.0f KB".format(bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
            else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }
}
