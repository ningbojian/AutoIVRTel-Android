package com.autivrtel.app.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

object SessionBus {
    data class State(
        val running: Boolean = false,
        val status: String = "待机",
        val transcript: String = "",
        val progress: String = "",
        val goalStatus: String = "",
        val actionHint: String = "",
        val result: String = "",
        val done: Boolean = false,
        val callId: String? = null,
        val isMock: Boolean = false,
        val mockVoice: Boolean = false,
        val mockScenario: String = "",
        val latency: String = "",
        val lastError: String = "",
    )

    val state = MutableStateFlow(State())

    fun update(transform: (State) -> State) {
        state.update(transform)
    }

    fun reset(status: String = "连接决策端…") {
        state.value = State(running = true, status = status)
    }

    fun clear() {
        state.value = State()
    }
}
