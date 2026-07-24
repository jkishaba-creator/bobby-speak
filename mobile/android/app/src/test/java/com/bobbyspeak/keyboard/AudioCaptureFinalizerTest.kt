package com.bobbyspeak.keyboard

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AudioCaptureFinalizerTest {

    @Test
    fun `stops before joining so a blocked read can return`() = runBlocking {
        val events = mutableListOf<String>()
        val captureJob = launch { events += "capture loop exits" }

        finalizeAudioCapture(
            captureJob = captureJob,
            stopRecording = { events += "stop" },
            drainRemaining = { events += "drain" },
            release = { events += "release" },
            copyPcm = {
                events += "copy"
                ByteArray(0)
            }
        )

        assertEquals(
            listOf("stop", "capture loop exits", "drain", "release", "copy"),
            events
        )
    }

    /**
     * The regression this ordering exists for: a capture loop stuck inside a
     * blocking read only comes back once the recorder is stopped. Joining
     * first would leave the keyboard in "Writing..." forever.
     */
    @Test
    fun `a capture loop that only ends when stopped still finalizes`() = runBlocking {
        val stopped = CountDownLatch(1)
        val captureJob = launch(Dispatchers.IO) {
            // Stands in for AudioRecord.read blocking until stop() is called.
            assertTrue(stopped.await(5, TimeUnit.SECONDS))
        }

        val pcm = finalizeAudioCapture(
            captureJob = captureJob,
            stopRecording = { stopped.countDown() },
            drainRemaining = {},
            release = {},
            copyPcm = { byteArrayOf(7, 7) }
        )

        assertEquals(listOf<Byte>(7, 7), pcm.toList())
    }

    /** A wedged loop must not stall the pipeline: the join is time-bounded. */
    @Test
    fun `a capture loop that never ends is abandoned rather than hanging`() = runBlocking {
        val neverEnds = launch(Dispatchers.IO) {
            CountDownLatch(1).await(30, TimeUnit.SECONDS)
        }

        val released = mutableListOf<String>()
        val pcm = finalizeAudioCapture(
            captureJob = neverEnds,
            stopRecording = {},
            drainRemaining = { released += "drain" },
            release = { released += "release" },
            copyPcm = { byteArrayOf(1) }
        )

        assertEquals(listOf("drain", "release"), released)
        assertEquals(listOf<Byte>(1), pcm.toList())
        neverEnds.cancel()
    }

    /** The recorder must be released even when a step throws. */
    @Test
    fun `recorder is released when draining fails`() = runBlocking {
        var released = false
        val thrown = runCatching {
            finalizeAudioCapture(
                captureJob = null,
                stopRecording = {},
                drainRemaining = { throw IllegalStateException("recorder died") },
                release = { released = true },
                copyPcm = { ByteArray(0) }
            )
        }

        assertTrue(released)
        assertTrue(thrown.isFailure)
    }

    @Test
    fun `drained bytes are appended after the audio captured while recording`() = runBlocking {
        val buffer = ByteArrayOutputStream()
        buffer.write(byteArrayOf(1, 2))

        finalizeAudioCapture(
            captureJob = null,
            stopRecording = {},
            drainRemaining = { buffer.write(byteArrayOf(3, 4)) },
            release = {},
            copyPcm = { buffer.toByteArray() }
        )

        // Tail order matters — the drained remainder is the end of the take,
        // and prepending it would scramble the audio.
        assertEquals(listOf<Byte>(1, 2, 3, 4), buffer.toByteArray().toList())
    }

    @Test
    fun `main-thread work in the capture loop does not deadlock the join`() = runBlocking {
        // The real loop reports a mic failure via withContext(Main) after it
        // exits; this guards the pattern against a self-join deadlock.
        val captureJob = launch(Dispatchers.IO) {
            withContext(Dispatchers.Default) { /* report outcome */ }
        }

        val pcm = finalizeAudioCapture(
            captureJob = captureJob,
            stopRecording = {},
            drainRemaining = {},
            release = {},
            copyPcm = { byteArrayOf(9) }
        )

        assertEquals(listOf<Byte>(9), pcm.toList())
    }
}
