package com.saurabh.offgridchat.call

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import com.saurabh.offgridchat.protocol.CallMedia
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Microphone and speaker of one active call. Use a new instance for every call. */
internal class CallAudio(context: Context, private val onRecorded: (ShortArray) -> Unit) {
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val incoming = LinkedBlockingQueue<ShortArray>()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(voiceAttributes()).build()

    @Volatile
    private var running = false

    @Volatile
    var muted = false

    /** Returns false when the microphone or speaker can't be opened. */
    @SuppressLint("MissingPermission") // The call screen gets RECORD_AUDIO before a call starts.
    fun start(): Boolean {
        manager.requestAudioFocus(focus)
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        var record: AudioRecord? = null
        var track: AudioTrack? = null
        val (mic, speaker) = try {
            val frameBytes = CallMedia.FRAME_SAMPLES * 2
            val recordMin = AudioRecord.getMinBufferSize(
                CallMedia.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val trackMin = AudioTrack.getMinBufferSize(
                CallMedia.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, CallMedia.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(recordMin, frameBytes * 2)
            )
            track = AudioTrack.Builder()
                .setAudioAttributes(voiceAttributes())
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(CallMedia.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(trackMin, frameBytes * 2))
                .build()
            check(record.state == AudioRecord.STATE_INITIALIZED && track.state == AudioTrack.STATE_INITIALIZED)
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            track.play()
            Pair(record, track)
        } catch (_: Exception) {
            record?.release()
            track?.release()
            stop()
            return false
        }
        running = true
        thread(name = "call-mic") { recordLoop(mic) }
        thread(name = "call-speaker") { playLoop(speaker) }
        return true
    }

    private fun recordLoop(record: AudioRecord) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val echo = runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        val noise = runCatching { NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        try {
            while (running) {
                val frame = ShortArray(CallMedia.FRAME_SAMPLES)
                var filled = 0
                while (running && filled < frame.size) {
                    val count = record.read(frame, filled, frame.size - filled)
                    if (count <= 0) return
                    filled += count
                }
                if (muted) frame.fill(0) // Silence keeps the link's "still there" signal going.
                if (running) onRecorded(frame)
            }
        } finally {
            echo?.release()
            noise?.release()
            runCatching { record.stop() }
            record.release()
        }
    }

    private fun playLoop(track: AudioTrack) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        var buffering = true
        try {
            while (running) {
                // Collect a little audio first, so uneven Bluetooth delivery doesn't cause gaps.
                if (buffering && incoming.size < START_FRAMES) {
                    Thread.sleep(10)
                    continue
                }
                buffering = false
                val frame = incoming.poll(CallMedia.FRAME_MILLIS.toLong(), TimeUnit.MILLISECONDS)
                if (frame == null) buffering = true
                else if (track.write(frame, 0, frame.size) < 0) return
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    fun play(frame: ShortArray) {
        // After a stall, skip old audio instead of falling further and further behind.
        while (incoming.size >= MAX_FRAMES) incoming.poll()
        incoming.offer(frame)
    }

    fun setSpeaker(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val speaker = manager.availableCommunicationDevices
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (on && speaker != null) manager.setCommunicationDevice(speaker) else manager.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            manager.isSpeakerphoneOn = on
        }
    }

    /** The two threads release the microphone and speaker themselves when they see [running] turn false. */
    fun stop() {
        running = false
        runCatching { setSpeaker(false) }
        manager.mode = AudioManager.MODE_NORMAL
        manager.abandonAudioFocusRequest(focus)
    }

    private fun voiceAttributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    private companion object {
        const val START_FRAMES = 3
        const val MAX_FRAMES = 10
    }
}
