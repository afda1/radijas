package lt.radijas.tv.player

import androidx.media3.exoplayer.audio.AudioSink
import kotlin.math.pow

/**
 * Restores beat contrast on heavily compressed commercial radio by tracking a rolling floor and
 * ceiling per frequency band, gating silence, and applying fast-attack / smooth-release shaping.
 */
internal class AdaptiveBandNormalizer {
    private class BandState(
        var floor: Float = 0f,
        var ceiling: Float = MIN_CEILING,
        var smoothed: Float = 0f
    ) {
        fun reset() {
            floor = 0f
            ceiling = MIN_CEILING
            smoothed = 0f
        }
    }

    private val bassState = BandState()
    private val midState = BandState()
    private val trebleState = BandState()

    fun process(raw: AudioBands): AudioBands = AudioBands(
        bass = updateBand(bassState, raw.bass),
        mid = updateBand(midState, raw.mid),
        treble = updateBand(trebleState, raw.treble)
    )

    fun reset() {
        bassState.reset()
        midState.reset()
        trebleState.reset()
    }

    private fun updateBand(state: BandState, value: Float): Float {
        val target = if (value < NOISE_GATE) {
            state.floor *= (1f - FLOOR_FALL_ALPHA)
            state.ceiling = (state.ceiling + (MIN_CEILING - state.ceiling) * CEILING_FALL_ALPHA)
                .coerceAtLeast(MIN_CEILING)
            0f
        } else {
            if (state.floor == 0f) {
                state.floor = value * 0.7f
            } else {
                val floorAlpha = if (value < state.floor) FLOOR_FALL_ALPHA else FLOOR_RISE_ALPHA
                state.floor += (value - state.floor) * floorAlpha
            }
            val ceilingTarget = value * CEILING_HEADROOM
            state.ceiling = if (ceilingTarget > state.ceiling) {
                state.ceiling + (ceilingTarget - state.ceiling) * CEILING_RISE_ALPHA
            } else {
                (state.ceiling + (ceilingTarget - state.ceiling) * CEILING_FALL_ALPHA)
                    .coerceAtLeast(MIN_CEILING)
            }
            val baseline = state.floor * BASELINE_WEIGHT
            val span = (state.ceiling - baseline).coerceAtLeast(MIN_SPAN)
            val norm = ((value - baseline) / span).coerceIn(0f, 1f)
            norm.pow(GAMMA)
        }

        val alpha = if (target > state.smoothed) ATTACK_ALPHA else RELEASE_ALPHA
        state.smoothed += (target - state.smoothed) * alpha
        if (state.smoothed < 0.002f) state.smoothed = 0f
        return state.smoothed
    }

    private companion object {
        private const val NOISE_GATE = 0.015f
        private const val MIN_CEILING = 0.12f
        private const val MIN_SPAN = 0.08f
        private const val FLOOR_RISE_ALPHA = 0.012f
        private const val FLOOR_FALL_ALPHA = 0.06f
        private const val CEILING_HEADROOM = 1.45f
        private const val CEILING_RISE_ALPHA = 0.25f
        private const val CEILING_FALL_ALPHA = 0.008f
        private const val BASELINE_WEIGHT = 0.65f
        private const val GAMMA = 1.4f
        private const val ATTACK_ALPHA = 0.72f
        private const val RELEASE_ALPHA = 0.26f
    }
}

/**
 * Buffers timestamped FFT band snapshots until the hardware [AudioSink] playback clock reaches
 * each snapshot's presentation time, compensating for AudioTrack and HAL/HDMI latency.
 */
internal class AudioLevelTimeline {
    private data class TimedAudioBands(
        val playAtUs: Long,
        val bands: AudioBands
    )

    private val queue = ArrayDeque<TimedAudioBands>(MAX_ENTRIES)

    fun enqueue(playAtUs: Long, bands: AudioBands) {
        if (queue.isNotEmpty() && queue.last().playAtUs > playAtUs + BACKWARD_JUMP_US) {
            queue.clear()
        }
        while (queue.size >= MAX_ENTRIES) {
            queue.removeFirst()
        }
        queue.addLast(TimedAudioBands(playAtUs, bands))
    }

    fun pollForPosition(playbackPositionUs: Long): AudioBands? {
        if (playbackPositionUs == AudioSink.CURRENT_POSITION_NOT_SET || queue.isEmpty()) return null
        if (queue.first().playAtUs - playbackPositionUs > MAX_AHEAD_US) {
            queue.clear()
            return null
        }
        var latestDue: AudioBands? = null
        while (queue.isNotEmpty() && queue.first().playAtUs <= playbackPositionUs) {
            latestDue = queue.removeFirst().bands
        }
        return latestDue
    }

    fun clear() {
        queue.clear()
    }

    companion object {
        const val MAX_ENTRIES = 192
        private const val MAX_AHEAD_US = 3_000_000L
        private const val BACKWARD_JUMP_US = 100_000L
    }
}
