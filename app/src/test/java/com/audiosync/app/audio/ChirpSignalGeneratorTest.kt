package com.audiosync.app.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.hypot

class ChirpSignalGeneratorTest {

    @Test
    fun `logarithmic chirp has exact 48kHz 100ms length, Hann taper, and in-band spectrum`() {
        val chirp = ChirpSignalGenerator.generateLogChirpFloat()
        assertEquals(4_800, chirp.size)
        assertTrue(abs(chirp.first()) < 0.01f)
        assertTrue(abs(chirp.last()) < 0.01f)

        val fftSize = Radix2Fft.nextPowerOfTwo(chirp.size)
        val real = DoubleArray(fftSize)
        val imag = DoubleArray(fftSize)
        for (i in chirp.indices) real[i] = chirp[i].toDouble()
        Radix2Fft.fft(real, imag)

        var inBandEnergy = 0.0
        var totalEnergy = 0.0
        val halfBins = fftSize / 2
        for (bin in 0 until halfBins) {
            val freq = bin.toDouble() * ChirpSignalGenerator.SAMPLE_RATE_HZ / fftSize
            val mag = hypot(real[bin], imag[bin])
            val e = mag * mag
            totalEnergy += e
            if (freq in 1200.0..8500.0) {
                inBandEnergy += e
            }
        }
        assertTrue(inBandEnergy / totalEnergy > 0.90)
    }

    @Test
    fun `WAV encoding writes valid RIFF WAVE header and dry pulse decays smoothly`() {
        val wav = ChirpSignalGenerator.generateChirpWavBytes()
        assertEquals("RIFF", String(wav.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals("WAVE", String(wav.copyOfRange(8, 12), Charsets.US_ASCII))
        val sampleRate = ByteBuffer.wrap(wav.copyOfRange(24, 28)).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(48_000, sampleRate)
        assertEquals(44 + 4_800 * 2, wav.size)

        val pulse = ChirpSignalGenerator.generateDryPulseFloat()
        assertTrue(pulse.isNotEmpty())
        assertTrue(abs(pulse.last()) < 0.1f)
    }
}
