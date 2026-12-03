package com.crowleysimon.clock.service

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Minimal looping ringer: the platform default alarm sound plus a repeating
 * vibration. The full ringing polish (per-alarm sound choices, fade-in, DND
 * interplay) lands in Wave 3.
 */
class AndroidRinger(context: Context) : Ringer {
    private val appContext = context.applicationContext
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null

    override fun start() {
        stop() // idempotent: a double start must never leak a looping tone
        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val tone = alarmUri?.let { uri ->
            RingtoneManager.getRingtone(appContext, uri)?.apply {
                isLooping = true
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                play()
            }
        }
        ringtone = tone
        val manager = appContext.getSystemService(VibratorManager::class.java)
        val deviceVibrator = manager?.defaultVibrator?.takeIf { it.hasVibrator() }
        deviceVibrator?.vibrate(
            VibrationEffect.createWaveform(VIBRATION_PATTERN, 0),
        )
        vibrator = deviceVibrator
    }

    override fun stop() {
        runCatching { ringtone?.stop() }
        ringtone = null
        vibrator?.cancel()
        vibrator = null
    }

    private companion object {
        /** 0 ms gap, vibrate 400 ms, pause 400 ms, repeat from the start. */
        val VIBRATION_PATTERN = longArrayOf(0, 400, 400)
    }
}
