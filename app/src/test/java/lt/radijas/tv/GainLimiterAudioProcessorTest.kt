package lt.radijas.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import lt.radijas.tv.player.GainLimiterAudioProcessor
import lt.radijas.tv.player.TunerCrossfade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Radijas 2.0 Track A2: per-station gain + soft peak limiter. */
@RunWith(RobolectricTestRunner::class)
class GainLimiterAudioProcessorTest {

    private fun pcm16(vararg samples: Short): ByteBuffer {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buf.putShort(it) }
        buf.flip()
        return buf
    }

    private fun shortAt(buf: ByteBuffer, index: Int): Short =
        buf.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply { position(index * 2) }.short

    private fun configured(gainDb: Float = 0f): GainLimiterAudioProcessor {
        val processor = GainLimiterAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        if (gainDb != 0f) processor.setGainDb(gainDb)
        return processor
    }

    private fun drive(processor: GainLimiterAudioProcessor, samples: ShortArray, buffers: Int = 400): ByteArray {
        // Feed the same samples repeatedly so the smoothed gain fully ramps.
        repeat(buffers) {
            processor.queueInput(pcm16(*samples))
            processor.getOutput()
        }
        val out = ByteArray(samples.size * 2)
        processor.queueInput(pcm16(*samples))
        val produced = processor.getOutput()
        produced.get(out)
        return out
    }

    private fun shorts(bytes: ByteArray): List<Short> =
        (0 until bytes.size / 2).map { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).apply { position(it * 2) }.short }

    @Test
    fun `zero dB is a bit exact passthrough below the limiter knee`() {
        val processor = configured(0f)
        val input = shortArrayOf(0, 1000, -1000, 10000, -10000, 27000, -27000)
        val out = shorts(drive(processor, input, buffers = 1))
        assertEquals(input.toList(), out)
    }

    @Test
    fun `negative gain attenuates without clipping`() {
        val processor = configured(-6f)
        val input = shortArrayOf(20000, -20000, 10000, -10000)
        val out = shorts(drive(processor, input))
        val expected = (20000 * 0.5011872f).toInt()
        assertTrue(
            "20000 at -6dB should land near $expected, got ${out[0]}",
            abs(out[0].toInt() - expected) < 450
        )
        assertTrue("attenuated samples must stay finite/small", out.all { abs(it.toInt()) <= 20000 })
    }

    @Test
    fun `positive gain ramps smoothly and soft limits above the knee`() {
        val processor = configured(6f)
        val input = shortArrayOf(20000, -20000)
        val out = shorts(drive(processor, input))
        // +6dB of 20000 would be ~39900 (hard clip); the limiter must keep it <= ceiling.
        val ceilingShort = (GainLimiterAudioProcessor.CEILING * 32767).toInt()
        assertTrue("soft-limited ${out[0]} must be <= ceiling $ceilingShort", out[0].toInt() in 0..ceilingShort)
        assertTrue("limited output must remain loud, got ${out[0]}", out[0] > 25000)
        assertTrue("limiter is symmetric within rounding", abs(out[0].toInt() + out[1].toInt()) <= 1)
    }

    @Test
    fun `softLimit is linear below knee, bounded above, and never NaN`() {
        assertEquals(0.5, GainLimiterAudioProcessor.softLimit(0.5), 1e-9)
        assertEquals(-0.85, GainLimiterAudioProcessor.softLimit(-0.85), 1e-9)
        listOf(0.86, 0.95, 1.0, 1.5, 2.0, 10.0).forEach { x ->
            val y = GainLimiterAudioProcessor.softLimit(x)
            assertTrue("softLimit($x) finite", y.isFinite())
            assertTrue("softLimit($x)=$y must stay <= CEILING", y <= GainLimiterAudioProcessor.CEILING)
            assertTrue("softLimit($x)=$y must stay > knee", y > GainLimiterAudioProcessor.LIMIT_THRESHOLD)
            assertEquals(GainLimiterAudioProcessor.softLimit(-x), -y, 1e-12)
        }
    }

    @Test
    fun `gain ramp is monotonic with no clicks on setGainDb`() {
        val processor = configured(0f)
        processor.setGainDb(-12f)
        val samples = ShortArray(64) { 16000 }
        val levels = mutableListOf<Int>()
        repeat(40) {
            processor.queueInput(pcm16(*samples))
            val out = processor.getOutput()
            levels.add(shortAt(out, 0).toInt())
        }
        // First sample of each buffer must move monotonically toward the attenuated level.
        assertTrue("ramp should start near full scale, got $levels", levels.first() > 12000)
        assertTrue("ramp should end attenuated, got $levels", levels.last() < 6000)
        assertTrue(
            "ramp must be monotonic non-increasing (no clicks), got $levels",
            levels.zipWithNext().all { (a, b) -> b <= a + 1 }
        )
    }

    @Test
    fun `non PCM16 formats are rejected cleanly`() {
        val processor = GainLimiterAudioProcessor()
        var rejected = false
        try {
            processor.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT))
        } catch (expected: AudioProcessor.UnhandledAudioFormatException) {
            rejected = true
        }
        assertTrue("PCM_FLOAT must be rejected, not misread as PCM16", rejected)
        assertFalse(processor.isActive)
    }

    @Test
    fun `equal power crossfade keeps constant loudness`() {
        listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { t ->
            val (out, incoming) = TunerCrossfade.equalPower(t)
            val power = out * out + incoming * incoming
            assertEquals("t=$t power", 1.0f, power, 0.001f)
            assertTrue("gains finite at t=$t", out.isFinite() && incoming.isFinite())
        }
        assertEquals(1f, TunerCrossfade.fadeOutGain(0f), 0.01f)
        assertEquals(0f, TunerCrossfade.fadeOutGain(1f), 0.01f)
        assertEquals(0f, TunerCrossfade.fadeInGain(0f), 0.01f)
        assertEquals(1f, TunerCrossfade.fadeInGain(1f), 0.01f)
        // Out-of-range progress clamps instead of overshooting.
        assertEquals(1f, TunerCrossfade.fadeInGain(2f), 0.01f)
        assertEquals(1f, TunerCrossfade.fadeOutGain(-1f), 0.01f)
    }

    @Test
    fun `reconnect fade in ramps over 300ms`() {
        assertEquals(0f, TunerCrossfade.reconnectGain(0L), 0.001f)
        assertEquals(0.5f, TunerCrossfade.reconnectGain(150L), 0.001f)
        assertEquals(1f, TunerCrossfade.reconnectGain(300L), 0.001f)
        assertEquals(1f, TunerCrossfade.reconnectGain(10_000L), 0.001f)
        assertEquals(650L, TunerCrossfade.SWITCH_FADE_OUT_MS + TunerCrossfade.SWITCH_FADE_IN_MS)
    }

    @Test
    fun `empty buffers and reset are safe`() {
        val processor = configured(-3f)
        processor.queueInput(ByteBuffer.allocate(0))
        assertFalse(processor.getOutput().hasRemaining())
        processor.reset()
        // P0-1: reset preserves the station gain instead of snapping back to 0 dB.
        assertEquals(-3f, processor.gainDb(), 0.01f)
    }

    @Test
    fun `queueInput fully consumes the input buffer`() {
        // P0-1 (Gemini critique): BaseAudioProcessor subclasses must advance the
        // caller's position past every sample read, or the sink re-queues forever.
        val processor = configured(0f)
        val input = pcm16(1000, -1000, 2000, -2000)
        assertTrue(input.hasRemaining())
        processor.queueInput(input)
        assertFalse("input must be fully consumed after queueInput", input.hasRemaining())
        assertEquals(8, input.position())
    }

    @Test
    fun `gain survives reset`() {
        val processor = configured(-3f)
        assertEquals(-3f, processor.gainDb(), 0.01f)
        processor.reset()
        assertEquals(-3f, processor.gainDb(), 0.01f)
        // And audio after reset is still attenuated (smoothed gain snapped to target).
        val out = shorts(drive(processor, shortArrayOf(20000), buffers = 1))
        assertTrue("post-reset sample must stay attenuated, got ${out[0]}", out[0] in 12000..16000)
    }
}
