package lt.radijas.tv.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture

/**
 * Decides what a connected controller may ask the player to do.
 *
 * Radijas 2.0 ("Tuner Light") reverses the Approach-A lock-down: this is now a platform
 * citizen. External/system/Assistant/notification controllers receive play/pause, stop,
 * set-media-item (voice search + tuning), next/previous (station zapping via the service's
 * playlist handling), and all read-only GET commands. What stays off is everything that
 * makes no sense on a live radio stream: seeking within the stream, shuffling/repeat/speed.
 *
 * The grant is applied at connection time in [RestrictedConnectionCallback.onConnect], so a
 * disallowed command is never advertised to the controller in the first place.
 */
@OptIn(UnstableApi::class)
internal object SessionCommandPolicy {

    /**
     * Our own MediaController (the one [RadioPlayerManager] drives) still gets the superset
     * with library/session commands; every other controller — including Media3's notification
     * controller, whose command set Media3 copies into the platform session — now gets the
     * unlocked [externalControllerCommands] set.
     */
    fun allowsFullControl(
        controllerPackage: String,
        appPackage: String,
        isNotificationController: Boolean
    ): Boolean = controllerPackage == appPackage && !isNotificationController

    /** Custom session command: quietly buffer a station on the service standby player. */
    val PREWARM_COMMAND: SessionCommand = SessionCommand("lt.radijas.tv.session.PREWARM", android.os.Bundle.EMPTY)

    const val PREWARM_STATION_ID_EXTRA = "lt.radijas.tv.extra.PREWARM_STATION_ID"

    /**
     * P0-3: custom session command routing in-app station switches through the service's
     * crossfade tuner instead of a hard controller-side setMediaItem cut.
     */
    val TUNE_COMMAND: SessionCommand = SessionCommand("lt.radijas.tv.session.TUNE", android.os.Bundle.EMPTY)

    const val TUNE_STATION_ID_EXTRA = "lt.radijas.tv.extra.TUNE_STATION_ID"

    /** Commands a tuner must never offer on a live stream, even unlocked. */
    val FORBIDDEN_EXTERNAL_COMMANDS: IntArray = intArrayOf(
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_MEDIA_ITEM,
        Player.COMMAND_SEEK_BACK,
        Player.COMMAND_SEEK_FORWARD,
        Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
        Player.COMMAND_SET_SPEED_AND_PITCH,
        Player.COMMAND_SET_SHUFFLE_MODE,
        Player.COMMAND_SET_REPEAT_MODE,
        Player.COMMAND_CHANGE_MEDIA_ITEMS
    )

    /**
     * Radijas 2.0 unlock: read-only GETs plus transport/tuning — PLAY_PAUSE, STOP,
     * SET_MEDIA_ITEM, and next/previous (both plain COMMAND_SEEK_TO_NEXT/PREVIOUS and the
     * media-item variants, which the service maps to station zapping). PREPARE is included
     * so a cold voice-search `playFromSearch` (media button / Assistant) can actually start.
     */
    fun externalControllerCommands(): Player.Commands =
        Player.Commands.Builder()
            .addAllReadOnlyCommands()
            .add(Player.COMMAND_PLAY_PAUSE)
            .add(Player.COMMAND_PREPARE)
            .add(Player.COMMAND_STOP)
            .add(Player.COMMAND_SET_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .build()
}

/**
 * The callback the service installs: it forwards the library/browse behaviour untouched and
 * answers every controller connection with the command set from [SessionCommandPolicy].
 *
 * It is a real class rather than a private override inside the service so a test can hand it the
 * same `ControllerInfo` Media3 hands a real controller and assert the commands it would receive.
 * `MediaSession.isMediaNotificationController` singles out the notification's own internal
 * controller, which connects from this package but only renders the notification.
 *
 * The platform session only receives this command set when the notification controller connects, a
 * moment after the service starts. A legacy play in that brief window can start nothing: the
 * service starts with no media item, and an `ACTION_PLAY` / media button cannot set one (`play()`
 * on an empty timeline is a no-op), so there is nothing to un-pause and no pause state to fall into.
 */
@OptIn(UnstableApi::class)
internal interface PrewarmCommandHandler {
    fun onPrewarmCommand(stationId: String)
}

internal interface TuneCommandHandler {
    fun onTuneCommand(stationId: String)
}


internal class RestrictedConnectionCallback(
    private val appPackage: String,
    private val delegate: MediaLibrarySession.Callback,
    private val prewarmHandler: PrewarmCommandHandler? = null,
    private val tuneHandler: TuneCommandHandler? = null
) : MediaLibrarySession.Callback {


    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: android.os.Bundle
    ): com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.SessionResult> {
        if (customCommand == SessionCommandPolicy.PREWARM_COMMAND) {
            val stationId = args.getString(SessionCommandPolicy.PREWARM_STATION_ID_EXTRA)
            if (stationId != null) {
                prewarmHandler?.onPrewarmCommand(stationId)
                return com.google.common.util.concurrent.Futures.immediateFuture(
                    androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS)
                )
            }
        }
        if (customCommand == SessionCommandPolicy.TUNE_COMMAND) {
            val stationId = args.getString(SessionCommandPolicy.TUNE_STATION_ID_EXTRA)
            if (stationId != null) {
                tuneHandler?.onTuneCommand(stationId)
                return com.google.common.util.concurrent.Futures.immediateFuture(
                    androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS)
                )
            }
        }
        return super.onCustomCommand(session, controller, customCommand, args)
    }

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): MediaSession.ConnectionResult {
        val isNotificationController = session.isMediaNotificationController(controller)
        val fullControl = SessionCommandPolicy.allowsFullControl(
            controllerPackage = controller.packageName,
            appPackage = appPackage,
            isNotificationController = isNotificationController
        )
        if (fullControl) {
            // Session + library commands and every player command: our own MediaController still
            // has to prepare, play, set items and stop.
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                        .buildUpon().add(SessionCommandPolicy.PREWARM_COMMAND).add(SessionCommandPolicy.TUNE_COMMAND).build()
                )
                .setAvailablePlayerCommands(Player.Commands.Builder().addAllCommands().build())
                .build()
        }
        Log.d(
            TAG,
            "Unlocked controller ${controller.packageName} (notification=$isNotificationController)"
        )
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            .setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon().add(SessionCommandPolicy.PREWARM_COMMAND).add(SessionCommandPolicy.TUNE_COMMAND).build()
            )
            .setAvailablePlayerCommands(SessionCommandPolicy.externalControllerCommands())
            .build()
    }

    // NOTE (file name kept for import compatibility): the policy is now "unlocked" for
    // external controllers; see SessionCommandPolicy docs.
    // Kotlin's `MediaLibrarySession.Callback by delegate` does not forward Java default methods -
    // the generated class only overrides what is written here, and every library callback silently
    // fell back to the (empty) interface defaults. So the methods the service's callback overrides
    // are forwarded by hand; when one is added there, it has to be added here too.

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<MediaItem>> =
        delegate.onGetLibraryRoot(session, browser, params)

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        delegate.onGetChildren(session, browser, parentId, page, pageSize, params)

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String
    ): ListenableFuture<LibraryResult<MediaItem>> =
        delegate.onGetItem(session, browser, mediaId)

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>
    ): ListenableFuture<MutableList<MediaItem>> =
        delegate.onAddMediaItems(mediaSession, controller, mediaItems)

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> =
        delegate.onSearch(session, browser, query, params)

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        delegate.onGetSearchResult(session, browser, query, page, pageSize, params)

    private companion object {
        const val TAG = "RestrictedConnectionCallback"
    }
}
