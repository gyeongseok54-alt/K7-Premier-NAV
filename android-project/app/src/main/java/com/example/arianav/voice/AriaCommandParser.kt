package com.example.arianav.voice

import com.example.arianav.data.NearbyCategory

sealed class VoiceCommand {
    data object NavigateHome : VoiceCommand()
    data object NavigateWork : VoiceCommand()
    data class Nearby(val category: NearbyCategory) : VoiceCommand()
    data class SetDestination(val query: String) : VoiceCommand()
    data object StartNavigation : VoiceCommand()
    data object StopNavigation : VoiceCommand()
    data object ZoomIn : VoiceCommand()
    data object ZoomOut : VoiceCommand()
    data object Set3D : VoiceCommand()
    data object Set2D : VoiceCommand()
    data object StartSimulation : VoiceCommand()
    data object StopSimulation : VoiceCommand()
    data object WhereAmI : VoiceCommand()
    data class Unknown(val raw: String) : VoiceCommand()
}

/** Rule-based Korean voice command classifier (no server/API key required). */
object AriaCommandParser {

    fun parse(rawInput: String): VoiceCommand {
        val raw = rawInput.trim()
        if (raw.isEmpty()) return VoiceCommand.Unknown(raw)
        val compact = raw.lowercase()
            .replace(" ", "")
            .replace("?", "")
            .replace(".", "")
            .replace(",", "")
            .replace("!", "")
        val text = compact.removePrefix("아리아").removePrefix("아리아야")

        when {
            text.contains("모의주행") && listOf("종료", "그만", "취소", "멈춰", "중지", "끝").any { text.contains(it) } ->
                return VoiceCommand.StopSimulation
            text.contains("모의주행") -> return VoiceCommand.StartSimulation
            listOf("경로안내종료", "안내종료", "주행종료", "내비종료", "내비게이션종료", "안내그만", "주행그만", "경로종료").any { text.contains(it) } ->
                return VoiceCommand.StopNavigation
            listOf("경로안내시작", "안내시작", "주행시작", "내비시작", "길안내시작", "내비게이션시작").any { text.contains(it) } ->
                return VoiceCommand.StartNavigation
            text.contains("현재위치") || text.contains("내위치") || text == "어디있어" || text == "어디야" ->
                return VoiceCommand.WhereAmI
            text.contains("확대") || text.contains("크게보여") -> return VoiceCommand.ZoomIn
            text.contains("축소") || text.contains("작게보여") -> return VoiceCommand.ZoomOut
            text.contains("3d") || text.contains("삼디") || text.contains("입체") || text.contains("쓰리디") ->
                return VoiceCommand.Set3D
            text.contains("2d") || text.contains("이디") || text.contains("평면") || text.contains("투디") ->
                return VoiceCommand.Set2D
            text.contains("집으로") || text.contains("집까지") || text.contains("집가줘") || text.contains("집가자") ||
                text == "집" || text.contains("집안내") -> return VoiceCommand.NavigateHome
            text.contains("회사로") || text.contains("회사까지") || text.contains("회사가줘") || text.contains("회사가자") ||
                text.contains("회사안내") || text == "회사" -> return VoiceCommand.NavigateWork
        }

        val category = NearbyCategory.fromQuery(text)
        if (category != null) {
            val nearbyIntent = listOf("가까운", "주변", "찾아", "어디", "가장", "추천").any { text.contains(it) } ||
                text == category.label
            if (nearbyIntent) return VoiceCommand.Nearby(category)
        }

        // "목적지 X 설정해줘"
        if (text.startsWith("목적지")) {
            var q = text.removePrefix("목적지")
            q = q.replace(Regex("(설정해줘|설정해|설정|로안내해줘|로안내|로가줘|검색해줘|검색|지정해줘)$"), "")
            if (q.isNotEmpty()) return VoiceCommand.SetDestination(q)
        }

        // "X로 안내해줘 / X로 가줘"
        Regex("^(.+?)(?:로|으로)(?:안내해줘|안내해|안내|가줘|가자|데려다줘|데려가줘)$")
            .matchEntire(text)?.let { m ->
                val q = m.groupValues[1].trim()
                if (q.isNotEmpty() && q !in setOf("집", "회사")) return VoiceCommand.SetDestination(q)
            }

        // "X까지 안내 / X까지 가줘"
        Regex("^(.+?)까지(?:안내해줘|안내|가줘|가자)?$").matchEntire(text)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotEmpty()) return VoiceCommand.SetDestination(q)
        }

        // "X 검색해줘"
        Regex("^(.+?)(?:검색해줘|검색)$").matchEntire(text)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotEmpty()) return VoiceCommand.SetDestination(q)
        }

        return VoiceCommand.Unknown(raw)
    }
}
