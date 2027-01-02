package com.saurabh.offgridchat.call

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator

/** Ringtone and vibration for an incoming call, and the "ringing" tone heard by the caller. */
internal class CallRinger(private val context: Context) {
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    @Suppress("DEPRECATION") // The replacement needs API 31.
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    fun ring() {
        stop()
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Stay quiet in silent mode and Do Not Disturb; the call is still shown.
        if (notifications.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) return
        if (audio.ringerMode == AudioManager.RINGER_MODE_SILENT) return
        runCatching {
            vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 1000), 0))
        }
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val ringtone = MediaPlayer()
        player = ringtone
        runCatching {
            ringtone.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            ringtone.setDataSource(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
            ringtone.isLooping = true
            ringtone.prepare()
            ringtone.start()
        }
    }

    fun ringbackTone() {
        stop()
        tone = runCatching {
            ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) }
        }.getOrNull()
    }

    fun stop() {
        runCatching { vibrator?.cancel() }
        runCatching { player?.release() }
        player = null
        runCatching { tone?.release() }
        tone = null
    }
}
