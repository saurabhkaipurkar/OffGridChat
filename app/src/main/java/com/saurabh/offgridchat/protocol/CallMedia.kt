package com.saurabh.offgridchat.protocol

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Voice format shared by both phones. Changing any of this breaks calls with older versions. */
object CallMedia {
    /** Marks an audio frame on the Bluetooth link. Versions without calling ignore such frames. */
    const val FRAME_PREFIX = "#A"
    const val SAMPLE_RATE = 16_000
    const val FRAME_MILLIS = 40
    const val FRAME_SAMPLES = SAMPLE_RATE * FRAME_MILLIS / 1000
}

/**
 * IMA ADPCM: 4 bits per sample, so one direction needs about 64 kbit/s before encryption.
 * Every frame carries its own starting state, so a dropped frame does not damage the next one.
 */
object VoiceCodec {
    private val steps = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97,
        107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
        876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428,
        4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350,
        22385, 24623, 27086, 29794, 32767
    )
    private val indexChange = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

    private const val HEADER_BYTES = 3
    const val ENCODED_BYTES = HEADER_BYTES + CallMedia.FRAME_SAMPLES / 2

    private class State(var predicted: Int, var index: Int) {
        /** Applies one 4-bit code exactly as the other phone will. */
        fun apply(code: Int) {
            val step = steps[index]
            var delta = step shr 3
            if (code and 4 != 0) delta += step
            if (code and 2 != 0) delta += step shr 1
            if (code and 1 != 0) delta += step shr 2
            predicted = (if (code and 8 != 0) predicted - delta else predicted + delta).coerceIn(-32768, 32767)
            index = (index + indexChange[code and 7]).coerceIn(0, steps.lastIndex)
        }
    }

    /** One per call and direction: it remembers the step size between frames. */
    class Encoder {
        private var index = 0

        fun encode(pcm: ShortArray): ByteArray {
            require(pcm.size == CallMedia.FRAME_SAMPLES)
            val state = State(pcm[0].toInt(), index)
            val out = ByteArray(ENCODED_BYTES)
            out[0] = (state.predicted shr 8).toByte()
            out[1] = state.predicted.toByte()
            out[2] = state.index.toByte()
            for (i in pcm.indices) {
                val step = steps[state.index]
                var diff = pcm[i] - state.predicted
                var code = 0
                if (diff < 0) { code = 8; diff = -diff }
                if (diff >= step) { code = code or 4; diff -= step }
                if (diff >= step shr 1) { code = code or 2; diff -= step shr 1 }
                if (diff >= step shr 2) code = code or 1
                state.apply(code)
                val at = HEADER_BYTES + i / 2
                out[at] = (out[at].toInt() or (if (i % 2 == 0) code else code shl 4)).toByte()
            }
            index = state.index
            return out
        }
    }

    fun decode(data: ByteArray): ShortArray? {
        if (data.size != ENCODED_BYTES) return null
        val index = data[2].toInt()
        if (index !in 0..steps.lastIndex) return null
        val state = State((data[0].toInt() shl 8) or (data[1].toInt() and 0xFF), index)
        return ShortArray(CallMedia.FRAME_SAMPLES) { i ->
            val packed = data[HEADER_BYTES + i / 2].toInt()
            state.apply(if (i % 2 == 0) packed and 0xF else (packed shr 4) and 0xF)
            state.predicted.toShort()
        }
    }
}

/**
 * AES-GCM for the audio of one call. The caller creates the key and sends it inside the encrypted invitation.
 * Each direction counts its own frames, so a nonce is never reused and old frames can't be replayed.
 */
class CallCipher(key: ByteArray, private val isCaller: Boolean) {
    private val secret = SecretKeySpec(key.also { require(it.size == KEY_BYTES) }, "AES")
    private var sent = 0L
    private var received = 0L

    /** Call from one thread only. */
    fun seal(audio: ByteArray): String {
        val counter = ++sent
        val sealed = cipher(Cipher.ENCRYPT_MODE, isCaller, counter).doFinal(audio)
        return CallMedia.FRAME_PREFIX + Base64.getEncoder().encodeToString(
            ByteBuffer.allocate(Long.SIZE_BYTES + sealed.size).putLong(counter).put(sealed).array()
        )
    }

    /** Call from one thread only. Returns null for anything that is not a new frame from the other phone. */
    fun open(frame: String): ByteArray? = try {
        val data = ByteBuffer.wrap(Base64.getDecoder().decode(frame.removePrefix(CallMedia.FRAME_PREFIX)))
        val counter = data.getLong()
        if (counter <= received) null
        else {
            val sealed = ByteArray(data.remaining()).also { data.get(it) }
            cipher(Cipher.DECRYPT_MODE, !isCaller, counter).doFinal(sealed).also { received = counter }
        }
    } catch (_: Exception) {
        null
    }

    private fun cipher(mode: Int, fromCaller: Boolean, counter: Long): Cipher {
        val nonce = ByteBuffer.allocate(12).putInt(if (fromCaller) 1 else 2).putLong(counter).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, secret, GCMParameterSpec(128, nonce)) }
    }

    companion object {
        const val KEY_BYTES = 32
        fun newKey(): ByteArray = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
    }
}
