package com.bitchord.app.player

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.bitchord.app.MainActivity
import com.bitchord.app.data.FeaturePlace
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.PlaybackState
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The player as Android sees it: in the notifications, on the lock screen, in the car, on the headphones' buttons. */
@OptIn(UnstableApi::class)
private class Shown : SimpleBasePlayer(Looper.getMainLooper()) {
    private var told = 0.0
    private var toldAt = 0L

    fun changed() = invalidateState()

    /** Android counts on by itself; it is told again only where a wait or a skip has put it out. */
    fun follow() {
        if (!Player.isPlaying) return
        val counted = told + (SystemClock.elapsedRealtime() - toldAt) / 1000.0 * Player.speed
        if (kotlin.math.abs(counted - Player.now()) > 1.5) invalidateState()
    }

    private fun item(index: Int, entry: QueueEntry): MediaItemData {
        val meta = MediaMetadata.Builder().setTitle(entry.title).setArtist(entry.artist).setAlbumTitle(entry.albumName)
            .setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setArtworkUri(Artwork.sized(entry.thumbnailUrl, 544)?.let(Uri::parse)).build()
        val seconds = if (index == Player.playingIndex && Player.duration > 0) Player.duration else entry.durationSeconds
        return MediaItemData.Builder("$index:${entry.id}").setMediaItem(MediaItem.Builder().setMediaId(entry.id).setMediaMetadata(meta).build())
            .setMediaMetadata(meta).setIsSeekable(true).setDurationUs(if (seconds > 0) (seconds * 1e6).toLong() else C.TIME_UNSET).build()
    }

    override fun getState(): State {
        val commands = androidx.media3.common.Player.Commands.Builder().addAll(
            COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP, COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_MEDIA_ITEM, COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE, COMMAND_GET_METADATA,
            COMMAND_GET_AUDIO_ATTRIBUTES, COMMAND_SET_REPEAT_MODE, COMMAND_SET_SHUFFLE_MODE, COMMAND_RELEASE,
        ).build()
        val state = State.Builder().setAvailableCommands(commands).setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build())
        val queue = Player.queue
        val index = Player.playingIndex
        val song = Player.current
        if (song == null || index !in queue.indices) return state.setPlaybackState(STATE_IDLE).build()
        // The song and its neighbours: a list of hundreds would be sent over whole each time.
        val from = maxOf(0, index - 1)
        val rows = (from..minOf(queue.size - 1, index + 20)).map { item(it, queue[it]) }
        val at = (Player.now() * 1000).toLong()
        val playing = Player.isPlaying
        told = at / 1000.0; toldAt = SystemClock.elapsedRealtime()
        return state.setPlaylist(rows).setCurrentMediaItemIndex(index - from)
            .setPlayWhenReady(playing || Player.isBuffering, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(if (Player.isBuffering) STATE_BUFFERING else if (Player.state == PlaybackState.STOPPED) STATE_ENDED else STATE_READY)
            .setPlaybackParameters(PlaybackParameters(Player.speed.toFloat()))
            .setContentPositionMs(if (playing) PositionSupplier.getExtrapolating(at, Player.speed.toFloat()) else PositionSupplier.getConstant(at))
            .setRepeatMode(when (Player.repeat) { RepeatMode.Off -> REPEAT_MODE_OFF; RepeatMode.One -> REPEAT_MODE_ONE; RepeatMode.All -> REPEAT_MODE_ALL })
            .setShuffleModeEnabled(Player.shuffle).build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        val on = Player.isPlaying || Player.isBuffering
        if (playWhenReady != on) { if (playWhenReady) Player.toggle() else Player.pause() }
        return Futures.immediateVoidFuture()
    }
    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()
    override fun handleStop(): ListenableFuture<*> { Player.pause(); return Futures.immediateVoidFuture() }
    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()
    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> { Player.cycleRepeat(); return Futures.immediateVoidFuture() }
    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> { if (shuffleModeEnabled != Player.shuffle) Player.toggleShuffle(); return Futures.immediateVoidFuture() }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> Player.next()
            COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> Player.previous()
            else -> {
                val row = maxOf(0, Player.playingIndex - 1) + mediaItemIndex
                if (mediaItemIndex == C.INDEX_UNSET || row == Player.playingIndex) Player.seek(if (positionMs == C.TIME_UNSET) 0.0 else positionMs / 1000.0)
                else Player.playAt(row)
            }
        }
        return Futures.immediateVoidFuture()
    }
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var shown: Shown
    private val like = SessionCommand("bitchord.like", Bundle.EMPTY)
    private var liked: Boolean? = null
    private lateinit var awake: PowerManager.WakeLock
    private val changed: () -> Unit = { update() }
    private val second: () -> Unit = { shown.follow() }

    override fun onCreate() {
        super.onCreate()
        shown = Shown()
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bitchord:playing").apply { setReferenceCounted(false) }
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).setAction(MainActivity.OPEN_PLAYER).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, shown).setSessionActivity(open).setMediaButtonPreferences(buttons()).setCallback(object : MediaSession.Callback {
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(like).build()).build()

            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                if (command.customAction == like.customAction) Player.toggleLike()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

            override fun onPlaybackResumption(session: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val song = Player.current ?: return Futures.immediateFailedFuture(UnsupportedOperationException())
                if (isForPlayback && !Player.isPlaying) Player.toggle()
                return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(listOf(MediaItem.Builder().setMediaId(song.id).build()), 0, (Player.now() * 1000).toLong()))
            }
        }).build()
        Player.hooks.second += second
        Player.hooks.changed += changed
    }

    /** The star stands before “back”, as on the iPhone. */
    private fun buttons(): List<CommandButton> {
        liked = Player.isLiked
        return listOf(CommandButton.Builder(if (liked == true) CommandButton.ICON_STAR_FILLED else CommandButton.ICON_STAR_UNFILLED)
            .setDisplayName(if (liked == true) tr("Remove from Liked") else tr("Like")).setSessionCommand(like)
            .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW).build())
    }

    @SuppressLint("WakelockTimeout")
    private fun update() {
        shown.changed()
        if (liked != Player.isLiked) session?.setMediaButtonPreferences(buttons())
        val works = Player.isPlaying || Player.isBuffering
        if (works != awake.isHeld) if (works) awake.acquire() else awake.release()
    }

    override fun onGetSession(controller: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        Player.saveNow()
        if (!Player.isPlaying && !Player.isBuffering) stopSelf()
    }

    override fun onDestroy() {
        Player.hooks.changed -= changed
        Player.hooks.second -= second
        if (awake.isHeld) awake.release()
        session?.release()
        session = null
        super.onDestroy()
    }
}

/** Keeps the service there from the first song on. */
object SystemPlayer {
    private var controller: ListenableFuture<MediaController>? = null
    private var letGo: Job? = null

    fun start(context: Context) {
        val app = context.applicationContext
        Player.hooks.changed += {
            if (Player.isPlaying || Player.isBuffering) {
                letGo?.cancel(); letGo = null
                if (controller == null) controller = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
            } else if (controller != null && letGo == null) letGo = Player.scope.launch {
                // Paused for long: nothing of it needs to stay in memory.
                delay(20 * 60_000)
                controller?.let(MediaController::releaseFuture)
                controller = null
                letGo = null
            }
        }
    }
}
