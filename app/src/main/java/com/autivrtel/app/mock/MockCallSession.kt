package com.autivrtel.app.mock

import android.content.Context
import com.autivrtel.app.bridge.BridgeClient
import com.autivrtel.app.call.CallFeedback
import com.autivrtel.app.session.SessionBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Plays a built-in IVR script against the real Python bridge, without dialing
 * or touching the microphone. It drives the same SessionBus and notifications
 * as the real call session, so the UI flow can be tested on any phone.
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

    fun start(url: String, selected: MockScenario) {
        currentJob?.cancel()
        baseUrl = url.trim().trimEnd('/')
        callId = null
        scenario = selected
        currentNodeId = null
        SessionBus.reset(status = "模拟通话：连接决策端…")
        SessionBus.update { it.copy(isMock = true, mockScenario = selected.title) }
        CallFeedback.ensureChannel(context)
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
        currentNodeId = next
        currentJob = scope.launch { enterNode(next) }
    }

    fun stop(message: String = "模拟通话已停止") {
        currentJob?.cancel()
        currentJob = null
        currentNodeId = null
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
        SessionBus.update { state ->
            state.copy(
                transcript = (state.transcript + "\n（模拟 IVR）" + node.text)
                    .trim()
                    .takeLast(4000),
                status = when (node.kind) {
                    MockNodeKind.HUMAN -> "模拟客服已接听"
                    MockNodeKind.ENDED -> "模拟通话结束中…"
                    MockNodeKind.HOLD -> "模拟等待中…"
                    else -> "模拟 IVR 播报中…"
                },
            )
        }
        pushMutex.withLock {
            if (callId == null || currentNodeId != nodeId) return
            val type = when (node.kind) {
                MockNodeKind.HUMAN -> "human"
                MockNodeKind.ENDED -> "call_ended"
                else -> "prompt"
            }
            val response = runCatching { bridge.pushEvent(baseUrl, id, type, node.text) }.getOrNull()
            if (response == null) {
                fail("决策端请求失败")
                return
            }
            val done = CallFeedback.apply(context, response, idleStatus = "模拟通话中…")
            if (done) {
                finish()
                return
            }
            val next = node.next
            if (next != null && (node.kind == MockNodeKind.RESULT || node.kind == MockNodeKind.HOLD)) {
                val delayMs = if (node.kind == MockNodeKind.RESULT) 700L else node.delayMs
                currentJob = scope.launch {
                    delay(delayMs)
                    enterNode(next)
                }
            }
        }
    }

    private fun finish() {
        currentNodeId = null
        SessionBus.update { it.copy(running = false) }
    }

    private fun fail(message: String) {
        currentNodeId = null
        SessionBus.update { it.copy(running = false, status = message, lastError = message) }
    }
}
