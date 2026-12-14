package com.autivrtel.app.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Suspend wrapper around the system TextToSpeech engine for the voice mock
 * mode. Utterances are played one at a time; [speak] returns true once the
 * engine reports the utterance finished.
 */
class TtsSpeaker(context: Context) {
    private val ready = CompletableDeferred<Boolean>()
    private var engine: TextToSpeech? = null
    private var initStatus: Int? = null
    private var initApplied = false
    private var current: CompletableDeferred<Boolean>? = null
    private var currentId: String? = null
    private var counter = 0
    private var released = false

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit
        override fun onDone(utteranceId: String?) = complete(utteranceId, true)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = complete(utteranceId, false)
        override fun onError(utteranceId: String?, errorCode: Int) = complete(utteranceId, false)
    }

    init {
        val tts = TextToSpeech(context.applicationContext) { status ->
            initStatus = status
            engine?.let(::applyInit)
        }
        engine = tts
        if (initStatus != null) applyInit(tts)
    }

    @Synchronized
    private fun applyInit(tts: TextToSpeech) {
        if (initApplied || released) return
        initApplied = true
        if (initStatus != TextToSpeech.SUCCESS) {
            if (!ready.isCompleted) ready.complete(false)
            return
        }
        tts.setOnUtteranceProgressListener(progressListener)
        val language = tts.setLanguage(Locale.SIMPLIFIED_CHINESE)
        val supported = language != TextToSpeech.LANG_MISSING_DATA &&
            language != TextToSpeech.LANG_NOT_SUPPORTED
        if (!ready.isCompleted) ready.complete(supported)
    }

    private fun complete(utteranceId: String?, ok: Boolean) {
        if (utteranceId != null && utteranceId != currentId) return
        val pending = current ?: return
        current = null
        if (!pending.isCompleted) pending.complete(ok)
    }

    /** Speak [text] and wait until the engine finishes; false on failure/timeout. */
    suspend fun speak(text: String, timeoutMs: Long = 20_000L): Boolean {
        if (released) return false
        val supported = withTimeoutOrNull(4_000L) { ready.await() } ?: false
        if (!supported) return false
        val tts = engine ?: return false
        current?.let { if (!it.isCompleted) it.complete(false) }
        val id = "autivrtel-${++counter}"
        val done = CompletableDeferred<Boolean>()
        current = done
        currentId = id
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            current = null
            return false
        }
        return withTimeoutOrNull(timeoutMs) { done.await() } ?: false
    }

    fun stop() {
        runCatching { engine?.stop() }
        current?.let { if (!it.isCompleted) it.complete(false) }
        current = null
    }

    fun shutdown() {
        released = true
        stop()
        runCatching { engine?.shutdown() }
        engine = null
        if (!ready.isCompleted) ready.complete(false)
    }
}
