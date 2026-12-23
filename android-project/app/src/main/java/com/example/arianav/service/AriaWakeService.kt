package com.example.arianav.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.arianav.MainActivity
import com.example.arianav.R
import com.example.arianav.data.AppPreferences

/**
 * Optional always-listening foreground microphone service for the "아리아" wake phrase.
 * Android may restrict long-running microphone use on some devices; failures are
 * swallowed and the button-triggered recognizer in MainActivity remains the reliable path.
 */
class AriaWakeService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var foregroundStarted = false
    private var pauseUntil = 0L

    private val restartRunnable = Runnable { beginListening() }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopWake()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                // The user tapped the on-screen microphone: yield the mic briefly.
                if (!foregroundStarted && !goForeground()) return START_NOT_STICKY
                destroyRecognizer()
                pauseUntil = System.currentTimeMillis() + 8_000L
                scheduleRestart(8_000L)
                return START_STICKY
            }
        }
        if (!goForeground()) return START_NOT_STICKY
        pauseUntil = 0L
        scheduleRestart(300L)
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        if (foregroundStarted) return true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            AppPreferences(this).wakeEnabled = false
            stopSelf()
            return false
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, buildNotification())
            }
            foregroundStarted = true
            return true
        } catch (_: Exception) {
            AppPreferences(this).wakeEnabled = false
            stopSelf()
            return false
        }
    }

    private fun beginListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            AppPreferences(this).wakeEnabled = false
            stopWake()
            return
        }
        destroyRecognizer()
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                listening = true
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                listening = false
                val delay = when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_CLIENT -> 1800L
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_SERVER -> 2500L
                    else -> 650L
                }
                scheduleRestart(delay)
            }

            override fun onResults(results: Bundle?) {
                listening = false
                val heard = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                if (heard.contains("아리아")) {
                    val remainder = heard.substringAfter("아리아").trim { it in " ,.!?~" }
                    val intent = Intent(ACTION_WAKE).setPackage(packageName)
                        .putExtra(EXTRA_COMMAND, remainder)
                    sendBroadcast(intent)
                    // Give the activity's button recognizer time to take the microphone.
                    pauseUntil = System.currentTimeMillis() + 7_000L
                    scheduleRestart(7_000L)
                } else {
                    scheduleRestart(450L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        }
        try {
            sr.startListening(intent)
        } catch (_: Exception) {
            scheduleRestart(1800L)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        handler.removeCallbacks(restartRunnable)
        val wait = maxOf(delayMs, pauseUntil - System.currentTimeMillis())
        handler.postDelayed(restartRunnable, wait.coerceAtLeast(200L))
    }

    private fun destroyRecognizer() {
        listening = false
        recognizer?.let {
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

    private fun stopWake() {
        handler.removeCallbacks(restartRunnable)
        destroyRecognizer()
        AppPreferences(this).wakeEnabled = false
        foregroundStarted = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.wake_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "“아리아” 호출어를 듣기 위한 상시 마이크 서비스"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            20,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            21,
            Intent(this, AriaWakeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("아리아 음성 호출 대기 중")
            .setContentText("“아리아”라고 말하면 음성 명령을 받을 준비를 합니다")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(R.drawable.ic_stop, "끄기", stop)
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(restartRunnable)
        destroyRecognizer()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.arianav.action.START_WAKE"
        const val ACTION_STOP = "com.example.arianav.action.STOP_WAKE"
        const val ACTION_PAUSE = "com.example.arianav.action.PAUSE_WAKE"
        const val ACTION_WAKE = "com.example.arianav.action.ARIA_WAKE"
        const val EXTRA_COMMAND = "command"
        private const val CHANNEL_ID = "arianav_wake"
        private const val NOTIFICATION_ID = 1202
    }
}
