package com.mochyy.mochymusic.stems

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Real-time, lock-free 6-stem DSP AudioProcessor integrated directly into ExoPlayer's AudioSink.
 *
 * Uses Mid/Side decomposition + 2nd-order Biquad crossover bands + transient detection to separate
 * stereo audio in real time into 6 controllable stems:
 *   0: Vocals (center-correlated mid vocal band 260 Hz - 4.2 kHz)
 *   1: Drums  (kick punch 50-150 Hz + snare/hat transients)
 *   2: Bass   (mono low-end fundamental < 240 Hz)
 *   3: Piano  (warm stereo low-mid harmonic body 240 Hz - 1.4 kHz)
 *   4: Guitar (upper-mid stereo presence 1.4 kHz - 4.8 kHz)
 *   5: Other  (high stereo air, synths & strings > 4.8 kHz)
 *
 * Zero mutexes and zero per-frame allocations on the audio render thread.
 */
@UnstableApi
class EduStemAudioProcessor(
    private val engine: EduStemEngine,
) : AudioProcessor {

    private var pendingFormat = AudioProcessor.AudioFormat.NOT_SET
    private var sampleRate = 44100
    private var channelCount = 0

    private var outByteBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var inShorts = ShortArray(0)
    private var outShorts = ShortArray(0)
    private var inputEnded = false

    // Pre-allocated 1st/2nd-order IIR crossover filter states (no allocations in queueInput)
    private val midLow = Biquad()
    private val midVocalBp = Biquad()
    private val midHigh = Biquad()
    private val sideLow = Biquad()
    private val sideMid = Biquad()
    private val sideHigh = Biquad()
    private val kickBp = Biquad()
    private val hatHp = Biquad()

    // Fast/slow envelope followers for drum transient detection
    private var fastEnv = 0f
    private var slowEnv = 0f

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            pendingFormat = AudioProcessor.AudioFormat.NOT_SET
            return AudioProcessor.AudioFormat.NOT_SET
        }
        pendingFormat = inputAudioFormat
        return inputAudioFormat
    }

    override fun isActive(): Boolean = pendingFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        // Fast bypass when EduStem Studio is neutral & not recording (still computes subtle meters if needed)
        val recorder = engine.wavRecorder
        val active = engine.activeForAudio || recorder != null

        val sampleCount = remaining / 2
        if (inShorts.size < sampleCount) {
            inShorts = ShortArray(sampleCount)
            outShorts = ShortArray(sampleCount)
        }
        if (outByteBuffer.capacity() < remaining) {
            outByteBuffer = ByteBuffer.allocateDirect(remaining).order(ByteOrder.nativeOrder())
        } else {
            outByteBuffer.clear()
        }

        inputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer().get(inShorts, 0, sampleCount)
        inputBuffer.position(inputBuffer.limit())

        if (!active) {
            if (engine.liveMetersEnabled) {
                // Lightweight zero-alteration meter pass for ARC Reactor / live visualizers
                val frames = sampleCount / 2
                val inv32768 = 1f / 32768f
                var pBass = 0f
                var pMid = 0f
                var pHigh = 0f
                var step = 0
                while (step < frames) {
                    val l = inShorts[step * 2] * inv32768
                    val r = inShorts[step * 2 + 1] * inv32768
                    val mid = (l + r) * 0.5f
                    val b = abs(midLow.process(mid))
                    val v = abs(midVocalBp.process(mid))
                    val h = abs(midHigh.process(mid))
                    if (b > pBass) pBass = b
                    if (v > pMid) pMid = v
                    if (h > pHigh) pHigh = h
                    step += 2
                }
                engine.meterBass = engine.meterBass * 0.5f + (pBass * 2.1f).coerceIn(0f, 1f) * 0.5f
                engine.meterVocals = engine.meterVocals * 0.5f + (pMid * 2.0f).coerceIn(0f, 1f) * 0.5f
                engine.meterDrums = engine.meterDrums * 0.5f + ((pBass * 0.65f + pHigh * 0.65f) * 2.1f).coerceIn(0f, 1f) * 0.5f
                engine.meterOther = engine.meterOther * 0.5f + (pHigh * 2.3f).coerceIn(0f, 1f) * 0.5f
            }
            outByteBuffer.asShortBuffer().put(inShorts, 0, sampleCount)
            outByteBuffer.limit(remaining)
            outputBuffer = outByteBuffer
            return
        }

        val gVocal = engine.gainVocals
        val gDrums = engine.gainDrums
        val gBass = engine.gainBass
        val gPiano = engine.gainPiano
        val gGuitar = engine.gainGuitar
        val gOther = engine.gainOther

        var peakV = 0f
        var peakD = 0f
        var peakB = 0f
        var peakP = 0f
        var peakG = 0f
        var peakO = 0f

        val frames = sampleCount / 2
        val inv32768 = 1f / 32768f

        for (i in 0 until frames) {
            val l = inShorts[i * 2] * inv32768
            val r = inShorts[i * 2 + 1] * inv32768

            // Mid / Side decomposition
            val mid = (l + r) * 0.5f
            val side = (l - r) * 0.5f

            // Spectral split of Mid (center)
            val mBass = midLow.process(mid)
            val mVocal = midVocalBp.process(mid)
            val mHigh = midHigh.process(mid)
            val mResidual = mid - mBass - mVocal - mHigh

            // Drum transient extractor (kick + hi-hat/snare attack)
            val kick = kickBp.process(mid)
            val hat = hatHp.process(mid + side * 0.5f)
            val rawDrum = kick * 0.7f + hat * 0.45f
            val absDrum = abs(rawDrum)
            fastEnv += (absDrum - fastEnv) * 0.08f
            slowEnv += (absDrum - slowEnv) * 0.004f
            val transientMask = ((fastEnv - slowEnv) * 4.5f).coerceIn(0f, 1f)
            val drumStem = rawDrum * (0.35f + 0.65f * transientMask)

            // Spectral split of Side (stereo instruments)
            val sPiano = sideLow.process(side)
            val sGuitar = sideMid.process(side)
            val sOther = sideHigh.process(side)
            val sResidual = side - sPiano - sGuitar - sOther

            // Recombine 6 stems with individual gains
            val vOut = mVocal * gVocal
            val bOut = (mBass - kick * 0.35f) * gBass
            val dOut = drumStem * gDrums
            val pOut = (sPiano + mResidual * 0.5f) * gPiano
            val gOut = (sGuitar + mResidual * 0.5f) * gGuitar
            val oOut = (sOther + sResidual + mHigh) * gOther

            // Track live peak energy per stem for Live Waveforms
            val av = abs(vOut); if (av > peakV) peakV = av
            val ad = abs(dOut); if (ad > peakD) peakD = ad
            val ab = abs(bOut); if (ab > peakB) peakB = ab
            val ap = abs(pOut); if (ap > peakP) peakP = ap
            val ag = abs(gOut); if (ag > peakG) peakG = ag
            val ao = abs(oOut); if (ao > peakO) peakO = ao

            val outMid = vOut + bOut + dOut + (mResidual * 0.5f * gPiano) + (mResidual * 0.5f * gGuitar) + (mHigh * gOther)
            val outSide = (sPiano * gPiano) + (sGuitar * gGuitar) + ((sOther + sResidual) * gOther)

            // Soft brickwall tanh limiter to guarantee zero digital clipping
            val outL = tanh((outMid + outSide).toDouble()).toFloat()
            val outR = tanh((outMid - outSide).toDouble()).toFloat()

            outShorts[i * 2] = (outL * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            outShorts[i * 2 + 1] = (outR * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }

        // Smoothly publish lock-free live meters
        engine.meterVocals = engine.meterVocals * 0.55f + (peakV * 1.8f).coerceIn(0f, 1f) * 0.45f
        engine.meterDrums = engine.meterDrums * 0.55f + (peakD * 2.2f).coerceIn(0f, 1f) * 0.45f
        engine.meterBass = engine.meterBass * 0.55f + (peakB * 1.8f).coerceIn(0f, 1f) * 0.45f
        engine.meterPiano = engine.meterPiano * 0.55f + (peakP * 2.4f).coerceIn(0f, 1f) * 0.45f
        engine.meterGuitar = engine.meterGuitar * 0.55f + (peakG * 2.4f).coerceIn(0f, 1f) * 0.45f
        engine.meterOther = engine.meterOther * 0.55f + (peakO * 2.4f).coerceIn(0f, 1f) * 0.45f

        recorder?.let {
            it.configure(sampleRate, channelCount)
            it.offerPcm16(outShorts, sampleCount)
        }

        outByteBuffer.asShortBuffer().put(outShorts, 0, sampleCount)
        outByteBuffer.limit(remaining)
        outputBuffer = outByteBuffer
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer {
        val out = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return out
    }

    override fun isEnded(): Boolean = inputEnded && outputBuffer === AudioProcessor.EMPTY_BUFFER

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
        if (pendingFormat != AudioProcessor.AudioFormat.NOT_SET) {
            sampleRate = pendingFormat.sampleRate.coerceAtLeast(8000)
            channelCount = pendingFormat.channelCount
            configureFilters(sampleRate.toDouble())
        }
    }

    override fun reset() {
        flush()
        pendingFormat = AudioProcessor.AudioFormat.NOT_SET
        outByteBuffer = AudioProcessor.EMPTY_BUFFER
        inShorts = ShortArray(0)
        outShorts = ShortArray(0)
    }

    private fun configureFilters(sr: Double) {
        midLow.setLowPass(sr, 230.0, 0.707)
        midVocalBp.setBandPass(sr, 1250.0, 0.65)
        midHigh.setHighPass(sr, 4800.0, 0.707)

        sideLow.setBandPass(sr, 650.0, 0.75)
        sideMid.setBandPass(sr, 2600.0, 0.85)
        sideHigh.setHighPass(sr, 4800.0, 0.707)

        kickBp.setBandPass(sr, 95.0, 1.1)
        hatHp.setHighPass(sr, 6500.0, 0.8)
        fastEnv = 0f
        slowEnv = 0f
    }

    private class Biquad {
        private var b0 = 1f; private var b1 = 0f; private var b2 = 0f
        private var a1 = 0f; private var a2 = 0f
        private var z1 = 0f; private var z2 = 0f

        fun setLowPass(sr: Double, freq: Double, q: Double) {
            val w0 = 2.0 * PI * (freq.coerceIn(20.0, sr * 0.45) / sr)
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cosW) / 2.0 / a0).toFloat()
            b1 = ((1.0 - cosW) / a0).toFloat()
            b2 = b0
            a1 = (-2.0 * cosW / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            z1 = 0f; z2 = 0f
        }

        fun setHighPass(sr: Double, freq: Double, q: Double) {
            val w0 = 2.0 * PI * (freq.coerceIn(20.0, sr * 0.45) / sr)
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW) / 2.0 / a0).toFloat()
            b1 = (-(1.0 + cosW) / a0).toFloat()
            b2 = b0
            a1 = (-2.0 * cosW / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            z1 = 0f; z2 = 0f
        }

        fun setBandPass(sr: Double, freq: Double, q: Double) {
            val w0 = 2.0 * PI * (freq.coerceIn(20.0, sr * 0.45) / sr)
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = (alpha / a0).toFloat()
            b1 = 0f
            b2 = (-alpha / a0).toFloat()
            a1 = (-2.0 * cosW / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
            z1 = 0f; z2 = 0f
        }

        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }
}
