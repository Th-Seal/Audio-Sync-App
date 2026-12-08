package com.audiosync.app.clock

import com.audiosync.app.protocol.ProtocolMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

data class ClockSample(
    val rttMs: Double,
    val offsetMs: Double
)

data class ClockSyncStatus(
    val isSynchronized: Boolean = false,
    val clockOffsetMs: Double = 0.0,
    val minRttMs: Double = 0.0,
    val sampleCount: Int = 0
)

/**
 * Capa 1: Sincronización de reloj Host-Cliente estilo NTP sobre WebSocket.
 * Filtra picos de latencia Wi-Fi conservando el cuartil de menor RTT y suavizando exponencialmente.
 */
class SessionClockEngine(
    private val localClockMs: () -> Double = { System.nanoTime() / 1_000_000.0 },
    private val maxWindowSize: Int = 24
) {
    private val window = ArrayDeque<ClockSample>(maxWindowSize)
    private var seqCounter = 0L
    private var syncJob: Job? = null

    private val _status = MutableStateFlow(ClockSyncStatus())
    val status: StateFlow<ClockSyncStatus> = _status.asStateFlow()

    val clockOffsetMs: Double
        get() = _status.value.clockOffsetMs

    val isSynchronized: Boolean
        get() = _status.value.isSynchronized

    fun localNowMs(): Double = localClockMs()

    fun hostNowMs(): Long = (localClockMs() + _status.value.clockOffsetMs).roundToLong()

    fun toLocalTimeMs(targetHostTimeMs: Long): Long =
        (targetHostTimeMs.toDouble() - _status.value.clockOffsetMs).roundToLong()

    fun nextPing(): ProtocolMessage.ClockPing {
        seqCounter += 1
        return ProtocolMessage.ClockPing(seq = seqCounter, t1ClientMs = localClockMs())
    }

    @Synchronized
    fun onPongReceived(pong: ProtocolMessage.ClockPong, t4ClientMs: Double = localClockMs()): ClockSyncStatus {
        val rtt = max(0.0, (t4ClientMs - pong.t1ClientMs) - (pong.t3HostMs - pong.t2HostMs))
        val rawOffset = ((pong.t2HostMs - pong.t1ClientMs) + (pong.t3HostMs - t4ClientMs)) / 2.0

        val current = _status.value
        // If already synced, reject anomalous Wi-Fi RTT spikes (> 2.5x recent min RTT and > +12ms)
        if (current.isSynchronized && window.size >= 4) {
            val spikeCeiling = max(current.minRttMs * 2.5, current.minRttMs + 12.0)
            if (rtt > spikeCeiling) {
                return current
            }
        }

        if (window.size >= maxWindowSize) {
            window.removeFirst()
        }
        window.addLast(ClockSample(rttMs = rtt, offsetMs = rawOffset))

        val sortedByRtt = window.sortedBy { it.rttMs }
        val quartileCount = max(1, ceil(sortedByRtt.size * 0.25).toInt())
        val bestSlice = sortedByRtt.take(quartileCount)
        val medianBestOffset = bestSlice.map { it.offsetMs }.sorted().let { list ->
            val mid = list.size / 2
            if (list.size % 2 == 1) list[mid] else (list[mid - 1] + list[mid]) / 2.0
        }
        val minRtt = sortedByRtt.first().rttMs

        val smoothedOffset = if (!current.isSynchronized) {
            medianBestOffset
        } else {
            current.clockOffsetMs * 0.80 + medianBestOffset * 0.20
        }

        val updated = ClockSyncStatus(
            isSynchronized = true,
            clockOffsetMs = smoothedOffset,
            minRttMs = minRtt,
            sampleCount = window.size
        )
        _status.value = updated
        return updated
    }

    fun startPeriodicSync(
        scope: CoroutineScope,
        initialBurstCount: Int = 12,
        burstIntervalMs: Long = 60L,
        periodicIntervalMs: Long = 2_000L,
        sendPing: suspend (ProtocolMessage.ClockPing) -> Unit
    ) {
        stop()
        syncJob = scope.launch {
            repeat(initialBurstCount) {
                if (!isActive) return@launch
                runCatching { sendPing(nextPing()) }
                delay(burstIntervalMs)
            }
            while (isActive) {
                delay(periodicIntervalMs)
                runCatching { sendPing(nextPing()) }
            }
        }
    }

    @Synchronized
    fun reset() {
        stop()
        window.clear()
        seqCounter = 0L
        _status.value = ClockSyncStatus()
    }

    fun stop() {
        syncJob?.cancel()
        syncJob = null
    }
}
