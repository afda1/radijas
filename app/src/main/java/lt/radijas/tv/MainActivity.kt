package lt.radijas.tv

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.app.SearchManager
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import lt.radijas.tv.data.model.RadioStation
import lt.radijas.tv.data.repository.RadioRepository
import lt.radijas.tv.player.PlayerState
import lt.radijas.tv.player.RadioPlayerManager
import lt.radijas.tv.ui.NowPlayingScreen
import lt.radijas.tv.ui.NowPlayingUiState
import lt.radijas.tv.ui.ScreenOffOverlay
import lt.radijas.tv.ui.SilenceClock
import lt.radijas.tv.ui.playerStatus
import lt.radijas.tv.ui.theme.RadijasTheme

class MainActivity : ComponentActivity() {
    private lateinit var repository: RadioRepository
    private lateinit var playerManager: RadioPlayerManager
    private var currentStation by mutableStateOf<RadioStation?>(null)

    // Elapsed-realtime based: wall clock can jump, and the user cares about "how long have I been
    // staring at a silent TV". Owns the silence tick and the "first connection vs lost
    // connection" distinction that both feed the hero's status line.
    private val silence = SilenceClock()

    /** The black frame that replaces "screen off"; any remote key brings it back. */
    private var screenOff by mutableStateOf(false)
    private var hintVisible by mutableStateOf(false)
    private var suppressNextToggleUp = false
    private var isResumed by mutableStateOf(false)
    private var interactionGeneration by mutableIntStateOf(0)
    private var wakeGeneration by mutableIntStateOf(0)
    private var externalTuneGeneration by mutableIntStateOf(0)

    private fun setScreenOffState(off: Boolean) {
        if (screenOff == off) return
        screenOff = off
        if (!off) wakeGeneration++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screenOff = savedInstanceState?.getBoolean(KEY_SCREEN_OFF) ?: false

        repository = RadioRepository(this)
        playerManager = RadioPlayerManager(this)

        // Voice/shortcut launch: MEDIA_PLAY_FROM_SEARCH always switches to the
        // requested station (playStation) on fresh start, not on activity recreation.
        val searchStation = if (savedInstanceState == null) handleSearchIntent(intent) else null
        val station = searchStation ?: StartupStation.resolve(repository)
        currentStation = station
        repository.setLastStationId(station.id)
        if (searchStation != null) {
            playerManager.playStation(searchStation)
        } else {
            // Task 5: on recreation the service may still be playing (possibly another
            // station, mid-reconnect). Adopt it via ensurePlaying instead of audibly
            // restarting; only a stopped/cold service actually starts [station].
            playerManager.ensurePlaying(station)
        }

        setContent {
            RadijasTheme(stationId = currentStation?.id ?: StartupStation.DEFAULT_ID) {
                val playerState by playerManager.playerState.collectAsStateWithLifecycle()
                val playWhenReady by playerManager.playWhenReady.collectAsStateWithLifecycle()
                val serviceMediaId by playerManager.currentMediaId.collectAsStateWithLifecycle()
                // Task 5 adoption: service already playing a different station after
                // recreation — follow it in the UI instead of cutting audio over.
                LaunchedEffect(serviceMediaId, playWhenReady) {
                    val adoptedId = serviceMediaId
                    if (adoptedId != null && adoptedId != currentStation?.id && playWhenReady) {
                        repository.stations.firstOrNull { it.id == adoptedId }?.let { adopted ->
                            currentStation = adopted
                            repository.setLastStationId(adopted.id)
                            playerManager.adoptStation(adopted)
                            externalTuneGeneration++
                        }
                    }
                }
                val trackTitle by playerManager.trackTitle.collectAsStateWithLifecycle()

                LaunchedEffect(playerState) { trackSilence(playerState) }

                val status = playerStatus(
                    playerState = playerState,
                    playWhenReady = playWhenReady,
                    silentForMs = silence.silentForMs,
                    // A silence is only a reconnection once this attempt has been audible.
                    reconnecting = silence.reconnecting
                )
                // Read through a State so the callback below can stay remembered (stable) while
                // still seeing the newest status: a new lambda every tick would recompose every
                // station tile and undo the tile-level `remember`.
                val latestStatus = rememberUpdatedState(status)
                val currentId = currentStation?.id
                val onSelect = remember(playerManager, currentId) {
                    { selected: RadioStation ->
                        when (stationAction(selected.id, currentId, latestStatus.value)) {
                            StationAction.SELECT -> selectStation(selected)
                            // Only the failing tile retries; OK on the playing tile is a no-op.
                            StationAction.RETRY -> {
                                restartSilenceClock()
                                playerManager.retry()
                            }
                            StationAction.IGNORE -> Unit
                        }
                    }
                }

                DisposableEffect(screenOff) {
                    // No screenBrightness override: #000000 + low alphas carry the night dimming
                    // (a 0.01f window dim would double-dim the corner clock into invisibility).
                    if (screenOff) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }
                LaunchedEffect(screenOff) {
                    if (screenOff) {
                        hintVisible = true
                        delay(SCREEN_OFF_HINT_MS)
                        hintVisible = false
                    }
                }
                val autoScreenOff = shouldAutoScreenOff(
                    screenOff = screenOff,
                    isResumed = isResumed,
                    status = status
                )
                AutoScreenOffEffect(
                    enabled = autoScreenOff,
                    readInteractionGeneration = { interactionGeneration },
                    onTimeout = { setScreenOffState(true) }
                )
                LaunchedEffect(status) {
                    // If playback fails while dimmed, wake the screen so the viewer sees the error.
                    if (status == lt.radijas.tv.ui.PlayerStatus.NO_CONNECTION) {
                        setScreenOffState(false)
                    }
                }
                BackHandler(enabled = screenOff) { setScreenOffState(false) }
                val onSelectIfLit = remember(onSelect) {
                    { station: RadioStation -> if (!screenOff) onSelect(station) }
                }
                val onScreenOffCallback = remember { { setScreenOffState(true) } }
                val onDialFocusedNoOp: (RadioStation) -> Unit = remember { {} }
                val onPrewarmIfLit = remember(playerManager) {
                    { station: RadioStation -> if (!screenOff) playerManager.prewarm(station) }
                }
                Box(Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .focusProperties { canFocus = !screenOff }
                            .then(if (screenOff) Modifier.clearAndSetSemantics { } else Modifier)
                    ) {
                        currentStation?.let { selectedStation ->
                            NowPlayingScreen(
                                uiState = NowPlayingUiState(
                                    station = selectedStation,
                                    status = status,
                                    trackTitle = trackTitle,
                                    dialVisible = true,
                                    channelBanner = null
                                ),
                                stations = repository.stations,
                                onSelect = onSelectIfLit,
                                onScreenOff = onScreenOffCallback,
                                onDialFocused = onDialFocusedNoOp,
                                onPrewarm = onPrewarmIfLit,
                                focusToTune = false,
                                screenOff = screenOff,
                                wakeGeneration = wakeGeneration,
                                externalTuneGeneration = externalTuneGeneration
                            )
                        }
                    }
                    if (screenOff) {
                        ScreenOffOverlay(
                            hintVisible = hintVisible,
                            trackTitle = trackTitle,
                            stationName = currentStation?.name
                        )
                    }
                }
            }
        }
    }

    private fun selectStation(station: RadioStation) {
        tuneToStation(station, external = false)
    }

    /**
     * A new attempt gets its own 30 s of "trying", and its first silence is a *connection*, not a
     * reconnection.
     *
     * Without this, OK on a dead station (or a switch to another one) would leave the failure
     * copy on screen, because the previous outage's silence is still counted, and the press
     * would look like it did nothing. It also stops the previous station's `reconnecting` from
     * making the new station's first buffer read „Bandau vėl…".
     */
    private fun restartSilenceClock() {
        silence.restart()
    }

    /**
     * Keeps the silence clock honest: zero while playing, then the time since playback stopped.
     *
     * The tick drives the `RECONNECTING` -> `NO_CONNECTION` threshold, so it has to keep running
     * while the player is silent even though nothing else on screen changes.
     */
    private suspend fun trackSilence(state: PlayerState) {
        if (!silence.onState(state)) return
        while (true) {
            silence.tick()
            delay(SILENCE_TICK_MS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        setScreenOffState(false)
        // Tapping the playback notification only brings the app forward. The stream is already
        // playing (the notification exists because of it), so replaying the last station would
        // audibly restart and rebuffer it - and blank the now-playing line.
        if (intent.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false)) return
        handleSearchIntent(intent)?.let { searched ->
            tuneToStation(searched, external = true)
            return
        }
        // Launching from the TV launcher while the activity is still alive arrives here
        // (launchMode="singleTop"), so play the last station again after Home stopped it.
        val station = StartupStation.resolve(repository)
        // Unless it is still playing: a relaunch must not rebuffer a stream that never stopped.
        val alreadyRunning = !RelaunchPolicy.shouldRestart(
            requestedStationId = station.id,
            currentStationId = currentStation?.id,
            playWhenReady = playerManager.playWhenReady.value
        )
        if (alreadyRunning) return
        restartSilenceClock()
        currentStation = station
        repository.setLastStationId(station.id)
        playerManager.playStation(station)
    }

    override fun onResume() {
        super.onResume()
        isResumed = true
        setScreenOffState(false)
        interactionGeneration++
    }

    override fun onPause() {
        isResumed = false
        super.onPause()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        interactionGeneration++
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Home stops the radio cleanly so older users are never stuck with audio they can't turn off.
        Log.d("RadioLeave", "User leave callback: stopping playback")
        playerManager.stop()
    }

    /**
     * While the black frame is up every remote key is swallowed, and the release wakes the screen:
     * waking on DOWN would let the matching UP reach a station tile.
     *
     * dispatchKeyEvent (not onKeyDown) is required: arrow keys are consumed by Compose focus
     * before the activity sees them, so onKeyDown would never wake the screen.
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // ScreenOffPolicy is the single source of truth (incl. PROG_RED/MENU toggle).
        val policyAction = screenOffAction(event.action, screenOff, event.keyCode)
        if (policyAction == ScreenOffAction.TOGGLE_SCREEN_OFF) {
            if (event.repeatCount == 0) {
                setScreenOffState(!screenOff)
                suppressNextToggleUp = true
            }
            return true
        }
        if (suppressNextToggleUp && event.action == KeyEvent.ACTION_UP &&
            lt.radijas.tv.isScreenOffToggleKey(event.keyCode)
        ) {
            suppressNextToggleUp = false
            return true
        }
        // Blind tuning in screen-off mode: tune without waking.
        if (screenOff && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val current = currentStation
            if (current != null) {
                val digit = lt.radijas.tv.ui.channelForDigitKey(event.keyCode)
                val target: RadioStation? = when (event.keyCode) {
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT ->
                        repository.nextStation(current.id)
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS ->
                        repository.previousStation(current.id)
                    else -> digit?.let { repository.stationByChannel(it) }
                }
                if (target != null) {
                    tuneBlind(target)
                    return true
                }
            }
        }
        if (screenOff) {
            return when (policyAction) {
                ScreenOffAction.PASS -> super.dispatchKeyEvent(event)
                ScreenOffAction.CONSUME -> true
                ScreenOffAction.CONSUME_AND_WAKE -> {
                    setScreenOffState(false)
                    true
                }
                ScreenOffAction.CONSUME_AND_TOGGLE_OFF -> {
                    setScreenOffState(false)
                    super.dispatchKeyEvent(event)
                }
                ScreenOffAction.TOGGLE_SCREEN_OFF -> true // handled above
            }
        }
        // Lit-mode blind keys: CH/digits tune + show banner/dial.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val digit = lt.radijas.tv.ui.channelForDigitKey(event.keyCode)
            val target: RadioStation? = when (event.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT ->
                    currentStation?.let { repository.nextStation(it.id) }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS ->
                    currentStation?.let { repository.previousStation(it.id) }
                else -> digit?.let { repository.stationByChannel(it) }
            }
            if (target != null) {
                tuneToStation(target, external = true)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun tuneBlind(target: RadioStation) {
        val current = currentStation ?: return
        if (target.id == current.id) return
        restartSilenceClock()
        currentStation = target
        repository.setLastStationId(target.id)
        playerManager.playStation(target)
    }

    /** Voice search / shortcut: first repository match for the intent query, if any. */
    private fun handleSearchIntent(intent: Intent?): RadioStation? {
        if (intent == null) return null
        val query = listOfNotNull(
            intent.getStringExtra(SearchManager.QUERY),
            intent.getStringExtra("query"),
            intent.getStringExtra(Intent.EXTRA_TEXT)
        ).firstOrNull { it.isNotBlank() } ?: return null
        return repository.searchStations(query).firstOrNull()
    }

    /** Lit tuning — skips already-playing same station so UI never wedges in Connecting. */
    private fun tuneToStation(target: RadioStation, external: Boolean) {
        if (target.id == currentStation?.id &&
            playerManager.playerState.value is PlayerState.Playing
        ) return
        restartSilenceClock()
        currentStation = target
        repository.setLastStationId(target.id)
        playerManager.playStation(target)
        if (external) {
            externalTuneGeneration++
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_SCREEN_OFF, screenOff)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (isFinishing) {
            playerManager.stop()
        }
        playerManager.release()
        super.onDestroy()
    }

    companion object {
        private const val SILENCE_TICK_MS = 1_000L
        private const val SCREEN_OFF_HINT_MS = 2_500L
        private const val KEY_SCREEN_OFF = "lt.radijas.tv.extra.SCREEN_OFF"

        /**
         * Set only on the playback notification's content intent. Without it, a live activity
         * cannot tell "the user tapped the notification" from "the launcher (re)started us" - and
         * the latter is the only case where replaying the last station is wanted.
         */
        const val EXTRA_FROM_NOTIFICATION = "lt.radijas.tv.extra.FROM_NOTIFICATION"
    }
}

/**
 * Isolated leaf composable that observes `interactionGeneration` without recomposing
 * [MainActivity]'s root `setContent` / `RadijasTheme` on every D-pad press.
 */
@Composable
private fun AutoScreenOffEffect(
    enabled: Boolean,
    readInteractionGeneration: () -> Int,
    onTimeout: () -> Unit
) {
    val generation = readInteractionGeneration()
    LaunchedEffect(enabled, generation) {
        if (!enabled) return@LaunchedEffect
        delay(AUTO_SCREEN_OFF_MS)
        onTimeout()
    }
}
