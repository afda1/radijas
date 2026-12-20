package lt.radijas.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-function test, no Android: [RelaunchPolicy] exists so that "should this relaunch restart
 * the stream?" is decided once and can be asserted, instead of living inside an activity callback
 * that only a real TV can exercise.
 */
class RelaunchPolicyTest {

    @Test
    fun `a stopped player restarts the last station`() {
        assertTrue(RelaunchPolicy.shouldRestart("lietus", "lietus", playWhenReady = false))
    }

    @Test
    fun `a stream that is still running is not restarted`() {
        assertFalse(RelaunchPolicy.shouldRestart("lietus", "lietus", playWhenReady = true))
    }

    @Test
    fun `a different station always starts`() {
        assertTrue(RelaunchPolicy.shouldRestart("m1", "lietus", playWhenReady = true))
    }

    @Test
    fun `no station yet always starts`() {
        assertTrue(RelaunchPolicy.shouldRestart("lietus", null, playWhenReady = false))
    }

    @Test
    fun `ensurePlaying adopts an already-playing different station`() {
        // Service is mid-playback (even mid-reconnect, playWhenReady=true) on m1 while
        // the UI asks for lietus: adopt m1 instead of audibly cutting over.
        assertEquals(
            RelaunchDecision.ADOPT_CURRENT,
            RelaunchPolicy.ensureDecision(
                requestedStationId = "lietus",
                currentMediaId = "m1",
                playWhenReady = true
            )
        )
    }

    @Test
    fun `ensurePlaying skips restart for the same station even mid-reconnect`() {
        assertEquals(
            RelaunchDecision.KEEP_CURRENT,
            RelaunchPolicy.ensureDecision(
                requestedStationId = "lietus",
                currentMediaId = "lietus",
                playWhenReady = true
            )
        )
    }

    @Test
    fun `ensurePlaying starts on cold start or stopped player`() {
        assertEquals(
            RelaunchDecision.START_REQUESTED,
            RelaunchPolicy.ensureDecision("lietus", null, playWhenReady = false)
        )
        assertEquals(
            RelaunchDecision.START_REQUESTED,
            RelaunchPolicy.ensureDecision("lietus", "lietus", playWhenReady = false)
        )
        assertEquals(
            RelaunchDecision.START_REQUESTED,
            RelaunchPolicy.ensureDecision("lietus", null, playWhenReady = true)
        )
    }
}
