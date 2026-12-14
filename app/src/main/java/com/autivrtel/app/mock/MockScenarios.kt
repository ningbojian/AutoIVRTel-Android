package com.autivrtel.app.mock

/** Built-in IVR scripts for testing the V0 flow on a real phone without dialing. */
object MockScenarios {
    private val carrierNodes = mapOf(
        "main" to MockNode(
            kind = MockNodeKind.MENU,
            text = "欢迎致电模拟运营商。话费流量查询请按1，转人工请按0。",
            options = mapOf("1" to "usage", "0" to "transfer"),
        ),
        "usage" to MockNode(
            kind = MockNodeKind.MENU,
            text = "话费查询请按1，流量查询请按2，转人工请按0。",
            options = mapOf("1" to "balance", "2" to "data", "0" to "transfer"),
        ),
        "balance" to MockNode(
            kind = MockNodeKind.RESULT,
            text = "您当前话费余额为58.30元。",
            next = "after_usage",
        ),
        "data" to MockNode(
            kind = MockNodeKind.RESULT,
            text = "您本月剩余流量为12.5GB。",
            next = "after_usage",
        ),
        "after_usage" to MockNode(
            kind = MockNodeKind.MENU,
            text = "话费查询请按1，流量查询请按2，转人工请按0，结束请按9。",
            options = mapOf(
                "1" to "balance",
                "2" to "data",
                "0" to "transfer",
                "9" to "goodbye",
            ),
        ),
        "transfer" to MockNode(
            kind = MockNodeKind.HOLD,
            text = "正在为您转接人工客服，请稍候。",
            next = "human",
            delayMs = 1500L,
        ),
        "human" to MockNode(
            kind = MockNodeKind.HUMAN,
            text = "您好，客服为您服务，请问有什么可以帮您？",
        ),
        "goodbye" to MockNode(
            kind = MockNodeKind.ENDED,
            text = "感谢您的来电，再见。",
        ),
    )

    private val bankNodes = mapOf(
        "main" to MockNode(
            kind = MockNodeKind.MENU,
            text = "欢迎致电模拟银行。账单查询请按1，转人工请按0。",
            options = mapOf("1" to "bill", "0" to "transfer"),
        ),
        "bill" to MockNode(
            kind = MockNodeKind.RESULT,
            text = "您本月账单金额为286.40元，最低还款额为28.64元。",
            next = "after_bill",
        ),
        "after_bill" to MockNode(
            kind = MockNodeKind.MENU,
            text = "账单查询请按1，转人工请按0，结束请按9。",
            options = mapOf("1" to "bill", "0" to "transfer", "9" to "goodbye"),
        ),
        "transfer" to MockNode(
            kind = MockNodeKind.HOLD,
            text = "正在为您转接人工客服，请稍候。",
            next = "human",
            delayMs = 1500L,
        ),
        "human" to MockNode(
            kind = MockNodeKind.HUMAN,
            text = "您好，这里是模拟银行客服，请问有什么可以帮您？",
        ),
        "goodbye" to MockNode(
            kind = MockNodeKind.ENDED,
            text = "感谢您的来电，再见。",
        ),
    )

    val carrierQueryThenHuman = MockScenario(
        id = "carrier-query-handoff",
        title = "运营商：查话费 → 转人工",
        subtitle = "按 1 查话费，结果播报后再按 0 转人工",
        goals = listOf("查话费", "转人工"),
        startNode = "main",
        nodes = carrierNodes,
    )

    val carrierQueryChain = MockScenario(
        id = "carrier-query-chain",
        title = "运营商：查话费 → 查流量",
        subtitle = "连续查询两个目标，不转人工",
        goals = listOf("查话费", "查流量"),
        startNode = "main",
        nodes = carrierNodes,
    )

    val bankBillThenHuman = MockScenario(
        id = "bank-bill-handoff",
        title = "银行：查账单 → 转人工",
        subtitle = "账单播报后进入排队并接通人工",
        goals = listOf("查账单", "转人工"),
        startNode = "main",
        nodes = bankNodes,
    )

    val identityCheck = MockScenario(
        id = "identity-check",
        title = "身份核验：应立即停止",
        subtitle = "遇到身份证、验证码要求时交给用户接管",
        goals = listOf("查话费"),
        startNode = "main",
        nodes = mapOf(
            "main" to MockNode(
                kind = MockNodeKind.MENU,
                text = "话费查询请按1，转人工请按0。",
                options = mapOf("1" to "verify", "0" to "verify"),
            ),
            "verify" to MockNode(
                kind = MockNodeKind.PROMPT,
                text = "为保障您的账户安全，请输入身份证号后四位。",
            ),
        ),
    )

    val all: List<MockScenario> = listOf(
        carrierQueryThenHuman,
        carrierQueryChain,
        bankBillThenHuman,
        identityCheck,
    )
}
