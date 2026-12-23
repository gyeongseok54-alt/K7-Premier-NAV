package com.example.arianav.util

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.backgroundColor
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionColor
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionOpacity
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer

/**
 * v1.2.0 한국형 내비게이션 전용 지도 스타일.
 *
 * OpenFreeMap Liberty(주간)와 CARTO Dark Matter(야간)의 레이어 ID를 각각 확인해(2026-12 기준 실제 JSON)
 * 배경·녹지·수계·건물·도로 위계·라벨 색상을 내비게이션 가독성에 맞게 다시 칠합니다.
 * 어떤 레이어가 없거나 스타일이 바뀌어도 절대 크래시하지 않도록 모든 호출을 개별 try/catch(Throwable)로
 * 감쌉니다. TMAP/네이버의 로고·전용 이미지·스타일 파일은 전혀 사용하지 않고 색상 가독성만 참고했습니다.
 */
object MapStyleStyler {

    private fun safe(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
        }
    }

    /**
     * 스타일 로드 직후 호출: 한글 지명 우선(항상) + (설정 시) 내비게이션 색상 재스타일링.
     * v1.2.3: roadLabels=false(기본)이면 지도 위 도로명 글씨 레이어를 숨깁니다.
     * (도로명은 하단 중앙 알약과 좌측 회전 안내 카드에 계속 정확히 표시됩니다.)
     */
    fun apply(style: Style, night: Boolean, navStyle: Boolean, roadLabels: Boolean = false) {
        applyKoreanLabels(style)
        if (navStyle) applyNavigationMapStyle(style, night, roadLabels) else applyRoadLabelVisibility(style, roadLabels)
    }

    /** 도로명 텍스트 라벨 레이어만 표시/숨김 (고속도로 번호 방패·지명 라벨은 건드리지 않음). */
    fun applyRoadLabelVisibility(style: Style, show: Boolean) {
        for (id in ROAD_LABEL_LAYERS) {
            safe {
                val layer = style.getLayer(id) as? SymbolLayer ?: return@safe
                layer.setProperties(visibility(if (show) Property.VISIBLE else Property.NONE))
            }
        }
    }

    /**
     * symbol 레이어의 text-field 가 지명(name)을 표시하는 레이어만 골라
     * name:ko → name:ko-Latn → name 순으로 우선 지정합니다.
     * 도로 번호 방패(shield) 레이어는 ref 를 쓰므로 건드리지 않습니다.
     */
    fun applyKoreanLabels(style: Style) {
        val koreanExpr: Expression = try {
            Expression.coalesce(
                Expression.get("name:ko"),
                Expression.get("name:ko-Latn"),
                Expression.get("name")
            )
        } catch (_: Throwable) {
            return
        }
        for (id in KOREAN_LABEL_LAYERS) {
            safe {
                val layer = style.getLayer(id) as? SymbolLayer ?: return@safe
                layer.setProperties(textField(koreanExpr))
            }
        }
    }

    /** 주간/야간 내비게이션 팔레트로 레이어를 다시 칠합니다. */
    fun applyNavigationMapStyle(style: Style, night: Boolean, roadLabels: Boolean = false) {
        // v1.2.3: 도로 시인성 강화. 배경(#0B1220)과 아스팔트·간선이 확 구분되고 외곽선(casing) 대비를 높였습니다.
        // 다크: 슬레이트·골드·앰버 고대비 / 주간: 화이트·골드·오렌지 고대비
        val bg = if (night) "#0B1220" else "#EEF1F5"
        val park = if (night) "#183327" else "#DCEBD9"
        val parkLine = if (night) "#2B5544" else "#C5DCC1"
        val residential = if (night) "#111827" else "#EDF0F5"
        val water = if (night) "#14375A" else "#BBD9F7"
        val waterLine = if (night) "#236094" else "#9FC6EE"
        val building = if (night) "#263042" else "#E2E7EE"
        val building3d = if (night) "#2C394E" else "#DDE3EC"

        // 도로 위계 색상 (v1.2.3 고대비·고시인성)
        val motorway = if (night) "#F59E0B" else "#F97316"
        val motorwayCase = if (night) "#FFE2A8" else "#B45309"
        val motorwayLink = if (night) "#FBBF24" else "#FB923C"
        val trunkPrimary = if (night) "#CBD5E1" else "#FFD54F"
        val trunkCase = if (night) "#FFFFFF" else "#A88B2E"
        val secondary = if (night) "#475569" else "#FFFFFF"
        val secondaryCase = if (night) "#94A3B8" else "#B8C4D4"
        val minor = if (night) "#334155" else "#FFFFFF"
        val minorCase = if (night) "#64748B" else "#CBD5E1"

        // 1) 배경·녹지·수계·건물 ------------------------------------------------
        safe { (style.getLayer("background") as? BackgroundLayer)?.setProperties(backgroundColor(bg)) }
        safe { (style.getLayer("natural_earth") as? RasterLayer)?.setProperties(rasterOpacity(if (night) 0.12f else 0.18f)) }

        for (id in PARK_LAYERS) {
            safe { (style.getLayer(id) as? FillLayer)?.setProperties(fillColor(park), fillOpacity(0.9f)) }
        }
        for (id in PARK_LINE_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(parkLine)) }
        }
        for (id in RESIDENTIAL_LAYERS) {
            safe { (style.getLayer(id) as? FillLayer)?.setProperties(fillColor(residential), fillOpacity(0.85f)) }
        }
        for (id in WATER_LAYERS) {
            safe { (style.getLayer(id) as? FillLayer)?.setProperties(fillColor(water)) }
        }
        for (id in WATER_LINE_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(waterLine)) }
        }
        for (id in BUILDING_FILL_LAYERS) {
            safe { (style.getLayer(id) as? FillLayer)?.setProperties(fillColor(building)) }
        }
        for (id in BUILDING_3D_LAYERS) {
            safe {
                (style.getLayer(id) as? FillExtrusionLayer)?.setProperties(
                    fillExtrusionColor(building3d),
                    fillExtrusionOpacity(if (night) 0.95f else 0.86f)
                )
            }
        }

        // 2) 도로 위계 ------------------------------------------------------------
        // 고속도로: 선명한 앰버/오렌지 + 밝은 골드 엣지, 두께 대폭 보강
        for (id in MOTORWAY_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(motorway), lineWidth(width(3.0f, 6.2f, 10.5f, 16.5f))) }
        }
        for (id in MOTORWAY_CASE_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(motorwayCase), lineWidth(width(5.4f, 10.2f, 16.5f, 23.5f))) }
        }
        for (id in MOTORWAY_LINK_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(motorwayLink), lineWidth(width(2.2f, 4.4f, 7.4f, 12f))) }
        }
        for (id in MOTORWAY_LINK_CASE_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(motorwayCase), lineWidth(width(4f, 7.4f, 11.5f, 16.8f))) }
        }

        // 국도·간선도로: 굵고 깔끔한 슬레이트(주간 골드) + 화이트/골드 엣지
        for (id in TRUNK_PRIMARY_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(trunkPrimary), lineWidth(width(2.4f, 4.8f, 8.2f, 13f))) }
        }
        for (id in TRUNK_PRIMARY_CASE_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(trunkCase), lineWidth(width(4.2f, 7.8f, 12.2f, 18f))) }
        }

        // 보조간선: 기존보다 약 35% 두껍고 밝은 외곽선으로 선명하게
        for (id in SECONDARY_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(secondary), lineWidth(width(1.7f, 3.4f, 5.8f, 9f))) }
        }
        for (id in SECONDARY_CASE_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(secondaryCase), lineWidth(width(3.0f, 5.4f, 8.6f, 12.6f))) }
        }

        // 이면도로: 배경보다 확실히 밝은 아스팔트 + 선명한 외곽선
        for (id in MINOR_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(minor), lineWidth(width(1.0f, 1.9f, 3.2f, 5f))) }
        }
        for (id in MINOR_CASE_LAYERS) {
            safe { (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(minorCase), lineWidth(width(1.9f, 3.1f, 4.9f, 6.8f))) }
        }

        // 3) 라벨 정리: 자잘한 POI는 높은 줌(17+)에서만, 주요 지명/도로명은 또렷하게 ----
        for (id in POI_LAYERS) {
            safe { (style.getLayer(id) as? SymbolLayer)?.setMinZoom(17f) }
        }
        for (id in POI_HIDE_LOW_LAYERS) {
            safe { (style.getLayer(id) as? SymbolLayer)?.setMinZoom(16f) }
        }

        val placeText = if (night) "#F8FAFC" else "#1E293B"
        val placeHalo = if (night) "#0B1220" else "#FFFFFF"
        val roadText = if (night) "#F1F5F9" else "#334155"
        val waterText = if (night) "#8CC4F0" else "#2F6EA8"
        val waterHalo = if (night) "#0B1220" else "#EAF3FF"

        for (id in PLACE_LABEL_LAYERS) {
            safe {
                (style.getLayer(id) as? SymbolLayer)?.setProperties(
                    textColor(placeText),
                    textHaloColor(placeHalo),
                    textHaloWidth(1.8f)
                )
            }
        }
        // v1.2.3: 도로명 글씨 레이어는 설정값(기본 OFF)에 따라 숨김/표시.
        // 표시할 때는 글자 크기를 소폭 키우고 진한 halo(#0B1220, 2.0)로 어두운 배경에서도 쨍하게 읽히게 합니다.
        for (id in ROAD_LABEL_LAYERS) {
            safe {
                val layer = style.getLayer(id) as? SymbolLayer ?: return@safe
                layer.setProperties(
                    visibility(if (roadLabels) Property.VISIBLE else Property.NONE),
                    textColor(roadText),
                    textHaloColor(placeHalo),
                    textHaloWidth(2.0f),
                    textSize(13f)
                )
            }
        }
        for (id in WATER_LABEL_LAYERS) {
            safe {
                (style.getLayer(id) as? SymbolLayer)?.setProperties(
                    textColor(waterText),
                    textHaloColor(waterHalo),
                    textHaloWidth(1.2f)
                )
            }
        }

        // 지하철역 등 대중교통 POI는 주행 중 도로를 가리지 않도록 낮은 줌에서 숨김
        safe { (style.getLayer("poi_transit") as? SymbolLayer)?.setMinZoom(16f) }
    }

    /** 줌 8/12/15/18 기준 두께 보간식 (저줌 얇게 → 고줌 굵게) */
    private fun width(at8: Number, at12: Number, at15: Number, at18: Number): Expression =
        Expression.interpolate(
            Expression.exponential(1.35),
            Expression.zoom(),
            Expression.stop(8, at8),
            Expression.stop(12, at12),
            Expression.stop(15, at15),
            Expression.stop(18, at18)
        )

    // ---- OpenFreeMap Liberty + CARTO Dark Matter 실제 레이어 ID (2026-12 확인) ----

    private val KOREAN_LABEL_LAYERS = listOf(
        // Liberty
        "waterway_line_label", "water_name_point_label", "water_name_line_label",
        "poi_r20", "poi_r7", "poi_r1", "poi_transit",
        "highway-name-path", "highway-name-minor", "highway-name-major", "airport",
        "label_other", "label_village", "label_town", "label_city", "label_city_capital",
        "label_state", "label_country_3", "label_country_2", "label_country_1",
        // Dark Matter
        "waterway_label", "watername_ocean", "watername_sea", "watername_lake",
        "watername_lake_pois", "watername_lake_line",
        "place_hamlet", "place_suburbs", "place_villages", "place_town",
        "place_city_r6", "place_city_r5", "place_city_dot_r7", "place_city_dot_r4",
        "place_city_dot_r2", "place_city_dot_z7", "place_capital_dot_z7",
        "place_state", "place_country_2", "place_country_1", "place_continent",
        "poi_stadium", "poi_park",
        "roadname_minor", "roadname_sec", "roadname_pri", "roadname_major"
    )

    private val PARK_LAYERS = listOf(
        "park", "landcover_wood", "landcover_grass", "landuse_pitch",
        "park_national_park", "park_nature_reserve"
    )
    private val PARK_LINE_LAYERS = listOf("park_outline")
    private val RESIDENTIAL_LAYERS = listOf("landuse_residential", "landuse_school", "landuse_hospital", "landuse_cemetery")
    private val WATER_LAYERS = listOf("water")
    private val WATER_LINE_LAYERS = listOf("waterway_river", "waterway_other", "waterway_tunnel", "waterway")
    private val BUILDING_FILL_LAYERS = listOf("building", "building-top")
    private val BUILDING_3D_LAYERS = listOf("building-3d")

    private val MOTORWAY_LAYERS = listOf(
        "road_motorway", "bridge_motorway", "tunnel_motorway",
        "road_mot_fill_noramp", "bridge_mot_fill", "tunnel_mot_fill"
    )
    private val MOTORWAY_CASE_LAYERS = listOf(
        "road_motorway_casing", "bridge_motorway_casing", "tunnel_motorway_casing",
        "road_mot_case_noramp", "bridge_mot_case", "tunnel_mot_case"
    )
    private val MOTORWAY_LINK_LAYERS = listOf(
        "road_motorway_link", "bridge_motorway_link", "tunnel_motorway_link",
        "road_mot_fill_ramp"
    )
    private val MOTORWAY_LINK_CASE_LAYERS = listOf(
        "road_motorway_link_casing", "bridge_motorway_link_casing", "tunnel_motorway_link_casing",
        "road_mot_case_ramp"
    )
    private val TRUNK_PRIMARY_LAYERS = listOf(
        "road_trunk_primary", "bridge_trunk_primary", "tunnel_trunk_primary",
        "road_trunk_fill_noramp", "road_trunk_fill_ramp", "road_pri_fill_noramp", "road_pri_fill_ramp",
        "bridge_trunk_fill", "bridge_pri_fill", "tunnel_trunk_fill", "tunnel_pri_fill"
    )
    private val TRUNK_PRIMARY_CASE_LAYERS = listOf(
        "road_trunk_primary_casing", "bridge_trunk_primary_casing", "tunnel_trunk_primary_casing",
        "road_trunk_case_noramp", "road_trunk_case_ramp", "road_pri_case_noramp", "road_pri_case_ramp",
        "bridge_trunk_case", "bridge_pri_case", "tunnel_trunk_case", "tunnel_pri_case"
    )
    private val SECONDARY_LAYERS = listOf(
        "road_secondary_tertiary", "bridge_secondary_tertiary", "tunnel_secondary_tertiary",
        "road_link", "bridge_link", "tunnel_link",
        "road_sec_fill_noramp", "road_sec_fill_ramp", "bridge_sec_fill", "tunnel_sec_fill"
    )
    private val SECONDARY_CASE_LAYERS = listOf(
        "road_secondary_tertiary_casing", "bridge_secondary_tertiary_casing", "tunnel_secondary_tertiary_casing",
        "road_link_casing", "bridge_link_casing", "tunnel_link_casing",
        "road_sec_case_noramp", "road_sec_case_ramp", "bridge_sec_case", "tunnel_sec_case"
    )
    private val MINOR_LAYERS = listOf(
        "road_minor", "road_service_track", "bridge_street", "tunnel_minor", "tunnel_service_track",
        "road_minor_fill", "road_service_fill", "bridge_minor_fill", "bridge_service_fill",
        "tunnel_minor_fill", "tunnel_service_fill"
    )
    private val MINOR_CASE_LAYERS = listOf(
        "road_minor_casing", "road_service_track_casing", "bridge_street_casing",
        "tunnel_street_casing", "tunnel_service_track_casing",
        "road_minor_case", "road_service_case", "bridge_minor_case", "bridge_service_case",
        "tunnel_minor_case", "tunnel_service_case"
    )

    private val POI_LAYERS = listOf("poi_r1", "poi_r7", "poi_r20", "poi_stadium", "poi_park")
    private val POI_HIDE_LOW_LAYERS = listOf("poi_transit", "watername_lake_pois")

    private val PLACE_LABEL_LAYERS = listOf(
        "label_other", "label_village", "label_town", "label_city", "label_city_capital", "label_state",
        "place_hamlet", "place_suburbs", "place_villages", "place_town", "place_city_r6", "place_city_r5",
        "place_city_dot_r7", "place_city_dot_r4", "place_city_dot_r2", "place_city_dot_z7",
        "place_capital_dot_z7", "place_state", "place_country_2", "place_country_1", "place_continent"
    )
    private val ROAD_LABEL_LAYERS = listOf(
        "highway-name-path", "highway-name-minor", "highway-name-major",
        "roadname_minor", "roadname_sec", "roadname_pri", "roadname_major",
        // 다른 스타일 변형 대비 방어적 ID
        "road_label", "road_name", "transportation_name", "highway_name_major", "highway_name_minor"
    )
    private val WATER_LABEL_LAYERS = listOf(
        "waterway_line_label", "water_name_point_label", "water_name_line_label",
        "waterway_label", "watername_ocean", "watername_sea", "watername_lake",
        "watername_lake_pois", "watername_lake_line"
    )
}
