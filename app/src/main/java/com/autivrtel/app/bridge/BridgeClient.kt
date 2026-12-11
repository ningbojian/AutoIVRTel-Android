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
