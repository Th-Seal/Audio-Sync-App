package com.audiosync.app.audio

import com.audiosync.app.protocol.DeviceCalibrationOutcome
import com.audiosync.app.protocol.ProtocolMessage
import kotlin.math.abs
import kotlin.math.roundToInt

data class ChirpDetection(
    val sampleIndex: Int,
    val snrRatio: Double,
    val peakAmplitude: Double
)

class AcousticChirpAnalyzer(
    private val sampleRateHz: Int = ChirpSignalGenerator.SAMPLE_RATE_HZ,
    private val referenceChirp: FloatArray = ChirpSignalGenerator.generateLogChirpFloat(sampleRateHz),
    private val minSnrRatio: Double = 8.0
) {

    /**
     * Correlates [segment] against [referenceChirp] via FFT matched filter and picks
     * the earliest direct-path arrival peak above [directPathFraction] * globalMax.
     */
    fun detectChirpInSegment(
        segment: FloatArray,
        directPathFraction: Double = 0.65
    ): ChirpDetection? {
        if (segment.size <= referenceChirp.size) return null

        val validLen = segment.size - referenceChirp.size + 1
        val fftSize = Radix2Fft.nextPowerOfTwo(segment.size + referenceChirp.size)

        val segR = DoubleArray(fftSize)
        val segI = DoubleArray(fftSize)
        val refR = DoubleArray(fftSize)
        val refI = DoubleArray(fftSize)

        for (i in segment.indices) segR[i] = segment[i].toDouble()
        for (i in referenceChirp.indices) refR[i] = referenceChirp[i].toDouble()

        Radix2Fft.fft(segR, segI, inverse = false)
        Radix2Fft.fft(refR, refI, inverse = false)

        // Cross-correlation = IFFT( FFT(segment) * conj(FFT(reference)) )
        val prodR = DoubleArray(fftSize)
        val prodI = DoubleArray(fftSize)
        for (i in 0 until fftSize) {
            val a = segR[i]
            val b = segI[i]
            val c = refR[i]
            val d = -refI[i] // conjugate
            prodR[i] = a * c - b * d
            prodI[i] = a * d + b * c
        }
        Radix2Fft.fft(prodR, prodI, inverse = true)

        val absCorr = DoubleArray(validLen) { i -> abs(prodR[i]) }
        var globalMax = 0.0
        var globalMaxIdx = 0
        for (i in 0 until validLen) {
            if (absCorr[i] > globalMax) {
                globalMax = absCorr[i]
                globalMaxIdx = i
            }
        }
        if (globalMax <= 1e-6) return null

        // Estimate noise floor via subsampled median outside the +/- 20ms neighborhood of globalMax
        val excludeHalf = (sampleRateHz * 0.02).toInt()
        val noiseSamples = ArrayList<Double>(validLen / 8)
        for (i in 0 until validLen step 4) {
            if (abs(i - globalMaxIdx) > excludeHalf) {
                noiseSamples.add(absCorr[i])
            }
        }
        noiseSamples.sort()
        val medianNoise = if (noiseSamples.isEmpty()) 1e-6 else noiseSamples[noiseSamples.size / 2].coerceAtLeast(1e-6)
        val snrRatio = globalMax / medianNoise

        if (snrRatio < minSnrRatio) {
            return ChirpDetection(sampleIndex = globalMaxIdx, snrRatio = snrRatio, peakAmplitude = globalMax)
        }

        // Direct-path arrival selection: choose earliest prominent peak >= directPathFraction * globalMax
        val directThreshold = globalMax * directPathFraction
        var chosenIdx = globalMaxIdx
        var i = 1
        while (i < globalMaxIdx) {
            if (absCorr[i] >= directThreshold &&
                absCorr[i] >= absCorr[i - 1] &&
                absCorr[i] >= absCorr[i + 1]
            ) {
                // Find the local apex of this first arrival lobe
                var localBest = i
                var j = i + 1
                val lobeWidth = (sampleRateHz * 0.004).toInt()
                while (j < validLen && j <= i + lobeWidth) {
                    if (absCorr[j] > absCorr[localBest]) localBest = j
                    j++
                }
                chosenIdx = localBest
                break
            }
            i++
        }

        return ChirpDetection(
            sampleIndex = chosenIdx,
            snrRatio = absCorr[chosenIdx] / medianNoise,
            peakAmplitude = absCorr[chosenIdx]
        )
    }

    /**
     * Analyzes one continuous Host microphone recording against a scheduled [CalibrationPlan].
     * Slot 0 MUST be the Host itself; Host mic input latency cancels mathematically by subtraction.
     */
    fun analyzeSession(
        recording: FloatArray,
        plan: ProtocolMessage.CalibrationPlan,
        recordingStartHostMs: Long,
        maxWindowErrorMs: Long = 220L
    ): List<DeviceCalibrationOutcome> {
        val hostSlot = plan.slots.firstOrNull { it.deviceId == "host" }
            ?: return emptyList()

        val expectedHostCenterMs = hostSlot.scheduledHostTimeMs - recordingStartHostMs
        val searchRadiusSamples = ((maxWindowErrorMs * sampleRateHz) / 1000L).toInt()
        val expectedHostStartSample = ((expectedHostCenterMs * sampleRateHz) / 1000L).toInt()

        val hostWinStart = (expectedHostStartSample - searchRadiusSamples).coerceAtLeast(0)
        val hostWinEnd = (expectedHostStartSample + referenceChirp.size + searchRadiusSamples)
            .coerceAtMost(recording.size)

        if (hostWinEnd - hostWinStart <= referenceChirp.size) {
            return plan.slots.filter { it.deviceId != "host" }.map {
                DeviceCalibrationOutcome(
                    deviceId = it.deviceId,
                    displayName = it.displayName,
                    accepted = false,
                    reason = "Grabación demasiado corta para detectar el pulso de referencia del Host."
                )
            }
        }

        val hostSegment = recording.copyOfRange(hostWinStart, hostWinEnd)
        val hostDetection = detectChirpInSegment(hostSegment)
        if (hostDetection == null || hostDetection.snrRatio < minSnrRatio) {
            return plan.slots.filter { it.deviceId != "host" }.map {
                DeviceCalibrationOutcome(
                    deviceId = it.deviceId,
                    displayName = it.displayName,
                    accepted = false,
                    snrRatio = hostDetection?.snrRatio ?: 0.0,
                    reason = "No se escuchó con claridad la referencia del Host. Sube el volumen y reduce el ruido."
                )
            }
        }

        val actualHostSample = hostWinStart + hostDetection.sampleIndex

        return plan.slots.filter { it.deviceId != "host" }.map { clientSlot ->
            val slotDeltaMs = clientSlot.scheduledHostTimeMs - hostSlot.scheduledHostTimeMs
            val expectedClientSample = actualHostSample + ((slotDeltaMs * sampleRateHz) / 1000L).toInt()
            val winStart = (expectedClientSample - searchRadiusSamples).coerceAtLeast(0)
            val winEnd = (expectedClientSample + referenceChirp.size + searchRadiusSamples)
                .coerceAtMost(recording.size)

            if (winEnd - winStart <= referenceChirp.size) {
                return@map DeviceCalibrationOutcome(
                    deviceId = clientSlot.deviceId,
                    displayName = clientSlot.displayName,
                    accepted = false,
                    reason = "Ventana fuera de grabación para ${clientSlot.displayName}."
                )
            }

            val seg = recording.copyOfRange(winStart, winEnd)
            val det = detectChirpInSegment(seg)
            if (det == null || det.snrRatio < minSnrRatio) {
                DeviceCalibrationOutcome(
                    deviceId = clientSlot.deviceId,
                    displayName = clientSlot.displayName,
                    accepted = false,
                    snrRatio = det?.snrRatio ?: 0.0,
                    reason = "No se escuchó claro a ${clientSlot.displayName}: acerca el equipo o sube su volumen."
                )
            } else {
                val actualClientSample = winStart + det.sampleIndex
                val hardwareDeltaSamples = actualClientSample - expectedClientSample
                val latencyMs = hardwareDeltaSamples * 1000.0 / sampleRateHz
                // Compensación opuesta a la latencia física medida
                val offsetMs = (-latencyMs).roundToInt().coerceIn(-400, 400)
                DeviceCalibrationOutcome(
                    deviceId = clientSlot.deviceId,
                    displayName = clientSlot.displayName,
                    accepted = true,
                    measuredOffsetMs = offsetMs,
                    snrRatio = det.snrRatio,
                    reason = null
                )
            }
        }
    }
}
