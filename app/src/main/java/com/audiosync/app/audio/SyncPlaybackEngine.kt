package com.audiosync.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.PlaybackParams
import com.audiosync.app.clock.SessionClockEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.min

class SyncPlaybackEngine(
    private val clockEngine: SessionClockEngine,
    private val driftController: DriftCorrectionController = DriftCorrectionController()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var playbackJob: Job? = null
    private var driftJob: Job? = null
    private var pulseJob: Job? = null

    @Volatile
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var activeFile: File? = null

    @Volatile
    private var anchorHostTimeMs: Long = 0L

    @Volatile
    private var anchorTrackPosMs: Long = 0L

    @Volatile
    private var manualOffsetMs: Int = 0

    @Volatile
    private var soloMuted: Boolean = false

    @Volatile
    private var testPulseEnabled: Boolean = false

    @Volatile
    private var currentRate: Float = 1.0f

    @Volatile
    private var activeSampleRateHz: Int = 48_000

    @Volatile
    private var streamFramesBasePosMs: Long = 0L

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    fun setTrackFile(file: File?) {
        activeFile = file
    }

    fun setSoloMuted(muted: Boolean) {
        soloMuted = muted
        runCatching { audioTrack?.setVolume(if (muted) 0f else 1f) }
    }

    fun updateManualOffsetLive(newOffsetMs: Int) {
        val prev = manualOffsetMs
        manualOffsetMs = newOffsetMs
        val delta = newOffsetMs - prev
        if (!_isPlaying.value || testPulseEnabled || delta == 0) return

        val file = activeFile ?: return
        val currentLogicalPos = estimatedTrackPosMs()
        when (val action = driftController.evaluateLiveOffsetDelta(delta, currentLogicalPos)) {
            is DriftAction.NoChange -> Unit
            is DriftAction.AdjustRate -> {
                applyPlaybackRate(action.playbackRate)
                scope.launch {
                    delay((abs(delta) * 45L).coerceIn(120L, 650L))
                    if (_isPlaying.value) applyPlaybackRate(1.0f)
                }
            }
            is DriftAction.HardSeek -> {
                val nowHost = clockEngine.hostNowMs()
                schedulePlayAt(
                    file = file,
                    trackPositionMs = action.targetPosMs,
                    targetHostTimeMs = nowHost + 45L,
                    offsetMs = newOffsetMs
                )
            }
        }
    }

    fun schedulePlayAt(
        file: File? = activeFile,
        trackPositionMs: Long,
        targetHostTimeMs: Long,
        offsetMs: Int = manualOffsetMs
    ) {
        val targetFile = file ?: return
        activeFile = targetFile
        manualOffsetMs = offsetMs
        if (testPulseEnabled) return

        stopPlaybackJobs()
        anchorHostTimeMs = targetHostTimeMs
        anchorTrackPosMs = trackPositionMs
        _positionMs.value = trackPositionMs

        playbackJob = scope.launch(Dispatchers.IO) {
            val effectiveTargetHostMs = targetHostTimeMs + offsetMs
            val targetLocalMs = clockEngine.toLocalTimeMs(effectiveTargetHostMs)
            val nowLocalMs = clockEngine.localNowMs().toLong()
            val waitMs = targetLocalMs - nowLocalMs
            val startTrackPosMs = if (waitMs >= 0L) {
                if (waitMs > 0L) delay(waitMs)
                trackPositionMs
            } else {
                trackPositionMs + (-waitMs)
            }

            if (!isActive) return@launch
            _isPlaying.value = true
            startDriftMonitor()
            decodeAndStreamFile(targetFile, startTrackPosMs)
        }
    }

    fun pause(trackPositionMs: Long? = null) {
        stopPlaybackJobs()
        _isPlaying.value = false
        if (trackPositionMs != null) {
            _positionMs.value = trackPositionMs
        }
    }

    fun seekTo(
        trackPositionMs: Long,
        targetHostTimeMs: Long,
        resumePlayback: Boolean
    ) {
        val file = activeFile
        if (resumePlayback && file != null) {
            schedulePlayAt(file, trackPositionMs, targetHostTimeMs, manualOffsetMs)
        } else {
            pause(trackPositionMs)
        }
    }

    fun setTestPulseMode(
        enabled: Boolean,
        startHostTimeMs: Long = 0L,
        intervalMs: Long = 1000L
    ) {
        testPulseEnabled = enabled
        pulseJob?.cancel()
        pulseJob = null
        if (!enabled) return

        pause()
        val pulseFloat = ChirpSignalGenerator.generateDryPulseFloat(48_000)
        val pulsePcm = ChirpSignalGenerator.floatToPcm16(pulseFloat)
        pulseJob = scope.launch(Dispatchers.IO) {
            val step = intervalMs.coerceAtLeast(300L)
            var nextHostBeat = startHostTimeMs
            while (isActive && testPulseEnabled) {
                val nowHost = clockEngine.hostNowMs()
                while (nextHostBeat < nowHost + 60L) {
                    nextHostBeat += step
                }
                val effectiveTargetLocal = clockEngine.toLocalTimeMs(nextHostBeat + manualOffsetMs)
                val waitMs = effectiveTargetLocal - clockEngine.localNowMs().toLong()
                if (waitMs > 0L) delay(waitMs)
                if (!isActive || !testPulseEnabled) break
                if (!soloMuted) {
                    playStaticPcmOnce(pulsePcm, 48_000)
                }
                nextHostBeat += step
            }
        }
    }

    fun playChirpAt(scheduledHostTimeMs: Long) {
        val chirpPcm = ChirpSignalGenerator.floatToPcm16(ChirpSignalGenerator.generateLogChirpFloat())
        scope.launch(Dispatchers.IO) {
            val targetLocal = clockEngine.toLocalTimeMs(scheduledHostTimeMs)
            val waitMs = targetLocal - clockEngine.localNowMs().toLong()
            if (waitMs < -50L) return@launch
            if (waitMs > 0L) delay(waitMs)
            playStaticPcmOnce(chirpPcm, ChirpSignalGenerator.SAMPLE_RATE_HZ)
        }
    }

    fun release() {
        stopPlaybackJobs()
        pulseJob?.cancel()
        pulseJob = null
        scope.cancel()
    }

    private fun startDriftMonitor() {
        driftJob?.cancel()
        driftJob = scope.launch {
            while (isActive && _isPlaying.value) {
                delay(250L)
                if (!_isPlaying.value || testPulseEnabled) continue
                val expectedPosMs = anchorTrackPosMs + ((clockEngine.hostNowMs() - manualOffsetMs) - anchorHostTimeMs)
                val actualPosMs = estimatedTrackPosMs()
                _positionMs.value = actualPosMs.coerceAtLeast(0L)

                when (val action = driftController.evaluateDrift(expectedPosMs, actualPosMs, currentRate)) {
                    is DriftAction.NoChange -> Unit
                    is DriftAction.AdjustRate -> applyPlaybackRate(action.playbackRate)
                    is DriftAction.HardSeek -> {
                        val file = activeFile ?: continue
                        val nowHost = clockEngine.hostNowMs()
                        val targetPos = anchorTrackPosMs + ((nowHost + 50L - manualOffsetMs) - anchorHostTimeMs)
                        schedulePlayAt(
                            file = file,
                            trackPositionMs = targetPos.coerceAtLeast(0L),
                            targetHostTimeMs = nowHost + 50L,
                            offsetMs = manualOffsetMs
                        )
                        break
                    }
                }
            }
        }
    }

    private fun estimatedTrackPosMs(): Long {
        val track = audioTrack ?: return _positionMs.value
        val ts = AudioTimestamp()
        val hasTs = runCatching { track.getTimestamp(ts) }.getOrDefault(false)
        val frames = if (hasTs) ts.framePosition else runCatching { track.playbackHeadPosition.toLong() }.getOrDefault(0L)
        return streamFramesBasePosMs + (frames * 1000L / activeSampleRateHz.coerceAtLeast(8000))
    }

    private fun applyPlaybackRate(rate: Float) {
        val track = audioTrack ?: return
        currentRate = rate
        runCatching {
            val params = PlaybackParams().setSpeed(rate).setPitch(1.0f)
            track.playbackParams = params
        }
    }

    private fun stopPlaybackJobs() {
        driftJob?.cancel()
        driftJob = null
        playbackJob?.cancel()
        playbackJob = null
        val track = audioTrack
        audioTrack = null
        if (track != null) {
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
        }
        currentRate = 1.0f
    }

    private fun decodeAndStreamFile(file: File, startPosMs: Long) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var audioTrackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    format = trackFormat
                    break
                }
            }
            if (audioTrackIdx < 0 || format == null) return

            extractor.selectTrack(audioTrackIdx)
            if (startPosMs > 0L) {
                extractor.seekTo(startPosMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            activeSampleRateHz = sampleRate
            streamFramesBasePosMs = startPosMs

            val channelMask = if (channels == 1) {
                AudioFormat.CHANNEL_OUT_MONO
            } else {
                AudioFormat.CHANNEL_OUT_STEREO
            }
            val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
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
                .setBufferSizeInBytes(maxOf(minBuf * 2, sampleRate / 5 * channels * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            audioTrack = track
            track.setVolume(if (soloMuted) 0f else 1f)
            track.play()

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val fadeSamplesTarget = (sampleRate * channels * 0.01).toInt()
            var fadedSamples = 0

            while (!outputDone && _isPlaying.value) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf: ByteBuffer = codec.getInputBuffer(inIdx) ?: continue
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0) {
                        val pcmBytes = ByteArray(bufferInfo.size)
                        outBuf.position(bufferInfo.offset)
                        outBuf.get(pcmBytes)

                        // Micro-fade 10ms on initial start/seek to avoid click
                        if (fadedSamples < fadeSamplesTarget) {
                            applyLinearFadeIn(pcmBytes, fadedSamples, fadeSamplesTarget)
                            fadedSamples += pcmBytes.size / 2
                        }

                        var written = 0
                        while (written < pcmBytes.size && _isPlaying.value) {
                            val chunk = min(pcmBytes.size - written, 4096)
                            val res = track.write(pcmBytes, written, chunk)
                            if (res <= 0) break
                            written += res
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }
        } catch (_: Exception) {
            // Playback interrupted or released
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun applyLinearFadeIn(pcmBytes: ByteArray, startSampleIdx: Int, totalFadeSamples: Int) {
        val sampleCount = pcmBytes.size / 2
        for (i in 0 until sampleCount) {
            val globalSample = startSampleIdx + i
            if (globalSample >= totalFadeSamples) break
            val factor = globalSample.toFloat() / totalFadeSamples.toFloat()
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort()
            val scaled = (sample * factor).toInt().toShort()
            pcmBytes[i * 2] = (scaled.toInt() and 0xFF).toByte()
            pcmBytes[i * 2 + 1] = ((scaled.toInt() ushr 8) and 0xFF).toByte()
        }
    }

    private fun playStaticPcmOnce(pcm: ShortArray, sampleRateHz: Int) {
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        }.getOrNull() ?: return

        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            val durationMs = (pcm.size * 1000L / sampleRateHz) + 40L
            Thread.sleep(durationMs)
        } catch (_: Exception) {
        } finally {
            runCatching {
                track.stop()
                track.release()
            }
        }
    }
}
