package com.autivrtel.app.bridge

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class BridgeAction(
    val type: String,
    val value: String,
    val reason: String,
)

data class BridgeGoal(
    val description: String,
    val kind: String,
    val status: String,
    val result: String?,
)

data class BridgeProgress(
    val summary: String,
    val goal: String,
    val activeGoal: String,
    val goalReached: Boolean,
    val result: String?,
    val goals: List<BridgeGoal>,
)

data class BridgeResponse(
    val done: Boolean,
    val action: BridgeAction?,
    val progress: BridgeProgress?,
    val summaryText: String?,
)

data class IntakeOption(
    val value: String,
    val label: String,
)

data class IntakeReply(
    val intakeId: String,
    val reply: String,
    val options: List<IntakeOption>,
    val intents: List<String>,
    val goals: List<String>,
    val filledSlots: Map<String, String>,
    val missingSlots: List<String>,
    val ready: Boolean,
    val risk: String,
    val requiresConfirmation: Boolean,
    val expectedFields: List<String>,
    val summary: String,
)

class BridgeClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun createCall(baseUrl: String, goals: List<String>): String =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("goals", JSONArray(goals))
            val body = post("${baseUrl.trimEnd('/')}/calls", payload.toString())
            JSONObject(body)
                .stringOrNull("call_id")
                ?: throw IOException("bridge did not return call_id")
        }

    suspend fun intake(
        baseUrl: String,
        text: String,
        intakeId: String? = null,
    ): IntakeReply =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("text", text)
            if (!intakeId.isNullOrBlank()) payload.put("intake_id", intakeId)
            val body = post("${baseUrl.trimEnd('/')}/intake", payload.toString())
            parseIntake(JSONObject(body))
        }

    suspend fun pushPrompt(baseUrl: String, callId: String, text: String): BridgeResponse =
        pushEvent(baseUrl, callId, "prompt", text)

    suspend fun pushHuman(baseUrl: String, callId: String): BridgeResponse =
        pushEvent(baseUrl, callId, "human", "用户确认已接通人工")

    suspend fun pushEvent(
        baseUrl: String,
        callId: String,
        type: String,
        text: String = "",
    ): BridgeResponse =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("type", type)
                .put("text", text)
            parse(post("${baseUrl.trimEnd('/')}/calls/$callId/events", payload.toString()))
        }

    private fun post(url: String, body: String): String {
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}: ${text.take(200)}")
            }
            return text
        }
    }

    private fun parseIntake(root: JSONObject): IntakeReply {
        val options = root.optJSONArray("options")?.let { array ->
            (0 until array.length()).map { index ->
                val option = array.getJSONObject(index)
                IntakeOption(
                    value = option.optString("value"),
                    label = option.optString("label"),
                )
            }
        }.orEmpty()
        fun stringList(key: String): List<String> {
            val array = root.optJSONArray(key) ?: return emptyList()
            return (0 until array.length()).map { array.optString(it) }
        }
        val filledSlots = mutableMapOf<String, String>()
        root.optJSONObject("filled_slots")?.let { slots ->
            slots.keys().forEach { key -> filledSlots[key] = slots.optString(key) }
        }
        return IntakeReply(
            intakeId = root.optString("intake_id"),
            reply = root.optString("reply"),
            options = options,
            intents = stringList("intents"),
            goals = stringList("goals"),
            filledSlots = filledSlots,
            missingSlots = stringList("missing_slots"),
            ready = root.optBoolean("ready"),
            risk = root.optString("risk", "low"),
            requiresConfirmation = root.optBoolean("requires_confirmation"),
            expectedFields = stringList("expected_fields"),
            summary = root.optString("summary"),
        )
    }

    private fun parse(body: String): BridgeResponse {
        val root = JSONObject(body)
        val action = root.optJSONObject("action")?.let {
            BridgeAction(
                type = it.optString("type"),
                value = it.optString("value"),
                reason = it.optString("reason"),
            )
        }
        val progress = root.optJSONObject("progress")?.let {
            val goals = it.optJSONArray("goals")?.let { array ->
                (0 until array.length()).map { index ->
                    val goal = array.getJSONObject(index)
                    BridgeGoal(
                        description = goal.optString("description"),
                        kind = goal.optString("kind"),
                        status = goal.optString("status"),
                        result = goal.stringOrNull("result"),
                    )
                }
            }.orEmpty()
            BridgeProgress(
                summary = it.optString("summary"),
                goal = it.optString("goal"),
                activeGoal = it.optString("active_goal"),
                goalReached = it.optBoolean("goal_reached"),
                result = it.stringOrNull("result"),
                goals = goals,
            )
        }
        val summary = root.optJSONObject("summary")?.stringOrNull("summary")
        return BridgeResponse(
            done = root.optBoolean("done"),
            action = action,
            progress = progress,
            summaryText = summary,
        )
    }

    private fun JSONObject.stringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
