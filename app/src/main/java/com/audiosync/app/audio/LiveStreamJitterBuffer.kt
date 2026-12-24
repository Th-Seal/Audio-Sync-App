package com.audiosync.app.audio

import java.util.TreeMap

data class BufferedPcmFrame(
    val seq: Int,
    val targetMasterTimeMs: Long,
    val pcmBytes: ByteArray
)

sealed interface JitterPollResult {
    data class Play(val frame: BufferedPcmFrame, val errorMs: Long) : JitterPollResult
    data class Wait(val waitMs: Long) : JitterPollResult
    data class ConcealSilence(val pcmSilence: ByteArray) : JitterPollResult
    data object Empty : JitterPollResult
}

/**
 * Thread-safe jitter buffer ordered by sequence number that aligns incoming decoded PCM frames
 * against localPlayTimeMs = targetMasterTimeMs - clockOffsetMs + calibratedOffsetMs.
 */
class LiveStreamJitterBuffer(
    private val frameBytes: Int = 960 * 2 * 2,
    private val maxBufferedFrames: Int = 32,
    private val lateDropThresholdMs: Long = 25L
) {
    private val lock = Any()
    private val framesBySeq = TreeMap<Int, BufferedPcmFrame>()
    private var lastPlayedSeq: Int? = null
    private var droppedLateCount: Long = 0L
    private var concealedGapCount: Long = 0L

    val size: Int
        get() = synchronized(lock) { framesBySeq.size }

    val lateDrops: Long
        get() = synchronized(lock) { droppedLateCount }

    val concealedGaps: Long
        get() = synchronized(lock) { concealedGapCount }

    fun clear() = synchronized(lock) {
        framesBySeq.clear()
        lastPlayedSeq = null
        droppedLateCount = 0L
        concealedGapCount = 0L
    }

    fun offer(seq: Int, targetMasterTimeMs: Long, pcmBytes: ByteArray) = synchronized(lock) {
        val last = lastPlayedSeq
        if (last != null && seq <= last) {
            droppedLateCount++
            return@synchronized
        }
        framesBySeq[seq] = BufferedPcmFrame(seq, targetMasterTimeMs, pcmBytes)
        while (framesBySeq.size > maxBufferedFrames) {
            framesBySeq.pollFirstEntry()
            droppedLateCount++
        }
    }

    fun pollForPlayback(
        nowLocalMs: Long,
        clockOffsetMs: Double,
        calibratedOffsetMs: Int
    ): JitterPollResult = synchronized(lock) {
        var droppedLateInPoll = false
        while (framesBySeq.isNotEmpty()) {
            val firstEntry = framesBySeq.firstEntry() ?: return JitterPollResult.Empty
            val frame = firstEntry.value
            val localPlayTimeMs = computeLocalPlayTimeMs(
                targetMasterTimeMs = frame.targetMasterTimeMs,
                clockOffsetMs = clockOffsetMs,
                calibratedOffsetMs = calibratedOffsetMs
            )
            val deltaMs = localPlayTimeMs - nowLocalMs

            if (deltaMs < -lateDropThresholdMs) {
                framesBySeq.pollFirstEntry()
                lastPlayedSeq = frame.seq
                droppedLateCount++
                droppedLateInPoll = true
                continue
            }

            val expectedSeq = lastPlayedSeq?.plus(1)
            if (!droppedLateInPoll && expectedSeq != null && frame.seq > expectedSeq && deltaMs <= 0L) {
                lastPlayedSeq = expectedSeq
                concealedGapCount++
                return JitterPollResult.ConcealSilence(ByteArray(frameBytes))
            }

            if (deltaMs > 4L) {
                return JitterPollResult.Wait(deltaMs)
            }

            framesBySeq.pollFirstEntry()
            lastPlayedSeq = frame.seq
            return JitterPollResult.Play(frame, errorMs = -deltaMs)
        }
        return JitterPollResult.Empty
    }

    companion object {
        fun computeLocalPlayTimeMs(
            targetMasterTimeMs: Long,
            clockOffsetMs: Double,
            calibratedOffsetMs: Int
        ): Long = (targetMasterTimeMs - clockOffsetMs + calibratedOffsetMs).toLong()
    }
}
