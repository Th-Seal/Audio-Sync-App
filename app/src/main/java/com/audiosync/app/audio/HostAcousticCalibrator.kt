package com.audiosync.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.audiosync.app.clock.SessionClockEngine
import com.audiosync.app.protocol.CalibrationMode
import com.audiosync.app.protocol.CalibrationSlot
import com.audiosync.app.protocol.DeviceCalibrationOutcome
import com.audiosync.app.protocol.PeerState
import com.audiosync.app.protocol.ProtocolMessage
import com.audiosync.app.server.HostSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

class HostAcousticCalibrator(
    private val sessionManager: HostSessionManager,
    private val clockEngine: SessionClockEngine,
    private val playbackEngine: SyncPlaybackEngine,
    private val analyzer: AcousticChirpAnalyzer = AcousticChirpAnalyzer()
) {

    @SuppressLint("MissingPermission")
    suspend fun runCalibrationRound(peers: List<PeerState>): Result<List<DeviceCalibrationOutcome>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val targetPeers = peers.filter { !it.isHost }
                require(targetPeers.isNotEmpty()) {
                    "Conecta al menos un dispositivo cliente antes de auto-sincronizar."
                }

                // Pause active music cleanly while calibrating
                playbackEngine.pause()
                val activeTrack = sessionManager.currentTrack.value
                if (activeTrack != null) {
                    sessionManager.broadcast(
                        ProtocolMessage.PauseCommand(activeTrack.trackId, playbackEngine.positionMs.value)
                    )
                }

                val sampleRate = ChirpSignalGenerator.SAMPLE_RATE_HZ
                val slotSpacingMs = 550
                val leadInMs = 500L
                val recordStartHostMs = clockEngine.hostNowMs()
                val firstSlotHostMs = recordStartHostMs + leadInMs

                val slots = buildList {
                    add(
                        CalibrationSlot(
                            deviceId = HostSessionManager.HOST_DEVICE_ID,
                            displayName = "Host",
                            scheduledHostTimeMs = firstSlotHostMs,
                            slotIndex = 0
                        )
                    )
                    targetPeers.forEachIndexed { idx, peer ->
                        add(
                            CalibrationSlot(
                                deviceId = peer.deviceId,
                                displayName = peer.displayName,
                                scheduledHostTimeMs = firstSlotHostMs + (idx + 1) * slotSpacingMs.toLong(),
                                slotIndex = idx + 1
                            )
                        )
                    }
                }

                val sessionId = UUID.randomUUID().toString()
                val plan = ProtocolMessage.CalibrationPlan(
                    sessionId = sessionId,
                    slots = slots,
                    chirpDurationMs = ChirpSignalGenerator.CHIRP_DURATION_MS,
                    slotSpacingMs = slotSpacingMs,
                    calibrationMode = CalibrationMode.HOST_LISTENS,
                    listenerDeviceId = HostSessionManager.HOST_DEVICE_ID
                )

                val totalDurationMs = leadInMs + (slots.size * slotSpacingMs) + 450L
                val totalSamples = ((totalDurationMs * sampleRate) / 1000L).toInt()
                val recording = FloatArray(totalSamples)

                val recorder = createRecorder(sampleRate)
                    ?: error("No se pudo abrir el micrófono del Host para calibración.")

                try {
                    recorder.startRecording()
                    val actualRecStartHostMs = clockEngine.hostNowMs()

                    // Broadcast plan to all clients and schedule Host's own chirp
                    sessionManager.broadcast(plan)
                    playbackEngine.playChirpAt(firstSlotHostMs)

                    val chunk = ShortArray(2048)
                    var captured = 0
                    while (captured < totalSamples) {
                        val toRead = minOf(chunk.size, totalSamples - captured)
                        val read = recorder.read(chunk, 0, toRead)
                        if (read <= 0) break
                        for (i in 0 until read) {
                            recording[captured + i] = chunk[i] / 32768f
                        }
                        captured += read
                    }

                    val trimmed = if (captured < recording.size) recording.copyOf(captured) else recording
                    val outcomes = analyzer.analyzeSession(
                        recording = trimmed,
                        plan = plan,
                        recordingStartHostMs = actualRecStartHostMs
                    )

                    for (outcome in outcomes) {
                        val offset = outcome.measuredOffsetMs
                        if (outcome.accepted && offset != null) {
                            sessionManager.updateOffset(
                                deviceId = outcome.deviceId,
                                offsetMs = offset,
                                source = "auto_acoustic",
                                calibrationMode = CalibrationMode.HOST_LISTENS,
                                listenerDeviceId = HostSessionManager.HOST_DEVICE_ID
                            )
                        }
                    }

                    sessionManager.broadcast(
                        ProtocolMessage.CalibrationResult(
                            sessionId = sessionId,
                            outcomes = outcomes,
                            calibrationMode = CalibrationMode.HOST_LISTENS,
                            listenerDeviceId = HostSessionManager.HOST_DEVICE_ID
                        )
                    )
                    outcomes
                } finally {
                    runCatching { recorder.stop() }
                    runCatching { recorder.release() }
                }
            }
        }

    @SuppressLint("MissingPermission")
    private fun createRecorder(sampleRateHz: Int): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(8192)

        val preferredSources = listOf(
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )

        for (source in preferredSources) {
            val rec = runCatching {
                AudioRecord(
                    source,
                    sampleRateHz,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            runCatching { rec?.release() }
        }
        return null
    }
}
