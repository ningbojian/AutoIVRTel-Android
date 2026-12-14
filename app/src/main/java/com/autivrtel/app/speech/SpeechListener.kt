package com.autivrtel.app.speech

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * V0 speech input: the system recognizer listens through the microphone while
 * the call is on speakerphone. This validates the IVR-menu flow before the
 * on-device sherpa-onnx model replaces it.
 */
class SpeechListener(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var onText: ((String) -> Unit)? = null
    private var onStatus: ((String) -> Unit)? = null
    private var onReady: (() -> Unit)? = null
    private val restart = Runnable { startListening() }

    fun start(
        onText: (String) -> Unit,
        onStatus: (String) -> Unit,
        onReady: (() -> Unit)? = null,
    ) {
        this.onText = onText
        this.onStatus = onStatus
        this.onReady = onReady
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onStatus("此设备没有可用的语音识别服务")
            return
        }
        running = true
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context).also {
                it.setRecognitionListener(listener)
            }
        }
        startListening()
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        onReady = null
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
    }

    private fun startListening() {
        if (!running) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { recognizer?.startListening(intent) }
            .onFailure { scheduleRestart("语音识别启动失败，正在重试…") }
    }

    private fun scheduleRestart(message: String? = null) {
        if (!running) return
        if (message != null) onStatus?.invoke(message)
        handler.removeCallbacks(restart)
        handler.postDelayed(restart, 700)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            onStatus?.invoke("正在听…")
            onReady?.invoke()
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onResults(results: Bundle?) {
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
            if (!text.isNullOrEmpty()) onText?.invoke(text)
            scheduleRestart()
        }

        override fun onError(error: Int) {
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                running = false
                onStatus?.invoke("缺少录音权限，语音识别已停止")
            } else {
                scheduleRestart("识别暂停，正在重试…")
            }
        }
    }
}
