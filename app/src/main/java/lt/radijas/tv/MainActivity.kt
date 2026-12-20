package lt.radijas.tv

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.app.SearchManager
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
    private var channelBanner by mutableStateOf<String?>(null)
    private var dialVisible by mutableStateOf(true)
    private val previousHistory = lt.radijas.tv.ui.PreviousStationHistory()
    private val bannerHandler = Handler(Looper.getMainLooper())
    private val dialHandler = Handler(Looper.getMainLooper())
    private val bannerRunnable = Runnable { channelBanner = null }
    private var suppressNextToggleUp = false
    private val dialRunnable = Runnable { dialVisible = false }
    private var isResumed by mutableStateOf(false)
    private var interactionGeneration by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screenOff = savedInstanceState?.getBoolean(KEY_SCREEN_OFF) ?: false

        repository = RadioRepository(this)
        playerManager = RadioPlayerManager(this)

        // Voice/shortcut launch: MEDIA_PLAY_FROM_SEARCH always switches to the
        // requested station (playStation), even while another station plays.
        val searchStation = handleSearchIntent(intent)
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
                LaunchedEffect(autoScreenOff, interactionGeneration) {
                    if (!autoScreenOff) return@LaunchedEffect
                    delay(AUTO_SCREEN_OFF_MS)
                    screenOff = true
                }
                BackHandler(enabled = screenOff) { screenOff = false }
                BackHandler(enabled = !screenOff && previousHistory.previousStationId != null && previousHistory.previousStationId != currentStation?.id) {
                    val prevId = previousHistory.consume()
                    val prev = prevId?.let { id -> repository.stations.firstOrNull { it.id == id } }
                    if (prev != null && prev.id != currentStation?.id) {
                        restartSilenceClock()
                        currentStation = prev
                        repository.setLastStationId(prev.id)
                        playerManager.playStation(prev)
                        showChannelBanner(prev)
                    }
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
                                    channelBanner = channelBanner
                                ),
                                stations = repository.stations,
                                onSelect = { station -> if (!screenOff) onSelect(station) },
                                onScreenOff = { screenOff = true },
                                onDialFocused = {},
                                onPrewarm = { station -> if (!screenOff) playerManager.prewarm(station) },
                                focusToTune = false,
                                screenOff = screenOff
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
        tuneToStation(station, announce = true)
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
        // Tapping the playback notification only brings the app forward. The stream is already
        // playing (the notification exists because of it), so replaying the last station would
        // audibly restart and rebuffer it - and blank the now-playing line.
        if (intent.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false)) return
        handleSearchIntent(intent)?.let { searched ->
            tuneToStation(searched, announce = true)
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
        interactionGeneration++
    }

    override fun onPause() {
        isResumed = false
        super.onPause()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        interactionGeneration++
        pokeDial()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Tuner Light: radio keeps playing under the TV launcher on Home.
        // Stopping is explicit only (notification Stabdyti / STOP / finishing).
        Log.d("RadioLeave", "User leave callback: keep playing (background)")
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
                screenOff = !screenOff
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
                    screenOff = false
                    true
                }
                ScreenOffAction.CONSUME_AND_TOGGLE_OFF -> {
                    screenOff = false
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
                tuneToStation(target, announce = true)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun tuneBlind(target: RadioStation) {
        val current = currentStation ?: return
        if (target.id == current.id) return
        previousHistory.recordDeparture(current.id)
        restartSilenceClock()
        currentStation = target
        repository.setLastStationId(target.id)
        playerManager.playStation(target)
    }

    /** Voice search / shortcut: first repository match for the intent query, if any. */
    private fun handleSearchIntent(intent: Intent?): RadioStation? {
        if (intent == null) return null
        val isSearch = intent.action == android.content.Intent.ACTION_SEARCH ||
            intent.action == "android.media.action.MEDIA_PLAY_FROM_SEARCH"
        if (!isSearch && intent.getStringExtra(SearchManager.QUERY).isNullOrBlank() &&
            intent.getStringExtra("query").isNullOrBlank() &&
            intent.getStringExtra(Intent.EXTRA_TEXT).isNullOrBlank()
        ) return null
        val query = intent.getStringExtra(SearchManager.QUERY)
            ?: intent.getStringExtra("query")
            ?: intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: return null
        return repository.searchStations(query).firstOrNull()
    }

    /** Lit tuning with banner + dial + BACK history. */
    private fun tuneToStation(target: RadioStation, announce: Boolean) {
        val current = currentStation
        if (current != null && target.id != current.id) {
            previousHistory.recordDeparture(current.id)
        }
        restartSilenceClock()
        currentStation = target
        repository.setLastStationId(target.id)
        playerManager.playStation(target)
        if (announce) {
            showChannelBanner(target)
            if (dialVisible) pokeDial()
        } else {
            pokeDial()
        }
    }

    private fun showChannelBanner(station: RadioStation) {
        channelBanner = station.name
        bannerHandler.removeCallbacks(bannerRunnable)
        bannerHandler.postDelayed(bannerRunnable, lt.radijas.tv.ui.CHANNEL_BANNER_MS)
    }

    private fun pokeDial() {
        // Carousel stays permanently visible so TV navigation never hides controls.
        dialVisible = true
        dialHandler.removeCallbacks(dialRunnable)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_SCREEN_OFF, screenOff)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        bannerHandler.removeCallbacksAndMessages(null)
        dialHandler.removeCallbacksAndMessages(null)
        // No stop() on finishing: second BACK / Home keeps background playback
        // (FGS + notification "Stabdyti" is the explicit stop).
        // Released even when the system destroys the activity without finishing (the screensaver
        // and background flows where playback is meant to continue): the controller, its listener
        // and this activity's Context would otherwise outlive the activity for as long as the
        // service plays.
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
