package com.bobbyspeak.keyboard

import android.media.AudioRecord
import android.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Maximum PCM bytes held for a single take: 16000 Hz x 2 bytes x 120 s.
 *
 * A keyboard runs in a memory-constrained process, and finalizing a take
 * copies the buffer several times over (WAV encode, Base64, JSON body). An
 * unbounded recording — a mic left open by accident — would OOM-kill the IME,
 * which makes the keyboard vanish mid-use. Cloudflare would reject a payload
 * that size anyway.
 */
internal const val MAX_PCM_BYTES: Int = 16000 * 2 * 120

/** How long to wait for the capture loop to notice the stop before giving up. */
private const val CAPTURE_JOIN_TIMEOUT_MS = 1_000L

/**
 * Finishes a take without losing its tail.
 *
 * Order matters, and it is the opposite of what looks natural:
 *
 * 1. **Stop first.** [AudioRecord.read] blocks until its buffer fills. If the
 *    mic is preempted (an incoming call, the assistant grabbing it) a read
 *    already in flight may never return on its own, and joining the capture
 *    loop ahead of the stop would hang the keyboard in "Writing..." forever.
 *    Stopping makes that read return with whatever it has.
 * 2. **Then join**, bounded by a timeout, so a wedged loop can never stall the
 *    pipeline.
 * 3. **Then drain.** Stopping does not discard what the hardware already
 *    captured. Without this pass the last fraction of a second — usually the
 *    final word — is silently dropped.
 * 4. **Then release.**
 */
internal suspend fun finalizeAudioCapture(
    captureJob: Job?,
    stopRecording: () -> Unit,
    drainRemaining: () -> Unit,
    release: () -> Unit,
    copyPcm: () -> ByteArray
): ByteArray {
    try {
        stopRecording()
        withTimeoutOrNull(CAPTURE_JOIN_TIMEOUT_MS) { captureJob?.join() }
        drainRemaining()
    } finally {
        release()
    }
    return copyPcm()
}

/**
 * Reads whatever the recorder buffered before it was stopped, appending each
 * chunk via [onBytes], until it reports nothing left. Returns the byte count.
 *
 * [remainingCapacity] keeps the drain inside the same ceiling as the capture
 * loop, so a take can never exceed [MAX_PCM_BYTES] on this path either.
 */
internal fun drainAudioRecord(
    recorder: AudioRecord?,
    buffer: ByteArray,
    remainingCapacity: Int,
    onBytes: (ByteArray, Int) -> Unit
): Int {
    if (recorder == null || remainingCapacity <= 0) return 0
    if (recorder.state != AudioRecord.STATE_INITIALIZED) return 0

    var drained = 0
    try {
        while (drained < remainingCapacity) {
            val wanted = minOf(buffer.size, remainingCapacity - drained)
            val read = recorder.read(buffer, 0, wanted)
            if (read <= 0) break
            onBytes(buffer, read)
            drained += read
        }
    } catch (error: Exception) {
        // A recorder that dies while draining just ends the take early; the
        // audio captured up to this point is still good.
        Log.e("BobbySpeak", "Error draining AudioRecord", error)
    }
    return drained
}

internal fun stopAudioRecord(recorder: AudioRecord?, logTag: String) {
    if (recorder == null) return
    try {
        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            recorder.stop()
        }
    } catch (error: Exception) {
        Log.e(logTag, "Error stopping AudioRecord", error)
    }
}

internal fun releaseAudioRecord(recorder: AudioRecord?, logTag: String) {
    if (recorder == null) return
    try {
        recorder.release()
    } catch (error: Exception) {
        Log.e(logTag, "Error releasing AudioRecord", error)
    }
}

internal fun stopAndReleaseAudioRecord(
    recorder: AudioRecord?,
    logTag: String
) {
    stopAudioRecord(recorder, logTag)
    releaseAudioRecord(recorder, logTag)
}
