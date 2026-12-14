package com.autivrtel.app.mock

import android.content.Context
import android.os.SystemClock
import android.speech.SpeechRecognizer
import com.autivrtel.app.bridge.BridgeClient
import com.autivrtel.app.call.CallFeedback
import com.autivrtel.app.session.SessionBus
import com.autivrtel.app.speech.SpeechListener
import com.autivrtel.app.speech.TtsSpeaker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Plays a built-in IVR script against the real Python bridge without dialing.
 * In text mode the scripted prompts are sent directly. In voice mode every
 * prompt is spoken by the system TTS, picked up by the microphone and turned
 * back into text by the system recognizer before it reaches the bridge, so the
 * audio -> ASR -> decision path (and its latency) can be tested on a device
 * without calling anyone.
 */
class MockCallSession(
    private val context: Context,
    private val scope: CoroutineScope,
    private val bridge: BridgeClient = BridgeClient(),
) {
    private val pushMutex = Mutex()
    private var baseUrl = ""
    private var callId: String? = null
    private var scenario: MockScenario? = null
    private var currentNodeId: String? = null
    private var currentJob: Job? = null
    private var voiceMode = false

    private var speaker: TtsSpeaker? = null
    private var speech: SpeechListener? = null
    private var awaitingNodeId: String? = null

    fun start(url: String, selected: MockScenario, voice: Boolean = false) {
        currentJob?.cancel()
        releaseVoice()
        baseUrl = url.trim().trimEnd('/')
        callId = null
        scenario = selected
        currentNodeId = null
        voiceMode = voice
        SessionBus.reset(
            status = if (voice) "语音模拟：连接决策端…" else "模拟通话：连接决策端…",
        )
        SessionBus.update {
            it.copy(isMock = true, mockScenario = selected.title, mockVoice = voice)
        }
        CallFeedback.ensureChannel(context)
        if (voice) {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                fail("语音模拟失败：此设备没有可用的语音识别服务")
                return
            }
            speaker = TtsSpeaker(context)
            speech = SpeechListener(context)
        }
        currentJob = scope.launch {
            runCatching { bridge.createCall(baseUrl, selected.goals) }
                .onSuccess { id ->
                    callId = id
                    SessionBus.update { it.copy(callId = id) }
                    enterNode(selected.startNode)
                }
                .onFailure { error ->
                    fail("Bridge 连接失败：${error.message ?: error.javaClass.simpleName}")
                }
        }
    }

    fun pressKey(digit: String) {
        val node = currentNode() ?: return
        if (node.kind != MockNodeKind.MENU) return
        val next = node.options[digit]
        if (next == null) {
            SessionBus.update { state ->
                state.copy(
                    transcript = (state.transcript + "\n（模拟 IVR）没有按键 $digit 这个选项。")
                        .trim()
                        .takeLast(4000),
                    status = "模拟 IVR：请重新选择",
                )
            }
            return
        }
        currentJob?.cancel()
        cancelVoiceTurn()
        currentNodeId = next
        currentJob = scope.launch { enterNode(next) }
    }

    fun stop(message: String = "模拟通话已停止") {
        currentJob?.cancel()
        currentJob = null
        currentNodeId = null
        releaseVoice()
        SessionBus.update { if (it.running) it.copy(running = false, status = message) else it }
    }

    private fun currentNode(): MockNode? {
        val id = currentNodeId ?: return null
        return scenario?.nodes?.get(id)
    }

    private suspend fun enterNode(nodeId: String) {
        val selected = scenario ?: return
        val node = selected.nodes[nodeId] ?: return
        val id = callId ?: return
        currentNodeId = nodeId
        val voice = voiceMode
        val transcriptLabel = if (voice) "模拟语音播报" else "模拟 IVR"
        SessionBus.update { state ->
            state.copy(
                transcript = (state.transcript + "\n（$transcriptLabel）" + node.text)
                    .trim()
                    .takeLast(4000),
                status = when {
                    voice && node.kind == MockNodeKind.MENU -> "语音模拟：准备播报…"
                    voice && node.kind == MockNodeKind.PROMPT -> "语音模拟：准备播报…"
                    node.kind == MockNodeKind.HUMAN -> "模拟客服已接听"
                    node.kind == MockNodeKind.ENDED -> "模拟通话结束中…"
                    node.kind == MockNodeKind.HOLD -> "模拟等待中…"
                    else -> "模拟 IVR 播报中…"
                },
            )
        }
        val turn = if (voice) {
            val result = voiceTurn(node)
            if (result == null) {
                fail("语音模拟失败：系统 TTS 不可用或播报超时（请检查系统中文语音）")
                return
            }
            result
        } else {
            null
        }
        val eventText = turn?.text ?: node.text
        pushMutex.withLock {
            if (callId == null || currentNodeId != nodeId) return
            val type = when (node.kind) {
                MockNodeKind.HUMAN -> "human"
                MockNodeKind.ENDED -> "call_ended"
                else -> "prompt"
            }
            val response = runCatching { bridge.pushEvent(baseUrl, id, type, eventText) }.getOrNull()
            if (response == null) {
                fail("决策端请求失败")
                return
            }
            if (turn != null) {
                val responseAt = SystemClock.elapsedRealtime()
                SessionBus.update { it.copy(latency = formatLatency(turn, responseAt)) }
            }
            val done = CallFeedback.apply(
                context,
                response,
                idleStatus = if (voice) "语音模拟中…" else "模拟通话中…",
            )
            if (done) {
                finish()
                return
            }
            val next = node.next
            if (next != null && (node.kind == MockNodeKind.RESULT || node.kind == MockNodeKind.HOLD)) {
                val delayMs = when {
                    node.kind == MockNodeKind.RESULT -> if (voice) 900L else 700L
                    else -> node.delayMs
                }
                currentJob = scope.launch {
                    delay(delayMs)
                    enterNode(next)
                }
            }
        }
    }

    private data class VoiceTurn(
        val text: String,
        val startMs: Long,
        val ttsDoneMs: Long,
        val asrDoneMs: Long,
        val heard: Boolean,
    )

    /**
     * Speak the prompt with TTS, hear it back through the microphone and wait
     * for the system recognizer's final text. Returns null when TTS fails.
     */
    private suspend fun voiceTurn(node: MockNode): VoiceTurn? {
        val tts = speaker ?: return null
        val listener = speech ?: return null
        val start = SystemClock.elapsedRealtime()
        val result = CompletableDeferred<String>()
        val ready = CompletableDeferred<Unit>()
        awaitingNodeId = currentNodeId
        try {
            listener.start(
                onText = { text ->
                    if (awaitingNodeId == currentNodeId && text.isNotBlank() && !result.isCompleted) {
                        result.complete(text)
                    }
                },
                onStatus = { status ->
                    val current = SessionBus.state.value
                    if (voiceMode && current.running && !current.done) {
                        SessionBus.update { it.copy(status = "语音模拟：$status") }
                    }
                },
                onReady = { if (!ready.isCompleted) ready.complete(Unit) },
            )
            withTimeoutOrNull(1500L) { ready.await() }
            SessionBus.update { it.copy(status = "语音模拟：播报中…") }
            val spoke = tts.speak(node.text)
            val ttsDone = SystemClock.elapsedRealtime()
            if (!spoke) return null
            val heardText = if (result.isCompleted) {
                result.await()
            } else {
                withTimeoutOrNull(HEARD_TIMEOUT_MS) { result.await() }
            }
            val asrDone = SystemClock.elapsedRealtime()
            val recognized = heardText?.trim().orEmpty()
            val heard = recognized.isNotEmpty()
            val text = if (heard) recognized else node.text
            SessionBus.update { state ->
                val note = if (heard) {
                    "\n（语音识别）$text"
                } else {
                    "\n（语音识别失败，改用播报原文）"
                }
                state.copy(
                    transcript = (state.transcript + note).trim().takeLast(4000),
                    status = if (heard) "语音模拟：已识别，等待决策…" else "语音模拟：未识别到语音，改用原文",
                )
            }
            return VoiceTurn(text, start, ttsDone, asrDone, heard)
        } finally {
            if (awaitingNodeId == currentNodeId) {
                listener.stop()
                clearTurn()
            }
        }
    }

    private fun clearTurn() {
        awaitingNodeId = null
    }

    private fun cancelVoiceTurn() {
        awaitingNodeId = null
        speaker?.stop()
        speech?.stop()
    }

    private fun releaseVoice() {
        cancelVoiceTurn()
        speaker?.shutdown()
        speaker = null
        speech = null
        voiceMode = false
    }

    private fun formatLatency(turn: VoiceTurn, responseAt: Long): String {
        val speak = (turn.ttsDoneMs - turn.startMs).coerceAtLeast(0)
        val asr = (turn.asrDoneMs - turn.ttsDoneMs).coerceAtLeast(0)
        val decide = (responseAt - turn.asrDoneMs).coerceAtLeast(0)
        val total = (responseAt - turn.ttsDoneMs).coerceAtLeast(0)
        val heardNote = if (turn.heard) "" else " · 未识别到语音，改用原文"
        return "播报 ${formatMs(speak)} · 播报结束→识别 ${formatMs(asr)} · 决策 ${formatMs(decide)} · 端到端 ${formatMs(total)}$heardNote"
    }

    private fun formatMs(ms: Long): String =
        if (ms >= 1000L) String.format(Locale.US, "%.1fs", ms / 1000.0) else "${ms}ms"

    private fun finish() {
        currentNodeId = null
        releaseVoice()
        SessionBus.update { it.copy(running = false) }
    }

    private fun fail(message: String) {
        currentNodeId = null
        releaseVoice()
        SessionBus.update { it.copy(running = false, status = message, lastError = message) }
    }

    private companion object {
        const val HEARD_TIMEOUT_MS = 4500L
    }
}
