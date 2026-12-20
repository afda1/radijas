package lt.radijas.tv.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class AudioLevels(val values: List<Float> = listOf(0f, 0f, 0f), val updatedAt: Long = 0) {
    val bass: Float get() = values.getOrElse(0) { 0f }
    val mid: Float get() = values.getOrElse(1) { 0f }
    val treble: Float get() = values.getOrElse(2) { 0f }
}

/** No PCM is stored or transmitted. Only three frequency-band energies cross into the UI. */
internal object AudioLevelState {
    private val mutable = MutableStateFlow(AudioLevels())
    val levels = mutable.asStateFlow()
    fun clear() { mutable.value = AudioLevels() }
    fun publish(level: Float, now: Long) {
        mutable.value = AudioLevels(mutable.value.values.drop(1) + level, now)
    }
    fun publishBands(bass: Float, mid: Float, treble: Float, now: Long) {
        mutable.value = AudioLevels(listOf(bass, mid, treble), now)
    }
}

/**
 * Coordinates PCM FFT analysis in [TeeAudioProcessor] with the downstream [AudioSink]
 * playback clock so UI waves move in sync with the audio actually heard.
 *
 * Task 4 hardening:
 * - Presentation-time throttle: `writtenFrames` advances for *every* buffer, but FFT
 *   analysis (and normalizer/timeline enqueue) runs at most once per
 *   [MIN_ANALYSIS_INTERVAL_US] of `playAtUs`, capping work on the audio thread.
 * - Fine-grained locking: timeline + frame counters are guarded by an internal lock;
 *   the FFT math itself runs *outside* the lock so `getCurrentPositionUs()` polling
 *   never blocks on an FFT.
 * - Non-16-bit encodings (e.g. [C.ENCODING_PCM_FLOAT]) are ignored cleanly: state is
 *   cleared and no levels are emitted instead of misreading float samples as PCM16.
 */
@OptIn(UnstableApi::class)
internal class SynchronizedAudioLevelTracker {
    /**
     * P0-2: only the ACTIVE slot's tracker may publish to / clear [AudioLevelState].
     * The standby player's sink also runs its Tee tap while pre-warming; without this
     * gate both trackers race the singleton flow (standby flushes clear the hero wave,
     * standby timeline polls overwrite live levels with silent-buffer data).
     */
    @Volatile
    var enabled: Boolean = true

    private val analyzer = PcmSpectrumAnalyzer()
    private val normalizer = AdaptiveBandNormalizer()
    private val timeline = AudioLevelTimeline()

    /** Guards timeline + frame counters + anchoring state. Never held during FFT. */
    private val lock = Any()

    private var supported = false
    private var sampleRateHz = 44_100
    private var channelCount = 2
    private var lastPresentationTimeUs = C.TIME_UNSET
    private var streamBaseTimeUs = C.TIME_UNSET
    private var writtenFrames = 0L
    private var lastAnalyzedPlayAtUs = Long.MIN_VALUE
    private var lastPublishedMs = 0L

    val bufferSink: TeeAudioProcessor.AudioBufferSink = object : TeeAudioProcessor.AudioBufferSink {
        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            synchronized(lock) {
                supported = encoding == C.ENCODING_PCM_16BIT
                this@SynchronizedAudioLevelTracker.sampleRateHz = sampleRateHz
                this@SynchronizedAudioLevelTracker.channelCount = channelCount
                streamBaseTimeUs = C.TIME_UNSET
                writtenFrames = 0L
                lastAnalyzedPlayAtUs = Long.MIN_VALUE
                timeline.clear()
                normalizer.reset()
            }
            if (enabled) AudioLevelState.clear()
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            var rate = 0
            var channels = 0
            var playAtUs = C.TIME_UNSET
            var due = false
            synchronized(lock) {
                if (!supported || sampleRateHz <= 0 || channelCount <= 0) return
                val frames = buffer.remaining() / (2 * channelCount)
                if (frames <= 0) return
                rate = sampleRateHz
                channels = channelCount
                if (streamBaseTimeUs == C.TIME_UNSET && lastPresentationTimeUs != C.TIME_UNSET) {
                    streamBaseTimeUs = lastPresentationTimeUs
                    writtenFrames = 0L
                }
                playAtUs = if (streamBaseTimeUs != C.TIME_UNSET) {
                    streamBaseTimeUs + (writtenFrames * 1_000_000L) / sampleRateHz
                } else {
                    C.TIME_UNSET
                }
                // Always advance the playback clock, even when skipping analysis.
                writtenFrames += frames
                due = playAtUs == C.TIME_UNSET ||
                    lastAnalyzedPlayAtUs == Long.MIN_VALUE ||
                    playAtUs - lastAnalyzedPlayAtUs >= MIN_ANALYSIS_INTERVAL_US
                if (due && playAtUs != C.TIME_UNSET) {
                    lastAnalyzedPlayAtUs = playAtUs
                }
            }
            if (!due) return
            // FFT outside the lock: getCurrentPositionUs polling must never block here.
            val raw = analyzer.measureBands(buffer, rate, channels)
            val dynamic = synchronized(lock) {
                val bands = normalizer.process(raw)
                if (playAtUs != C.TIME_UNSET) {
                    timeline.enqueue(playAtUs, bands)
                }
                bands
            }
            if (playAtUs == C.TIME_UNSET) {
                val now = SystemClock.elapsedRealtime()
                val d = dynamic
                var shouldPublish = false
                synchronized(lock) {
                    if (now - lastPublishedMs >= 25L) {
                        lastPublishedMs = now
                        shouldPublish = true
                    }
                }
                if (shouldPublish) {
                    if (enabled) AudioLevelState.publishBands(d.bass, d.mid, d.treble, now)
                }
            }
        }
    }

    fun onSinkHandleBuffer(presentationTimeUs: Long) {
        if (presentationTimeUs == C.TIME_UNSET) return
        synchronized(lock) {
            lastPresentationTimeUs = presentationTimeUs
            if (streamBaseTimeUs != C.TIME_UNSET && sampleRateHz > 0) {
                val expectedUs = streamBaseTimeUs + (writtenFrames * 1_000_000L) / sampleRateHz
                if (abs(presentationTimeUs - expectedUs) > REANCHOR_DRIFT_US) {
                    streamBaseTimeUs = presentationTimeUs
                    writtenFrames = 0L
                    lastAnalyzedPlayAtUs = Long.MIN_VALUE
                    timeline.clear()
                }
            }
        }
    }

    fun onPlaybackPositionUs(positionUs: Long) {
        if (!enabled) return
        if (positionUs == AudioSink.CURRENT_POSITION_NOT_SET) return
        val due = synchronized(lock) { timeline.pollForPosition(positionUs) } ?: return
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) { lastPublishedMs = now }
        AudioLevelState.publishBands(due.bass, due.mid, due.treble, now)
    }

    fun onPause() {
        if (enabled) AudioLevelState.clear()
    }

    fun onReset() {
        synchronized(lock) {
            lastPresentationTimeUs = C.TIME_UNSET
            streamBaseTimeUs = C.TIME_UNSET
            writtenFrames = 0L
            lastAnalyzedPlayAtUs = Long.MIN_VALUE
            timeline.clear()
            normalizer.reset()
        }
        if (enabled) AudioLevelState.clear()
    }

    companion object {
        /** Minimum presentation-time gap between FFT analyses (~30 Hz cap). */
        const val MIN_ANALYSIS_INTERVAL_US = 33_000L
        private const val REANCHOR_DRIFT_US = 250_000L
    }
}

@OptIn(UnstableApi::class)
internal class SynchronizedLevelAudioSink(
    delegate: AudioSink,
    private val tracker: SynchronizedAudioLevelTracker
) : ForwardingAudioSink(delegate) {
    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        tracker.onSinkHandleBuffer(presentationTimeUs)
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val pos = super.getCurrentPositionUs(sourceEnded)
        tracker.onPlaybackPositionUs(pos)
        return pos
    }

    override fun pause() {
        tracker.onPause()
        super.pause()
    }

    override fun flush() {
        tracker.onReset()
        super.flush()
    }

    override fun reset() {
        tracker.onReset()
        super.reset()
    }

    override fun handleDiscontinuity() {
        tracker.onReset()
        super.handleDiscontinuity()
    }
}
