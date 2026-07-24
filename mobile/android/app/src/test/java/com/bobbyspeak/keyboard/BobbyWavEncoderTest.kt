package com.bobbyspeak.keyboard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class BobbyWavEncoderTest {

    /**
     * Every field of the 44-byte header, not just the tags.
     *
     * Whisper rejects a malformed header outright, and a wrong sample rate or
     * byte order is the kind of bug that reads as "transcription is bad"
     * rather than "the file is broken" — so each field is pinned.
     */
    @Test
    fun `header describes 16kHz mono 16-bit PCM in little endian`() {
        val pcm = byteArrayOf(1, 2, 3, 4)

        val wav = BobbyWavEncoder.encode(
            pcmBytes = pcm,
            sampleRate = 16_000,
            channels = 1,
            bitsPerSample = 16
        )

        assertEquals(48, wav.size)
        assertEquals("RIFF", wav.ascii(0, 4))
        // RIFF chunk size counts everything after this field: data + 36.
        assertEquals(pcm.size + 36, wav.int32(4))
        assertEquals("WAVE", wav.ascii(8, 12))

        assertEquals("fmt ", wav.ascii(12, 16))
        assertEquals(16, wav.int32(16))          // PCM fmt chunk length
        assertEquals(1, wav.int16(20))           // format tag: 1 = uncompressed
        assertEquals(1, wav.int16(22))           // channels
        assertEquals(16_000, wav.int32(24))      // sample rate
        assertEquals(32_000, wav.int32(28))      // byte rate = rate * blockAlign
        assertEquals(2, wav.int16(32))           // block align = channels * bits/8
        assertEquals(16, wav.int16(34))          // bits per sample

        assertEquals("data", wav.ascii(36, 40))
        assertEquals(pcm.size, wav.int32(40))
        assertArrayEquals(pcm, wav.copyOfRange(44, wav.size))
    }

    @Test
    fun `byte rate and block align follow channels and bit depth`() {
        val wav = BobbyWavEncoder.encode(
            pcmBytes = ByteArray(8),
            sampleRate = 44_100,
            channels = 2,
            bitsPerSample = 16
        )

        assertEquals(2, wav.int16(22))
        assertEquals(44_100, wav.int32(24))
        assertEquals(176_400, wav.int32(28))     // 44100 * 4
        assertEquals(4, wav.int16(32))
    }

    @Test
    fun `an empty take still produces a well-formed header`() {
        val wav = BobbyWavEncoder.encode(
            pcmBytes = ByteArray(0),
            sampleRate = 16_000,
            channels = 1,
            bitsPerSample = 16
        )

        assertEquals(44, wav.size)
        assertEquals(36, wav.int32(4))
        assertEquals(0, wav.int32(40))
    }

    @Test
    fun `a long take reports its size without overflowing`() {
        // Two minutes of 16 kHz mono 16-bit audio — the capture cap.
        val pcm = ByteArray(16_000 * 2 * 120)

        val wav = BobbyWavEncoder.encode(pcm, 16_000, 1, 16)

        assertEquals(pcm.size, wav.int32(40))
        assertEquals(pcm.size + 36, wav.int32(4))
    }

    private fun ByteArray.ascii(from: Int, to: Int): String =
        copyOfRange(from, to).toString(Charsets.US_ASCII)

    private fun ByteArray.int32(offset: Int): Int =
        (this[offset].toInt() and 0xff) or
            ((this[offset + 1].toInt() and 0xff) shl 8) or
            ((this[offset + 2].toInt() and 0xff) shl 16) or
            ((this[offset + 3].toInt() and 0xff) shl 24)

    private fun ByteArray.int16(offset: Int): Int =
        (this[offset].toInt() and 0xff) or
            ((this[offset + 1].toInt() and 0xff) shl 8)
}
