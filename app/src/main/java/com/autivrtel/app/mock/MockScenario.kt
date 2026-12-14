package com.autivrtel.app.mock

enum class MockNodeKind { MENU, RESULT, HOLD, HUMAN, ENDED, PROMPT }

data class MockNode(
    val kind: MockNodeKind,
    val text: String,
    val options: Map<String, String> = emptyMap(),
    val next: String? = null,
    val delayMs: Long = 1200L,
)

data class MockScenario(
    val id: String,
    val title: String,
    val subtitle: String,
    val goals: List<String>,
    val startNode: String,
    val nodes: Map<String, MockNode>,
)
