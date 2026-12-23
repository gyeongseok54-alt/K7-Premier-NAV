package com.example.arianav.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Button-invoked Korean speech recognizer. Always available when the device has a
 * recognition service and RECORD_AUDIO permission; no hotword engine is required.
 */
class AriaAssistant(
    private val context: Context,
    private val onState: (String) -> Unit,
    private val onResult: (VoiceCommand, String) -> Unit
) {
    private var recognizer: SpeechRecognizer? = null
    private var listening = false

    val isListening: Boolean get() = listening

    fun isAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(context)
    } catch (_: Throwable) {
        false
    }

    fun startListening() {
        if (!isAvailable()) {
            onState("이 기기에서 음성 인식을 사용할 수 없습니다.")
            return
        }
        stopListening()
        val sr = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (_: Throwable) {
            onState("음성 인식기를 만들지 못했습니다.")
            return
        }
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listening = true
                onState("듣고 있습니다. 명령을 말씀하세요.")
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {}

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                onState("인식 중…")
            }

            override fun onError(error: Int) {
                listening = false
                onState(errorMessage(error))
            }

            override fun onResults(results: Bundle?) {
                listening = false
                val heard = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                if (heard.isBlank()) {
                    onState("무슨 말인지 확인하지 못했습니다. 다시 말씀해 주세요.")
                } else {
                    onState("“$heard”")
                    onResult(AriaCommandParser.parse(heard), heard)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "아리아라고 부른 뒤 명령하세요")
        }
        try {
            sr.startListening(intent)
            onState("마이크를 준비하는 중…")
        } catch (e: SecurityException) {
            listening = false
            onState("마이크 권한이 필요합니다.")
        } catch (e: Exception) {
            listening = false
            onState("음성 인식을 시작하지 못했습니다.")
        }
    }

    fun stopListening() {
        listening = false
        recognizer?.let {
            try {
                it.stopListening()
            } catch (_: Exception) {
            }
            try {
                it.cancel()
            } catch (_: Exception) {
            }
            try {
                it.destroy()
            } catch (_: Exception) {
            }
        }
        recognizer = null
    }

    fun destroy() = stopListening()

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "마이크 입력에 문제가 있습니다."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요합니다."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "음성 인식 네트워크에 연결하지 못했습니다."
        SpeechRecognizer.ERROR_NO_MATCH -> "무슨 말인지 확인하지 못했습니다. 다시 시도해 주세요."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "음성 인식기가 사용 중입니다. 잠시 후 다시 시도해 주세요."
        SpeechRecognizer.ERROR_SERVER -> "음성 인식 서버 오류입니다. 잠시 후 다시 시도해 주세요."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "음성이 감지되지 않았습니다. 마이크 버튼을 다시 눌러 주세요."
        else -> "음성 인식이 종료되었습니다. 마이크 버튼을 다시 눌러 주세요."
    }
}
