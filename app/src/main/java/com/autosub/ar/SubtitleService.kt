package com.autosub.ar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

class SubtitleService : Service() {

    private lateinit var windowManager: WindowManager
    private var subtitleView: TextView? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var translator: Translator? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastTranslatedText: String = ""
    private var isModelReady = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = Notification.Builder(this, "autosub_channel")
            .setContentTitle("AutoSub AR")
            .setContentText("الترجمة الأوفلاين قيد التشغيل...")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(1, notification)

        showOverlay()
        setupOfflineTranslator()
    }

    private fun setupOfflineTranslator() {
        updateSubtitle("جاري تجهيز نموذج الترجمة الأوفلاين (أول مرة فقط)...")
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.ARABIC)
            .build()
        translator = Translation.getClient(options)

        val conditions = DownloadConditions.Builder().build()
        translator?.downloadModelIfNeeded(conditions)
            ?.addOnSuccessListener {
                isModelReady = true
                updateSubtitle("جاهز! جاري الاستماع للصوت...")
                startListening()
            }
            ?.addOnFailureListener { e ->
                updateSubtitle("تأكد من الاتصال بالنت لأول مرة لتحميل النموذج: ${e.localizedMessage}")
            }
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        subtitleView = TextView(this).apply {
            text = "جاري التشغيل..."
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#CC000000"))
            textSize = 18f
            setPadding(32, 16, 32, 16)
            gravity = Gravity.CENTER
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 120
        }

        windowManager.addView(subtitleView, params)
    }

    private fun updateSubtitle(text: String) {
        mainHandler.post {
            subtitleView?.text = text
        }
    }

    private fun startListening() {
        mainHandler.post {
            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        mainHandler.postDelayed({ startListening() }, 1000)
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull()?.trim()
                        if (!spoken.isNullOrEmpty() && spoken != lastTranslatedText) {
                            lastTranslatedText = spoken
                            translateOffline(spoken)
                        }
                        mainHandler.postDelayed({ startListening() }, 600)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                updateSubtitle("خطأ ميكروفون: ${e.message}")
            }
        }
    }

    private fun translateOffline(englishText: String) {
        if (!isModelReady) return
        translator?.translate(englishText)
            ?.addOnSuccessListener { arabicText ->
                updateSubtitle(arabicText)
            }
            ?.addOnFailureListener {
                updateSubtitle("تعذرت الترجمة مؤقتاً")
            }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "autosub_channel",
                "AutoSub AR Service",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        translator?.close()
        subtitleView?.let { windowManager.removeView(it) }
    }
}
