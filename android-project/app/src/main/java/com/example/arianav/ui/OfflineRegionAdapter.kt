package com.example.arianav.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.arianav.databinding.ItemOfflineRegionBinding
import com.example.arianav.offline.OfflineEntry
import com.example.arianav.offline.OfflineMapManager
import com.example.arianav.offline.RegionSpec

class OfflineRegionAdapter(
    private val onDownload: (RegionSpec) -> Unit,
    private val onTogglePause: (OfflineEntry) -> Unit,
    private val onDelete: (OfflineEntry) -> Unit
) : RecyclerView.Adapter<OfflineRegionAdapter.VH>() {

    private val items = mutableListOf<OfflineEntry>()

    fun submit(list: List<OfflineEntry>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun update(regionId: String, transform: (OfflineEntry) -> OfflineEntry) {
        val index = items.indexOfFirst { it.spec.id == regionId }
        if (index >= 0) {
            items[index] = transform(items[index])
            notifyItemChanged(index)
        }
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemOfflineRegionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    inner class VH(private val b: ItemOfflineRegionBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(entry: OfflineEntry) {
            val spec = entry.spec
            val region = entry.region
            val status = entry.status
            b.regionName.text = spec.name
            b.regionDescription.text = "${spec.description} · 줌 ${spec.minZoom.toInt()}–${spec.maxZoom.toInt()}"

            b.regionProgress.isIndeterminate = false
            when {
                region == null -> {
                    b.regionState.text = "미다운로드"
                    b.regionProgress.progress = 0
                    b.regionStorage.text = "저장 용량 0 MB · 필요할 때만 받습니다"
                    b.btnRegionDownload.visibility = View.VISIBLE
                    b.btnRegionDownload.text = "다운로드"
                    b.btnRegionDelete.visibility = View.GONE
                }
                status == null -> {
                    b.regionState.text = if (entry.error != null) "오류" else "확인 중"
                    b.regionProgress.isIndeterminate = true
                    b.regionStorage.text = entry.error ?: "저장된 지도 상태를 확인하는 중…"
                    b.btnRegionDownload.visibility = View.GONE
                    b.btnRegionDelete.visibility = View.VISIBLE
                }
                status.isComplete -> {
                    b.regionState.text = "완료"
                    b.regionProgress.progress = 100
                    b.regionStorage.text = buildString {
                        append("저장 용량 ").append(OfflineMapManager.formatBytes(status.completedResourceSize))
                        append(" · 리소스 ").append(status.completedResourceCount)
                        if (status.requiredResourceCount > 0) append("/").append(status.requiredResourceCount)
                    }
                    b.btnRegionDownload.visibility = View.GONE
                    b.btnRegionDelete.visibility = View.VISIBLE
                }
                status.downloadState == org.maplibre.android.offline.OfflineRegion.STATE_ACTIVE -> {
                    b.regionState.text = "다운로드 중"
                    val required = status.requiredResourceCount
                    if (required > 0L && status.isRequiredResourceCountPrecise) {
                        val pct = ((status.completedResourceCount.toDouble() / required) * 100.0).toInt().coerceIn(0, 100)
                        b.regionProgress.progress = pct
                        b.regionStorage.text = "저장 ${OfflineMapManager.formatBytes(status.completedResourceSize)} · $pct% (${
                            status.completedResourceCount
                        }/${required})"
                    } else {
                        b.regionProgress.isIndeterminate = true
                        b.regionStorage.text = "저장 ${OfflineMapManager.formatBytes(status.completedResourceSize)} · 타일 계산 중…"
                    }
                    b.btnRegionDownload.visibility = View.VISIBLE
                    b.btnRegionDownload.text = "일시정지"
                    b.btnRegionDelete.visibility = View.VISIBLE
                }
                else -> {
                    b.regionState.text = "일시정지됨"
                    val required = status.requiredResourceCount
                    val pct = if (required > 0L) ((status.completedResourceCount.toDouble() / required) * 100.0).toInt() else 0
                    b.regionProgress.progress = pct.coerceIn(0, 100)
                    b.regionStorage.text = "저장 ${OfflineMapManager.formatBytes(status.completedResourceSize)} · $pct% · 계속 받을 수 있습니다"
                    b.btnRegionDownload.visibility = View.VISIBLE
                    b.btnRegionDownload.text = "계속 받기"
                    b.btnRegionDelete.visibility = View.VISIBLE
                }
            }

            b.btnRegionDownload.setOnClickListener {
                if (region == null) onDownload(spec) else onTogglePause(entry)
            }
            b.btnRegionDelete.setOnClickListener { onDelete(entry) }
        }
    }
}
