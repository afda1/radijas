package lt.radijas.tv

import android.view.KeyEvent
import lt.radijas.tv.ScreenOffAction.CONSUME
import lt.radijas.tv.ScreenOffAction.CONSUME_AND_WAKE
import lt.radijas.tv.ScreenOffAction.PASS
import lt.radijas.tv.ui.PlayerStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The remote key rules for the black screen. The dangerous case is the wake press: if the screen
 * were restored on DOWN, the matching UP would reach the station tile and start a station the
 * user only wanted to wake the TV with.
 */
class ScreenOffPolicyTest {
    @Test
    fun `while the screen is off every key is consumed and the press wakes on release`() {
        assertEquals(CONSUME, screenOffAction(KeyEvent.ACTION_DOWN, screenOff = true))
        assertEquals(CONSUME_AND_WAKE, screenOffAction(KeyEvent.ACTION_UP, screenOff = true))
    }

    @Test
    fun `while the screen is on every key goes to the app`() {
        assertEquals(PASS, screenOffAction(KeyEvent.ACTION_DOWN, screenOff = false))
        assertEquals(PASS, screenOffAction(KeyEvent.ACTION_UP, screenOff = false))
    }

    @Test
    fun `volume and mute keys pass through without waking the black screen`() {
        listOf(
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE
        ).forEach { keyCode ->
            assertEquals(PASS, screenOffAction(KeyEvent.ACTION_DOWN, screenOff = true, keyCode = keyCode))
            assertEquals(PASS, screenOffAction(KeyEvent.ACTION_UP, screenOff = true, keyCode = keyCode))
        }
    }

    @Test
    fun `auto screen off timeout is three minutes`() {
        assertEquals(3 * 60_000L, AUTO_SCREEN_OFF_MS)
    }

    @Test
    fun `auto screen off runs only while foregrounded, lit and playing`() {
        assertTrue(shouldAutoScreenOff(screenOff = false, isResumed = true, status = PlayerStatus.PLAYING))
    }

    @Test
    fun `auto screen off does not run when already dimmed or not foregrounded`() {
        assertFalse(shouldAutoScreenOff(screenOff = true, isResumed = true, status = PlayerStatus.PLAYING))
        assertFalse(shouldAutoScreenOff(screenOff = false, isResumed = false, status = PlayerStatus.PLAYING))
    }

    @Test
    fun `auto screen off stays off while connecting, reconnecting, paused or without connection`() {
        listOf(
            PlayerStatus.CONNECTING,
            PlayerStatus.RECONNECTING,
            PlayerStatus.NO_CONNECTION,
            PlayerStatus.PAUSED
        ).forEach { status ->
            assertFalse(shouldAutoScreenOff(screenOff = false, isResumed = true, status = status))
        }
    }
}
