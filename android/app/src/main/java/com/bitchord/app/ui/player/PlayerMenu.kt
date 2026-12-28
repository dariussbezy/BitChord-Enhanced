package com.bitchord.app.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Auth
import com.bitchord.app.data.FeatureGroup
import com.bitchord.app.data.FeaturePlace
import com.bitchord.app.data.Likes
import com.bitchord.app.data.Look
import com.bitchord.app.data.PlayerFeature
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.player.BestPart
import com.bitchord.app.player.Cast
import com.bitchord.app.player.FloatingLyrics
import com.bitchord.app.player.Lyrics
import com.bitchord.app.player.MusicVideo
import com.bitchord.app.player.Player
import com.bitchord.app.player.RepeatMode
import com.bitchord.app.player.Route
import com.bitchord.app.player.StreamCache
import com.bitchord.app.player.Translator
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuButton
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.artworkGlass
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.Pages
import com.bitchord.app.ui.root.PlaylistSheets
import com.bitchord.app.ui.root.SongSheets
import com.bitchord.nativecore.KaraokeStatus
import com.music.bitchord.data.model.LikeStatus
import kotlinx.coroutines.launch

/** Every button of the player, and what it does; where each stands is the listener's to say. */
class PlayerTools(val pane: Pane, val show: (Pane) -> Unit, val picking: LyricPicking) {
    private fun of(feature: PlayerFeature, symbol: String = feature.symbol, label: String = feature.title, on: Boolean? = null, busy: Boolean = false, enabled: Boolean = true,
        choices: List<MenuBlock>? = null, extra: List<MenuBlock>? = null, act: () -> Unit = {}) = PlayerTool(feature.key, symbol, label, on, busy, enabled, choices, extra, act)

    fun bar(): List<PlayerTool> {
        if (pane == Pane.Queue) return if (Look.on(PlayerSwitch.QueueModes)) queueModes() else emptyList()
        if (Player.current == null) return emptyList()
        return Look.barFeatures.mapNotNull { tool(it) ?: if (it == PlayerFeature.FloatingLyrics || it == PlayerFeature.MusicVideo) null else of(it, enabled = false) }
    }

    private fun queueModes() = listOf(
        PlayerTool("shuffle", "shuffle", tr("Shuffle"), Player.shuffle) { Player.toggleShuffle() },
        PlayerTool("repeat", if (Player.repeat == RepeatMode.One) "repeat.1" else "repeat", tr("Repeat"), Player.repeat != RepeatMode.Off) { Player.cycleRepeat() },
        PlayerTool("autoplay", "infinity", tr("AutoPlay"), Player.autoplay) { Player.changeAutoplay(!Player.autoplay) },
        PlayerTool(PlayerFeature.Automix.key, "arrow.triangle.merge", tr("Automix"), Player.automix) { Player.changeAutomix(!Player.automix) },
    )

    private fun version(mode: Translator.Mode, feature: PlayerFeature, hasLyrics: Boolean): PlayerTool {
        val now = Translator.version(mode)
        return of(feature, on = Translator.shown == mode, busy = now == Translator.Version.Working, enabled = hasLyrics && now != Translator.Version.Same) {
            if (Translator.shown != mode && pane != Pane.Lyrics) show(Pane.Lyrics)
            Translator.toggle(mode)
        }
    }

    fun tool(feature: PlayerFeature): PlayerTool? {
        val song = Player.current ?: return null
        val hasLyrics = Lyrics.lines.isNotEmpty()
        return when (feature) {
            PlayerFeature.Karaoke -> of(feature, on = Player.karaoke, busy = Player.karaoke && Player.karaokeStatus?.status == KaraokeStatus.PREPARING) { PlayerSheets.karaoke() }
            PlayerFeature.Translate -> version(Translator.Mode.Translate, feature, hasLyrics)
            PlayerFeature.Romanize -> version(Translator.Mode.Romanize, feature, hasLyrics)
            PlayerFeature.MusicVideo -> if (song.isLocal) null else of(feature, if (MusicVideo.wanted) "play.rectangle.fill" else "play.rectangle", on = MusicVideo.wanted, busy = MusicVideo.wanted && MusicVideo.preparing) { if (!MusicVideo.wanted) show(Pane.Main); MusicVideo.change(!MusicVideo.wanted) }
            PlayerFeature.ListenTogether -> of(feature) { PartySheets.open() }
            PlayerFeature.AudioOutput -> of(feature, if (Cast.casting) "tv.and.hifispeaker.fill" else Route.symbol, Cast.device?.takeIf { Cast.casting }?.name ?: Route.name) { PlayerSheets.output() }
            PlayerFeature.PlayOn -> of(feature, on = Cast.casting) { PlayerSheets.output() }
            PlayerFeature.MixWithOthers -> of(feature, on = Player.mixesWithOthers) { Player.changeMixesWithOthers(!Player.mixesWithOthers); if (Player.mixesWithOthers) Toast.show(tr("Other apps stay audible.")) }
            PlayerFeature.Quality -> quality()?.let { of(feature, it.symbol, it.title) { PlayerSheets.pipeline() } }
            PlayerFeature.PlayingFrom -> originCaption()?.let { of(feature, label = it, enabled = false) }
            PlayerFeature.AudioPipeline -> of(feature) { PlayerSheets.pipeline() }
            PlayerFeature.Automix -> of(feature, on = Player.automix) { Player.changeAutomix(!Player.automix) }
            PlayerFeature.AutomixOverview -> if (Player.automix) of(feature) { PlayerSheets.mix() } else null
            PlayerFeature.SpeedPitch -> of(feature) { PlayerSheets.speedPitch() }
            PlayerFeature.LyricsSource -> of(feature, label = Lyrics.source?.let { tr("Lyrics by %@", it) } ?: feature.title) { PlayerSheets.lyricsSource() }
            PlayerFeature.LyricsOffset -> of(feature, enabled = hasLyrics) { PlayerSheets.lyricsTiming() }
            PlayerFeature.RedoTiming -> if (!Lyrics.canRedoTiming) null else of(feature, enabled = hasLyrics) { Lyrics.redoTiming(); Toast.show(tr("Listening to this song again, closer this time")) }
            PlayerFeature.FloatingLyrics -> of(feature, on = FloatingLyrics.on, enabled = FloatingLyrics.on || hasLyrics) { FloatingLyrics.toggle() }
            PlayerFeature.ShareLyrics -> of(feature, enabled = hasLyrics) { show(Pane.Lyrics); picking.on = true }
            PlayerFeature.SleepTimer -> sleepStatus().let { left -> of(feature, label = left?.let { tr("Sleep timer · %@", it) } ?: feature.title, on = if (left == null) null else true, choices = Actions.sleepChoices()) }
            PlayerFeature.BestPart -> if (BestPart.ms == null) null else of(feature) { BestPart.jump() }
            PlayerFeature.Radio -> of(feature) { Player.playRadio(song) }
            PlayerFeature.AddToPlaylist -> song.videoId?.takeIf { Auth.signedIn }?.let { id -> of(feature) { PlaylistSheets.pick(listOf(id), song.title) } }
            PlayerFeature.SongInfo -> of(feature) { SongSheets.info(song) }
            PlayerFeature.TrackLog -> of(feature) { SongSheets.log(song) }
            else -> null
        }
    }

    // ---- The ⋯ menu --------------------------------------------------------

    fun menu(): List<MenuBlock> {
        val song = Player.current ?: return emptyList()
        val blocks = ArrayList<MenuBlock>()
        val rates = Look.place(PlayerFeature.Rating) == FeaturePlace.Menu
        val id = song.videoId
        if (rates && Auth.signedIn && id != null) {
            val liked = Likes.liked(song); val off = Likes.of(id) == LikeStatus.DISLIKE
            blocks += MenuBlock(listOf(MenuRow(tr("Like"), if (liked) "star.fill" else "star") { Player.toggleLike(song) }, MenuRow(tr("Dislike"), if (off) "hand.thumbsdown.fill" else "hand.thumbsdown") { Player.dislike(song) }), side = true)
        }
        if (Look.place(PlayerFeature.ChangeQuality) == FeaturePlace.Menu) blocks += MenuBlock(Actions.quality(song))
        for (group in Look.groups) {
            if (group == FeatureGroup.Song) { blocks += MenuBlock(Look.menuFeatures(group).mapNotNull { songRow(it) }); continue }
            blocks += MenuBlock(Look.menuFeatures(group).mapNotNull(::tool).flatMap { listOfNotNull(row(it), if (it.id == PlayerFeature.Translate.key && it.on == true) MenuRow(tr("Choose Language…"), "character.bubble") { PlayerSheets.language() } else null) }, group.title)
        }
        if (rates) blocks += MenuBlock(listOf(MenuRow(tr("Share"), "square.and.arrow.up") { Actions.share(Actions.link(song)) }))
        return blocks
    }

    private fun row(tool: PlayerTool) = MenuRow(tool.label, tool.symbol, tool.on, tool.enabled, choices = tool.choices, act = tool.act)

    private fun songRow(feature: PlayerFeature): MenuRow? {
        val song = Player.current ?: return null
        return when (feature) {
            PlayerFeature.PlayNext -> MenuRow(feature.title, feature.symbol) { Actions.next(song) }
            PlayerFeature.AddToQueue -> MenuRow(feature.title, feature.symbol) { Actions.queue(song) }
            PlayerFeature.Download -> Actions.downloadRow(song)
            PlayerFeature.RemoveFromCache -> song.videoId?.takeIf { Player.loadedPath?.contains("/songs/") == true }?.let { id -> MenuRow(feature.title, feature.symbol, destructive = true) { Player.scope.launch { StreamCache.forget(id); Toast.show(tr("Removed from cache")) } } }
            PlayerFeature.OpenAlbum -> song.albumId?.let { MenuRow(feature.title, feature.symbol) { Pages.browse(it, song.albumName ?: tr("Album")) } }
            PlayerFeature.OpenArtist -> {
                val all = Actions.artists(song.artist, song.artistId)
                if (all.size > 1) MenuRow(feature.title, "person.crop.circle", choices = listOf(MenuBlock(all.map { (name, id) -> MenuRow(name) { Pages.artist(name, id) } })))
                else if (all.isNotEmpty()) MenuRow(feature.title, "person.crop.circle") { Pages.artist(song.artist, song.artistId) } else null
            }
            else -> tool(feature)?.let(::row)
        }
    }
}

fun sleepStatus(): String? {
    if (Player.sleepAfterTrack) return tr("End of track")
    val left = (Player.sleepAt ?: return null) - System.currentTimeMillis()
    Player.positionSecond
    return clockTime((left / 1000.0).coerceAtLeast(0.0))
}

@Composable
fun MoreButton(tools: PlayerTools) = MenuButton(tools::menu, Modifier.size(34.dp), dark = true, label = tr("More")) {
    Box(Modifier.matchParentSize().artworkGlass(CapsuleShape, backdrop = false))
    SymbolIcon("ellipsis", 15.dp, tint = Color.White)
}

object PartySheets { fun open() = com.bitchord.app.ui.settings.PartyScreen.open() }
