package com.autivrtel.app.call

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.autivrtel.app.bridge.BridgeClient
import com.autivrtel.app.bridge.BridgeResponse
import com.autivrtel.app.session.SessionBus
import com.autivrtel.app.speech.SpeechListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * V0 foreground session: keeps the microphone/recognition alive while the
 * system in-call UI is in front, talks to the Python bridge, and shows the
 * suggested key in the notification.
 */
class CallSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val bridge = BridgeClient()
    private val pushMutex = Mutex()
    private lateinit var speech: SpeechListener
    private var callId: String? = null
    private var baseUrl: String = ""

    override fun onCreate() {
        super.onCreate()
        speech = SpeechListener(this)
        CallFeedback.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val requestedUrl = intent.getStringExtra(EXTRA_BASE_URL)?.trim().orEmpty()
                val goals = intent.getStringArrayListExtra(EXTRA_GOALS)
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
                if (requestedUrl.isBlank() || goals.isEmpty()) {
                    SessionBus.update {
                        it.copy(
                            running = false,
                            status = "缺少 bridge 地址或目标",
                            lastError = "缺少 bridge 地址或目标",
                        )
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
                baseUrl = requestedUrl.trimEnd('/')
                callId = null
                SessionBus.reset()
                val started = runCatching {
                    startForegroundCompat("正在连接决策端…")
                }.isSuccess
                if (!started) {
                    SessionBus.update {
                        it.copy(
                            running = false,
                            status = "无法启动前台服务，请检查权限",
                            lastError = "无法启动前台服务，请检查权限",
                        )
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
                startSession(goals)
            }

            ACTION_STOP -> stopSession("已停止监听（通话可能仍在进行）")

            ACTION_HUMAN -> markHuman()

            ACTION_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT)
                // Ignore text while the session is still being created.
                if (callId != null && !text.isNullOrBlank()) handleText(text)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        speech.stop()
        scope.cancel()
        SessionBus.update {
            if (it.running) it.copy(running = false, status = "监听已结束") else it
        }
        super.onDestroy()
    }

    private fun startSession(goals: List<String>) {
        scope.launch {
            delay(1200)
            CallController.enableSpeaker(this@CallSessionService)
            runCatching { bridge.createCall(baseUrl, goals) }
                .onSuccess { id ->
                    callId = id
                    SessionBus.update {
                        it.copy(callId = id, status = "已连接决策端，等待 IVR 播报…")
                    }
                    CallFeedback.updateOngoing(
                        this@CallSessionService,
                        "已连接决策端，等待 IVR 播报…",
                    )
                    startListening()
                }
                .onFailure { error ->
                    val message = "Bridge 连接失败：${error.message ?: error.javaClass.simpleName}"
                    SessionBus.update {
                        it.copy(running = false, status = message, lastError = message)
                    }
                    stopSession(message)
                }
        }
    }

    private fun startListening() {
        speech.start(
            onText = ::handleText,
            onStatus = { status -> updateStatus(status) },
        )
    }

    private fun handleText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        SessionBus.update { state ->
            state.copy(
                transcript = (state.transcript + "\n" + text).trim().takeLast(4000),
                status = "已识别，决策中…",
            )
        }
        scope.launch {
            pushMutex.withLock {
                val id = callId ?: return@withLock
                runCatching { bridge.pushPrompt(baseUrl, id, text) }
                    .onSuccess { response -> applyResponse(response) }
                    .onFailure { updateStatus("决策端请求失败：${it.message}") }
            }
        }
    }

    private fun markHuman() {
        val id = callId ?: return
        SessionBus.update { it.copy(status = "已标记人工接通，通知决策端…") }
        scope.launch {
            pushMutex.withLock {
                runCatching { bridge.pushHuman(baseUrl, id) }
                    .onSuccess { response -> applyResponse(response) }
                    .onFailure { updateStatus("决策端请求失败：${it.message}") }
            }
        }
    }

    private fun applyResponse(response: BridgeResponse) {
        val done = CallFeedback.apply(this, response)
        if (done) stopSession(null)
    }

    private fun updateStatus(status: String) {
        SessionBus.update { it.copy(status = status) }
        CallFeedback.updateOngoing(this, status)
    }

    private fun stopSession(message: String?) {
        speech.stop()
        scope.coroutineContext.cancelChildren()
        if (message != null) {
            SessionBus.update { it.copy(running = false, status = message) }
        } else {
            SessionBus.update { it.copy(running = false) }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundCompat(text: String) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            CallFeedback.NOTIFICATION_ID,
            CallFeedback.ongoingNotification(this, text),
            type,
        )
    }

    companion object {
        const val ACTION_START = "com.autivrtel.app.action.START"
        const val ACTION_STOP = "com.autivrtel.app.action.STOP"
        const val ACTION_HUMAN = "com.autivrtel.app.action.HUMAN"
        const val ACTION_TEXT = "com.autivrtel.app.action.TEXT"
        const val EXTRA_BASE_URL = "base_url"
        const val EXTRA_GOALS = "goals"
        const val EXTRA_TEXT = "text"
    }
}
