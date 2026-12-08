package com.audiosync.app.audio

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

object ChirpSignalGenerator {
    const val SAMPLE_RATE_HZ = 48_000
    const val CHIRP_DURATION_MS = 100
    const val START_FREQ_HZ = 1500.0
    const val END_FREQ_HZ = 8000.0

    /**
     * Generates a 48 kHz mono normalized float logarithmic chirp (1500 Hz -> 8000 Hz, 100 ms)
     * tapered with a Hann fade-in/out window to suppress edge clicks.
     */
    fun generateLogChirpFloat(
        sampleRateHz: Int = SAMPLE_RATE_HZ,
        durationMs: Int = CHIRP_DURATION_MS,
        f0Hz: Double = START_FREQ_HZ,
        f1Hz: Double = END_FREQ_HZ,
        amplitude: Float = 0.85f
    ): FloatArray {
        val sampleCount = (sampleRateHz * durationMs) / 1000
        val out = FloatArray(sampleCount)
        val totalDurationSec = durationMs / 1000.0
        val k = ln(f1Hz / f0Hz)
        val fadeSamples = (sampleCount * 0.1).toInt().coerceAtLeast(1)

        for (i in 0 until sampleCount) {
            val t = i.toDouble() / sampleRateHz
            val phase = 2.0 * PI * f0Hz * totalDurationSec / k * (exp(k * (t / totalDurationSec)) - 1.0)
            var env = 1.0
            if (i < fadeSamples) {
                env = 0.5 * (1.0 - cos(PI * i / fadeSamples))
            } else if (i >= sampleCount - fadeSamples) {
                val rem = sampleCount - 1 - i
                env = 0.5 * (1.0 - cos(PI * rem / fadeSamples))
            }
            out[i] = (sin(phase) * env * amplitude).toFloat()
        }
        return out
    }

    fun floatToPcm16(samples: FloatArray): ShortArray {
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val clamped = samples[i].coerceIn(-1f, 1f)
            out[i] = (clamped * 32767f).roundToInt().toShort()
        }
        return out
    }

    fun encodeWavMono16(pcm: ShortArray, sampleRateHz: Int = SAMPLE_RATE_HZ): ByteArray {
        val dataBytes = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM fmt chunk size
            putShort(1) // PCM format
            putShort(1) // mono
            putInt(sampleRateHz)
            putInt(sampleRateHz * 2) // byte rate
            putShort(2) // block align
            putShort(16) // bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }.array()

        val stream = ByteArrayOutputStream(44 + dataBytes)
        stream.write(header)
        val sampleBuf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) {
            sampleBuf.putShort(s)
        }
        stream.write(sampleBuf.array())
        return stream.toByteArray()
    }

    fun generateChirpWavBytes(): ByteArray {
        val pcm = floatToPcm16(generateLogChirpFloat())
        return encodeWavMono16(pcm, SAMPLE_RATE_HZ)
    }

    /**
     * Generates a short dry woodblock-like transient click (~15 ms at 48 kHz)
     * ideal for exposing subtle residual echoes by ear.
     */
    fun generateDryPulseFloat(sampleRateHz: Int = SAMPLE_RATE_HZ): FloatArray {
        val durationMs = 18
        val sampleCount = (sampleRateHz * durationMs) / 1000
        val out = FloatArray(sampleCount)
        for (i in 0 until sampleCount) {
            val t = i.toDouble() / sampleRateHz
            val decay = exp(-t * 280.0)
            val tone = 0.65 * sin(2.0 * PI * 1850.0 * t) + 0.35 * sin(2.0 * PI * 3200.0 * t)
            out[i] = (tone * decay * 0.9).toFloat()
        }
        return out
    }
}
