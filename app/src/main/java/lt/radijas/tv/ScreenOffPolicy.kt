package lt.radijas.tv

import android.view.KeyEvent
import lt.radijas.tv.ui.PlayerStatus

/** Idle time while playing before the screen dims automatically into the ambient clock mode. */
internal const val AUTO_SCREEN_OFF_MS = 3 * 60_000L

/**
 * Whether the inactivity timer should count toward automatic screen dimming.
 *
 * Only counts while the app is visible, the screen is still lit, and audio is actually playing:
 * error or connecting states stay visible so the viewer is not left staring at a dark clock
 * over a silent television.
 */
internal fun shouldAutoScreenOff(
    screenOff: Boolean,
    isResumed: Boolean,
    status: PlayerStatus
): Boolean = !screenOff && isResumed && status == PlayerStatus.PLAYING

/** What happens to one remote key event while the black screen may be up. */
internal enum class ScreenOffAction {
    /** Hand the event to the app. */
    PASS,

    /** Swallow it; the screen stays off. */
    CONSUME,

    /** Swallow it and turn the screen back on. */
    CONSUME_AND_WAKE,

    /** Wake the screen and hand the event to the app. */
    CONSUME_AND_TOGGLE_OFF,

    /** Toggle screen-off (PROG_RED / MENU) lit or dark; handled in dispatchKeyEvent. */
    TOGGLE_SCREEN_OFF
}

/** Keys that toggle screen-off directly (red key / menu key on TV remotes). */
internal fun isScreenOffToggleKey(keyCode: Int): Boolean =
    keyCode == KeyEvent.KEYCODE_PROG_RED || keyCode == KeyEvent.KEYCODE_MENU

/** Blind tuning keys that must work in screen-off mode without waking the display. */
internal fun isBlindTuneKey(keyCode: Int): Boolean =
    keyCode == KeyEvent.KEYCODE_CHANNEL_UP ||
        keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN ||
        keyCode == KeyEvent.KEYCODE_MEDIA_NEXT ||
        keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS ||
        lt.radijas.tv.ui.channelForDigitKey(keyCode) != null

internal fun isMediaPassThroughKey(keyCode: Int): Boolean =
    keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
        keyCode == KeyEvent.KEYCODE_MEDIA_PLAY ||
        keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE ||
        keyCode == KeyEvent.KEYCODE_MEDIA_STOP

/**
 * Screen-off key policy (Tuner Light blind operation):
 * - Volume/mute always pass (adjust loudness in the dark).
 * - CH± / MEDIA_NEXT/PREV / digits tune blindly: consumed, screen stays off.
 * - PROG_RED / MENU toggle screen-off immediately (wake on release when off).
 * - Every other key is swallowed and the wake happens on release: waking on DOWN
 *   would let the matching UP reach a station tile and start a station the user
 *   never asked for.
 */
internal fun screenOffAction(
    action: Int,
    screenOff: Boolean,
    keyCode: Int = KeyEvent.KEYCODE_UNKNOWN
): ScreenOffAction = when {
    // Single source of truth for PROG_RED/MENU, lit or dark.
    isScreenOffToggleKey(keyCode) ->
        if (action == KeyEvent.ACTION_DOWN) ScreenOffAction.TOGGLE_SCREEN_OFF
        else ScreenOffAction.CONSUME
    !screenOff -> ScreenOffAction.PASS
    keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
        keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
        keyCode == KeyEvent.KEYCODE_VOLUME_MUTE -> ScreenOffAction.PASS
    isMediaPassThroughKey(keyCode) -> ScreenOffAction.PASS
    isBlindTuneKey(keyCode) -> ScreenOffAction.CONSUME
    action == KeyEvent.ACTION_UP -> ScreenOffAction.CONSUME_AND_WAKE
    else -> ScreenOffAction.CONSUME
}
