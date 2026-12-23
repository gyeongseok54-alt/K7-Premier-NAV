package com.example.arianav.util

import androidx.annotation.DrawableRes
import com.example.arianav.R

enum class ManeuverKind {
    DEPART, STRAIGHT, LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT,
    SHARP_LEFT, SHARP_RIGHT, UTURN, ROUNDABOUT, MERGE, RAMP, FORK,
    WAYPOINT, ARRIVE, UNKNOWN
}

data class FormattedManeuver(
    val kind: ManeuverKind,
    val action: String,
    val roadName: String,
    val fullText: String
)

/** Turns raw OSRM maneuver metadata into concise Korean turn-by-turn text. */
object ManeuverFormatter {

    fun format(
        type: String,
        modifier: String,
        roadName: String,
        exitNumber: Int? = null
    ): FormattedManeuver {
        val t = type.lowercase()
        val m = modifier.lowercase()
        val road = roadName.trim()
        val kind = kindFor(t, m)
        val action = when (kind) {
            ManeuverKind.DEPART -> "출발"
            ManeuverKind.ARRIVE -> "목적지에 도착합니다"
            ManeuverKind.STRAIGHT -> "직진"
            ManeuverKind.LEFT -> "좌회전"
            ManeuverKind.RIGHT -> "우회전"
            ManeuverKind.SLIGHT_LEFT -> "약간 좌회전"
            ManeuverKind.SLIGHT_RIGHT -> "약간 우회전"
            ManeuverKind.SHARP_LEFT -> "급좌회전"
            ManeuverKind.SHARP_RIGHT -> "급우회전"
            ManeuverKind.UTURN -> "유턴"
            ManeuverKind.ROUNDABOUT -> if (exitNumber != null && exitNumber > 0) "회전교차로 ${exitNumber}번 출구" else "회전교차로 진출"
            ManeuverKind.MERGE -> when (m) {
                "left", "slight left" -> "왼쪽으로 합류"
                "right", "slight right" -> "오른쪽으로 합류"
                else -> "도로 합류"
            }
            ManeuverKind.RAMP -> when (m) {
                "left", "slight left", "sharp left" -> "왼쪽 진출로 진입"
                "right", "slight right", "sharp right" -> "오른쪽 진출로 진입"
                else -> "진출로 진입"
            }
            ManeuverKind.FORK -> when {
                m.contains("left") -> "좌측 갈림길"
                m.contains("right") -> "우측 갈림길"
                else -> "갈림길"
            }
            ManeuverKind.WAYPOINT -> "경유지 통과"
            ManeuverKind.UNKNOWN -> "계속 진행"
        }
        val fullText = when {
            kind == ManeuverKind.ARRIVE -> action
            road.isNotEmpty() && kind == ManeuverKind.DEPART -> "$road 에서 출발"
            road.isNotEmpty() -> "$action · $road"
            else -> action
        }
        return FormattedManeuver(kind, action, road, fullText)
    }

    private fun kindFor(type: String, modifier: String): ManeuverKind {
        return when (type) {
            "depart" -> ManeuverKind.DEPART
            "arrive" -> ManeuverKind.ARRIVE
            "roundabout", "rotary", "roundabout turn", "exit roundabout", "exit rotary" -> ManeuverKind.ROUNDABOUT
            "merge" -> ManeuverKind.MERGE
            "on ramp", "off ramp", "ramp" -> ManeuverKind.RAMP
            "fork" -> ManeuverKind.FORK
            "notification" -> ManeuverKind.WAYPOINT
            "turn", "new name", "continue", "end of road", "use lane", "traffic_sign" -> when (modifier) {
                "left" -> ManeuverKind.LEFT
                "right" -> ManeuverKind.RIGHT
                "slight left" -> ManeuverKind.SLIGHT_LEFT
                "slight right" -> ManeuverKind.SLIGHT_RIGHT
                "sharp left" -> ManeuverKind.SHARP_LEFT
                "sharp right" -> ManeuverKind.SHARP_RIGHT
                "uturn" -> ManeuverKind.UTURN
                "straight", "" -> ManeuverKind.STRAIGHT
                else -> ManeuverKind.STRAIGHT
            }
            else -> ManeuverKind.UNKNOWN
        }
    }

    /** 다음 회전 미리보기 등에 쓰는 짧은 행동 라벨. */
    fun actionFor(kind: ManeuverKind): String = when (kind) {
        ManeuverKind.DEPART -> "출발"
        ManeuverKind.ARRIVE -> "도착"
        ManeuverKind.STRAIGHT -> "직진"
        ManeuverKind.LEFT -> "좌회전"
        ManeuverKind.RIGHT -> "우회전"
        ManeuverKind.SLIGHT_LEFT -> "약간 좌회전"
        ManeuverKind.SLIGHT_RIGHT -> "약간 우회전"
        ManeuverKind.SHARP_LEFT -> "급좌회전"
        ManeuverKind.SHARP_RIGHT -> "급우회전"
        ManeuverKind.UTURN -> "유턴"
        ManeuverKind.ROUNDABOUT -> "회전교차로"
        ManeuverKind.MERGE -> "도로 합류"
        ManeuverKind.RAMP -> "진출로 진입"
        ManeuverKind.FORK -> "갈림길"
        ManeuverKind.WAYPOINT -> "경유지"
        ManeuverKind.UNKNOWN -> "계속 진행"
    }

    /** v1.2.3: 가는 선 아이콘 대신 Gen5W/티맵 순정 내비 스타일의 굵은 솔리드 화살표 아이콘. */
    @DrawableRes
    fun iconFor(kind: ManeuverKind): Int = when (kind) {
        ManeuverKind.LEFT -> R.drawable.ic_maneuver_left
        ManeuverKind.SLIGHT_LEFT -> R.drawable.ic_maneuver_slight_left
        ManeuverKind.SHARP_LEFT -> R.drawable.ic_maneuver_sharp_left
        ManeuverKind.RIGHT -> R.drawable.ic_maneuver_right
        ManeuverKind.SLIGHT_RIGHT -> R.drawable.ic_maneuver_slight_right
        ManeuverKind.SHARP_RIGHT -> R.drawable.ic_maneuver_sharp_right
        ManeuverKind.UTURN -> R.drawable.ic_maneuver_uturn
        ManeuverKind.ROUNDABOUT -> R.drawable.ic_maneuver_roundabout
        ManeuverKind.ARRIVE -> R.drawable.ic_maneuver_arrive
        ManeuverKind.MERGE, ManeuverKind.RAMP, ManeuverKind.FORK -> R.drawable.ic_maneuver_fork
        else -> R.drawable.ic_maneuver_straight
    }
}
