package lt.radijas.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.tanh

/**
 * PCM16 loudness gain + soft peak limiter (Radijas 2.0 Track A2).
 *
 * Applies a per-station dB offset ([setGainDb]) with a smooth per-sample ramp (no
 * clicks on station change) and a soft-knee limiter above [LIMIT_THRESHOLD] full
 * scale: samples beyond the knee are compressed with a `tanh` curve that asymptotes
 * to [CEILING] (≈ −0.2 dBFS), so output never hard-clips and never emits NaN. At
 * 0 dB the processor is a bit-exact passthrough *below* the knee (quiet passages are
 * untouched), which keeps the visualizer/TEE downstream honest.
 *
 * Inserted in `DefaultAudioSink` *before* the Tee tap, so the wave visualizer shows
 * the loudness-normalized signal the listener actually hears.
 */
@OptIn(UnstableApi::class)
internal class GainLimiterAudioProcessor : BaseAudioProcessor() {

    @Volatile
    private var targetGain = 1.0f

    /** Current smoothed gain actually being applied (ramps toward [targetGain]). */
    @Volatile
    private var currentGain = 1.0f

    /** Per-station loudness offset in dB with a click-free ramp. */
    fun setGainDb(db: Float) {
        val clamped = db.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        targetGain = 10f.pow(clamped / 20f)
    }

    fun gainDb(): Float = 20f * kotlin.math.log10(targetGain.toDouble()).toFloat()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val startPosition = inputBuffer.position()
        val input = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val output = replaceOutputBuffer(input.remaining())
        output.order(ByteOrder.LITTLE_ENDIAN)
        val count = input.remaining() / 2
        var gain = currentGain
        val target = targetGain
        repeat(count) {
            // Smooth ramp: approach the target gain exponentially per sample.
            gain += (target - gain) * RAMP_ALPHA
            if (abs(target - gain) < GAIN_EPSILON) gain = target
            val sample = input.short / 32768.0
            val limited = softLimit(sample * gain)
            output.putShort(kotlin.math.round(limited * 32768.0).toInt().coerceIn(-32768, 32767).toShort())
        }
        currentGain = gain
        output.flip()
        // P0-1: consume the input. BaseAudioProcessor subclasses must advance the
        // caller's buffer position past every sample read — leaving it untouched makes
        // the sink re-queue the same audio forever.
        inputBuffer.position(startPosition + count * 2)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        // Keep gain across flushes (station changes ramp from here).
        @Suppress("UNUSED_EXPRESSION") streamMetadata
    }

    override fun onReset() {
        // P0-1: a reset must NOT wipe the per-station loudness target — ExoPlayer resets
        // processors on format changes/rebuilds, and losing the gain made loud CHR feeds
        // blast at 0 dB until the next transition re-applied it. Preserve targetGain and
        // snap the smoothed gain straight to it (no ramp artifact after a reset).
        currentGain = targetGain
    }

    companion object {
        const val LIMIT_THRESHOLD = 0.85
        const val CEILING = 0.999
        const val RAMP_ALPHA = 0.002f
        const val MIN_GAIN_DB = -24f
        const val MAX_GAIN_DB = 12f
        private const val GAIN_EPSILON = 0.0001f

        /** Unity target used before any station gain is applied (fresh processor). */
        const val UNITY_GAIN = 1.0f

        /**
         * Soft knee: linear below [LIMIT_THRESHOLD], `tanh`-compressed above so the
         * curve asymptotes to [CEILING]. Pure function, unit-tested directly.
         */
        fun softLimit(x: Double): Double {
            val ax = abs(x)
            if (ax <= LIMIT_THRESHOLD) return x
            val excess = ax - LIMIT_THRESHOLD
            val compressed = LIMIT_THRESHOLD +
                (CEILING - LIMIT_THRESHOLD) * tanh(excess / (CEILING - LIMIT_THRESHOLD))
            return if (x < 0) -compressed else compressed
        }
    }
}

/**
 * Pure equal-power crossfade curves for tuner station changes (Radijas 2.0 Track A2).
 *
 * `cos(t·π/2)` / `sin(t·π/2)` keeps perceived loudness constant through the fade
 * (sum of squares = 1). The service applies these to the primary player volume for the
 * 250 ms fade-out → switch → 400 ms fade-in fallback path (≈650 ms total perceived
 * switch), and a straight ramp variant for the 300 ms reconnect fade-in.
 */
internal object TunerCrossfade {
    const val SWITCH_FADE_OUT_MS = 250L
    const val SWITCH_FADE_IN_MS = 400L
    const val RECONNECT_FADE_IN_MS = 300L

    fun fadeOutGain(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return kotlin.math.cos(p * Math.PI.toFloat() / 2f)
    }

    fun fadeInGain(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return kotlin.math.sin(p * Math.PI.toFloat() / 2f)
    }

    /** Equal-power pair at [progress]: (outgoing, incoming), squares sum to ~1. */
    fun equalPower(progress: Float): Pair<Float, Float> =
        fadeOutGain(progress) to fadeInGain(progress)

    /** Linear-in-progress reconnect ramp: 0 at start, 1 at [durationMs]. */
    fun reconnectGain(elapsedMs: Long, durationMs: Long = RECONNECT_FADE_IN_MS): Float {
        if (durationMs <= 0L) return 1f
        return (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}
