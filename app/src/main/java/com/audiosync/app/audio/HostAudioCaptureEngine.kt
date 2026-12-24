package com.audiosync.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import com.audiosync.app.protocol.LiveAudioFrameCodec
import com.audiosync.app.protocol.LiveStreamAudioConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

class HostAudioCaptureEngine(
    private val context: Context,
    private val masterClockMs: () -> Long,
    private val onEncodedFrame: (ByteArray) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val signalMonitor = CaptureSignalMonitor()
    private val seqCounter = AtomicInteger(0)

    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var opusEncoder: OpusMediaCodecEncoder? = null
    private var activeProjection: MediaProjection? = null

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _signalSnapshot = MutableStateFlow(
        CaptureSignalSnapshot(CaptureSignalState.IDLE_PAUSED, CaptureSignalMonitor.MIN_DBFS, 0L)
    )
    val signalSnapshot: StateFlow<CaptureSignalSnapshot> = _signalSnapshot.asStateFlow()

    @SuppressLint("MissingPermission")
    fun start(
        mediaProjection: MediaProjection,
        targetApp: CapturableApp = CaptureAppDiscovery.ALL_MEDIA_OPTION,
        config: LiveStreamAudioConfig = LiveStreamAudioConfig()
    ): Result<Unit> = runCatching {
        stop()

        val sampleRate = config.sampleRateHz
        val channelMask = if (config.channels == 1) {
            AudioFormat.CHANNEL_IN_MONO
        } else {
            AudioFormat.CHANNEL_IN_STEREO
        }
        val frameSamplesPerChannel = (sampleRate * config.frameDurationMs) / 1_000
        val frameBytes = frameSamplesPerChannel * config.channels * 2

        val captureConfigBuilder = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .excludeUid(Process.myUid())

        if (!targetApp.isAllMedia && targetApp.uid != null) {
            captureConfigBuilder.addMatchingUid(targetApp.uid)
        }

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(channelMask)
            .build()

        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(frameBytes * 4)

        val record = AudioRecord.Builder()
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(minBuf)
            .setAudioPlaybackCaptureConfig(captureConfigBuilder.build())
            .build()

        check(record.state == AudioRecord.STATE_INITIALIZED) {
            "No se pudo inicializar AudioRecord para AudioPlaybackCapture"
        }

        val encoder = OpusMediaCodecEncoder(
            sampleRateHz = sampleRate,
            channels = config.channels
        ).apply { start() }

        activeProjection = mediaProjection
        audioRecord = record
        opusEncoder = encoder
        signalMonitor.reset()
        seqCounter.set(0)

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        record.startRecording()
        _isCapturing.value = true

        captureJob = scope.launch {
            val pcmBuffer = ByteArray(frameBytes)
            try {
                while (isActive && _isCapturing.value) {
                    val read = record.read(pcmBuffer, 0, pcmBuffer.size, AudioRecord.READ_BLOCKING)
                    if (read <= 0) continue
                    val chunk = if (read == pcmBuffer.size) pcmBuffer else pcmBuffer.copyOf(read)
                    val isMusicActive = audioManager?.isMusicActive == true
                    _signalSnapshot.value = signalMonitor.analyzePcm16(
                        pcmBytes = chunk,
                        frameDurationMs = config.frameDurationMs.toLong(),
                        isMusicActive = isMusicActive
                    )

                    val targetMasterTimeMs = masterClockMs() + config.targetBufferMs.toLong()
                    val opusPackets = encoder.encodePcmFrame(chunk)
                    for (packet in opusPackets) {
                        val seq = seqCounter.incrementAndGet()
                        val frame = LiveAudioFrameCodec.encode(
                            seq = seq,
                            targetMasterTimeMs = targetMasterTimeMs,
                            opusPayload = packet
                        )
                        onEncodedFrame(frame)
                    }
                }
            } finally {
                _isCapturing.value = false
            }
        }
    }

    fun stop() {
        _isCapturing.value = false
        captureJob?.cancel()
        captureJob = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        opusEncoder?.release()
        opusEncoder = null
        runCatching { activeProjection?.stop() }
        activeProjection = null
        signalMonitor.reset()
        _signalSnapshot.value = CaptureSignalSnapshot(
            CaptureSignalState.IDLE_PAUSED,
            CaptureSignalMonitor.MIN_DBFS,
            0L
        )
    }
}
