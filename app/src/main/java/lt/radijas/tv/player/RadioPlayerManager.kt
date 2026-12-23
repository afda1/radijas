package lt.radijas.tv.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import lt.radijas.tv.R
import lt.radijas.tv.RelaunchDecision
import lt.radijas.tv.RelaunchPolicy
import lt.radijas.tv.data.model.RadioStation
import lt.radijas.tv.data.repository.RadioRepository
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed class PlayerState {
    data object Idle : PlayerState()
    data object Connecting : PlayerState()
    data object Playing : PlayerState()
    data object Paused : PlayerState()
    data class Error(val message: String) : PlayerState()
}

class RadioPlayerManager(private val context: Context) {
    private val _playerState = MutableStateFlow<PlayerState>(PlayerState.Idle)
    val playerState: StateFlow<PlayerState> = _playerState.asStateFlow()

    private val _currentMediaId = MutableStateFlow<String?>(null)
    val currentMediaId: StateFlow<String?> = _currentMediaId.asStateFlow()

    /**
     * The station's own ICY `StreamTitle` ("kas groja"). Null while nothing is known: before the
     * first metadata block arrives, after a stop, and immediately after a station switch, so a
     * previous station's song can never be shown against the new one.
     */
    val trackTitle: StateFlow<String?> = TrackTitleState.title

    /**
     * Whether the player intends to play. [playerState] alone cannot tell "paused because the
     * user/system wanted silence" from "paused while still trying to play".
     */
    private val _playWhenReady = MutableStateFlow(false)
    val playWhenReady: StateFlow<Boolean> = _playWhenReady.asStateFlow()

    private var currentStation: RadioStation? = null
    private var pendingStation: RadioStation? = null
    private var pendingEnsureStation: RadioStation? = null
    private var pendingPrewarmStation: RadioStation? = null

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var released = false
    private val pendingSwitchGuard = PendingSwitchGuard()

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val reportedId = player.currentMediaItem?.mediaId
            if (pendingSwitchGuard.shouldIgnoreOutgoingEvent(
                    reportedMediaId = reportedId,
                    playWhenReady = player.playWhenReady,
                    hasError = player.playerError != null,
                    nowMs = SystemClock.elapsedRealtime()
                )
            ) {
                return
            }
            _playerState.value = deriveState(player)
            _currentMediaId.value = reportedId
            _playWhenReady.value = player.playWhenReady
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Playback error: ${error.errorCodeName} (${error.errorCode}) ${error.message}", error)
        }
    }

    // Declared after every property it touches so that nothing is read before initialization.
    init {
        connectToPlaybackService()
    }

    private fun connectToPlaybackService() {
        if (released || controllerFuture != null) return
        val sessionToken = SessionToken(context, ComponentName(context, RadijasPlaybackService::class.java))
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            if (released) return@addListener
            try {
                val c = future.get()
                controller = c
                c.addListener(playerListener)
                Log.d(TAG, "MediaController connected")
                val ensureStation = pendingEnsureStation
                pendingEnsureStation = null
                val station = pendingStation
                pendingStation = null
                pendingPrewarmStation?.let { prewarmStation ->
                    pendingPrewarmStation = null
                    sendPrewarm(c, prewarmStation)
                }
                if (ensureStation != null && station == null) {
                    applyEnsurePlaying(c, ensureStation)
                } else if (station != null) {
                    playStation(station)
                } else {
                    _playerState.value = deriveState(c)
                    _currentMediaId.value = c.currentMediaItem?.mediaId
                    _playWhenReady.value = c.playWhenReady
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to connect to RadijasPlaybackService", e)
                // Allow the next play request to try again.
                controllerFuture = null
                pendingStation = null
                pendingEnsureStation = null
                pendingPrewarmStation = null
                _playerState.value = PlayerState.Error(context.getString(R.string.stream_unavailable))
            }
        }, MoreExecutors.directExecutor())
    }

    private fun deriveState(p: Player): PlayerState {
        // The error message is a string resource, so it is resolved here; everything else is the
        // pure mapping, which is unit-tested without a Player.
        p.playerError?.let { return PlayerState.Error(errorMessage(it)) }
        return derivePlayerState(
            playbackState = p.playbackState,
            playWhenReady = p.playWhenReady,
            // Audible, not "intends to play": ExoPlayer keeps playWhenReady true while it
            // suppresses audio for a transient focus loss, and the hero must not say „Gyvai".
            isPlaying = p.isPlaying,
            mediaItemCount = p.mediaItemCount
        )
    }

    private fun errorMessage(error: PlaybackException): String = context.getString(
        when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> R.string.network_unavailable
            else -> R.string.stream_unavailable
        }
    )

    /**
     * Task 5: start [station] only if the service is not already trying to play.
     * Used on activity (re)creation so a still-running stream is adopted, never
     * audibly restarted. When the service is on a different station, that station is
     * adopted as current (callers observe [currentMediaId]); when it is not playing
     * at all, this is identical to [playStation].
     */
    fun ensurePlaying(station: RadioStation) {
        currentStation = station
        val c = controller
        if (c == null) {
            // Not connected yet: queue an ensure-check instead of blindly playing.
            pendingEnsureStation = station
            connectToPlaybackService()
            return
        }
        applyEnsurePlaying(c, station)
    }

    private fun applyEnsurePlaying(c: MediaController, station: RadioStation) {
        when (RelaunchPolicy.ensureDecision(
            requestedStationId = station.id,
            currentMediaId = c.currentMediaItem?.mediaId,
            playWhenReady = c.playWhenReady
        )) {
            RelaunchDecision.KEEP_CURRENT -> {
                pendingSwitchGuard.clear()
                currentStation = station
                _playerState.value = deriveState(c)
                _currentMediaId.value = c.currentMediaItem?.mediaId
                _playWhenReady.value = c.playWhenReady
            }
            RelaunchDecision.ADOPT_CURRENT -> {
                pendingSwitchGuard.clear()
                val adoptedId = c.currentMediaItem?.mediaId
                currentStation = currentStation?.takeIf { it.id == adoptedId }
                    ?: pendingStation?.takeIf { it.id == adoptedId }
                // Adopted station is unknown to this manager instance on recreation;
                // MainActivity resolves the full RadioStation from currentMediaId.
                _playerState.value = deriveState(c)
                _currentMediaId.value = adoptedId
                _playWhenReady.value = c.playWhenReady
            }
            RelaunchDecision.START_REQUESTED -> playStation(station)
        }
    }

    fun playStation(station: RadioStation) {
        Log.d(TAG, "Station requested: ${station.id}")
        val outgoingId = controller?.currentMediaItem?.mediaId ?: _currentMediaId.value
        pendingSwitchGuard.startSwitch(
            targetStationId = station.id,
            currentControllerMediaId = outgoingId,
            nowMs = SystemClock.elapsedRealtime()
        )
        currentStation = station
        // Cleared synchronously, before any player call: the hero must drop the previous
        // station's song the moment the user switches, not when the new stream finally talks.
        TrackTitleState.clear()
        _currentMediaId.value = station.id
        _playWhenReady.value = true
        val c = controller
        if (c == null) {
            pendingStation = station
            _playerState.value = PlayerState.Connecting
            connectToPlaybackService()
            return
        }
        _playerState.value = PlayerState.Connecting
        try {
            // P0-3: route in-app switches through the service tuner (TUNE command ->
            // ForwardingPlayer/tuneToStation crossfade). Fall back to a direct
            // setMediaItem only if the command future fails (e.g. older session).
            val args = Bundle().apply {
                putString(SessionCommandPolicy.TUNE_STATION_ID_EXTRA, station.id)
            }
            val tuneFuture = c.sendCustomCommand(SessionCommandPolicy.TUNE_COMMAND, args)
            tuneFuture.addListener({
                try {
                    val result = tuneFuture.get()
                    if (result.resultCode != androidx.media3.session.SessionResult.RESULT_SUCCESS) {
                        throw IllegalStateException("TUNE returned ${result.resultCode}")
                    }
                } catch (tuneError: Exception) {
                    if (released || !_playWhenReady.value || currentStation?.id != station.id) return@addListener
                    Log.w(TAG, "TUNE command failed, falling back to setMediaItem", tuneError)
                    c.setMediaItem(station.toMediaItem(context))
                    c.prepare()
                    c.play()
                }
            }, MoreExecutors.directExecutor())
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start ${station.streamUrl}", e)
            _playerState.value = PlayerState.Error(context.getString(R.string.stream_unavailable))
        }
    }

    fun play() {
        val c = controller
        when {
            c == null || c.mediaItemCount == 0 -> currentStation?.let { playStation(it) }
            // A failed, stopped or finished live stream has to be reopened rather than resumed.
            c.playerError != null || c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED -> {
                c.seekToDefaultPosition()
                c.prepare()
                c.play()
            }
            else -> c.play()
        }
    }

    /**
     * Re-opens the current station from scratch: this is what OK does while the hero says the
     * stream is not reachable.
     *
     * It deliberately goes through [playStation] instead of [play] - resuming a stream whose
     * connection died would only replay a stale buffer, and a fresh media item is also what
     * resets the service's reconnect backoff.
     */
    /** Task 5: adopt a station the service is already playing (activity recreation). */
    fun adoptStation(station: RadioStation) {
        pendingSwitchGuard.clear()
        currentStation = station
        _currentMediaId.value = station.id
    }

    // --- Radijas 2.0 tuner (Track A3): dial zapping consumed by Track B remote wiring ---

    fun tuneNext() {
        val target = resolveStation { repo -> repo.nextStation(currentMediaId.value ?: currentStation?.id ?: "") }
        if (target != null) playStation(target)
    }

    fun tunePrevious() {
        val target = resolveStation { repo -> repo.previousStation(currentMediaId.value ?: currentStation?.id ?: "") }
        if (target != null) playStation(target)
    }

    fun tuneByChannel(channel: Int) {
        val target = resolveStation { repo -> repo.stationByChannel(channel) }
        if (target != null) playStation(target) else Log.d(TAG, "No station on channel $channel")
    }

    /**
     * Ask the service to quietly buffer [station] on its standby player. Sent as a
     * custom session command when connected; queued as a pending pre-warm otherwise
     * and flushed on connect. Never interrupts current playback.
     */
    fun prewarm(station: RadioStation) {
        pendingPrewarmStation = station
        val c = controller ?: run {
            connectToPlaybackService()
            return
        }
        sendPrewarm(c, station)
    }

    private fun sendPrewarm(c: MediaController, station: RadioStation) {
        try {
            val args = Bundle().apply {
                putString(SessionCommandPolicy.PREWARM_STATION_ID_EXTRA, station.id)
            }
            c.sendCustomCommand(SessionCommandPolicy.PREWARM_COMMAND, args)
                .addListener({ /* fire-and-forget; service auto pre-warms next anyway */ }, MoreExecutors.directExecutor())
        } catch (e: Exception) {
            Log.w(TAG, "Prewarm command failed for ${station.id}; relying on auto pre-warm", e)
        }
    }

    private fun resolveStation(block: (RadioRepository) -> RadioStation?): RadioStation? {
        // RadioRepository is cheap (in-memory list + prefs handle); construct per tune so
        // this manager stays correct even if the catalog is later reloaded.
        return try {
            block(RadioRepository(context))
        } catch (e: Exception) {
            Log.e(TAG, "Station resolution failed", e)
            null
        }
    }

    fun retry() {
        val station = currentStation ?: pendingEnsureStation ?: pendingStation
        if (station == null) {
            Log.d(TAG, "Retry ignored - no station selected yet")
            return
        }
        Log.d(TAG, "Retry requested: ${station.id}")
        playStation(station)
    }

    fun pause() {
        controller?.pause()
    }

    fun stop() {
        pendingSwitchGuard.clear()
        // A station that is still waiting for the controller must not start playing after the user left.
        pendingStation = null
        pendingEnsureStation = null
        pendingPrewarmStation = null
        // Pause first: the service only reschedules a reconnect while playWhenReady, so this also
        // cancels a retry that was already in flight.
        controller?.pause()
        controller?.stop()
        controller?.clearMediaItems()
        _playerState.value = PlayerState.Idle
        _playWhenReady.value = false
        _currentMediaId.value = null
        TrackTitleState.clear()
    }

    fun togglePlay() {
        when (_playerState.value) {
            is PlayerState.Playing, is PlayerState.Connecting -> pause()
            is PlayerState.Paused, is PlayerState.Idle, is PlayerState.Error -> play()
        }
    }

    fun release() {
        released = true
        pendingSwitchGuard.clear()
        pendingStation = null
        pendingEnsureStation = null
        pendingPrewarmStation = null
        _playWhenReady.value = false
        controller?.removeListener(playerListener)
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
    }

    private companion object {
        const val TAG = "RadioPlayerManager"
    }
}
