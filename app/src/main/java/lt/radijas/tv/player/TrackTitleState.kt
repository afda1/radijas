package lt.radijas.tv.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Same-process handover of the station's ICY `StreamTitle` from the playback service to the UI.
 *
 * Media3 1.11.0 does not forward `Player.Listener.onMetadata` over a `MediaSession`: the
 * session's own player listener has no `onMetadata`, and the controller callback interface has no
 * metadata callback, so the decoded `IcyInfo` cannot reach [RadioPlayerManager]'s
 * `MediaController`. The service and every controller live in this app's single process, so the
 * title is published here instead. `MediaItem.mediaMetadata` is deliberately not used: the title
 * is transient UI state, not part of the station item.
 */
object TrackTitleState {
    private val _title = MutableStateFlow<String?>(null)
    val title: StateFlow<String?> = _title.asStateFlow()

    /** Accepts a raw `IcyInfo.title`; the same trim/blank/length rules apply as in the parser. */
    fun update(rawIcyTitle: String?) {
        val parsed = parseTrackTitle(rawIcyTitle)
        if (_title.value != parsed) {
            _title.value = parsed
        }
    }

    fun clear() {
        _title.value = null
    }
}

/**
 * Silence at/above which the UI reports NO_CONNECTION (see `PlayerStatus.kt`).
 * Kept here (not imported from ui) so the service — which cannot depend on Compose UI
 * state without a cycle — shares the same threshold.
 */
internal const val NO_CONNECTION_THRESHOLD_MS = 30_000L

/**
 * Task 5 clear rule (pure, unit-tested): keep the current title during brief
 * RECONNECTING hiccups (buffering/idle silence below the threshold); clear it on
 * [androidx.media3.common.Player.STATE_ENDED] (server dropped the stream) or once
 * silence reaches the NO_CONNECTION threshold. Explicit stop/switch clears are
 * handled by callers via [TrackTitleState.clear].
 */
internal fun shouldClearTrackTitle(playbackState: Int, silentForMs: Long): Boolean =
    playbackState == androidx.media3.common.Player.STATE_ENDED ||
        silentForMs >= NO_CONNECTION_THRESHOLD_MS

/** Task 5 guard for `RadijasPlaybackService.restartStream()`. */
internal fun shouldRestartStream(playWhenReady: Boolean): Boolean = playWhenReady

/** Returns true if [newTitle] differs from what is currently shown (notification dedup). */
internal fun isTrackTitleChange(newTitle: String?, shownTitle: String?): Boolean =
    newTitle != shownTitle
