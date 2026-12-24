package com.audiosync.app.audio

import kotlin.math.log10
import kotlin.math.sqrt

enum class CaptureSignalState {
    ACTIVE,
    IDLE_PAUSED,
    BLOCKED_OR_MUTED
}

data class CaptureSignalSnapshot(
    val state: CaptureSignalState,
    val rmsDbfs: Double,
    val silenceDurationMs: Long
)

/**
 * Monitors captured PCM frames alongside AudioManager.isMusicActive to distinguish
 * active audio transmission, paused/idle playback, and capture-blocked or muted apps.
 */
class CaptureSignalMonitor(
    private val silenceWindowMs: Long = DEFAULT_SILENCE_WINDOW_MS,
    private val activeThresholdDbfs: Double = DEFAULT_ACTIVE_THRESHOLD_DBFS
) {
    private var accumulatedSilenceMs: Long = 0L
    private var currentState: CaptureSignalState = CaptureSignalState.IDLE_PAUSED

    fun reset() {
        accumulatedSilenceMs = 0L
        currentState = CaptureSignalState.IDLE_PAUSED
    }

    fun analyzePcm16(
        pcmBytes: ByteArray,
        frameDurationMs: Long,
        isMusicActive: Boolean
    ): CaptureSignalSnapshot {
        val rmsDbfs = computePcm16RmsDbfs(pcmBytes)
        val isSilent = rmsDbfs < activeThresholdDbfs

        if (!isSilent) {
            accumulatedSilenceMs = 0L
            currentState = CaptureSignalState.ACTIVE
        } else {
            accumulatedSilenceMs += frameDurationMs.coerceAtLeast(0L)
            if (accumulatedSilenceMs >= silenceWindowMs) {
                currentState = if (isMusicActive) {
                    CaptureSignalState.BLOCKED_OR_MUTED
                } else {
                    CaptureSignalState.IDLE_PAUSED
                }
            }
        }

        return CaptureSignalSnapshot(
            state = currentState,
            rmsDbfs = rmsDbfs,
            silenceDurationMs = accumulatedSilenceMs
        )
    }

    companion object {
        const val DEFAULT_SILENCE_WINDOW_MS = 2_500L
        const val DEFAULT_ACTIVE_THRESHOLD_DBFS = -60.0
        const val MIN_DBFS = -120.0

        fun computePcm16RmsDbfs(pcmBytes: ByteArray): Double {
            val sampleCount = pcmBytes.size / 2
            if (sampleCount == 0) return MIN_DBFS
            var sumSquares = 0.0
            var i = 0
            while (i + 1 < pcmBytes.size) {
                val low = pcmBytes[i].toInt() and 0xFF
                val high = pcmBytes[i + 1].toInt()
                val sample = ((high shl 8) or low).toShort().toDouble() / 32768.0
                sumSquares += sample * sample
                i += 2
            }
            val rms = sqrt(sumSquares / sampleCount)
            if (rms <= 1e-6) return MIN_DBFS
            return (20.0 * log10(rms)).coerceAtLeast(MIN_DBFS)
        }
    }
}
