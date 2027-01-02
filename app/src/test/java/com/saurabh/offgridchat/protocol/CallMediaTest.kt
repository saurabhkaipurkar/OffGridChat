package com.saurabh.offgridchat.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin

class CallMediaTest {
    private fun tone(frame: Int, hz: Double, level: Double) = ShortArray(CallMedia.FRAME_SAMPLES) { i ->
        val n = frame * CallMedia.FRAME_SAMPLES + i
        (sin(2 * PI * hz * n / CallMedia.SAMPLE_RATE) * level).toInt().toShort()
    }

    @Test
    fun voiceSurvivesEncodingEvenWhenFramesAreLost() {
        for (hz in listOf(200.0, 440.0, 1000.0)) {
            val encoder = VoiceCodec.Encoder()
            var signal = 0.0
            var noise = 0.0
            for (frame in 0 until 25) {
                val pcm = tone(frame, hz, 8000.0)
                val encoded = encoder.encode(pcm)
                if (frame < 2 || frame % 5 == 0) continue // Warm-up, then every fifth frame is lost.
                val decoded = VoiceCodec.decode(encoded)!!
                for (i in pcm.indices) {
                    signal += pcm[i].toDouble() * pcm[i]
                    noise += (pcm[i] - decoded[i]).toDouble().let { it * it }
                }
            }
            val snr = 10 * log10(signal / noise)
            assertTrue("SNR at $hz Hz was $snr dB", snr > 20)
        }
    }

    @Test
    fun extremesDoNotOverflow() {
        val loud = ShortArray(CallMedia.FRAME_SAMPLES) { if (it / 20 % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        val encoder = VoiceCodec.Encoder()
        repeat(3) { assertEquals(CallMedia.FRAME_SAMPLES, VoiceCodec.decode(encoder.encode(loud))!!.size) }
        assertTrue(VoiceCodec.decode(VoiceCodec.Encoder().encode(ShortArray(CallMedia.FRAME_SAMPLES)))!!.all { it in -16..16 })
    }

    @Test
    fun malformedAudioIsRejected() {
        assertNull(VoiceCodec.decode(ByteArray(5)))
        assertNull(VoiceCodec.decode(ByteArray(VoiceCodec.ENCODED_BYTES).also { it[2] = 120 }))
    }

    @Test
    fun bothDirectionsDecryptAndReplaysAreRejected() {
        val key = CallCipher.newKey()
        val caller = CallCipher(key, isCaller = true)
        val callee = CallCipher(key, isCaller = false)
        val audio = byteArrayOf(1, 2, 3)
        val first = caller.seal(audio)
        val second = caller.seal(audio)
        assertArrayEquals(audio, callee.open(first))
        assertNull(callee.open(first))
        assertNotNull(callee.open(second))
        assertArrayEquals(audio, caller.open(callee.seal(audio)))
        assertNull("Own audio must not be accepted back", caller.open(caller.seal(audio)))
        assertNull(CallCipher(CallCipher.newKey(), isCaller = false).open(caller.seal(audio)))
        assertNull(callee.open(CallMedia.FRAME_PREFIX + "not base64!"))
        // A forged frame must not advance the counter and block the real ones.
        assertNotNull(callee.open(caller.seal(audio)))
    }
}
