package lt.radijas.tv.player

/**
 * Prevents the UI from ping-ponging back to the outgoing station during a fade-out or crossfade.
 *
 * When a user switches `A -> B`, the service keeps `A` as its active media item for 250–650 ms
 * while ramping `outgoing.volume`. Each volume update triggers `Player.Listener.onEvents`,
 * which would otherwise overwrite `currentMediaId` with `A` and make `MainActivity` adopt `A`
 * back until the switch finishes.
 */
internal class PendingSwitchGuard(private val timeoutMs: Long = 3_000L) {
    private var targetId: String? = null
    private val outgoingIds = mutableSetOf<String>()
    private var startedAtMs: Long = 0L

    fun startSwitch(targetStationId: String, currentControllerMediaId: String?, nowMs: Long) {
        if (currentControllerMediaId != null && currentControllerMediaId != targetStationId) {
            outgoingIds.add(currentControllerMediaId)
        }
        // Rapid A -> B -> A must not suppress the station the user just returned to.
        outgoingIds.remove(targetStationId)
        if (outgoingIds.isEmpty()) {
            clear()
            return
        }
        targetId = targetStationId
        startedAtMs = nowMs
    }

    fun shouldIgnoreOutgoingEvent(
        reportedMediaId: String?,
        playWhenReady: Boolean,
        hasError: Boolean,
        nowMs: Long
    ): Boolean {
        val target = targetId ?: return false
        if (!playWhenReady) {
            clear()
            return false
        }
        if (nowMs - startedAtMs >= timeoutMs) {
            clear()
            return false
        }
        if (reportedMediaId == target) {
            clear()
            return false
        }
        if (reportedMediaId == null) {
            return !hasError
        }
        if (reportedMediaId in outgoingIds) {
            return true
        }
        // An unrelated external station took over: adopt it immediately.
        clear()
        return false
    }

    fun clear() {
        targetId = null
        outgoingIds.clear()
        startedAtMs = 0L
    }
}
