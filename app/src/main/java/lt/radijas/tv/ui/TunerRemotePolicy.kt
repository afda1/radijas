package lt.radijas.tv.ui

/** Focus must settle this long before standby pre-warms the hovered station (avoids scroll lag). */
internal const val FOCUS_PREWARM_DEBOUNCE_MS = 350L

/** Focus must settle this long before focus-to-tune switches the station (OK still tunes immediately). */
internal const val FOCUS_TUNE_DEBOUNCE_MS = 1_000L

/** Maps a digit keycode to a 1-based channel: KEYCODE_1..9 -> 1..9, KEYCODE_0 -> 10. */
internal fun channelForDigitKey(keyCode: Int): Int? = when (keyCode) {
    android.view.KeyEvent.KEYCODE_1 -> 1
    android.view.KeyEvent.KEYCODE_2 -> 2
    android.view.KeyEvent.KEYCODE_3 -> 3
    android.view.KeyEvent.KEYCODE_4 -> 4
    android.view.KeyEvent.KEYCODE_5 -> 5
    android.view.KeyEvent.KEYCODE_6 -> 6
    android.view.KeyEvent.KEYCODE_7 -> 7
    android.view.KeyEvent.KEYCODE_8 -> 8
    android.view.KeyEvent.KEYCODE_9 -> 9
    android.view.KeyEvent.KEYCODE_0 -> 10
    else -> null
}

/** Resolves the channel number for [stationId] in [orderedIds] (1-based), or null if absent. */
internal fun channelNumberFor(orderedIds: List<String>, stationId: String): Int? {
    val index = orderedIds.indexOf(stationId)
    return if (index >= 0) index + 1 else null
}

/** Station at [channel] (1-based) in [orderedIds], or null when out of range. */
internal fun stationIdForChannel(orderedIds: List<String>, channel: Int): String? =
    orderedIds.getOrNull(channel - 1)

/** Next station id wrapping 11 -> 1, or null when empty/unknown. */
internal fun nextStationId(orderedIds: List<String>, currentId: String?): String? {
    if (orderedIds.isEmpty()) return null
    val index = orderedIds.indexOf(currentId)
    return orderedIds[(index + 1).mod(orderedIds.size)]
}

/** Previous station id wrapping 1 -> 11, or null when empty/unknown. */
internal fun previousStationIdIn(orderedIds: List<String>, currentId: String?): String? {
    if (orderedIds.isEmpty()) return null
    val index = orderedIds.indexOf(currentId)
    val from = if (index < 0) 0 else index
    return orderedIds[(from - 1).mod(orderedIds.size)]
}
