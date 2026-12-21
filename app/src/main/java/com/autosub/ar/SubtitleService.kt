package com.autosub.ar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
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
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

class SubtitleService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: TextView? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var translator: Translator? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isModelReady = false
    private var isDownloadingModel = false
    private var isServiceRunning = false
    private var isListening = false
    private var downloadAttempts = 0

    private val channelId = "autosub_ar_channel"
    private val notificationId = 1001

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForeground(notificationId, buildNotification("جاري تجهيز خدمة الترجمة..."))
        createOverlayView()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isServiceRunning = true
        if (isModelReady) {
            startSpeechRecognition()
        } else if (!isDownloadingModel) {
            setupOfflineTranslator()
        }
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "AutoSub AR Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("AutoSub AR")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("AutoSub AR")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .build()
        }
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, buildNotification(text))
    }

    private fun createOverlayView() {
        if (overlayView != null) return

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 140
        }

        val tv = TextView(this).apply {
            text = "اضغط هنا لبدء تنزيل النموذج أو التشغيل"
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(32, 24, 32, 24)
            setBackgroundColor(Color.parseColor("#D9121212"))
            setOnClickListener {
                if (!isModelReady && !isDownloadingModel) {
                    downloadAttempts = 0
                    setupOfflineTranslator()
                } else if (isModelReady && !isListening) {
                    startSpeechRecognition()
                }
            }
        }

        overlayView = tv
        try {
            windowManager.addView(tv, params)
        } catch (_: Exception) {
        }
    }

    private fun setOverlayText(text: String) {
        mainHandler.post {
            overlayView?.text = text
        }
    }

    private fun setupOfflineTranslator() {
        if (isDownloadingModel) return
        isDownloadingModel = true
        isModelReady = false
        downloadAttempts += 1

        setOverlayText("جاري تنزيل النموذج (محاولة $downloadAttempts)...")
        updateNotification("جاري تنزيل نموذج الترجمة...")

        try {
            translator?.close()
        } catch (_: Exception) {
        }

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.ARABIC)
            .build()

        val client = Translation.getClient(options)
        translator = client

        val conditions = DownloadConditions.Builder().build()

        // مهلة أمان 90 ثانية عشان ما يفضلش معلق للأبد
        val timeoutRunnable = Runnable {
            if (isDownloadingModel && !isModelReady) {
                isDownloadingModel = false
                setOverlayText("التنزيل أخذ وقت أطول من المعتاد\n(اضغط هنا لإعادة المحاولة)")
                updateNotification("تأخر تنزيل النموذج")
            }
        }
        mainHandler.postDelayed(timeoutRunnable, 90_000L)

        client.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                mainHandler.removeCallbacks(timeoutRunnable)
                isDownloadingModel = false
                isModelReady = true
                setOverlayText("جاهز! جاري الاستماع للصوت...")
                updateNotification("الترجمة الأوفلاين جاهزة")
                if (isServiceRunning) {
                    startSpeechRecognition()
                }
            }
            .addOnFailureListener { e ->
                mainHandler.removeCallbacks(timeoutRunnable)
                isDownloadingModel = false
                isModelReady = false
                val reason = e.localizedMessage ?: e.javaClass.simpleName
                setOverlayText("فشل التنزيل: $reason\n(اضغط هنا لإعادة المحاولة)")
                updateNotification("فشل تنزيل النموذج")
            }
            .addOnCanceledListener {
                mainHandler.removeCallbacks(timeoutRunnable)
                isDownloadingModel = false
                isModelReady = false
                setOverlayText("تم إلغاء التنزيل (اضغط هنا لإعادة المحاولة)")
                updateNotification("تم إلغاء تنزيل النموذج")
            }
    }

    private fun startSpeechRecognition() {
        if (!isModelReady || !isServiceRunning) return

        mainHandler.post {
            try {
                if (speechRecognizer == null) {
                    if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                        setOverlayText("التعرف على الصوت غير متاح على هذا الجهاز")
                        return@post
                    }
                    speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                        setRecognitionListener(recognitionListener)
                    }
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                }

                isListening = true
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                isListening = false
                setOverlayText("خطأ في الميكروفون: ${e.localizedMessage ?: "غير معروف"}")
            }
        }
    }

    private fun translateText(sourceText: String, isFinal: Boolean) {
        val currentTranslator = translator ?: return
        if (!isModelReady || sourceText.isBlank()) return

        currentTranslator.translate(sourceText)
            .addOnSuccessListener { translated ->
                if (translated.isNotBlank()) {
                    setOverlayText(translated)
                }
                if (isFinal && isServiceRunning) {
                    scheduleRestartListening(250L)
                }
            }
            .addOnFailureListener {
                setOverlayText(sourceText)
                if (isFinal && isServiceRunning) {
                    scheduleRestartListening(400L)
                }
            }
    }

    private fun scheduleRestartListening(delayMs: Long) {
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.postDelayed({
            if (isServiceRunning && isModelReady) {
                startSpeechRecognition()
            }
        }, delayMs)
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (isModelReady) {
                setOverlayText("جاهز! جاري الاستماع للصوت...")
            }
        }

        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            isListening = false
        }

        override fun onError(error: Int) {
            isListening = false
            if (!isServiceRunning || !isModelReady) return
            val msg = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "جاري الاستماع للصوت..."
                SpeechRecognizer.ERROR_AUDIO -> "مشكلة في التقاط الصوت"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "يرجى تفعيل صلاحية الميكروفون"
                else -> "إعادة تشغيل الاستماع (رمز $error)..."
            }
            setOverlayText(msg)
            scheduleRestartListening(700L)
        }

        override fun onResults(results: Bundle?) {
            isListening = false
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull().orEmpty()
            if (text.isNotBlank()) {
                translateText(text, isFinal = true)
            } else {
                scheduleRestartListening(300L)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull().orEmpty()
            if (text.isNotBlank()) {
                translateText(text, isFinal = false)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    override fun onDestroy() {
        isServiceRunning = false
        isListening = false
        mainHandler.removeCallbacksAndMessages(null)

        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null

        try {
            translator?.close()
        } catch (_: Exception) {
        }
        translator = null

        overlayView?.let { view ->
            try {
                if (view.visibility != View.GONE) {
                    windowManager.removeView(view)
                }
            } catch (_: Exception) {
            }
        }
        overlayView = null

        super.onDestroy()
    }
}
