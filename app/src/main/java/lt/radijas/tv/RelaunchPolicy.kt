package lt.radijas.tv

/**
 * Whether coming back to an already running app has to restart the stream.
 *
 * Launching from the TV launcher while the activity is still alive arrives in
 * [MainActivity.onNewIntent] (`launchMode="singleTop"`). Usually Home has already stopped playback
 * through `onUserLeaveHint`, so the last station has to be started again. But playback can also
 * survive being backgrounded - some launchers and screensaver flows never call `onUserLeaveHint` -
 * and restarting a stream that is still audible rebuffers it and blanks the „kas groja" line for
 * no reason. Only a player that is no longer trying to play needs the restart.
 */
object RelaunchPolicy {
    fun shouldRestart(
        requestedStationId: String,
        currentStationId: String?,
        playWhenReady: Boolean
    ): Boolean = currentStationId != requestedStationId || !playWhenReady

    /**
     * Task 5 adoption decision for `RadioPlayerManager.ensurePlaying` (used on activity
     * creation/recreation, where the service may already be playing):
     * - service already trying to play the *same* station (even mid-reconnect): keep it.
     * - service already trying to play a *different* station: adopt that station in the
     *   UI instead of audibly cutting over.
     * - otherwise (cold start, stopped, or nothing loaded): start the requested station.
     */
    internal fun ensureDecision(
        requestedStationId: String,
        currentMediaId: String?,
        playWhenReady: Boolean
    ): RelaunchDecision = when {
        !playWhenReady || currentMediaId == null -> RelaunchDecision.START_REQUESTED
        currentMediaId == requestedStationId -> RelaunchDecision.KEEP_CURRENT
        else -> RelaunchDecision.ADOPT_CURRENT
    }
}

internal enum class RelaunchDecision {
    START_REQUESTED,
    KEEP_CURRENT,
    ADOPT_CURRENT
}
