package com.sivmusic.android.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * 10-band graphic EQ as a Media3 [AudioProcessor]. Always active so toggling the EQ is instant:
 * when [setEnabled] is false the buffer is passed through untouched. Coefficients are computed
 * off the audio thread and swapped in through a volatile reference; filter states live per
 * channel on the audio thread and reset whenever the coefficient set changes or the sink flushes.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class EqualizerProcessor : BaseAudioProcessor() {
    @Volatile private var gains: FloatArray = FloatArray(BANDS)
    @Volatile private var enabled: Boolean = false
    @Volatile private var activeCoeffs: Array<BiquadCoeffs> = Array(BANDS) { BiquadCoeffs.FLAT }
    @Volatile private var activeVersion: Long = 0L
    @Volatile private var pendingVersion: Long = 0L

    private var seenVersion: Long = -1L
    private var seenSampleRate: Int = 0
    private var states: Array<Array<BiquadState>> = emptyArray()

    /** Called from the UI/settings thread. Recomputes coefficients for the configured rate. */
    fun setBands(bands: List<Float>) {
        val next = FloatArray(BANDS) { i -> (bands.getOrElse(i) { 0f }).coerceIn(-EqMath.MAX_GAIN_DB, EqMath.MAX_GAIN_DB) }
        if (next.contentEquals(gains)) return
        gains = next
        recompute()
    }

    fun setEnabled(on: Boolean) {
        enabled = on
    }

    private fun recompute() {
        val sr = seenSampleRate
        if (sr > 0) {
            activeCoeffs = EqMath.coefficients(gains.toList(), sr)
        }
        pendingVersion += 1
        activeVersion = pendingVersion
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        if (inputAudioFormat.channelCount !in 1..8) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        seenSampleRate = inputAudioFormat.sampleRate
        states = Array(inputAudioFormat.channelCount) { Array(BANDS) { BiquadState() } }
        seenVersion = -1L
        activeCoeffs = EqMath.coefficients(gains.toList(), seenSampleRate)
        // The processor stays in the chain so enabling it later needs no pipeline rebuild.
        return inputAudioFormat
    }

    override fun onFlush() {
        for (ch in states) for (s in ch) s.reset()
    }

    override fun onReset() {
        states = emptyArray()
        seenVersion = -1L
        seenSampleRate = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val out = replaceOutputBuffer(remaining)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        out.order(ByteOrder.LITTLE_ENDIAN)
        val on = enabled
        if (!on) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        val coeffs = activeCoeffs
        val version = activeVersion
        if (version != seenVersion) {
            seenVersion = version
            for (ch in states) for (s in ch) s.reset()
        }
        val channels = inputAudioFormat.channelCount
        val encoding = inputAudioFormat.encoding
        if (encoding == C.ENCODING_PCM_16BIT) {
            val frameBytes = channels * 2
            val frames = remaining / frameBytes
            for (f in 0 until frames) {
                for (ch in 0 until channels) {
                    val raw = inputBuffer.short
                    var x = raw / 32768f
                    val chStates = states[ch]
                    for (b in 0 until BANDS) x = chStates[b].process(x, coeffs[b])
                    val s = (x * 32768f).roundToInt().coerceIn(-32768, 32767)
                    out.putShort(s.toShort())
                }
            }
            // Copy any trailing partial frame untouched.
            val tail = remaining % frameBytes
            if (tail > 0) {
                val tmp = ByteArray(tail)
                inputBuffer.get(tmp)
                out.put(tmp)
            }
        } else {
            val frameBytes = channels * 4
            val frames = remaining / frameBytes
            for (f in 0 until frames) {
                for (ch in 0 until channels) {
                    var x = inputBuffer.float
                    val chStates = states[ch]
                    for (b in 0 until BANDS) x = chStates[b].process(x, coeffs[b])
                    out.putFloat(if (x.isFinite()) x.coerceIn(-1f, 1f) else 0f)
                }
            }
            val tail = remaining % frameBytes
            if (tail > 0) {
                val tmp = ByteArray(tail)
                inputBuffer.get(tmp)
                out.put(tmp)
            }
        }
        out.flip()
    }

    companion object {
        const val BANDS = 10
    }
}
