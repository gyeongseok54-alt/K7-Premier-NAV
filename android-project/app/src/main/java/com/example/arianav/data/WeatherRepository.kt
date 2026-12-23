package com.example.arianav.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Open-Meteo 현재 날씨(무료, 키 없음). 실패하면 호출부에서 "--°C"로 표시합니다. */
data class WeatherNow(
    val tempC: Double,
    val weatherCode: Int,
    val windKmh: Double,
    val label: String,
    val emoji: String
)

class WeatherRepository {

    suspend fun fetchCurrent(lat: Double, lon: Double): Result<WeatherNow> =
        withContext(Dispatchers.IO) {
            try {
                val url = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current_weather=true&timezone=auto",
                    lat, lon
                )
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 7_000
                    readTimeout = 9_000
                    setRequestProperty("User-Agent", "AriaNav/1.3 (Android)")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val text = stream?.bufferedReader()?.use(BufferedReader::readText) ?: ""
                    if (code !in 200..299) throw IllegalStateException("HTTP $code")
                    val cw = JSONObject(text).optJSONObject("current_weather")
                        ?: throw IllegalStateException("날씨 응답 없음")
                    val temp = cw.optDouble("temperature", Double.NaN)
                    if (temp.isNaN()) throw IllegalStateException("기온 없음")
                    val wcode = cw.optInt("weathercode", 0)
                    Result.success(
                        WeatherNow(
                            tempC = temp,
                            weatherCode = wcode,
                            windKmh = cw.optDouble("windspeed", 0.0),
                            label = describe(wcode),
                            emoji = emoji(wcode)
                        )
                    )
                } finally {
                    conn.disconnect()
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    companion object {
        fun describe(code: Int): String = when (code) {
            0 -> "맑음"
            1 -> "대체로 맑음"
            2 -> "구름 조금"
            3 -> "흐림"
            45, 48 -> "안개"
            51, 53, 55, 56, 57 -> "이슬비"
            61, 63, 65, 66, 67, 80, 81, 82 -> "비"
            71, 73, 75, 77, 85, 86 -> "눈"
            95, 96, 99 -> "뇌우"
            else -> "구름"
        }

        fun emoji(code: Int): String = when (code) {
            0 -> "☀"
            1, 2 -> "⛅"
            3 -> "☁"
            45, 48 -> "🌫"
            51, 53, 55, 56, 57 -> "🌦"
            61, 63, 65, 66, 67, 80, 81, 82 -> "🌧"
            71, 73, 75, 77, 85, 86 -> "❄"
            95, 96, 99 -> "⛈"
            else -> "☁"
        }
    }
}
