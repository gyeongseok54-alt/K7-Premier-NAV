package com.example.arianav.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.arianav.data.AppPreferences
import java.util.Locale

/**
 * Korean TTS guidance with volume preference and repeat cooldowns.
 * TTS engine creation is fully guarded: if the device has no working engine the app keeps
 * running and voice output is simply skipped.
 */
class GuidanceSpeaker(
    context: Context,
    private val prefs: AppPreferences
) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var pendingInterrupt = true
    private var lastText: String = ""
    private var lastSpokenAt: Long = 0L
    private val recentByKey = mutableMapOf<String, Long>()

    init {
        try {
            val engine = TextToSpeech(context.applicationContext, this)
            tts = engine
            try {
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {}
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {}
                })
            } catch (_: Throwable) {
            }
        } catch (_: Throwable) {
            tts = null
            ready = false
        }
    }

    override fun onInit(status: Int) {
        val engine = tts ?: return
        if (status == TextToSpeech.SUCCESS) {
            try {
                val result = engine.setLanguage(Locale.KOREAN)
                ready = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
                engine.setSpeechRate(1.03f)
                engine.setPitch(1.0f)
            } catch (_: Throwable) {
                ready = false
            }
            pending?.let {
                val message = it
                val interrupt = pendingInterrupt
                pending = null
                speak(message, force = true, interrupt = interrupt)
            }
        } else {
            ready = false
        }
    }

    val isReady: Boolean get() = ready

    /**
     * @param force bypasses the short general cooldown (arrival, reroute, start).
     * @param key optional milestone key such as "500:3" to prevent repeated identical prompts.
     * @param keyCooldownMs cooldown for the same milestone key.
     */
    fun speak(
        message: String,
        force: Boolean = false,
        interrupt: Boolean = true,
        key: String? = null,
        keyCooldownMs: Long = 12_000L
    ) {
        if (message.isBlank() || !prefs.voiceEnabled || prefs.voiceVolume <= 0) return
        val engine = tts ?: return
        val now = System.currentTimeMillis()
        if (key != null) {
            val last = recentByKey[key] ?: 0L
            if (now - last < keyCooldownMs) return
        }
        if (!force) {
            if (message == lastText && now - lastSpokenAt < 8_000L) return
            if (now - lastSpokenAt < 2_200L) return
        }
        if (!ready) {
            pending = message
            pendingInterrupt = interrupt
            return
        }
        try {
            val params = Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.voiceVolume / 100f)
            }
            val mode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val id = "arianav-$now"
            lastText = message
            lastSpokenAt = now
            if (key != null) recentByKey[key] = now
            engine.speak(message, mode, params, id)
        } catch (_: Throwable) {
        }
    }

    fun announceStart(destinationName: String) {
        speak("안내를 시작합니다. 목적지는 $destinationName 입니다.", force = true, key = "start:${destinationName}")
    }

    fun announceApproach(instruction: String, distanceMeters: Double, stepIndex: Int) {
        val milestone = when {
            distanceMeters <= 200.0 -> 200
            distanceMeters <= 500.0 -> 500
            else -> return
        }
        val distanceText = if (milestone == 200) "200미터" else "500미터"
        speak(
            "$distanceText 앞에서 $instruction",
            force = false,
            key = "approach:$stepIndex:$milestone"
        )
    }

    fun announceReroute() {
        speak("경로를 벗어났습니다. 새 경로로 다시 안내합니다.", force = true, key = "reroute:${System.currentTimeMillis() / 15000}")
    }

    fun announceArrival(destinationName: String) {
        speak("목적지 $destinationName 에 도착했습니다. 안내를 종료합니다.", force = true, key = "arrive:${System.currentTimeMillis() / 5000}")
    }

    fun announce(message: String) = speak(message, force = true)

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        }
        tts = null
        ready = false
    }
}
