package lt.radijas.tv

import androidx.media3.common.Player
import lt.radijas.tv.player.TrackTitleState
import lt.radijas.tv.player.shouldClearTrackTitle
import lt.radijas.tv.player.shouldRestartStream
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Task 5 title lifecycle: the shown song must survive brief RECONNECTING hiccups but
 * clear on STATE_ENDED, explicit stop/switch, and 30s NO_CONNECTION silence.
 */
class TrackTitlePolicyTest {

    @After
    fun tearDown() {
        TrackTitleState.clear()
    }

    @Test
    fun `restart guard skips when not playWhenReady`() {
        assertFalse(shouldRestartStream(playWhenReady = false))
        assertTrue(shouldRestartStream(playWhenReady = true))
    }

    @Test
    fun `title clears on STATE_ENDED but not on buffering`() {
        assertTrue(shouldClearTrackTitle(Player.STATE_ENDED, silentForMs = 0L))
        assertFalse(shouldClearTrackTitle(Player.STATE_BUFFERING, silentForMs = 0L))
        assertFalse(shouldClearTrackTitle(Player.STATE_READY, silentForMs = 0L))
    }

    @Test
    fun `title is preserved during brief reconnecting`() {
        assertFalse(shouldClearTrackTitle(Player.STATE_BUFFERING, silentForMs = 5_000L))
        assertFalse(shouldClearTrackTitle(Player.STATE_IDLE, silentForMs = 29_999L))
    }

    @Test
    fun `title clears after 30s no-connection silence`() {
        // NO_CONNECTION_AFTER_MS is 30_000 (PlayerStatus.kt).
        assertTrue(shouldClearTrackTitle(Player.STATE_IDLE, silentForMs = 30_000L))
        assertTrue(shouldClearTrackTitle(Player.STATE_BUFFERING, silentForMs = 45_000L))
        assertFalse(shouldClearTrackTitle(Player.STATE_IDLE, silentForMs = 0L))
    }

    @Test
    fun `clearing an empty title state is a no-op`() {
        TrackTitleState.clear()
        assertTrue(TrackTitleState.title.value == null)
        // Double clear (stop + transition race) must stay safe.
        TrackTitleState.clear()
        assertTrue(TrackTitleState.title.value == null)
    }
}
