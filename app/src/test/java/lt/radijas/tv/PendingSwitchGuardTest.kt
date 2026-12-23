package lt.radijas.tv

import lt.radijas.tv.player.PendingSwitchGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingSwitchGuardTest {

    @Test
    fun `ignores outgoing station events during fade until target arrives`() {
        val guard = PendingSwitchGuard(timeoutMs = 3_000L)
        guard.startSwitch(targetStationId = "m1", currentControllerMediaId = "lietus", nowMs = 1_000L)

        assertTrue(guard.shouldIgnoreOutgoingEvent("lietus", playWhenReady = true, hasError = false, nowMs = 1_016L))
        assertTrue(guard.shouldIgnoreOutgoingEvent("lietus", playWhenReady = true, hasError = false, nowMs = 1_250L))
        // Target arrives: accept and clear guard.
        assertFalse(guard.shouldIgnoreOutgoingEvent("m1", playWhenReady = true, hasError = false, nowMs = 1_400L))
        // Subsequent events for the old station are no longer suppressed.
        assertFalse(guard.shouldIgnoreOutgoingEvent("lietus", playWhenReady = true, hasError = false, nowMs = 1_500L))
    }

    @Test
    fun `ignores transient null mediaId while switching unless errored`() {
        val guard = PendingSwitchGuard(timeoutMs = 3_000L)
        guard.startSwitch(targetStationId = "m1", currentControllerMediaId = "lietus", nowMs = 1_000L)

        assertTrue(guard.shouldIgnoreOutgoingEvent(null, playWhenReady = true, hasError = false, nowMs = 1_100L))
        assertFalse(guard.shouldIgnoreOutgoingEvent(null, playWhenReady = true, hasError = true, nowMs = 1_150L))
    }

    @Test
    fun `handles rapid A to B to C switch by suppressing both A and B until C arrives`() {
        val guard = PendingSwitchGuard(timeoutMs = 3_000L)
        guard.startSwitch(targetStationId = "m1", currentControllerMediaId = "lietus", nowMs = 1_000L)
        guard.startSwitch(targetStationId = "zip", currentControllerMediaId = "m1", nowMs = 1_100L)

        assertTrue(guard.shouldIgnoreOutgoingEvent("lietus", playWhenReady = true, hasError = false, nowMs = 1_200L))
        assertTrue(guard.shouldIgnoreOutgoingEvent("m1", playWhenReady = true, hasError = false, nowMs = 1_250L))
        assertFalse(guard.shouldIgnoreOutgoingEvent("zip", playWhenReady = true, hasError = false, nowMs = 1_400L))
    }

    @Test
    fun `handles rapid A to B to A switch back without suppressing A`() {
        val guard = PendingSwitchGuard(timeoutMs = 3_000L)
        guard.startSwitch(targetStationId = "m1", currentControllerMediaId = "lietus", nowMs = 1_000L)
        guard.startSwitch(targetStationId = "lietus", currentControllerMediaId = "m1", nowMs = 1_100L)

        assertFalse(guard.shouldIgnoreOutgoingEvent("lietus", playWhenReady = true, hasError = false, nowMs = 1_150L))
    }

    @Test
    fun `allows unrelated external station to take over immediately`() {
        val guard = PendingSwitchGuard(timeoutMs = 3_000L)
        guard.startSwitch(targetStationId = "m1", currentControllerMediaId = "lietus", nowMs = 1_000L)

        assertFalse(guard.shouldIgnoreOutgoingEvent("goldfm", playWhenReady = true, hasError = false, nowMs = 1_150L))
        // Guard was cleared by external takeover.
        assertFalse(guard.shouldIgnoreOutgoingEvent("lietus", playWhenReady = true, hasError = false, nowMs = 1_200L))
    }

    @Test
    fun `clears on pause and on timeout`() {
        val pauseGuard = PendingSwitchGuard(timeoutMs = 3_000L)
        pauseGuard.startSwitch(targetStationId = "m1", currentControllerMediaId = "lietus", nowMs = 1_000L)
        assertFalse(pauseGuard.shouldIgnoreOutgoingEvent("lietus", playWhenReady = false, hasError = false, nowMs = 1_100L))
        assertFalse(pauseGuard.shouldIgnoreOutgoingEvent("lietus", playWhenReady = true, hasError = false, nowMs = 1_200L))

        val timeoutGuard = PendingSwitchGuard(timeoutMs = 3_000L)
        timeoutGuard.startSwitch(targetStationId = "m1", currentControllerMediaId = "lietus", nowMs = 1_000L)
        assertFalse(timeoutGuard.shouldIgnoreOutgoingEvent("lietus", playWhenReady = true, hasError = false, nowMs = 4_000L))
    }
}
