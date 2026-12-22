package lt.radijas.tv.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal data class AudioBands(
    val bass: Float,
    val mid: Float,
    val treble: Float
)

/**
 * Bounded 512-point Radix-2 FFT extracting linear bass, mid and treble energy from
 * ExoPlayer's 16-bit little-endian PCM.
 *
 * Task 4 invariant: at most [MAX_WINDOWS] windows of [FFT_SIZE] frames are analyzed per
 * buffer — the first window and, for longer buffers, the last window — so a transient at
 * the tail of a large buffer is never dropped while per-buffer work stays O(1). Partial
 * windows (< 512 frames) are zero-padded and windowed with the precomputed Hann table:
 * no `cos()` is called per buffer. FFT working arrays are reused; the caller must not
 * invoke [measureBands] concurrently on one instance (the tracker calls it from the
 * single renderer thread).
 */
internal class PcmSpectrumAnalyzer {
    private val real = DoubleArray(FFT_SIZE)
    private val imag = DoubleArray(FFT_SIZE)
    private val hann = DoubleArray(FFT_SIZE) { i ->
        0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))
    }
    private val bitRev = IntArray(FFT_SIZE) { i ->
        Integer.reverse(i) ushr (32 - FFT_BITS)
    }
    private val stageCos = DoubleArray(FFT_BITS) { stage ->
        cos(-2.0 * PI / (1 shl (stage + 1)))
    }
    private val stageSin = DoubleArray(FFT_BITS) { stage ->
        sin(-2.0 * PI / (1 shl (stage + 1)))
    }

    fun measureBands(
        pcm: ByteBuffer,
        sampleRateHz: Int,
        channelCount: Int
    ): AudioBands {
        val channels = channelCount.coerceAtLeast(1)
        if (sampleRateHz <= 0) return AudioBands(0f, 0f, 0f)

        val samples = pcm.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val totalFrames = samples.remaining() / (2 * channels)
        if (totalFrames <= 0) return AudioBands(0f, 0f, 0f)

        val binHz = sampleRateHz.toDouble() / FFT_SIZE
        val maxBin = FFT_SIZE / 2 - 1
        val bassEnd = (350.0 / binHz).toInt().coerceIn(1, maxBin - 2)
        val midStart = bassEnd + 1
        val midEnd = (2600.0 / binHz).toInt().coerceIn(midStart, maxBin - 1)
        val trebleStart = midEnd + 1
        val trebleEnd = (11000.0 / binHz).toInt().coerceIn(trebleStart, maxBin)

        // At most two windows: first 512 frames and (for longer buffers) the last 512,
        // so late transients survive without unbounded per-buffer FFT work.
        val starts = if (totalFrames <= FFT_SIZE) {
            intArrayOf(0)
        } else {
            intArrayOf(0, totalFrames - FFT_SIZE)
        }

        var maxBass = 0f
        var maxMid = 0f
        var maxTreble = 0f
        for (startFrame in starts) {
            val chunkFrames = minOf(FFT_SIZE, totalFrames - startFrame)
            if (chunkFrames <= 0) continue
            samples.position(pcm.position() + startFrame * 2 * channels)

            real.fill(0.0)
            imag.fill(0.0)
            for (i in 0 until chunkFrames) {
                var sum = 0.0
                for (ch in 0 until channels) {
                    sum += samples.short / 32768.0
                }
                val mono = sum / channels
                // Precomputed Hann (zero-padded partial windows): no cos() per buffer.
                real[bitRev[i]] = mono * hann[i]
            }

            runFft()

            val norm = chunkFrames * 0.25
            maxBass = maxOf(maxBass, bandEnergy(1, bassEnd, norm, boost = 1.6))
            maxMid = maxOf(maxMid, bandEnergy(midStart, midEnd, norm, boost = 2.0))
            maxTreble = maxOf(maxTreble, bandEnergy(trebleStart, trebleEnd, norm, boost = 2.5))
        }

        return AudioBands(
            bass = maxBass,
            mid = maxMid,
            treble = maxTreble
        )
    }

    private fun runFft() {
        // Iterative in-place Cooley-Tukey Radix-2 FFT with precomputed twiddle steps.
        var stage = 0
        var halfStep = 1
        while (halfStep < FFT_SIZE) {
            val step = halfStep shl 1
            val wStepReal = stageCos[stage]
            val wStepImag = stageSin[stage]
            for (group in 0 until FFT_SIZE step step) {
                var wReal = 1.0
                var wImag = 0.0
                for (pair in 0 until halfStep) {
                    val even = group + pair
                    val odd = even + halfStep
                    val tReal = wReal * real[odd] - wImag * imag[odd]
                    val tImag = wReal * imag[odd] + wImag * real[odd]
                    real[odd] = real[even] - tReal
                    imag[odd] = imag[even] - tImag
                    real[even] += tReal
                    imag[even] += tImag
                    val nextWReal = wReal * wStepReal - wImag * wStepImag
                    wImag = wReal * wStepImag + wImag * wStepReal
                    wReal = nextWReal
                }
            }
            halfStep = step
            stage++
        }
    }

    private fun bandEnergy(fromBin: Int, toBin: Int, norm: Double, boost: Double): Float {
        var sqSum = 0.0
        var peak = 0.0
        var count = 0
        for (bin in fromBin..toBin) {
            val r = real[bin]
            val im = imag[bin]
            val mag = sqrt(r * r + im * im) / norm
            sqSum += mag * mag
            if (mag > peak) peak = mag
            count++
        }
        if (count == 0) return 0f
        val rms = sqrt(sqSum / count)
        val level = 0.45 * rms + 0.55 * peak
        return (level * boost).coerceIn(0.0, 1.0).toFloat()
    }

    private companion object {
        private const val FFT_SIZE = 512
        private const val FFT_BITS = 9

        /** Hard bound on FFT windows analyzed per buffer (first + last). */
        const val MAX_WINDOWS = 2
    }
}
