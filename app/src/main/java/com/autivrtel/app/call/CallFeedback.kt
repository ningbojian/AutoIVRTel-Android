package com.autivrtel.app.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.autivrtel.app.MainActivity
import com.autivrtel.app.bridge.BridgeResponse
import com.autivrtel.app.session.SessionBus

/**
 * Shared session feedback: applies a bridge response to the UI state and
 * keeps the ongoing/final notifications in sync. Used by both the real
 * foreground service and the mock-call session.
 */
object CallFeedback {
    const val NOTIFICATION_ID = 1001
    private const val CHANNEL_ID = "call_session"
    private const val FINAL_NOTIFICATION_ID = 1002

    fun ensureChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "通话助手",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "显示 AutoIVRTel 的 IVR 导航进度和按键提示"
            setShowBadge(false)
        }
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    /** Apply a bridge response to SessionBus and notifications; returns done. */
    fun apply(
        context: Context,
        response: BridgeResponse,
        idleStatus: String = "监听中…",
    ): Boolean {
        val hint = actionHint(response)
        val progressText = response.progress?.summary.orEmpty()
        val goalStatus = response.progress?.goals
            ?.joinToString("；") { "${it.description}=${statusLabel(it.status)}" }
            .orEmpty()
        val result = response.summaryText ?: response.progress?.result.orEmpty()
        SessionBus.update { state ->
            state.copy(
                progress = progressText.ifBlank { state.progress },
                goalStatus = goalStatus.ifBlank { state.goalStatus },
                actionHint = hint,
                result = result.ifBlank { state.result },
                done = response.done,
                status = if (response.done) "已完成" else idleStatus,
            )
        }
        if (response.done) {
            val finalText = result.ifBlank { progressText }.ifBlank { "通话目标已结束" }
            postFinal(context, finalText)
        } else {
            updateOngoing(
                context,
                hint.ifBlank { progressText }.ifBlank { "正在监听 IVR" },
            )
        }
        return response.done
    }

    fun actionHint(response: BridgeResponse): String {
        val action = response.action ?: return ""
        return when (action.type) {
            "dtmf" -> "请按 ${action.value}"
            "speak" -> "请说：${action.value}"
            "request_human" -> "正在请求转人工"
            "wait" -> "请等待"
            "report" -> if (response.done) "已获取结果" else "已获取当前结果，继续下一项目标"
            "handoff" -> if (action.reason.contains("verification") || action.reason.contains("核验")) {
                "需要身份核验，请立即接管"
            } else {
                "真人已接通，请接管"
            }
            "end_call" -> "通话已结束"
            else -> action.reason.ifBlank { action.type }
        }
    }

    private fun statusLabel(status: String): String = when (status) {
        "reached" -> "已完成"
        "unresolved" -> "未完成"
        "pending" -> "待处理"
        else -> status
    }

    fun updateOngoing(context: Context, text: String) {
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(NOTIFICATION_ID, ongoingNotification(context, text))
        }
    }

    fun ongoingNotification(context: Context, text: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle("AutoIVRTel 通话助手")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openAppIntent(context))
            .addAction(0, "停止监听", stopIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    fun postFinal(context: Context, text: String) {
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle("AutoIVRTel 已完成")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(FINAL_NOTIFICATION_ID, notification)
        }
    }

    private fun openAppIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun stopIntent(context: Context): PendingIntent =
        PendingIntent.getService(
            context,
            1,
            Intent(context, CallSessionService::class.java).setAction(CallSessionService.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
