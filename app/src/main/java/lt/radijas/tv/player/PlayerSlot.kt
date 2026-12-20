package lt.radijas.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/**
 * P0-2/P0-3: one tuner slot bundles everything that must swap atomically on a
 * crossfade — the ExoPlayer, its [GainLimiterAudioProcessor] and its level tracker.
 *
 * Encapsulating the three as a unit is what lets a crossfade swap cleanly: no stale
 * gain reference, no standby tracker racing [AudioLevelState], and exactly two
 * ExoPlayers alive for the service lifetime (active + standby shell).
 */
@OptIn(UnstableApi::class)
internal class PlayerSlot(
    val exoPlayer: ExoPlayer,
    val gainProcessor: GainLimiterAudioProcessor,
    val levelTracker: SynchronizedAudioLevelTracker,
    /** Standby slots must not handle audio focus (would steal it during crossfade). */
    val handleAudioFocus: Boolean
)

/**
 * P0-3: the session-facing player. A [ForwardingPlayer] bound once to the
 * [androidx.media3.session.MediaLibrarySession]; its delegate is the ACTIVE slot's
 * ExoPlayer and is retargeted on crossfade completion via [swapDelegateTo] (the
 * delegate field is final in Media3, so the swap replaces this wrapper's identity
 * through the holder pattern below — see [TunerPlayerHolder]).
 *
 * Transport interception relies on these seek overrides (ForwardingPlayer methods are
 * open, unlike SimpleBasePlayer's final ones): seek/next/prev zap via the service
 * crossfade callbacks. setMediaItem(s) station routing happens via TUNE_COMMAND.
 */
internal class TunerPlayerHolder(
    initialDelegate: Player,
    private val onTuneNext: () -> Unit,
    private val onTunePrevious: () -> Unit,
    private val onStop: () -> Unit = {}
) {
    @Volatile
    var current: ForwardingPlayer = TunerForwardingPlayer(initialDelegate, onTuneNext, onTunePrevious, onStop)
        private set

    fun swapDelegateTo(newDelegate: Player) {
        current = TunerForwardingPlayer(newDelegate, onTuneNext, onTunePrevious, onStop)
    }
}

@OptIn(UnstableApi::class)
internal class TunerForwardingPlayer(
    delegate: Player,
    private val onTuneNext: () -> Unit,
    private val onTunePrevious: () -> Unit,
    private val onStop: () -> Unit = {}
) : ForwardingPlayer(delegate) {

    override fun stop() = onStop()
    override fun seekToNext() = onTuneNext()
    override fun seekToPrevious() = onTunePrevious()
    override fun seekToNextMediaItem() = onTuneNext()
    override fun seekToPreviousMediaItem() = onTunePrevious()

    override fun isCommandAvailable(command: Int): Boolean =
        ((command == Player.COMMAND_SEEK_TO_NEXT ||
            command == Player.COMMAND_SEEK_TO_PREVIOUS ||
            command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM ||
            command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) &&
            currentMediaItem != null) ||
            super.isCommandAvailable(command)

    override fun getAvailableCommands(): Player.Commands {
        val base = super.getAvailableCommands()
        if (currentMediaItem == null) return base
        return base.buildUpon()
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .build()
    }

    // setMediaItem(s) for known stations are routed via the TUNE session command
    // (RadioPlayerManager); direct delegate calls fall through to the slot player.
    override fun setMediaItem(mediaItem: MediaItem) = super.setMediaItem(mediaItem)
    override fun setMediaItems(mediaItems: MutableList<MediaItem>) = super.setMediaItems(mediaItems)
}
