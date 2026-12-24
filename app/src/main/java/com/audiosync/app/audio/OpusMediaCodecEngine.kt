package com.audiosync.app.audio

import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

object OpusMediaFormatBuilder {
    const val MIME_OPUS = MediaFormat.MIMETYPE_AUDIO_OPUS
    const val DEFAULT_SAMPLE_RATE = 48_000
    const val DEFAULT_CHANNELS = 2
    const val DEFAULT_BITRATE_BPS = 160_000
    const val DEFAULT_FRAME_DURATION_MS = 20
    const val DEFAULT_PRE_SKIP_SAMPLES = 312
    const val DEFAULT_PRE_SKIP_NS = 6_500_000L // 312 samples @ 48kHz
    const val DEFAULT_SEEK_PREROLL_NS = 80_000_000L // 80ms

    /**
     * Builds RFC 7845 OpusHead (19 bytes) required as csd-0 by Android MediaCodec Opus decoder.
     */
    fun buildOpusHead(
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
        channels: Int = DEFAULT_CHANNELS,
        preSkipSamples: Int = DEFAULT_PRE_SKIP_SAMPLES
    ): ByteArray {
        val buf = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OpusHead".toByteArray(Charsets.US_ASCII))
        buf.put(1.toByte()) // Version
        buf.put(channels.toByte()) // Channel count
        buf.putShort(preSkipSamples.toShort()) // Pre-skip
        buf.putInt(sampleRateHz) // Input sample rate
        buf.putShort(0.toShort()) // Output gain (0 dB)
        buf.put(0.toByte()) // Channel mapping family 0 (RTP mono/stereo)
        return buf.array()
    }

    fun buildLongLittleEndian(value: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()

    fun createEncoderFormat(
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
        channels: Int = DEFAULT_CHANNELS,
        bitrateBps: Int = DEFAULT_BITRATE_BPS
    ): MediaFormat = MediaFormat.createAudioFormat(MIME_OPUS, sampleRateHz, channels).apply {
        setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, sampleRateHz / 50 * channels * 2 * 2)
    }

    fun createDecoderFormat(
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
        channels: Int = DEFAULT_CHANNELS
    ): MediaFormat = MediaFormat.createAudioFormat(MIME_OPUS, sampleRateHz, channels).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(buildOpusHead(sampleRateHz, channels)))
        setByteBuffer("csd-1", ByteBuffer.wrap(buildLongLittleEndian(DEFAULT_PRE_SKIP_NS)))
        setByteBuffer("csd-2", ByteBuffer.wrap(buildLongLittleEndian(DEFAULT_SEEK_PREROLL_NS)))
    }
}

class OpusMediaCodecEncoder(
    private val sampleRateHz: Int = OpusMediaFormatBuilder.DEFAULT_SAMPLE_RATE,
    private val channels: Int = OpusMediaFormatBuilder.DEFAULT_CHANNELS,
    private val bitrateBps: Int = OpusMediaFormatBuilder.DEFAULT_BITRATE_BPS
) {
    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private var presentationTimeUs = 0L

    fun start() {
        if (codec != null) return
        val encoder = MediaCodec.createEncoderByType(OpusMediaFormatBuilder.MIME_OPUS)
        encoder.configure(
            OpusMediaFormatBuilder.createEncoderFormat(sampleRateHz, channels, bitrateBps),
            null,
            null,
            MediaCodec.CONFIGURE_FLAG_ENCODE
        )
        encoder.start()
        codec = encoder
        presentationTimeUs = 0L
    }

    fun encodePcmFrame(pcmBytes: ByteArray): List<ByteArray> {
        val encoder = codec ?: return emptyList()
        val inputIndex = encoder.dequeueInputBuffer(TIMEOUT_US)
        if (inputIndex >= 0) {
            val inputBuffer = encoder.getInputBuffer(inputIndex)
            if (inputBuffer != null) {
                inputBuffer.clear()
                inputBuffer.put(pcmBytes)
                encoder.queueInputBuffer(inputIndex, 0, pcmBytes.size, presentationTimeUs, 0)
                presentationTimeUs += OpusMediaFormatBuilder.DEFAULT_FRAME_DURATION_MS * 1_000L
            }
        }

        val outputs = mutableListOf<ByteArray>()
        while (true) {
            val outputIndex = encoder.dequeueOutputBuffer(bufferInfo, 0L)
            if (outputIndex < 0) break
            val outBuffer = encoder.getOutputBuffer(outputIndex)
            if (outBuffer != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                outBuffer.position(bufferInfo.offset)
                outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                val packet = ByteArray(bufferInfo.size)
                outBuffer.get(packet)
                outputs.add(packet)
            }
            encoder.releaseOutputBuffer(outputIndex, false)
        }
        return outputs
    }

    fun release() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
    }

    companion object {
        private const val TIMEOUT_US = 10_000L
    }
}

class OpusMediaCodecDecoder(
    private val sampleRateHz: Int = OpusMediaFormatBuilder.DEFAULT_SAMPLE_RATE,
    private val channels: Int = OpusMediaFormatBuilder.DEFAULT_CHANNELS
) {
    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private var presentationTimeUs = 0L

    fun start() {
        if (codec != null) return
        val decoder = MediaCodec.createDecoderByType(OpusMediaFormatBuilder.MIME_OPUS)
        decoder.configure(
            OpusMediaFormatBuilder.createDecoderFormat(sampleRateHz, channels),
            null,
            null,
            0
        )
        decoder.start()
        codec = decoder
        presentationTimeUs = 0L
    }

    fun decodeOpusPacket(opusBytes: ByteArray): List<ByteArray> {
        val decoder = codec ?: return emptyList()
        val inputIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
        if (inputIndex >= 0) {
            val inputBuffer = decoder.getInputBuffer(inputIndex)
            if (inputBuffer != null) {
                inputBuffer.clear()
                inputBuffer.put(opusBytes)
                decoder.queueInputBuffer(inputIndex, 0, opusBytes.size, presentationTimeUs, 0)
                presentationTimeUs += OpusMediaFormatBuilder.DEFAULT_FRAME_DURATION_MS * 1_000L
            }
        }

        val pcmFrames = mutableListOf<ByteArray>()
        while (true) {
            val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 0L)
            if (outputIndex < 0) break
            val outBuffer = decoder.getOutputBuffer(outputIndex)
            if (outBuffer != null && bufferInfo.size > 0) {
                outBuffer.position(bufferInfo.offset)
                outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                val pcm = ByteArray(bufferInfo.size)
                outBuffer.get(pcm)
                pcmFrames.add(pcm)
            }
            decoder.releaseOutputBuffer(outputIndex, false)
        }
        return pcmFrames
    }

    fun release() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
    }

    companion object {
        private const val TIMEOUT_US = 10_000L
    }
}
