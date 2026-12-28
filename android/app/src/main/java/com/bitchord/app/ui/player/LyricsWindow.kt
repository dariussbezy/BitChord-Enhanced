package com.bitchord.app.ui.player

import android.app.PictureInPictureParams
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import com.bitchord.app.player.FloatingLyrics
import com.bitchord.app.player.Lyrics
import com.bitchord.app.player.LyricsTiming
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.root.Navigation
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas

/** The window of lyrics over other apps: Android's own picture-in-picture. */
object LyricsWindow {
    var open by mutableStateOf(false); private set
    private val shape = Rational(235, 100)

    private fun wanted() = FloatingLyrics.on && (Player.isPlaying || Player.isBuffering) && Player.current != null
    private fun params(): PictureInPictureParams = PictureInPictureParams.Builder().setAspectRatio(shape).apply { if (Build.VERSION.SDK_INT >= 31) { setAutoEnterEnabled(wanted()); setSeamlessResizeEnabled(false) } }.build()

    /** Tells the system whether leaving the app should leave the window behind. */
    fun arrange(activity: ComponentActivity) { runCatching { activity.setPictureInPictureParams(params()) } }
    fun leaving(activity: ComponentActivity) { if (Build.VERSION.SDK_INT < 31 && wanted()) runCatching { activity.enterPictureInPictureMode(params()) } }

    fun changed(open: Boolean, closed: Boolean) {
        this.open = open
        if (open) return
        // Closed by its cross it stays closed; opened up again it goes to the lyrics.
        if (closed) FloatingLyrics.close() else Navigation.openPlayer("Lyrics")
    }
}

private class Face(val song: String, val line: String, val next: String) { override fun equals(other: Any?) = other is Face && other.song == song && other.line == line && other.next == next; override fun hashCode() = line.hashCode() }
private class Set(val line: TextLayoutResult, val next: TextLayoutResult, val top: Float, val nextTop: Float, val small: Float)

/** Two lines on the blurred cover: the one that is sung, and the one after it. */
@Composable
fun LyricsWindowFace() {
    val song = Player.current; val lines = Lyrics.lines; val page = remember(lines) { LyricPage(lines) }; val timing = LyricsTiming.ms; val playing = Player.isPlaying
    fun face(): Face {
        val id = song?.id.orEmpty()
        if (!page.synced) return Face(id, song?.title.orEmpty(), song?.artist.orEmpty())
        val focus = page.focus(lyricMs()); val gap = focus.gap; val at = focus.active.firstOrNull() ?: focus.lead
        val began = focus.active.isNotEmpty() || focus.lead > 0 || gap != null
        fun words(from: Int) = page.rows.drop(from).firstOrNull { !it.gap }?.lead?.text.orEmpty()
        return if (!began && gap == null) Face(id, song?.title.orEmpty(), words(0)) else if (gap != null) Face(id, "♪", words(gap + 1)) else Face(id, page.rows.getOrNull(at)?.let { it.lead.text.ifEmpty { "♪" } }.orEmpty(), words(at + 1))
    }
    var now by remember { mutableStateOf(face()) }
    LaunchedEffect(page, playing, timing, song?.id) { while (true) { now = face(); val left = if (playing && page.synced) page.next(lyricMs())?.let { it - lyricMs() } else null; delay(if (left == null) 500 else (if (left > 60) left / 2 else left).coerceIn(12, 250)) } }
    var back by remember { mutableStateOf(Backdrops.ready(song)) }; LaunchedEffect(song?.id) { song?.let { back = Backdrops.of(it) } }
    val still = LocalReduceMotion.current; val density = LocalDensity.current; val measure = rememberTextMeasurer(16)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF121212))) {
        val cover = back?.blurred
        // The square cover fills the wide window from its middle.
        if (cover != null) Canvas(Modifier.fillMaxSize()) { val tall = (cover.width * size.height / size.width).toInt().coerceIn(1, cover.height); drawImage(cover, androidx.compose.ui.unit.IntOffset(0, (cover.height - tall) / 2), androidx.compose.ui.unit.IntSize(cover.width, tall), dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt())) }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat(); val margin = w * 34 / 840
        fun set(face: Face): Set {
            val room = Constraints(maxWidth = (w - margin * 2).toInt().coerceAtLeast(1)); fun px(size: Float) = with(density) { (size * w / 840).toSp() }
            var line: TextLayoutResult? = null; var points = 60f
            for (tried in listOf(60f, 54f, 48f, 42f, 36f)) { points = tried; line = measure.measure(face.line, Type.body.copy(fontSize = px(tried), lineHeight = px(tried * 1.19f), fontWeight = FontWeight.ExtraBold), TextOverflow.Ellipsis, maxLines = if (tried > 36) 2 else 3, constraints = room); if (!line.hasVisualOverflow) break }
            val next = measure.measure(face.next, Type.body.copy(fontSize = px(32f), lineHeight = px(38f), fontWeight = FontWeight.Bold), TextOverflow.Ellipsis, maxLines = 1, constraints = room)
            val gap = if (face.next.isEmpty()) 0f else 14 * w / 840; val foot = if (face.next.isEmpty()) 0f else next.size.height.toFloat(); val top = ((h - line!!.size.height - gap - foot) / 2).coerceAtLeast(12 * w / 840)
            return Set(line, next, top, top + line.size.height + gap, 32 / points)
        }
        var shown by remember { mutableStateOf(now) }; var before by remember { mutableStateOf<Face?>(null) }; val turn = remember { Animatable(1f) }
        LaunchedEffect(now) { if (now != shown) { before = shown; shown = now; if (still) turn.snapTo(1f) else { turn.snapTo(0f); turn.animateTo(1f, Motion.smooth(0.62)) } } }
        val new = remember(shown, w, h) { set(shown) }; val old = remember(before, w, h) { before?.let(::set) }; val follows = before.let { it != null && it.song == shown.song && it.next.isNotEmpty() && it.next == shown.line }
        Canvas(Modifier.fillMaxSize()) {
            val p = turn.value; fun part(a: Float, b: Float) = ((p - a) / (b - a)).coerceIn(0f, 1f)
            fun put(text: TextLayoutResult, y: Float, alpha: Float, size: Float = 1f) { if (alpha > 0.004f) translate(margin, y) { scale(size, size, androidx.compose.ui.geometry.Offset.Zero) { drawText(text, Color.White, alpha = alpha.coerceAtMost(1f)) } } }
            if (old == null || p >= 1f) { put(new.line, new.top, 1f); put(new.next, new.nextTop, 0.5f) }
            else {
                val start = if (follows) old.nextTop else new.top + 46 * w / 840; val rise = new.top - start; val swap = part(0f, 0.22f)
                put(old.line, old.top + rise * p, 1 - part(0f, 0.6f)); put(old.next, old.nextTop + rise * p, 0.5f * (1 - swap))
                put(new.line, start + rise * p, if (follows) swap * (0.5f + 0.5f * p) else part(0.1f, 0.8f), if (follows) new.small + (1 - new.small) * p else 1f)
                put(new.next, new.nextTop + 34 * w / 840 * (1 - p), 0.5f * part(0.3f, 1f))
            }
        }
    }
}
