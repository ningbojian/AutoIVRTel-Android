package com.autivrtel.app.call

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.util.Log

object CallController {
    private const val TAG = "CallController"

    fun placeCall(context: Context, rawNumber: String) {
        val number = rawNumber.trim()
        require(number.isNotEmpty()) { "phone number is empty" }
        val intent = Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun enableSpeaker(context: Context) {
        runCatching {
            val audio = context.getSystemService(AudioManager::class.java)
            audio.isSpeakerphoneOn = true
        }.onFailure {
            Log.w(TAG, "could not enable speakerphone", it)
        }
    }

    fun disableSpeaker(context: Context) {
        runCatching {
            val audio = context.getSystemService(AudioManager::class.java)
            audio.isSpeakerphoneOn = false
        }
    }
}
