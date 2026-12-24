package com.audiosync.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import com.audiosync.app.protocol.LiveAudioFrameCodec
import com.audiosync.app.protocol.LiveStreamAudioConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class LiveStreamClientTelemetry(
    val isPlaying: Boolean = false,
    val bufferedFrames: Int = 0,
    val lastDriftErrorMs: Long = 0L,
    val lateDrops: Long = 0L,
    val concealedGaps: Long = 0L
)

class SyncStreamPlaybackEngine(
    private val localClockMs: () -> Long,
    private val clockOffsetMsProvider: () -> Double,
    private val calibratedOffsetMsProvider: () -> Int
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val driftController = DriftCorrectionController()

    private var jitterBuffer: LiveStreamJitterBuffer? = null
    private var decoder: OpusMediaCodecDecoder? = null
    private var audioTrack: AudioTrack? = null
    private var playbackJob: Job? = null

    private val _telemetry = MutableStateFlow(LiveStreamClientTelemetry())
    val telemetry: StateFlow<LiveStreamClientTelemetry> = _telemetry.asStateFlow()

    fun start(config: LiveStreamAudioConfig = LiveStreamAudioConfig()): Result<Unit> = runCatching {
        stop()

        val sampleRate = config.sampleRateHz
        val channelMask = if (config.channels == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        val frameSamplesPerChannel = (sampleRate * config.frameDurationMs) / 1_000
        val frameBytes = frameSamplesPerChannel * config.channels * 2

        val buffer = LiveStreamJitterBuffer(frameBytes = frameBytes)
        val opusDecoder = OpusMediaCodecDecoder(
            sampleRateHz = sampleRate,
            channels = config.channels
        ).apply { start() }

        val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(frameBytes * 4)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        track.play()

        jitterBuffer = buffer
        decoder = opusDecoder
        audioTrack = track
        _telemetry.value = LiveStreamClientTelemetry(isPlaying = true)

        playbackJob = scope.launch {
            while (isActive) {
                when (
                    val poll = buffer.pollForPlayback(
                        nowLocalMs = localClockMs(),
                        clockOffsetMs = clockOffsetMsProvider(),
                        calibratedOffsetMs = calibratedOffsetMsProvider()
                    )
                ) {
                    is JitterPollResult.Play -> {
                        val currentRate = runCatching { track.playbackParams.speed }.getOrDefault(1.0f)
                        val action = driftController.evaluateDrift(
                            expectedPosMs = poll.errorMs,
                            actualPosMs = 0L,
                            currentRate = currentRate
                        )
                        applyPlaybackSpeed(track, action)
                        track.write(poll.frame.pcmBytes, 0, poll.frame.pcmBytes.size, AudioTrack.WRITE_BLOCKING)
                        _telemetry.value = LiveStreamClientTelemetry(
                            isPlaying = true,
                            bufferedFrames = buffer.size,
                            lastDriftErrorMs = poll.errorMs,
                            lateDrops = buffer.lateDrops,
                            concealedGaps = buffer.concealedGaps
                        )
                    }
                    is JitterPollResult.ConcealSilence -> {
                        track.write(poll.pcmSilence, 0, poll.pcmSilence.size, AudioTrack.WRITE_BLOCKING)
                        _telemetry.value = _telemetry.value.copy(
                            bufferedFrames = buffer.size,
                            concealedGaps = buffer.concealedGaps
                        )
                    }
                    is JitterPollResult.Wait -> {
                        delay(poll.waitMs.coerceIn(1L, 15L))
                    }
                    JitterPollResult.Empty -> {
                        delay(5L)
                    }
                }
            }
        }
    }

    fun onBinaryFrameReceived(frameBytes: ByteArray) {
        val decodedFrame = LiveAudioFrameCodec.decode(frameBytes) ?: return
        val opusDecoder = decoder ?: return
        val buffer = jitterBuffer ?: return
        val pcmChunks = runCatching { opusDecoder.decodeOpusPacket(decodedFrame.opusPayload) }
            .getOrDefault(emptyList())
        for (pcm in pcmChunks) {
            buffer.offer(
                seq = decodedFrame.seq,
                targetMasterTimeMs = decodedFrame.targetMasterTimeMs,
                pcmBytes = pcm
            )
        }
    }

    private fun applyPlaybackSpeed(track: AudioTrack, action: DriftAction) {
        val targetSpeed = when (action) {
            is DriftAction.AdjustRate -> action.playbackRate.coerceIn(0.98f, 1.02f)
            DriftAction.NoChange -> return
            is DriftAction.HardSeek -> 1.0f
        }
        runCatching {
            val current = track.playbackParams
            if (kotlin.math.abs(current.speed - targetSpeed) > 0.001f) {
                track.playbackParams = PlaybackParams().setSpeed(targetSpeed)
            }
        }
    }

    fun stop() {
        playbackJob?.cancel()
        playbackJob = null
        runCatching { audioTrack?.pause() }
        runCatching { audioTrack?.flush() }
        runCatching { audioTrack?.release() }
        audioTrack = null
        decoder?.release()
        decoder = null
        jitterBuffer?.clear()
        jitterBuffer = null
        _telemetry.value = LiveStreamClientTelemetry(isPlaying = false)
    }
}
