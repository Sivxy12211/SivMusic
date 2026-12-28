package com.sivmusic.android.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Normalised peaking-EQ biquad coefficients (RBJ cookbook, a0 folded into every term). */
data class BiquadCoeffs(val b0: Float, val b1: Float, val b2: Float, val a1: Float, val a2: Float) {
    /** Magnitude response in dB at [freqHz] for a filter running at [sampleRate]. */
    fun magnitudeDb(freqHz: Double, sampleRate: Int): Double {
        val w = 2.0 * PI * freqHz / sampleRate
        val cosW = cos(w)
        val cos2W = cos(2.0 * w)
        val sinW = sin(w)
        val sin2W = sin(2.0 * w)
        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = 1.0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)
        val num = sqrt(numRe * numRe + numIm * numIm)
        val den = sqrt(denRe * denRe + denIm * denIm)
        if (den == 0.0) return 0.0
        return 20.0 * kotlin.math.log10((num / den).coerceAtLeast(1e-12))
    }

    companion object {
        val FLAT = BiquadCoeffs(1f, 0f, 0f, 0f, 0f)
    }
}

/**
 * Pure 10-band graphic EQ math shared by the audio processor and JVM tests. Bands are fixed
 * octave centres; each band is a peaking biquad with Q = 1.41. Gain is clamped to ±12 dB.
 */
object EqMath {
    val BAND_CENTERS_HZ = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
    const val MAX_GAIN_DB = 12f
    const val BAND_Q = 1.41

    fun peaking(freqHz: Double, gainDb: Float, q: Double, sampleRate: Int): BiquadCoeffs {
        if (sampleRate <= 0 || freqHz <= 0.0 || freqHz >= sampleRate / 2.0) return BiquadCoeffs.FLAT
        val gain = gainDb.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB).toDouble()
        if (kotlin.math.abs(gain) < 0.01) return BiquadCoeffs.FLAT
        val a = 10.0.pow(gain / 40.0)
        val w0 = 2.0 * PI * freqHz / sampleRate
        val alpha = sin(w0) / (2.0 * q)
        val cosW = cos(w0)
        val a0 = 1.0 + alpha / a
        return BiquadCoeffs(
            b0 = ((1.0 + alpha * a) / a0).toFloat(),
            b1 = ((-2.0 * cosW) / a0).toFloat(),
            b2 = ((1.0 - alpha * a) / a0).toFloat(),
            a1 = ((-2.0 * cosW) / a0).toFloat(),
            a2 = ((1.0 - alpha / a) / a0).toFloat(),
        )
    }

    /** Coefficients for every band at [sampleRate]; flat bands collapse to identity. */
    fun coefficients(gains: List<Float>, sampleRate: Int): Array<BiquadCoeffs> =
        Array(BAND_CENTERS_HZ.size) { i ->
            val g = gains.getOrElse(i) { 0f }
            peaking(BAND_CENTERS_HZ[i], g, BAND_Q, sampleRate)
        }
}

/** Transposed direct-form II biquad state for one band on one channel. */
class BiquadState {
    private var z1 = 0f
    private var z2 = 0f

    fun process(x: Float, c: BiquadCoeffs): Float {
        val y = c.b0 * x + z1
        z1 = c.b1 * x - c.a1 * y + z2
        z2 = c.b2 * x - c.a2 * y
        // Keep denormals out of the feedback path.
        if (kotlin.math.abs(z1) < 1e-20f) z1 = 0f
        if (kotlin.math.abs(z2) < 1e-20f) z2 = 0f
        return if (y.isFinite()) y else 0f
    }

    fun reset() {
        z1 = 0f
        z2 = 0f
    }
}
