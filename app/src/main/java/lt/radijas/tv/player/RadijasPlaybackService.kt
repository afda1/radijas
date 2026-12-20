package lt.radijas.tv.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import lt.radijas.tv.BuildConfig
import lt.radijas.tv.MainActivity
import lt.radijas.tv.R
import lt.radijas.tv.data.model.RadioStation
import lt.radijas.tv.data.repository.RadioRepository
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class RadijasPlaybackService : MediaLibraryService() {
    private var mediaLibrarySession: MediaLibrarySession? = null
    private lateinit var repository: RadioRepository

    // P0-2/P0-3 slots: exactly two ExoPlayers exist for the service lifetime. The
    // session binds [sessionPlayer] (a TunerForwardingPlayer) once; crossfades swap
    // its delegate between [activeSlot] and [standbySlot] instead of leaking a third
    // player or rebinding the session. [player] is a convenience alias for the active
    // slot's ExoPlayer — all internal playback logic goes through it.
    private lateinit var activeSlot: PlayerSlot
    private lateinit var standbySlot: PlayerSlot
    private lateinit var sessionPlayer: TunerPlayerHolder

    // P0-1 (Final Critic #2): ONE AudioAttributes instance shared by both slots so a
    // crossfade swap flips only the handleAudioFocus flag, never the attributes.
    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(C.USAGE_MEDIA)
        .build()

    // P1-2: ICY title captured on the standby slot while pre-warming; published to
    // TrackTitleState the moment the standby is promoted so no song is ever dropped.
    @Volatile
    private var standbyTrackTitle: String? = null

    // P1-5: fadeSwitchTo arms this; the 400ms fade-in runs when STATE_READY fires.
    @Volatile
    private var pendingFadeInOnReady = false

    private val player: ExoPlayer get() = activeSlot.exoPlayer
    private val gainProcessor: GainLimiterAudioProcessor? get() = activeSlot.gainProcessor

    private var standbyStationId: String? = null
    private var standbyReady = false
    /** Elapsed-realtime stamp of when the standby buffer finished preparing (P0-2 TTL). */
    private var standbyPreparedAtMs = 0L
    private var crossfadeJob: Job? = null
    private var currentGainDb = 0f

    /** P0-2: a pre-warmed live buffer older than this is stale; fall back to a fresh switch. */
    private fun standbyFresh(): Boolean =
        standbyReady && standbyPreparedAtMs != 0L &&
            SystemClock.elapsedRealtime() - standbyPreparedAtMs <= STANDBY_TTL_MS

    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    private val retryDelaysMs = longArrayOf(1_000, 2_000, 4_000, 8_000, 15_000, 30_000)
    private var retryAttempt = 0
    private var retryJob: Job? = null
    private val powerMetadata = PowerMetadataClient()
    private val powerRetryPolicy = PowerTitleRetryPolicy()
    private var metadataJob: Job? = null
    private var metadataStationId: String? = null
    // When continuous silence began (elapsed realtime); 0 = currently audible.
    private var silentSinceMs = 0L

    // Elapsed-realtime timestamp of the last pause, used to jump back to the live edge on resume.
    private var pausedAtMs = 0L

    private var lastRequestedItem: MediaItem? = null

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val httpDataSourceFactory: DefaultHttpDataSource.Factory by lazy {
        DefaultHttpDataSource.Factory()
            .setUserAgent("Radijas/${BuildConfig.VERSION_NAME} (Android; Icecast/Shoutcast Client)")
            .setDefaultRequestProperties(mapOf("Icy-MetaData" to "1"))
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(10_000)
            .setAllowCrossProtocolRedirects(true)
    }

    private fun createLoadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(5_000, 15_000, 500, 1_000)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    // Library/browse behaviour only; the connection-level command policy is applied by
    // RestrictedConnectionCallback, which wraps this callback (see SessionCommandPolicy.kt).
    // Every override added here must also be forwarded there - Kotlin's interface delegation does
    // not forward Java default methods, so an un-forwarded override silently falls back to empty.
    private val libraryCallback = object : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootItem = MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(getString(R.string.app_name))
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (parentId != ROOT_ID) {
                return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            }
            val items = repository.stations.map { it.toMediaItem(this@RadijasPlaybackService) }
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            // Voice search ("play Lietus on Radijas"): resolve against the curated dial.
            val results = repository.searchStations(query)
            if (results.isEmpty()) {
                return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            }
            session.notifySearchResultChanged(browser, query, results.size, params)
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val results = repository.searchStations(query)
            val items = paged(items = results, page = page, pageSize = pageSize)
                .map { it.toMediaItem(this@RadijasPlaybackService) }
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val station = repository.stations.find { it.id == mediaId }
                ?: return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            return Futures.immediateFuture(LibraryResult.ofItem(station.toMediaItem(this@RadijasPlaybackService), null))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val resolved = mediaItems.map { item ->
                if (item.localConfiguration != null) {
                    item
                } else {
                    repository.stations.find { it.id == item.mediaId }
                        ?.toMediaItem(this@RadijasPlaybackService)
                        ?: item
                }
            }.toMutableList()

            resolved.firstOrNull()?.let { item ->
                Log.d(TAG, "MediaItem resolved: mediaId=${item.mediaId} uri=${item.localConfiguration?.uri}")
                lastRequestedItem = item
                retryJob?.cancel()
                retryAttempt = 0
            }


            return Futures.immediateFuture(resolved)
        }
    }

    private fun <T> paged(items: List<T>, page: Int, pageSize: Int): List<T> {
        if (pageSize <= 0 || items.isEmpty()) return items
        val from = (page * pageSize).coerceIn(0, items.size)
        val to = (from + pageSize).coerceIn(from, items.size)
        return items.subList(from, to)
    }

    private fun stationFor(item: MediaItem?): RadioStation? =
        repository.stations.firstOrNull { it.id == item?.mediaId }

    /**
     * P0-1/P1-2: named standby listener (attached to whichever slot is standby).
     * Tracks pre-warm readiness/TTL and captures the standby station's ICY title via
     * [parseTrackTitle] into [standbyTrackTitle] so promotion never drops it.
     */
    private val standbyListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                // Only stamp freshness for the slot currently acting as standby.
                if (::standbySlot.isInitialized &&
                    standbySlot.exoPlayer.playbackState == Player.STATE_READY &&
                    standbySlot.exoPlayer.currentMediaItem?.mediaId == standbyStationId
                ) {
                    standbyReady = true
                    standbyPreparedAtMs = SystemClock.elapsedRealtime()
                    Log.d(TAG, "Standby pre-warmed: ${standbyStationId}")
                }
            } else if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
                standbyReady = false
                standbyPreparedAtMs = 0L
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (::standbySlot.isInitialized &&
                standbySlot.exoPlayer.currentMediaItem?.mediaId == standbyStationId
            ) {
                standbyReady = false
                standbyPreparedAtMs = 0L
                standbyTrackTitle = null
                Log.d(TAG, "Pre-warm failed quietly: ${standbyStationId} (${error.errorCodeName})")
            }
        }

        override fun onMetadata(metadata: Metadata) {
            if (!::standbySlot.isInitialized) return
            val standbyId = standbySlot.exoPlayer.currentMediaItem?.mediaId ?: return
            if (standbyId in setOf("powerhit", "powerhitgold")) return
            val icy = metadata.getFirstEntryOfType(IcyInfo::class.java) ?: return
            val parsed = parseTrackTitle(icy.title) ?: return
            // Capture only for the station the standby is actually buffering.
            if (standbyId == standbyStationId) {
                standbyTrackTitle = parsed
                Log.d(TAG, "Standby ICY captured: $parsed")
            }
        }
    }

    private val resiliencePlayerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            syncPowerMetadata()
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            val stateName = when (playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> "UNKNOWN($playbackState)"
            }
            Log.d(TAG, "Player state changed: $stateName (playWhenReady=${player.playWhenReady})")

            // A live stream never really ends: STATE_ENDED means the server dropped the connection.
            if (playbackState == Player.STATE_ENDED && player.playWhenReady) {
                // Task 5 clear rule: an ended stream's song is stale; brief BUFFERING
                // hiccups (RECONNECTING) keep the title, ENDED does not.
                if (shouldClearTrackTitle(playbackState, silentForMs = 0L)) {
                    TrackTitleState.clear()
                }
                scheduleReconnect()
            }

            if (playbackState == Player.STATE_READY && player.playWhenReady) {
                val ranDeferredFade = pendingFadeInOnReady
                if (ranDeferredFade) {
                    // P1-5: buffered switch is audible now — run the 400ms fade-in.
                    pendingFadeInOnReady = false
                    runDeferredFadeIn()
                }
                if (retryAttempt != 0) Log.d(TAG, "Reconnect succeeded - resetting backoff")
                val wasReconnecting = retryAttempt != 0
                retryAttempt = 0
                retryJob?.cancel()
                if (wasReconnecting && !ranDeferredFade) {
                    // Radijas 2.0: fade back up over 300ms instead of blasting at full gain.
                    fadeInReconnect()
                }
                // Once audible, quietly pre-buffer the next station on the standby player.
                player.currentMediaItem?.mediaId?.let { currentId ->
                    if (standbyStationId == null) {
                        prewarmStation(repository.nextStation(currentId))
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            Log.d(TAG, if (isPlaying) "Playing" else "Not playing (paused/buffering/stopped)")
            if (!isPlaying) {
                AudioLevelState.clear()
            } else if (pendingFadeInOnReady) {
                // P1-2: if pause/focus-suppression delayed playback past STATE_READY,
                // run the deferred fade-in now instead of staying muted at volume 0f.
                pendingFadeInOnReady = false
                runDeferredFadeIn()
            } else if (crossfadeJob?.isActive != true && player.volume < 1f) {
                player.volume = 1f
            }
        }

        /**
         * ICY is decoded by the default `MetadataRenderer`; `IcyInfo.title` is the raw
         * `StreamTitle`. The title is published for the hero here because a `MediaSession`
         * never forwards metadata events to controllers (see [TrackTitleState]).
         */
        override fun onMetadata(metadata: Metadata) {
            // These stations publish their current song via their website, not useful ICY data.
            if (player.currentMediaItem?.mediaId in setOf("powerhit", "powerhitgold")) return
            val icy = metadata.getFirstEntryOfType(IcyInfo::class.java) ?: return
            Log.d(TAG, "ICY metadata: title=${icy.title}")
            val previous = TrackTitleState.title.value
            TrackTitleState.update(icy.title)
            if (TrackTitleState.title.value != previous) {
                // Media3 never forwards metadata to controllers, so it also never updates the
                // notification on its own. Nudge it only when the visible text actually changed.
                try {
                    triggerNotificationUpdate()
                } catch (e: Exception) {
                    Log.w(TAG, "Notification title update failed", e)
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Every new stream starts with no song, whichever controller changed the item:
            // carrying the previous title over would show a wrong song while it connects.
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                TrackTitleState.clear()
                AudioLevelState.clear()
            }
            // Radijas 2.0 dial wrap: at the last station the rotated queue ends; a repeat/
            // auto-transition there wraps back to channel 1 instead of going silent.
            val station = stationFor(mediaItem)
            if (station != null) {
                applyGainDb(station.gainDb)
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT &&
                    station.channelNumber == repository.stations.lastOrNull()?.channelNumber
                ) {
                    tuneToStation(repository.stations.first())
                } else if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    // Natural queue advance (platform Next): pre-warm + prepare the standby
                    // for the following station so the *next* zap crossfades too.
                    prewarmStation(repository.nextStation(station.id))
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                cancelCrossfade()
                if (retryJob?.isActive == true) {
                    Log.d(TAG, "Reconnect cancelled - playWhenReady=false (reason=$reason)")
                }
                retryJob?.cancel()
                pausedAtMs = SystemClock.elapsedRealtime()
                return
            }
            val pausedFor = SystemClock.elapsedRealtime() - pausedAtMs
            val needsReload = (pausedAtMs != 0L && pausedFor > LIVE_RESYNC_AFTER_MS &&
                player.playbackState == Player.STATE_READY) ||
                player.playbackState == Player.STATE_IDLE ||
                player.playbackState == Player.STATE_ENDED ||
                player.playerError != null
            pausedAtMs = 0L
            if (needsReload) {
                // Reopen at the live edge if paused >30s or recovering from error/IDLE/ENDED.
                Log.d(TAG, "Resumed needing reload (pausedFor=${pausedFor}ms, state=${player.playbackState}) - reloading live stream")
                // Posted (not immediate) so the player is not re-entered from its own callback.
                serviceScope.launch(Dispatchers.Main) { restartStream() }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (crossfadeJob?.isActive == true) {
                Log.d(TAG, "Ignoring outgoing error during active crossfade: ${error.errorCodeName}")
                return
            }
            Log.e(
                TAG,
                "Playback error: errorCode=${error.errorCode} errorCodeName=${error.errorCodeName} " +
                    "message=${error.message} cause=${error.cause} " +
                    "mediaItem=${lastRequestedItem?.localConfiguration?.uri}",
                error
            )
            scheduleReconnect()
        }
    }

    private fun syncPowerMetadata() {
        // Task 5 clear rule, silence half: track how long playback has been inaudible.
        // Brief buffering (RECONNECTING) preserves the title; at the 30s NO_CONNECTION
        // threshold the shown song is stale and is cleared exactly once.
        if (player.isPlaying) {
            silentSinceMs = 0L
        } else {
            if (silentSinceMs == 0L) silentSinceMs = SystemClock.elapsedRealtime()
            val silentForMs = SystemClock.elapsedRealtime() - silentSinceMs
            if (shouldClearTrackTitle(player.playbackState, silentForMs) &&
                TrackTitleState.title.value != null
            ) {
                TrackTitleState.clear()
            }
        }
        val stationId = player.currentMediaItem?.mediaId
            ?.takeIf { player.isPlaying && it in setOf("powerhit", "powerhitgold") }
        if (stationId == metadataStationId && (stationId == null || metadataJob?.isActive == true)) return
        metadataJob?.cancel()
        metadataStationId = stationId
        metadataJob = null
        powerRetryPolicy.reset()
        if (stationId == null) return
        metadataJob = serviceScope.launch {
            while (true) {
                val result = powerMetadata.fetchPowerTitle(stationId)
                if (player.currentMediaItem?.mediaId == stationId && player.isPlaying) {
                    val shown = TrackTitleState.title.value
                    val next = powerRetryPolicy.apply(result, shown)
                    if (isTrackTitleChange(next, shown)) {
                        // Track() titles are already parsed; retention keeps `shown`.
                        // EmptyOrStale/NetworkError-exhausted clear via update(null).
                        TrackTitleState.update(next)
                        if (isTrackTitleChange(TrackTitleState.title.value, shown)) {
                            try {
                                triggerNotificationUpdate()
                            } catch (e: Exception) {
                                Log.w(TAG, "Notification update failed", e)
                            }
                        }
                    }
                }
                delay(20_000L)
            }
        }
    }

    private fun scheduleReconnect(immediate: Boolean = false) {
        retryJob?.cancel()
        val delayMs = if (immediate) 0L else retryDelaysMs.getOrElse(retryAttempt) { retryDelaysMs.last() }
        retryAttempt++
        Log.d(TAG, "Reconnect scheduled in ${delayMs}ms (attempt=$retryAttempt)")
        retryJob = serviceScope.launch {
            delay(delayMs)
            if (!player.playWhenReady) {
                Log.d(TAG, "Reconnect skipped - no longer playWhenReady")
                return@launch
            }
            restartStream()
        }
    }

    private fun restartStream() {
        // Task 5 guard: a pause landing before this (possibly posted) restart executes
        // must never be overridden by stale reconnect/resume intent.
        if (!shouldRestartStream(player.playWhenReady)) {
            Log.d(TAG, "Restart skipped - no longer playWhenReady")
            return
        }
        val item = player.currentMediaItem ?: lastRequestedItem
        if (item == null) {
            Log.d(TAG, "Restart skipped - nothing to play")
            return
        }
        Log.d(TAG, "Restarting stream: uri=${item.localConfiguration?.uri}")
        try {
            player.stop()
            player.setMediaItem(item)
            player.prepare()
            player.play()
        } catch (e: Exception) {
            Log.e(TAG, "Restart failed", e)
        }
    }

    /**
     * P0-2: cancel any in-flight crossfade IMMEDIATELY and silencing the standby so
     * dual simultaneous audio can never leak. Every `crossfadeJob?.cancel()` site
     * (tune/stop/destroy/fadeInReconnect entry) goes through here.
     */
    private fun cancelCrossfade(stopStandby: Boolean = true) {
        crossfadeJob?.cancel()
        crossfadeJob = null
        if (stopStandby) {
            standbyReady = false
            standbyPreparedAtMs = 0L
            standbyStationId = null
            standbyTrackTitle = null
            try {
                standbySlot.exoPlayer.playWhenReady = false
                standbySlot.exoPlayer.stop()
                standbySlot.exoPlayer.volume = 0f
            } catch (e: Exception) {
                Log.w(TAG, "Standby stop on cancel failed", e)
            }
        }
        pendingFadeInOnReady = false
        if (::activeSlot.isInitialized) {
            activeSlot.exoPlayer.volume = 1f
        }
    }

    private fun applyGainDb(db: Float) {
        // T-015 P2-2: ONLY the active slot. The standby processor is set exclusively in
        // prewarmStation() for the station it is buffering — never clobbered here.
        // Always push (no equality skip): a freshly promoted slot must receive its gain.
        currentGainDb = db
        gainProcessor?.setGainDb(db)
    }

    /** 300ms reconnect fade-in (Radijas 2.0): volume ramps 0 -> 1 via TunerCrossfade. */
    private fun fadeInReconnect() {
        cancelCrossfade()
        player.volume = 0f
        val startedAt = SystemClock.elapsedRealtime()
        crossfadeJob = serviceScope.launch {
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                player.volume = TunerCrossfade.reconnectGain(elapsed)
                if (elapsed >= TunerCrossfade.RECONNECT_FADE_IN_MS) break
                delay(16L)
            }
            player.volume = 1f
        }
    }

    /**
     * Quietly buffer [station] on the standby player (Radijas 2.0 neighbor pre-warm):
     * volume 0, not playWhenReady, fast 4s timeouts so a dead neighbor never stalls the
     * dial. No-op when the standby already holds this station.
     */
    private fun prewarmStation(station: RadioStation) {
        if (standbyStationId == station.id) return
        try {
            val standby = standbySlot.exoPlayer
            standbyStationId = station.id
            standbyReady = false
            standbyPreparedAtMs = 0L
            standbyTrackTitle = null
            standbySlot.levelTracker.enabled = false
            standbySlot.gainProcessor.setGainDb(station.gainDb)
            standby.playWhenReady = false
            standby.stop()
            standby.volume = 0f
            standby.setMediaItem(station.toMediaItem(this))
            standby.prepare()
            Log.d(TAG, "Pre-warming station ${station.id} (ch ${station.channelNumber})")
        } catch (e: Exception) {
            Log.w(TAG, "Pre-warm failed for ${station.id}", e)
        }
    }

    /**
     * Tune the session player to [station] with the best available transition:
     * equal-power 650ms A/B crossfade when the standby already holds it READY and is
     * audible-adjacent; otherwise the documented fallback — 250ms fade-out, switch,
     * 400ms fade-in. This is the user-visible switch path (remote/notification zapping);
     * in-app playStation keeps its instant switch for TalkBack-critical feedback.
     */
    private fun tuneToStation(station: RadioStation) {
        val canPromoteStandby = crossfadeJob?.isActive != true &&
            standbyStationId == station.id &&
            standbyFresh() &&
            standbySlot.exoPlayer.playbackState == Player.STATE_READY
        // Only stop standby when we are NOT about to promote its fresh READY buffer!
        cancelCrossfade(stopStandby = !canPromoteStandby)
        repository.setLastStationId(station.id)
        lastRequestedItem = station.toMediaItem(this)
        retryJob?.cancel()
        retryAttempt = 0
        // Same-station re-tune: skip only when already actively playing (not errored/IDLE/ENDED).
        if (player.currentMediaItem?.mediaId == station.id && player.isPlaying) {
            applyGainDb(station.gainDb)
            return
        }
        if (canPromoteStandby) {
            crossfadeToStandby(station)
        } else {
            if (standbyStationId == station.id && standbyReady) {
                Log.d(TAG, "Standby buffer stale (>${STANDBY_TTL_MS}ms) — fresh switch to ${station.id}")
            }
            fadeSwitchTo(station)
        }
        Log.d(TAG, "Tuned to ${station.id} (ch ${station.channelNumber})")
    }

    private fun crossfadeToStandby(station: RadioStation) {
        val outgoingSlot = activeSlot
        val incomingSlot = standbySlot
        val outgoing = outgoingSlot.exoPlayer
        val incoming = incomingSlot.exoPlayer
        standbyStationId = null
        standbyReady = false
        standbyPreparedAtMs = 0L
        // Incoming becomes the publishing slot only at swap time (below), so its
        // pre-warm silence never stomps the outgoing visualizer mid-fade.
        Log.d(TAG, "Crossfading to ${station.id} (equal-power 650ms)")
        crossfadeJob?.cancel()
        crossfadeJob = null
        val totalMs = TunerCrossfade.SWITCH_FADE_OUT_MS + TunerCrossfade.SWITCH_FADE_IN_MS
        val startedAt = SystemClock.elapsedRealtime()
        crossfadeJob = serviceScope.launch {
            incoming.volume = 0f
            incoming.play()
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                val progress = (elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                val (outGain, inGain) = TunerCrossfade.equalPower(progress)
                outgoing.volume = outGain
                incoming.volume = inGain
                if (progress >= 1f) break
                delay(16L)
            }
            incoming.volume = 1f
            outgoing.playWhenReady = false
            outgoing.stop()
            outgoing.volume = 0f
            outgoing.clearMediaItems()
            // Atomic slot swap (P0-1): the newly active player ALWAYS holds Android
            // audio focus; the demoted player becomes a focus-less standby again.
            incoming.setAudioAttributes(audioAttributes, true)
            outgoing.setAudioAttributes(audioAttributes, false)
            // Listener rotation so A/B crossfades work forever: resilience follows the
            // active slot, the named standbyListener follows the demoted shell.
            outgoing.removeListener(resiliencePlayerListener)
            incoming.removeListener(standbyListener)
            incoming.addListener(resiliencePlayerListener)
            outgoing.addListener(standbyListener)
            activeSlot = incomingSlot
            standbySlot = outgoingSlot
            activeSlot.levelTracker.enabled = true
            standbySlot.levelTracker.enabled = false
            sessionPlayer.swapDelegateTo(incoming)
            mediaLibrarySession?.setPlayer(sessionPlayer.current)
            // P1-1/P1-2: unconditionally replace or clear TrackTitleState on promotion
            // (so the previous station's song never lingers) and kick Power polling.
            val captured = standbyTrackTitle
            standbyTrackTitle = null
            if (captured != null) {
                TrackTitleState.update(captured)
            } else {
                TrackTitleState.clear()
            }
            try {
                triggerNotificationUpdate()
            } catch (e: Exception) {
                Log.w(TAG, "Notification update after promotion failed", e)
            }
            syncPowerMetadata()
            applyGainDb(station.gainDb)
            prewarmStation(repository.nextStation(station.id))
        }
    }

    private fun fadeSwitchTo(station: RadioStation) {
        crossfadeJob?.cancel()
        crossfadeJob = null
        val startedAt = SystemClock.elapsedRealtime()
        crossfadeJob = serviceScope.launch {
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                player.volume = TunerCrossfade.fadeOutGain(
                    elapsed.toFloat() / TunerCrossfade.SWITCH_FADE_OUT_MS.toFloat()
                )
                if (elapsed >= TunerCrossfade.SWITCH_FADE_OUT_MS) break
                delay(16L)
            }
            player.stop()
            player.volume = 0f
            pendingFadeInOnReady = true
            player.setMediaItem(station.toMediaItem(this@RadijasPlaybackService))
            player.prepare()
            player.play()
            // P1-5: the 400ms fade-in no longer runs here (that finished during silent
            // buffering). resiliencePlayerListener runs it on STATE_READY instead.
            applyGainDb(station.gainDb)
            prewarmStation(repository.nextStation(station.id))
        }
    }

    /** P1-5: 400ms fade-in from the deferred switch, fired on STATE_READY. */
    private fun runDeferredFadeIn() {
        crossfadeJob?.cancel()
        val startedAt = SystemClock.elapsedRealtime()
        crossfadeJob = serviceScope.launch {
            player.volume = 0f
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                player.volume = TunerCrossfade.fadeInGain(
                    elapsed.toFloat() / TunerCrossfade.SWITCH_FADE_IN_MS.toFloat()
                )
                if (elapsed >= TunerCrossfade.SWITCH_FADE_IN_MS) break
                delay(16L)
            }
            player.volume = 1f
        }
    }

    /** Next/previous station zap with crossfade (session + forwarding-player entry). */
    private fun tuneByDelta(next: Boolean) {
        val currentId = player.currentMediaItem?.mediaId ?: lastRequestedItem?.mediaId
        val target = when {
            currentId != null && next -> repository.nextStation(currentId)
            currentId != null -> repository.previousStation(currentId)
            next -> repository.stations.first()
            else -> repository.stations.last()
        }
        Log.d(TAG, "Tune ${if (next) "next" else "previous"} -> ${target.id} (ch ${target.channelNumber})")
        tuneToStation(target)
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        val callback = object : ConnectivityManager.NetworkCallback() {
            // Called on a ConnectivityManager thread; ExoPlayer must only be accessed on the main thread.
            override fun onAvailable(network: Network) {
                serviceScope.launch {
                    if (retryJob?.isActive == true && player.playWhenReady && player.playbackState != Player.STATE_READY) {
                        Log.d(TAG, "Network available again - reconnecting immediately")
                        scheduleReconnect(immediate = true)
                    }
                }
            }
        }
        networkCallback = callback
        try {
            cm.registerDefaultNetworkCallback(callback)
        } catch (_: Exception) {
        }
    }


    /**
     * Builds an ExoPlayer for this service. The sink chain is
     * GainLimiter -> Tee(visualizer tap): per-station dB + soft limiter first, then the
     * FFT tap, so the waves show the loudness-normalized signal. BOTH slots use the
     * standard 10s timeouts (P0-1) so a promoted standby is never stuck with fast
     * pre-warm timeouts; the standby differs only in volume 0 + no audio focus.
     */
    private fun buildSlot(standby: Boolean): PlayerSlot {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val audioSessionId = audioManager?.generateAudioSessionId()?.takeIf { it != 0 }
            ?: C.AUDIO_SESSION_ID_UNSET
        val gain = GainLimiterAudioProcessor()
        val tracker = SynchronizedAudioLevelTracker()
        // P0-1: standard timeouts for BOTH slots (no fast-timeout standby factory).
        val dataSourceFactory = httpDataSourceFactory
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean
            ): AudioSink {
                val delegate = DefaultAudioSink.Builder(context)
                    .setAudioProcessors(
                        arrayOf(gain, TeeAudioProcessor(tracker.bufferSink))
                    )
                    .build()
                return SynchronizedLevelAudioSink(delegate, tracker)
            }
        }
        val exoPlayer = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(dataSourceFactory))
            .setLoadControl(createLoadControl())
            .build()
            .apply {
                if (audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                    setAudioSessionId(audioSessionId)
                }
                setAudioAttributes(
                    audioAttributes,
                    // Standby must NEVER request/abandon audio focus — its incoming.play()
                    // during crossfade would duck/pause the outgoing station. The flag is
                    // flipped on swap (P0-1) so the active slot always holds focus.
                    !standby
                )
                setHandleAudioBecomingNoisy(true)
                // Keeps CPU and Wi-Fi awake while streaming; without it playback stops with the screen off.
                setWakeMode(C.WAKE_MODE_NETWORK)
                volume = if (standby) 0f else 1f
                if (!standby) {
                    addListener(resiliencePlayerListener)
                } else {
                    // Named standby listener (P0-1): rotated to the demoted slot on swap.
                    addListener(standbyListener)
                }
            }
        return PlayerSlot(
            exoPlayer = exoPlayer,
            gainProcessor = gain,
            levelTracker = tracker,
            handleAudioFocus = !standby
        ).also { slot ->
            slot.levelTracker.enabled = !standby
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Must be replaced before the session is built: Media3 updates the notification from the
        // session's own events and would otherwise post its default transport-control notification.
        setMediaNotificationProvider(RadijasNotificationProvider(this))
        repository = RadioRepository(applicationContext)

        activeSlot = buildSlot(standby = false)
        standbySlot = buildSlot(standby = true)
        sessionPlayer = TunerPlayerHolder(
            initialDelegate = activeSlot.exoPlayer,
            onTuneNext = { tuneByDelta(next = true) },
            onTunePrevious = { tuneByDelta(next = false) },
            onStop = { stopPlayback() }
        )

        registerNetworkCallback()

        // Tapping the media notification brings the app back to the front.
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // Built here, not as a field: the callback needs `packageName`, and property initializers
        // run in the service constructor before the context is attached.
        mediaLibrarySession = MediaLibrarySession.Builder(
            this,
            sessionPlayer.current,
            RestrictedConnectionCallback(packageName, libraryCallback, object : PrewarmCommandHandler {
                override fun onPrewarmCommand(stationId: String) {
                    val station = repository.stations.firstOrNull { it.id == stationId }
                    if (station != null) {
                        Log.d(TAG, "Prewarm requested via session: ${station.id}")
                        prewarmStation(station)
                    }
                }
            }, object : TuneCommandHandler {
                override fun onTuneCommand(stationId: String) {
                    val station = repository.stations.firstOrNull { it.id == stationId }
                    if (station != null) {
                        Log.d(TAG, "Tune requested via session: ${station.id}")
                        tuneToStation(station)
                    }
                }
            })
        )
            .setSessionActivity(sessionActivity)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaLibrarySession

    /**
     * „Stabdyti" in the notification targets the service directly (see
     * [RadijasNotificationProvider]), so it keeps working even when the activity is gone. This
     * path is deliberately independent of the session: no controller has to be connected.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Log.d(TAG, "Stop requested from notification")
                stopPlayback()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PREV -> {
                Log.d(TAG, "Previous station requested from notification")
                val currentId = player.currentMediaItem?.mediaId ?: lastRequestedItem?.mediaId
                val target = if (currentId != null) repository.previousStation(currentId)
                    else repository.stations.last()
                tuneToStation(target)
                return START_NOT_STICKY
            }
            ACTION_NEXT -> {
                Log.d(TAG, "Next station requested from notification")
                val currentId = player.currentMediaItem?.mediaId ?: lastRequestedItem?.mediaId
                val target = if (currentId != null) repository.nextStation(currentId)
                    else repository.stations.first()
                tuneToStation(target)
                return START_NOT_STICKY
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /** Ends playback and every pending reconnect; the service is stopped by the caller. */
    private fun stopPlayback() {
        retryJob?.cancel()
        retryJob = null
        retryAttempt = 0
        cancelCrossfade()
        standbySlot.exoPlayer.apply { playWhenReady = false; stop(); clearMediaItems() }
        standbyStationId = null
        standbyReady = false
        standbyPreparedAtMs = 0L
        player.volume = 1f
        player.playWhenReady = false
        player.stop()
        // Nothing stays queued: with an empty timeline Media3 also retires the notification
        // instead of leaving an idle „playing" card behind while the app is still bound.
        player.clearMediaItems()
        lastRequestedItem = null
        silentSinceMs = 0L
        powerRetryPolicy.reset()
        TrackTitleState.clear()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopPlayback()
        stopSelf()
    }

    override fun onDestroy() {
        retryJob?.cancel()
        serviceScope.cancel()
        AudioLevelState.clear()
        networkCallback?.let { cb ->
            try { connectivityManager?.unregisterNetworkCallback(cb) } catch (_: Exception) {}
        }
        cancelCrossfade()
        // Exactly two ExoPlayers exist; release each slot once (no third player leak).
        standbySlot.exoPlayer.removeListener(standbyListener)
        standbySlot.exoPlayer.release()
        activeSlot.exoPlayer.removeListener(resiliencePlayerListener)
        activeSlot.exoPlayer.release()
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        super.onDestroy()
    }

    companion object {
        private const val ROOT_ID = "radijas_root"
        private const val TAG = "RadijasPlaybackService"
        private const val LIVE_RESYNC_AFTER_MS = 30_000L

        /** Notification tuner actions; plain service intents (no session transport semantics). */
        const val ACTION_STOP = "lt.radijas.tv.STOP"
        const val ACTION_PREV = "lt.radijas.tv.PREV_STATION"
        const val ACTION_NEXT = "lt.radijas.tv.NEXT_STATION"

        // T-015 P0-1: both slots share httpDataSourceFactory (10s timeouts) — the old
        // 4s PREWARM_TIMEOUT_MS fast factory was removed so a promoted standby never
        // stays stuck with aggressive timeouts.

        /** P0-2: pre-warmed live buffers older than this are stale and never crossfaded. */
        const val STANDBY_TTL_MS = 20_000L
    }
}
