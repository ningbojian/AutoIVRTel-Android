package com.autivrtel.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.autivrtel.app.bridge.BridgeClient
import com.autivrtel.app.bridge.IntakeOption
import com.autivrtel.app.call.CallController
import com.autivrtel.app.call.CallSessionService
import com.autivrtel.app.mock.MockCallSession
import com.autivrtel.app.mock.MockScenario
import com.autivrtel.app.mock.MockScenarios
import com.autivrtel.app.session.SessionBus
import com.autivrtel.app.speech.SpeechListener
import com.autivrtel.app.speech.TtsSpeaker
import kotlinx.coroutines.launch

/**
 * V0 copilot screen: the user places the call, the app listens to the IVR
 * through the microphone and tells the user which key to press. It never
 * sends DTMF on its own yet. A mock mode runs built-in IVR scripts through
 * the same bridge for testing without dialing.
 */
@Composable
fun AutoIvrScreen() {
    val context = LocalContext.current
    val state by SessionBus.state.collectAsState()
    val scope = rememberCoroutineScope()
    val mockSession = remember { MockCallSession(context.applicationContext, scope) }
    val bridge = remember { BridgeClient() }
    val tts = remember { TtsSpeaker(context.applicationContext) }
    val speech = remember { SpeechListener(context.applicationContext) }

    DisposableEffect(Unit) {
        onDispose {
            speech.stop()
            tts.shutdown()
            mockSession.stop("模拟通话已结束")
        }
    }

    var phone by rememberSaveable { mutableStateOf("") }
    var goalsText by rememberSaveable { mutableStateOf("查话费 → 转人工") }
    var baseUrl by rememberSaveable { mutableStateOf("http://192.168.1.100:8765") }
    var manualText by rememberSaveable { mutableStateOf("") }
    var permissionsOk by remember { mutableStateOf(hasCallPermissions(context)) }
    var pendingStart by remember { mutableStateOf(false) }
    var pendingVoiceScenario by remember { mutableStateOf<MockScenario?>(null) }
    var intakeState by remember { mutableStateOf(IntakeUiState()) }
    var pendingIntakeListen by remember { mutableStateOf(false) }

    val submitIntake: (String) -> Unit = { raw ->
        val text = raw.trim()
        val cleanUrl = baseUrl.trim()
        val currentIntakeId = intakeState.intakeId
        when {
            text.isEmpty() || intakeState.loading -> Unit
            cleanUrl.isEmpty() -> {
                intakeState = intakeState.copy(error = "请先填写决策端地址")
            }
            else -> {
                speech.stop()
                tts.stop()
                intakeState = intakeState.copy(
                    loading = true,
                    listening = false,
                    input = text,
                    status = "正在理解…",
                    error = "",
                )
                scope.launch {
                    try {
                        val response = bridge.intake(cleanUrl, text, currentIntakeId)
                        goalsText = if (response.ready) {
                            response.goals.joinToString("\n")
                        } else {
                            ""
                        }
                        intakeState = intakeState.copy(
                            intakeId = response.intakeId,
                            loading = false,
                            listening = false,
                            reply = response.reply,
                            options = response.options,
                            summary = response.summary,
                            goals = response.goals,
                            ready = response.ready,
                            status = if (response.ready) "目标已明确" else "请回答或选择",
                            error = "",
                        )
                        tts.speak(response.reply)
                    } catch (error: Exception) {
                        intakeState = intakeState.copy(
                            loading = false,
                            listening = false,
                            status = "",
                            error = "语音助手请求失败：${error.message ?: "未知错误"}",
                        )
                    }
                }
            }
        }
    }

    val beginIntakeSpeech: () -> Unit = {
        val cleanUrl = baseUrl.trim()
        when {
            cleanUrl.isEmpty() -> {
                intakeState = intakeState.copy(error = "请先填写决策端地址")
            }
            intakeState.loading -> Unit
            else -> {
                tts.stop()
                intakeState = intakeState.copy(
                    listening = true,
                    status = "正在听…",
                    error = "",
                )
                speech.start(
                    onText = { heard ->
                        intakeState = intakeState.copy(listening = false)
                        speech.stop()
                        submitIntake(heard)
                    },
                    onStatus = { status ->
                        intakeState = intakeState.copy(
                            status = status,
                            listening = status.startsWith("正在听"),
                        )
                    },
                    onReady = { intakeState = intakeState.copy(listening = true) },
                )
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionsOk = hasCallPermissions(context)
        if (permissionsOk && pendingStart) {
            pendingStart = false
            beginCall(context, phone, goalsText, baseUrl)
        }
    }

    val voicePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionsOk = hasCallPermissions(context)
        val scenario = pendingVoiceScenario
        pendingVoiceScenario = null
        if (scenario != null) {
            if (hasAudioPermission(context)) {
                mockSession.start(baseUrl.trim(), scenario, voice = true)
            } else {
                val message = "需要麦克风权限才能使用语音模拟"
                SessionBus.update { it.copy(lastError = message) }
            }
        }
    }

    val intakePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        if (pendingIntakeListen) {
            pendingIntakeListen = false
            if (hasAudioPermission(context)) {
                beginIntakeSpeech()
            } else {
                intakeState = intakeState.copy(
                    error = "需要麦克风权限才能语音输入",
                )
            }
        }
    }

    val onIntakeMic: () -> Unit = {
        when {
            intakeState.loading -> Unit
            intakeState.listening -> {
                speech.stop()
                intakeState = intakeState.copy(listening = false, status = "已停止")
            }
            hasAudioPermission(context) -> beginIntakeSpeech()
            else -> {
                pendingIntakeListen = true
                intakePermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            }
        }
    }

    val sessionVisible = state.running || state.callId != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "AutoIVRTel",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "说出你要办的事，自动识别意图并生成通话目标。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (sessionVisible) {
            SessionPanel(
                state = state,
                manualText = manualText,
                onManualTextChange = { manualText = it },
                onSendText = {
                    if (manualText.isNotBlank()) {
                        sendManualText(context, manualText)
                        manualText = ""
                    }
                },
                onKey = { digit -> mockSession.pressKey(digit) },
                onStop = {
                    if (state.isMock) mockSession.stop() else stopSession(context)
                },
                onMarkHuman = { markHuman(context) },
                onBackToSetup = {
                    mockSession.stop()
                    SessionBus.clear()
                    manualText = ""
                },
            )
        } else {
            SetupPanel(
                phone = phone,
                onPhoneChange = { phone = it },
                goalsText = goalsText,
                onGoalsChange = { goalsText = it },
                baseUrl = baseUrl,
                onBaseUrlChange = { baseUrl = it },
                intakeState = intakeState,
                onIntakeInputChange = { intakeState = intakeState.copy(input = it) },
                onIntakeSend = { submitIntake(intakeState.input) },
                onIntakeMic = onIntakeMic,
                onIntakeOption = { option -> submitIntake(option.value) },
                permissionsOk = permissionsOk,
                lastError = state.lastError,
                onRequestPermissions = { permissionLauncher.launch(requiredPermissions()) },
                onStart = {
                    val cleanPhone = phone.trim()
                    val cleanGoals = splitGoals(goalsText)
                    if (cleanPhone.isEmpty() || cleanGoals.isEmpty() || baseUrl.isBlank()) {
                        return@SetupPanel
                    }
                    speech.stop()
                    tts.stop()
                    intakeState = intakeState.copy(listening = false)
                    if (permissionsOk) {
                        beginCall(context, phone, goalsText, baseUrl)
                    } else {
                        pendingStart = true
                        permissionLauncher.launch(requiredPermissions())
                    }
                },
                onStartMock = { scenario ->
                    val cleanUrl = baseUrl.trim()
                    if (cleanUrl.isNotEmpty()) {
                        speech.stop()
                        tts.stop()
                        intakeState = intakeState.copy(listening = false)
                        mockSession.start(cleanUrl, scenario)
                    }
                },
                onStartVoiceMock = { scenario ->
                    val cleanUrl = baseUrl.trim()
                    if (cleanUrl.isNotEmpty()) {
                        speech.stop()
                        tts.stop()
                        intakeState = intakeState.copy(listening = false)
                        if (hasAudioPermission(context)) {
                            mockSession.start(cleanUrl, scenario, voice = true)
                        } else {
                            pendingVoiceScenario = scenario
                            voicePermissionLauncher.launch(voiceMockPermissions())
                        }
                    }
                },
            )
        }

        Text(
            text = "仅用于你本人发起的电话。V0 不会自动按键，只给出建议。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private data class IntakeUiState(
    val intakeId: String? = null,
    val loading: Boolean = false,
    val listening: Boolean = false,
    val input: String = "",
    val reply: String = "",
    val options: List<IntakeOption> = emptyList(),
    val summary: String = "",
    val goals: List<String> = emptyList(),
    val status: String = "",
    val error: String = "",
    val ready: Boolean = false,
)

@Composable
private fun IntakeSection(
    state: IntakeUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onMic: () -> Unit,
    onOption: (IntakeOption) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "语音助手",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "说出你要办的事，例如「查话费」「查流量」「转人工」；需要时会追问，也可以点选项回答。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.reply.isNotBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = state.reply,
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (state.options.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.options.forEach { option ->
                    OutlinedButton(
                        onClick = { onOption(option) },
                        enabled = !state.loading,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(option.label)
                    }
                }
            }
        }
        Button(
            onClick = onMic,
            enabled = !state.loading,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text(if (state.listening) "正在听…（点此停止）" else "点我说话")
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.input,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f),
                label = { Text("也可以打字") },
                placeholder = { Text("例如：帮我查上个月账单") },
                singleLine = true,
            )
            Button(
                onClick = onSend,
                enabled = state.input.isNotBlank() && !state.loading,
                modifier = Modifier.height(56.dp),
            ) {
                Text("发送")
            }
        }
        if (state.status.isNotBlank()) {
            Text(
                text = state.status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.ready && state.summary.isNotBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "已理解：${state.summary}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "目标已填入下方，填写对方号码后即可开始通话。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        if (state.error.isNotBlank()) {
            Text(
                text = state.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun SetupPanel(
    phone: String,
    onPhoneChange: (String) -> Unit,
    goalsText: String,
    onGoalsChange: (String) -> Unit,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    intakeState: IntakeUiState,
    onIntakeInputChange: (String) -> Unit,
    onIntakeSend: () -> Unit,
    onIntakeMic: () -> Unit,
    onIntakeOption: (IntakeOption) -> Unit,
    permissionsOk: Boolean,
    lastError: String,
    onRequestPermissions: () -> Unit,
    onStart: () -> Unit,
    onStartMock: (MockScenario) -> Unit,
    onStartVoiceMock: (MockScenario) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (lastError.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "上次启动失败",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = lastError,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            IntakeSection(
                state = intakeState,
                onInputChange = onIntakeInputChange,
                onSend = onIntakeSend,
                onMic = onIntakeMic,
                onOption = onIntakeOption,
            )

            OutlinedTextField(
                value = phone,
                onValueChange = onPhoneChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("对方号码") },
                placeholder = { Text("例如 10086") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = KeyboardType.Phone,
                ),
            )
            OutlinedTextField(
                value = goalsText,
                onValueChange = onGoalsChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("通话目标") },
                placeholder = { Text("查话费 → 转人工") },
                supportingText = { Text("多个目标用 → 或换行分隔；转人工必须放在最后") },
                minLines = 2,
            )
            OutlinedTextField(
                value = baseUrl,
                onValueChange = onBaseUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("决策端地址") },
                placeholder = { Text("http://192.168.1.100:8765") },
                supportingText = { Text("手机和电脑需在同一 Wi-Fi；bridge 用 --host 0.0.0.0 启动") },
                singleLine = true,
            )

            if (!permissionsOk) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "还需要电话和麦克风权限",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "用于拨号、免提收音和显示通话通知。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = onRequestPermissions) {
                            Text("立即授予")
                        }
                    }
                }
            }

            Button(
                onClick = onStart,
                enabled = phone.isNotBlank() &&
                    goalsText.isNotBlank() &&
                    baseUrl.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text("开始通话")
            }
            Text(
                text = "流程：拨号 → 打开免提 → 识别 IVR 播报 → 在通知/界面提示按键。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = "模拟通话（不拨号）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "用内置 IVR 脚本测试真机界面、通知和 bridge 决策；不需要电话权限。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MockScenarios.all.forEach { scenario ->
                OutlinedButton(
                    onClick = { onStartMock(scenario) },
                    enabled = baseUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        Text(
                            text = scenario.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = scenario.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text(
                text = "语音模拟（TTS 播报 + 麦克风识别）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "用系统 TTS 念出菜单，麦克风回听并交给系统语音识别，再发给 bridge；不拨号即可测真实语音链路和耗时。需要麦克风权限，请调大媒体音量并保持环境安静。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MockScenarios.all.forEach { scenario ->
                OutlinedButton(
                    onClick = { onStartVoiceMock(scenario) },
                    enabled = baseUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "语音模拟：${scenario.title}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionPanel(
    state: SessionBus.State,
    manualText: String,
    onManualTextChange: (String) -> Unit,
    onSendText: () -> Unit,
    onKey: (String) -> Unit,
    onStop: () -> Unit,
    onMarkHuman: () -> Unit,
    onBackToSetup: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        state.done -> "已完成"
                        state.isMock && state.mockVoice -> "语音模拟进行中"
                        state.isMock -> "模拟通话进行中"
                        else -> "通话进行中"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (state.isMock && state.mockScenario.isNotBlank()) {
                    Text(
                        text = if (state.mockVoice) {
                            "场景（语音模拟）：${state.mockScenario}"
                        } else {
                            "场景：${state.mockScenario}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = state.status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.callId != null) {
                Text(
                    text = "会话 ${state.callId.take(8)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (state.actionHint.isNotBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "建议操作",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = state.actionHint,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        if (state.goalStatus.isNotBlank()) {
            InfoCard(title = "目标状态", body = state.goalStatus)
        }
        if (state.progress.isNotBlank()) {
            InfoCard(title = "进度", body = state.progress)
        }
        if (state.result.isNotBlank()) {
            InfoCard(title = "获取到的结果", body = state.result)
        }
        if (state.latency.isNotBlank()) {
            InfoCard(title = "语音模拟耗时（最近一次）", body = state.latency)
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = when {
                        state.mockVoice -> "语音模拟记录（TTS + 语音识别）"
                        state.isMock -> "模拟播报记录"
                        else -> "识别到的播报"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = state.transcript.ifBlank {
                        when {
                            state.mockVoice -> "（还没有语音模拟记录）"
                            state.isMock -> "（还没有模拟播报）"
                            else -> "（还没有识别到内容）"
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (state.running && state.isMock) {
            Text(
                text = if (state.mockVoice) {
                    "模拟按键（语音模拟中，按提示点按键）"
                } else {
                    "模拟按键（等同于在真实通话界面按键）"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MockKeypad(onKey = onKey)
        }

        if (state.running && !state.isMock) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = manualText,
                    onValueChange = onManualTextChange,
                    modifier = Modifier.weight(1f),
                    label = { Text("手动输入 IVR 播报") },
                    placeholder = { Text("识别不准时在这里输入") },
                    minLines = 1,
                    maxLines = 3,
                )
                Button(
                    onClick = onSendText,
                    enabled = manualText.isNotBlank(),
                    modifier = Modifier.height(56.dp),
                ) {
                    Text("发送")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.running) {
                if (!state.isMock) {
                    OutlinedButton(
                        onClick = onMarkHuman,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("已接通人工")
                    }
                }
                Button(
                    onClick = onStop,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(if (state.isMock) "停止模拟" else "停止监听")
                }
            } else {
                Button(
                    onClick = onBackToSetup,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("开始新的通话")
                }
            }
        }

        Text(
            text = when {
                state.mockVoice ->
                    "提示：语音模拟用系统 TTS 念出播报，再由麦克风 + 系统语音识别回听；请调大媒体音量、保持环境安静。识别失败会改用播报原文继续。"
                state.isMock ->
                    "提示：模拟通话不拨号，也不会用麦克风；按上方提示点按键。模拟真人会自动发送 human 事件。"
                else ->
                    "提示：请保持免提开启。真人说话后点「已接通人工」，决策端会结束转人工目标。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MockKeypad(onKey: (String) -> Unit) {
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf("*", "0", "#"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { key ->
                    OutlinedButton(
                        onClick = { onKey(key) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(
                            text = key,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoCard(title: String, body: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private fun requiredPermissions(): Array<String> = buildList {
    add(Manifest.permission.CALL_PHONE)
    add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
}.toTypedArray()

private fun hasCallPermissions(context: Context): Boolean =
    requiredPermissions().all { permission ->
        ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

private fun voiceMockPermissions(): Array<String> = buildList {
    add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
}.toTypedArray()

private fun hasAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

private fun splitGoals(text: String): List<String> =
    text.lines().map { it.trim() }.filter { it.isNotEmpty() }

private fun beginCall(context: Context, phone: String, goalsText: String, baseUrl: String) {
    val goals = splitGoals(goalsText)
    if (phone.isBlank() || goals.isEmpty() || baseUrl.isBlank()) return
    val intent = Intent(context, CallSessionService::class.java).apply {
        action = CallSessionService.ACTION_START
        putExtra(CallSessionService.EXTRA_BASE_URL, baseUrl.trim())
        putStringArrayListExtra(CallSessionService.EXTRA_GOALS, ArrayList(goals))
    }
    ContextCompat.startForegroundService(context, intent)
    runCatching { CallController.placeCall(context, phone) }
        .onFailure { error ->
            val message = "拨号失败：${error.message}"
            SessionBus.update {
                it.copy(running = false, status = message, lastError = message)
            }
            context.startService(
                Intent(context, CallSessionService::class.java)
                    .setAction(CallSessionService.ACTION_STOP)
            )
        }
}

private fun sendManualText(context: Context, text: String) {
    val intent = Intent(context, CallSessionService::class.java).apply {
        action = CallSessionService.ACTION_TEXT
        putExtra(CallSessionService.EXTRA_TEXT, text)
    }
    runCatching { context.startService(intent) }
}

private fun stopSession(context: Context) {
    runCatching {
        context.startService(
            Intent(context, CallSessionService::class.java)
                .setAction(CallSessionService.ACTION_STOP)
        )
    }
}

private fun markHuman(context: Context) {
    runCatching {
        context.startService(
            Intent(context, CallSessionService::class.java)
                .setAction(CallSessionService.ACTION_HUMAN)
        )
    }
}
