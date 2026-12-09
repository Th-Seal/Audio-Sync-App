package com.audiosync.app.audio

import kotlin.math.abs

sealed interface DriftAction {
    data object NoChange : DriftAction
    data class AdjustRate(val playbackRate: Float) : DriftAction
    data class HardSeek(val targetPosMs: Long, val microFadeMs: Long = 10L) : DriftAction
}

/**
 * Capa 3: Máquina determinista de convergencia de deriva temporal y retoques en vivo.
 * - |error| <= 3 ms: zona muerta
 * - 3 ms < |error| <= 20 ms: micro-ajuste de velocidad (0.985x o 1.015x) sin chasquidos
 * - |error| > 20 ms: reposicionamiento directo con micro-fade de 10 ms
 */
class DriftCorrectionController(
    private val deadbandMs: Long = 3L,
    private val smoothThresholdMs: Long = 20L,
    private val slowRate: Float = 0.985f,
    private val fastRate: Float = 1.015f,
    private val startupGraceMs: Long = 800L,
    private val hardSeekConfirmations: Int = 2
) {
    private var consecutiveHardDriftCount: Int = 0

    fun resetSession() {
        consecutiveHardDriftCount = 0
    }

    /**
     * Evalúa deriva con ventana de estabilización inicial, confirmación sostenida
     * antes de emitir HardSeek y protección para que el Host maestro no se auto-corte.
     */
    fun evaluateSessionDrift(
        expectedPosMs: Long,
        actualPosMs: Long,
        currentRate: Float = 1.0f,
        elapsedSincePlayMs: Long,
        allowHardSeek: Boolean = true
    ): DriftAction {
        if (elapsedSincePlayMs < startupGraceMs) {
            consecutiveHardDriftCount = 0
            return DriftAction.NoChange
        }
        return when (val raw = evaluateDrift(expectedPosMs, actualPosMs, currentRate)) {
            is DriftAction.HardSeek -> {
                val targetRate = if (expectedPosMs >= actualPosMs) fastRate else slowRate
                if (!allowHardSeek) {
                    consecutiveHardDriftCount = 0
                    if (abs(currentRate - targetRate) > 0.0005f) {
                        DriftAction.AdjustRate(targetRate)
                    } else {
                        DriftAction.NoChange
                    }
                } else {
                    consecutiveHardDriftCount++
                    if (consecutiveHardDriftCount >= hardSeekConfirmations) {
                        consecutiveHardDriftCount = 0
                        raw
                    } else if (abs(currentRate - targetRate) > 0.0005f) {
                        DriftAction.AdjustRate(targetRate)
                    } else {
                        DriftAction.NoChange
                    }
                }
            }
            else -> {
                consecutiveHardDriftCount = 0
                raw
            }
        }
    }

    fun evaluateDrift(
        expectedPosMs: Long,
        actualPosMs: Long,
        currentRate: Float = 1.0f
    ): DriftAction {
        val errorMs = expectedPosMs - actualPosMs
        val absError = abs(errorMs)
        return when {
            absError <= deadbandMs -> {
                if (abs(currentRate - 1.0f) > 0.0005f) {
                    DriftAction.AdjustRate(1.0f)
                } else {
                    DriftAction.NoChange
                }
            }
            absError <= smoothThresholdMs -> {
                val targetRate = if (errorMs > 0) fastRate else slowRate
                if (abs(currentRate - targetRate) > 0.0005f) {
                    DriftAction.AdjustRate(targetRate)
                } else {
                    DriftAction.NoChange
                }
            }
            else -> DriftAction.HardSeek(targetPosMs = expectedPosMs.coerceAtLeast(0L), microFadeMs = 10L)
        }
    }

    /**
     * Evalúa qué estrategia usar cuando cambia el offset manual en vivo durante reproducción.
     * Un offset más positivo significa retrasar este dispositivo (posicionar ligeramente atrás);
     * un offset más negativo significa adelantarlo.
     */
    fun evaluateLiveOffsetDelta(
        deltaOffsetMs: Int,
        currentPosMs: Long
    ): DriftAction {
        val absDelta = abs(deltaOffsetMs)
        if (absDelta == 0) return DriftAction.NoChange
        return if (absDelta <= smoothThresholdMs.toInt()) {
            val rate = if (deltaOffsetMs > 0) slowRate else fastRate
            DriftAction.AdjustRate(rate)
        } else {
            val targetPos = (currentPosMs - deltaOffsetMs).coerceAtLeast(0L)
            DriftAction.HardSeek(targetPosMs = targetPos, microFadeMs = 10L)
        }
    }
}
