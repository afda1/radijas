package lt.radijas.tv

import androidx.media3.common.C
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import lt.radijas.tv.player.AdaptiveBandNormalizer
import lt.radijas.tv.player.AudioBands
import lt.radijas.tv.player.AudioLevelState
import lt.radijas.tv.player.AudioLevelTimeline
import lt.radijas.tv.player.SynchronizedAudioLevelTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AudioBandDynamicsTest {
    private fun toneBuffer(frames: Int): ByteBuffer {
        val buf = ByteBuffer.allocate(frames * 2 * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) {
            buf.putShort(8000)
            buf.putShort(8000)
        }
        buf.flip()
        return buf
    }

    @Test
    fun `silence produces zero bands`() {
        val normalizer = AdaptiveBandNormalizer()
        val out = normalizer.process(AudioBands(0.01f, 0.005f, 0f))
        assertEquals(AudioBands(0f, 0f, 0f), out)
    }

    @Test
    fun `steady compressed audio leaves headroom and beats pop clearly`() {
        val normalizer = AdaptiveBandNormalizer()
        var steady = AudioBands(0f, 0f, 0f)
        repeat(60) {
            steady = normalizer.process(AudioBands(0.35f, 0.35f, 0.35f))
        }
        assertTrue("steady compressed level must stay below saturation (${steady.bass})", steady.bass < 0.45f)

        val beat = normalizer.process(AudioBands(0.68f, 0.35f, 0.35f))
        assertTrue("beat spike must jump high (${beat.bass})", beat.bass > 0.70f)
        assertTrue(
            "beat must show >= 2x contrast over steady (${beat.bass} vs ${steady.bass})",
            beat.bass >= steady.bass * 2.0f
        )
        assertTrue("unexcited mid band stays low (${beat.mid})", beat.mid < 0.45f)
    }

    @Test
    fun `levels decay toward zero after silence follows loud audio`() {
        val normalizer = AdaptiveBandNormalizer()
        repeat(20) {
            normalizer.process(AudioBands(0.5f, 0.5f, 0.5f))
        }
        var decayed = AudioBands(1f, 1f, 1f)
        repeat(25) {
            decayed = normalizer.process(AudioBands(0f, 0f, 0f))
        }
        assertTrue("bass should decay near zero (${decayed.bass})", decayed.bass < 0.05f)
        assertTrue("mid should decay near zero (${decayed.mid})", decayed.mid < 0.05f)
        assertTrue("treble should decay near zero (${decayed.treble})", decayed.treble < 0.05f)
    }

    @Test
    fun `reset clears learned state back to zero`() {
        val normalizer = AdaptiveBandNormalizer()
        repeat(20) {
            normalizer.process(AudioBands(0.6f, 0.6f, 0.6f))
        }
        normalizer.reset()
        assertEquals(AudioBands(0f, 0f, 0f), normalizer.process(AudioBands(0f, 0f, 0f)))
    }

    @Test
    fun `timeline holds entries until hardware position reaches them and drops consumed items`() {
        val timeline = AudioLevelTimeline()
        val target = AudioBands(0.8f, 0.4f, 0.2f)
        timeline.enqueue(700_000L, target)

        assertNull(timeline.pollForPosition(AudioSink.CURRENT_POSITION_NOT_SET))
        assertNull(timeline.pollForPosition(500_000L))
        assertEquals(target, timeline.pollForPosition(700_000L))
        assertNull(timeline.pollForPosition(700_000L))
    }

    @Test
    fun `timeline coalesces multiple due entries and preserves future ones`() {
        val timeline = AudioLevelTimeline()
        val first = AudioBands(0.2f, 0.2f, 0.2f)
        val second = AudioBands(0.6f, 0.5f, 0.4f)
        val third = AudioBands(0.9f, 0.8f, 0.7f)

        timeline.enqueue(100_000L, first)
        timeline.enqueue(200_000L, second)
        timeline.enqueue(300_000L, third)

        assertEquals(second, timeline.pollForPosition(250_000L))
        assertNull(timeline.pollForPosition(250_000L))
        assertEquals(third, timeline.pollForPosition(300_000L))
    }

    @Test
    fun `timeline evicts oldest entries beyond capacity and clear empties queue`() {
        val timeline = AudioLevelTimeline()
        val total = AudioLevelTimeline.MAX_ENTRIES + 25
        for (i in 0 until total) {
            timeline.enqueue(i * 10_000L, AudioBands(i / total.toFloat(), 0f, 0f))
        }
        val expectedLatest = AudioBands((total - 1) / total.toFloat(), 0f, 0f)
        assertEquals(expectedLatest, timeline.pollForPosition((total - 1) * 10_000L))

        timeline.enqueue(9_999_000L, expectedLatest)
        timeline.clear()
        assertNull(timeline.pollForPosition(10_000_000L))
    }

    // --- Task 4: SynchronizedAudioLevelTracker throttling / locking / float guard ---

    @Test
    fun `tracker throttles analysis to at least 33ms playAt intervals while advancing frames`() {
        val tracker = SynchronizedAudioLevelTracker()
        tracker.bufferSink.flush(44_100, 2, C.ENCODING_PCM_16BIT)
        tracker.onSinkHandleBuffer(0L)
        // 8 buffers of 441 frames ~= 10ms each: only ~every 4th may be analyzed.
        repeat(8) { tracker.bufferSink.handleBuffer(toneBuffer(441)) }
        val delivered = mutableListOf<Long>()
        var pos = 0L
        repeat(40) {
            tracker.onPlaybackPositionUs(pos)
            val now = AudioLevelState.levels.value.updatedAt
            if (delivered.lastOrNull() != now && now > 0L) delivered.add(now)
            pos += 10_000L
        }
        assertTrue("expected a few timeline deliveries, got $delivered", delivered.size in 1..3)
    }

    @Test
    fun `tracker tolerates concurrent buffer position and flush calls`() {
        val tracker = SynchronizedAudioLevelTracker()
        tracker.bufferSink.flush(44_100, 2, C.ENCODING_PCM_16BIT)
        val errors = ConcurrentLinkedQueue<Throwable>()
        val pool = Executors.newFixedThreadPool(2)
        val writer = Runnable {
            try {
                repeat(300) { tracker.bufferSink.handleBuffer(toneBuffer(512)) }
            } catch (t: Throwable) {
                errors.add(t)
            }
        }
        val reader = Runnable {
            try {
                repeat(300) { i ->
                    tracker.onSinkHandleBuffer(i * 10_000L)
                    tracker.onPlaybackPositionUs(i * 10_000L)
                    if (i % 100 == 0) tracker.bufferSink.flush(44_100, 2, C.ENCODING_PCM_16BIT)
                }
            } catch (t: Throwable) {
                errors.add(t)
            }
        }
        pool.submit(writer)
        pool.submit(reader)
        pool.shutdown()
        assertTrue("concurrent calls must not throw: $errors", pool.awaitTermination(60, TimeUnit.SECONDS))
        assertTrue("concurrent calls must not throw: $errors", errors.isEmpty())
    }

    @Test
    fun `tracker ignores PCM float flush cleanly`() {
        val tracker = SynchronizedAudioLevelTracker()
        AudioLevelState.clear()
        tracker.bufferSink.flush(44_100, 2, C.ENCODING_PCM_FLOAT)
        assertEquals(0L, AudioLevelState.levels.value.updatedAt)
        // Buffers after a float flush must not emit garbage levels.
        tracker.bufferSink.handleBuffer(toneBuffer(512))
        tracker.onPlaybackPositionUs(0L)
        assertEquals(0L, AudioLevelState.levels.value.updatedAt)
        assertEquals(AudioBands(0f, 0f, 0f).let { listOf(0f, 0f, 0f) }, AudioLevelState.levels.value.values)
    }
}
