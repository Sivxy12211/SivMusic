package com.sivmusic.android.playback

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqMathTest {

    @Test
    fun bandCentersAndConstantsMatchSpec() {
        assertTrue(
            EqMath.BAND_CENTERS_HZ.contentEquals(
                doubleArrayOf(
                    31.0,
                    62.0,
                    125.0,
                    250.0,
                    500.0,
                    1000.0,
                    2000.0,
                    4000.0,
                    8000.0,
                    16000.0,
                ),
            ),
        )
        assertEquals(10, EqMath.BAND_CENTERS_HZ.size)
        assertEquals(12f, EqMath.MAX_GAIN_DB, 0.0f)
        assertEquals(1.41, EqMath.BAND_Q, 0.0)
    }

    @Test
    fun peakingReturnsFlatForInvalidOrNearZeroInputs() {
        assertEquals(BiquadCoeffs.FLAT, EqMath.peaking(1000.0, 6f, 1.41, 0))
        assertEquals(BiquadCoeffs.FLAT, EqMath.peaking(1000.0, 6f, 1.41, -48000))
        assertEquals(BiquadCoeffs.FLAT, EqMath.peaking(0.0, 6f, 1.41, 48000))
        assertEquals(BiquadCoeffs.FLAT, EqMath.peaking(-10.0, 6f, 1.41, 48000))
        assertEquals(BiquadCoeffs.FLAT, EqMath.peaking(24000.0, 6f, 1.41, 48000))
        assertEquals(BiquadCoeffs.FLAT, EqMath.peaking(25000.0, 6f, 1.41, 48000))
        assertEquals(BiquadCoeffs.FLAT, EqMath.peaking(1000.0, 0f, 1.41, 48000))
        assertEquals(BiquadCoeffs.FLAT, EqMath.peaking(1000.0, 0.009f, 1.41, 48000))
        assertEquals(BiquadCoeffs.FLAT, EqMath.peaking(1000.0, -0.009f, 1.41, 48000))
        assertTrue(EqMath.peaking(1000.0, 0.02f, 1.41, 48000) != BiquadCoeffs.FLAT)
    }

    @Test
    fun peakingClampsGainToMaxGainDb() {
        assertEquals(
            EqMath.peaking(1000.0, 12f, 1.41, 48000),
            EqMath.peaking(1000.0, 30f, 1.41, 48000),
        )
        assertEquals(
            EqMath.peaking(1000.0, -12f, 1.41, 48000),
            EqMath.peaking(1000.0, -30f, 1.41, 48000),
        )
    }

    @Test
    fun magnitudeDbMatchesRequestedGainAtBandCenters() {
        val boost = EqMath.peaking(1000.0, 6f, 1.41, 48000)
        assertEquals(6.0, boost.magnitudeDb(1000.0, 48000), 0.05)

        val cut = EqMath.peaking(1000.0, -6f, 1.41, 48000)
        assertEquals(-6.0, cut.magnitudeDb(1000.0, 48000), 0.05)

        val highBoost = EqMath.peaking(16000.0, 6f, 1.41, 48000)
        assertEquals(6.0, highBoost.magnitudeDb(16000.0, 48000), 0.05)

        val lowCut = EqMath.peaking(31.0, -6f, 1.41, 48000)
        assertEquals(-6.0, lowCut.magnitudeDb(31.0, 48000), 0.05)
    }

    @Test
    fun magnitudeDbForFlatAndOffCenterResponse() {
        assertEquals(0.0, BiquadCoeffs.FLAT.magnitudeDb(100.0, 48000), 1e-9)
        assertEquals(0.0, BiquadCoeffs.FLAT.magnitudeDb(0.0, 48000), 1e-9)

        val boost = EqMath.peaking(1000.0, 6f, 1.41, 48000)
        val centerMag = boost.magnitudeDb(1000.0, 48000)
        val offCenterMag = boost.magnitudeDb(10000.0, 48000)
        assertTrue(offCenterMag < centerMag)
    }

    @Test
    fun coefficientsMapsTenGainsToOnePeakingFilterPerBand() {
        val gains = listOf(0f, 0f, 0f, 0f, 0f, 6f, 0f, 0f, 0f, 0f)
        val coeffs = EqMath.coefficients(gains, 48000)

        assertEquals(10, coeffs.size)
        for (i in coeffs.indices) {
            if (i == 5) {
                assertEquals(EqMath.peaking(1000.0, 6f, 1.41, 48000), coeffs[i])
                assertTrue(coeffs[i] != BiquadCoeffs.FLAT)
            } else {
                assertEquals(BiquadCoeffs.FLAT, coeffs[i])
            }
        }
    }

    @Test
    fun coefficientsPadsMissingGainsWithFlat() {
        val coeffs = EqMath.coefficients(listOf(6f), 48000)

        assertEquals(10, coeffs.size)
        assertEquals(EqMath.peaking(31.0, 6f, 1.41, 48000), coeffs[0])
        assertTrue(coeffs[0] != BiquadCoeffs.FLAT)
        for (i in 1 until coeffs.size) {
            assertEquals(BiquadCoeffs.FLAT, coeffs[i])
        }
    }

    @Test
    fun coefficientsWithEmptyGainsAreAllFlat() {
        val coeffs = EqMath.coefficients(emptyList(), 48000)

        assertEquals(10, coeffs.size)
        for (i in coeffs.indices) {
            assertEquals(BiquadCoeffs.FLAT, coeffs[i])
        }
    }

    @Test
    fun coefficientsIgnoreGainsBeyondTenBands() {
        val tenGains = listOf(0f, 0f, 0f, 0f, 0f, 6f, 0f, 0f, 0f, 0f)
        val twelveGains = listOf(0f, 0f, 0f, 0f, 0f, 6f, 0f, 0f, 0f, 0f, 12f, 12f)

        val expected = EqMath.coefficients(tenGains, 48000)
        val actual = EqMath.coefficients(twelveGains, 48000)

        assertEquals(expected.size, actual.size)
        for (i in expected.indices) {
            assertEquals(expected[i], actual[i])
        }
    }

    @Test
    fun biquadStateFlatPassesImpulseThrough() {
        val state = BiquadState()

        assertEquals(1f, state.process(1f, BiquadCoeffs.FLAT), 1e-6f)
        assertEquals(0f, state.process(0f, BiquadCoeffs.FLAT), 1e-6f)
    }

    @Test
    fun biquadStatePeakingImpulseIsFiniteAndDecays() {
        val coeffs = EqMath.peaking(1000.0, 6f, 1.41, 48000)
        val state = BiquadState()
        val outputs = FloatArray(2001)

        outputs[0] = state.process(1f, coeffs)
        for (i in 1 until outputs.size) {
            outputs[i] = state.process(0f, coeffs)
        }

        assertTrue(outputs.all { it.isFinite() })
        assertTrue(abs(outputs[0]) > 0f)
        assertTrue((1 until outputs.size).any { outputs[it] != 0f })
        assertTrue(abs(outputs.last()) < 1e-4f)
        assertTrue(abs(outputs.last()) < abs(outputs[0]))
    }

    @Test
    fun biquadStateResetMatchesFreshState() {
        val coeffs = EqMath.peaking(1000.0, 6f, 1.41, 48000)
        val impulse = FloatArray(64) { if (it == 0) 1f else 0f }

        val reused = BiquadState()
        val beforeReset = FloatArray(5)
        for (i in impulse.indices) {
            val y = reused.process(impulse[i], coeffs)
            if (i < beforeReset.size) {
                beforeReset[i] = y
            }
        }

        reused.reset()

        val fresh = BiquadState()
        for (i in impulse.indices) {
            val expected = fresh.process(impulse[i], coeffs)
            val actual = reused.process(impulse[i], coeffs)
            assertEquals(expected, actual, 1e-6f)
            if (i < beforeReset.size) {
                assertEquals(beforeReset[i], actual, 1e-6f)
            }
        }
    }
}
