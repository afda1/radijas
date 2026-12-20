package lt.radijas.tv

import android.view.KeyEvent
import lt.radijas.tv.ui.PreviousStationHistory
import lt.radijas.tv.ui.channelForDigitKey
import lt.radijas.tv.ui.channelNumberFor
import lt.radijas.tv.ui.nextStationId
import lt.radijas.tv.ui.previousStationIdIn
import lt.radijas.tv.ui.stationIdForChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TunerRemotePolicyTest {

    private val ids = listOf(
        "lietus", "m1", "rc", "relax", "goldfm", "plus",
        "zip", "powerhit", "ehr", "rock", "powerhitgold"
    )

    @Test
    fun `digits map 1-9 and 0 to channel 10`() {
        assertEquals(1, channelForDigitKey(KeyEvent.KEYCODE_1))
        assertEquals(9, channelForDigitKey(KeyEvent.KEYCODE_9))
        assertEquals(10, channelForDigitKey(KeyEvent.KEYCODE_0))
        assertNull(channelForDigitKey(KeyEvent.KEYCODE_DPAD_UP))
    }

    @Test
    fun `channel helpers wrap 11 to 1`() {
        assertEquals(6, channelNumberFor(ids, "plus"))
        assertEquals("lietus", stationIdForChannel(ids, 1))
        assertNull(stationIdForChannel(ids, 12))
        assertEquals("m1", nextStationId(ids, "lietus"))
        assertEquals("lietus", nextStationId(ids, "powerhitgold"))
        assertEquals("powerhitgold", previousStationIdIn(ids, "lietus"))
    }

    @Test
    fun `previous history is 1-deep and consumed once`() {
        val history = PreviousStationHistory()
        history.recordDeparture("lietus")
        assertEquals("lietus", history.previousStationId)
        assertEquals("lietus", history.consume())
        assertNull(history.consume())
    }

    @Test
    fun `blind tune keys consume in screen-off without waking`() {
        listOf(
            KeyEvent.KEYCODE_CHANNEL_UP,
            KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_1,
            KeyEvent.KEYCODE_0,
        ).forEach { code ->
            assertEquals(
                "key $code down in screen-off",
                ScreenOffAction.CONSUME,
                screenOffAction(KeyEvent.ACTION_DOWN, screenOff = true, keyCode = code),
            )
            assertEquals(
                "key $code up in screen-off must not wake",
                ScreenOffAction.CONSUME,
                screenOffAction(KeyEvent.ACTION_UP, screenOff = true, keyCode = code),
            )
        }
    }

    @Test
    fun `volume passes and toggle keys wake on release in screen-off`() {
        assertEquals(
            ScreenOffAction.PASS,
            screenOffAction(KeyEvent.ACTION_DOWN, true, KeyEvent.KEYCODE_VOLUME_UP),
        )
        assertEquals(
            ScreenOffAction.TOGGLE_SCREEN_OFF,
            screenOffAction(KeyEvent.ACTION_DOWN, true, KeyEvent.KEYCODE_PROG_RED),
        )
        assertEquals(
            ScreenOffAction.CONSUME,
            screenOffAction(KeyEvent.ACTION_UP, true, KeyEvent.KEYCODE_PROG_RED),
        )
        // Lit toggle is handled by PROG_RED only; MENU stays untouched so TV menu doesn't blank the screen.
        assertEquals(
            ScreenOffAction.TOGGLE_SCREEN_OFF,
            screenOffAction(KeyEvent.ACTION_DOWN, false, KeyEvent.KEYCODE_PROG_RED),
        )
        assertEquals(
            ScreenOffAction.PASS,
            screenOffAction(KeyEvent.ACTION_DOWN, false, KeyEvent.KEYCODE_MENU),
        )
    }
}
