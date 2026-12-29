package com.bitchord.app.ui.welcome

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Auth
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.ColorScheme
import com.bitchord.app.ui.kit.GlassStage
import com.bitchord.app.ui.kit.Glyph
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.artworkGlass
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.PlatformSettings
import kotlinx.coroutines.delay

private val rose = Color(0xFFFA2D57)
private val plum = Color(0xFF8C1A6B)
private val ground = Color(0xFF0E0408)
private const val NAME_LIMIT = 40
private const val NAME_KEY = "listen_together_nickname"

private enum class Step { Name, Account, Enhanced }

/**
 * The welcome: a wall of the covers being played now, and three short pages over
 * it: what to call the listener, the account, and what this version is.
 */
@Composable
fun Welcome(onFinish: (customize: Boolean) -> Unit) {
    var step by remember { mutableStateOf(Step.Name) }
    var name by remember {
        mutableStateOf(PlatformSettings.getString(NAME_KEY, "").trim().ifEmpty { Auth.accountName.orEmpty() }.take(NAME_LIMIT))
    }
    val focus = LocalFocusManager.current
    val known = name.trim()
    fun show(next: Step) { focus.clearFocus(); step = next }
    fun saveName() {
        if (known.isEmpty()) return
        AppSettings.setListenTogetherNickname(known)
        show(Step.Account)
    }
    // The account landing is what ends its page.
    LaunchedEffect(Auth.signedIn) {
        if (Auth.signedIn && step == Step.Account) { delay(450); show(Step.Enhanced) }
    }
    BackHandler(step != Step.Name) { show(if (step == Step.Enhanced) Step.Account else Step.Name) }

    ColorScheme(dark = true) {
        GlassStage(
            Modifier.fillMaxSize(),
            page = {
                WelcomeArtworkWall(turned = step != Step.Name)
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.1f)))
            },
        ) {
            BoxWithConstraints(Modifier.fillMaxSize().imePadding().pointerInput(Unit) { detectTapGestures { focus.clearFocus() } }) {
                val tall = maxHeight
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = tall).safeDrawingPadding().padding(horizontal = 28.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.fillMaxWidth().shade(top = true, reach = 130f).padding(top = 20.dp)) {
                        Box(Modifier.height(44.dp), contentAlignment = Alignment.CenterStart) {
                            AnimatedContent(step == Step.Name, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "mark") { first ->
                                if (first) Glyph("bch-logo", 46.dp, 31.dp)
                                else Pressable({ show(if (step == Step.Enhanced) Step.Account else Step.Name) }, label = tr("Back")) {
                                    Box(Modifier.size(44.dp).artworkGlass(CircleShape, Color.Black.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
                                        SymbolIcon("chevron.backward", 17.dp)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(22.dp))
                        Turning(step) { Heading(it, known) }
                    }
                    Spacer(Modifier.height(56.dp))
                    Box(Modifier.fillMaxWidth().shade(top = false, reach = 190f).padding(bottom = 12.dp)) {
                        Turning(step) { page ->
                            when (page) {
                                Step.Name -> NameForm(name, { name = it.take(NAME_LIMIT) }, ::saveName) { name = ""; show(Step.Account) }
                                Step.Account -> AccountForm(known) { show(Step.Enhanced) }
                                Step.Enhanced -> EnhancedForm(onFinish)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The pages pass each other a short way, the new one from the side it lies on. */
@Composable
private fun Turning(step: Step, content: @Composable (Step) -> Unit) {
    val still = LocalReduceMotion.current
    val away = with(LocalDensity.current) { 56.dp.roundToPx() }
    AnimatedContent(
        step,
        transitionSpec = {
            val side = if (targetState > initialState) 1 else -1
            if (still) fadeIn() togetherWith fadeOut()
            else ContentTransform(
                fadeIn(Motion.smooth(0.5)) + slideInHorizontally(Motion.smooth(0.5)) { away * side },
                fadeOut(Motion.smooth(0.35)) + slideOutHorizontally(Motion.smooth(0.5)) { -away * side },
                sizeTransform = androidx.compose.animation.SizeTransform(clip = false) { _, _ -> Motion.smooth(0.5) },
            )
        },
        label = "page",
    ) { content(it) }
}

@Composable
private fun Heading(step: Step, name: String) {
    val text = when (step) {
        Step.Name -> tr("Welcome to BitChord Enhanced").replace(" BitChord Enhanced", "\nBitChord Enhanced")
        Step.Account -> if (name.isEmpty()) tr("Connect your YouTube Music account") else tr("Welcome, %@", name)
        Step.Enhanced -> tr("What is BitChord Enhanced?")
    }
    val line = buildAnnotatedString {
        val at = if (step == Step.Account) -1 else text.indexOf("BitChord Enhanced")
        if (at < 0) append(text) else {
            append(text.substring(0, at))
            withStyle(SpanStyle(color = rose)) { append("BitChord Enhanced") }
            append(text.substring(at + 17))
        }
    }
    val shade = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 4f), 28f)
    val style = Type.size(40f, FontWeight.ExtraBold, leading = 47f, tracking = -0.02f).copy(shadow = shade)
    if (step != Step.Name) return Text(line, style, Color.White, lines = 4)
    // The name stands on one line, as large as that allows.
    val measurer = rememberTextMeasurer()
    BoxWithConstraints {
        val by = listOf(1f, 0.94f, 0.88f, 0.82f, 0.76f, 0.7f, 0.62f, 0.54f).firstOrNull {
            measurer.measure(line, style.copy(fontSize = style.fontSize * it, lineHeight = style.lineHeight * it), softWrap = false).size.width <= constraints.maxWidth
        } ?: 0.54f
        Text(line, style.copy(fontSize = style.fontSize * by, lineHeight = style.lineHeight * by), Color.White)
    }
}

@Composable
private fun NameForm(name: String, onName: (String) -> Unit, onContinue: () -> Unit, onSkip: () -> Unit) {
    val known = name.trim()
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    Column(Modifier.fillMaxWidth()) {
        Text(tr("What should we call you?"), Type.headline, modifier = Modifier.padding(horizontal = 4.dp))
        Spacer(Modifier.height(12.dp))
        val edge by animateDpAsState(if (focused) 1.5.dp else 1.dp)
        val light by animateFloatAsState(if (focused) 0.7f else 0.22f)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).artworkGlass(CapsuleShape, Color.White.copy(alpha = 0.12f))
                .border(edge, Color.White.copy(alpha = light), CapsuleShape).tap { focus.requestFocus() }.padding(start = 10.dp, end = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The badge friends will know them by: the initial fills in as it is typed.
            Box(
                Modifier.size(44.dp).background(
                    if (known.isEmpty()) SolidColor(Color.White.copy(alpha = 0.16f)) else Brush.linearGradient(listOf(rose, plum)), CircleShape,
                ),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(known.take(1).uppercase(), transitionSpec = {
                    (fadeIn(Motion.snappy(0.3)) + scaleIn(Motion.snappy(0.3), 0.5f)) togetherWith (fadeOut(Motion.snappy(0.3)) + scaleOut(Motion.snappy(0.3), 0.5f))
                }, label = "initial") { initial ->
                    if (initial.isEmpty()) SymbolIcon("person.fill", 17.dp, tint = Color.White.copy(alpha = 0.75f))
                    else Text(initial, Type.title3.bold)
                }
            }
            Spacer(Modifier.width(14.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (name.isEmpty()) Text(tr("Your name (optional)"), Type.title2.bold, Color.White.copy(alpha = 0.55f), lines = 1, shrink = 0.7f)
                BasicTextField(
                    name, onName, Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused },
                    textStyle = Type.title2.bold.copy(color = Color.White), cursorBrush = SolidColor(Color.White), singleLine = true,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions { onContinue() },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        SmallPrint(tr("Friends see this when you Listen Together. You can change it later in Settings."))
        Spacer(Modifier.height(26.dp))
        Pill(onContinue, enabled = known.isNotEmpty()) { Text(tr("Continue"), Type.headline) }
        Quiet(tr("Skip"), onSkip)
    }
}

@Composable
private fun AccountForm(name: String, onNext: () -> Unit) = Column(Modifier.fillMaxWidth()) {
    if (name.isNotEmpty()) {
        Text(tr("Connect your YouTube Music account"), Type.headline, modifier = Modifier.padding(horizontal = 4.dp))
        Spacer(Modifier.height(8.dp))
    }
    SmallPrint(tr("Bring your library, playlists and mixes with you."))
    Spacer(Modifier.height(26.dp))
    Pill({ if (Auth.signedIn) onNext() else Auth.loginPresented = true }) {
        if (Auth.signedIn) Text(tr("Continue"), Type.headline)
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            Glyph("google-g", 21.dp)
            Text(tr("Sign in with Google"), Type.headline)
        }
    }
    if (!Auth.signedIn) Quiet(tr("Continue as Guest"), onNext)
}

@Composable
private fun EnhancedForm(onFinish: (Boolean) -> Unit) = Column(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Point("sparkles", tr("Less on the screen"), tr("BitChord does a lot, but it was ugly and too crowded. Here the music comes first."))
        Point("tray.full", tr("Nothing is missing"), tr("Every feature of the original is still here. You choose what shows, what waits in the menu and what is off."))
        Point("quote.bubble", tr("Made for lyrics"), tr("Words light up as they are sung, and float over other apps when you want them to."))
    }
    Spacer(Modifier.height(24.dp))
    Pressable({ onFinish(true) }, fade = 0.7f) {
        Row(
            Modifier.fillMaxWidth().artworkGlass(rounded(20.dp), Color.White.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CustomizeEntry(Modifier.weight(1f))
            SymbolIcon("chevron.forward", 13.dp, tint = Color.White.copy(alpha = 0.6f))
        }
    }
    Spacer(Modifier.height(16.dp))
    Pill({ onFinish(false) }) { Text(tr("Start Listening"), Type.headline) }
}

@Composable
private fun Point(symbol: String, title: String, detail: String) =
    Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.width(30.dp), contentAlignment = Alignment.TopCenter) { SymbolIcon(symbol, 19.dp) }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, Type.headline)
            Text(detail, Type.subheadline, Color.White.copy(alpha = 0.78f))
        }
    }

internal val enhancedTint = listOf(Color(0xFFFA456B), Color(0xFF9E4DF5))

@Composable
fun EnhancedIcon(side: androidx.compose.ui.unit.Dp = 40.dp) =
    Box(Modifier.size(side).background(Brush.linearGradient(enhancedTint), rounded(side * 0.26f)), contentAlignment = Alignment.Center) {
        SymbolIcon("wand.and.stars", side * 0.5f, tint = Color.White)
    }

/** The way into Customize, drawn apart from the rows around it. */
@Composable
fun CustomizeEntry(modifier: Modifier = Modifier) =
    Row(modifier.padding(vertical = 4.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        EnhancedIcon()
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("Customize"), Type.headline)
            Text(buildAnnotatedString { withStyle(SpanStyle(Brush.linearGradient(enhancedTint))) { append("BitChord Enhanced") } }, Type.footnote.semibold, lines = 1)
        }
    }

@Composable
private fun SmallPrint(text: String) = Text(text, Type.subheadline, Color.White.copy(alpha = 0.74f), Modifier.padding(horizontal = 4.dp))

/** The page's one action: a full-width white capsule, quiet until there is something to send. */
@Composable
private fun Pill(onTap: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    val lit by animateFloatAsState(if (enabled) 1f else 0f, Motion.easeOut(0.2))
    Box(Modifier.fillMaxWidth()) {
        val ink = androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.45f), Color.Black, lit)
        Pressable({ if (enabled) onTap() }, Modifier.fillMaxWidth(), scale = 0.97f, fade = 0.85f) {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).background(Color.White.copy(alpha = 0.16f + 0.84f * lit), CapsuleShape).padding(24.dp, 12.dp),
                contentAlignment = Alignment.Center,
            ) { com.bitchord.app.ui.kit.Ink(ink, content) }
        }
    }
}

@Composable
private fun Quiet(title: String, onTap: () -> Unit) = Pressable(onTap, Modifier.fillMaxWidth().padding(top = 8.dp)) {
    Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) { Text(title, Type.body.medium, Color.White.copy(alpha = 0.85f)) }
}

/** The dark the text sits on, rising out of an edge of the screen and past the text by [reach]. */
private fun Modifier.shade(top: Boolean, reach: Float) = drawBehind {
    val past = reach.dp.toPx()
    val beyond = 400.dp.toPx()
    val whole = size.height + past
    val text = size.height / whole
    val steps = arrayOf(
        0f to 0f, (1 - text) * 0.3f to 0.10f, (1 - text) * 0.65f to 0.36f, 1 - text to 0.66f, 1 - text * 0.72f to 0.90f,
        1f to if (top) 0.90f else 0.98f,
    ).map { (at, alpha) -> at to ground.copy(alpha = alpha) }
    val start = if (top) whole else -past
    val end = if (top) 0f else size.height
    drawRect(Brush.verticalGradient(*steps.toTypedArray(), startY = start, endY = end), Offset(-beyond, minOf(start, end)), Size(size.width + beyond * 2, whole))
    if (top) drawRect(ground.copy(alpha = 0.90f), Offset(-beyond, -beyond), Size(size.width + beyond * 2, beyond))
    else drawRect(ground.copy(alpha = 0.98f), Offset(-beyond, size.height), Size(size.width + beyond * 2, beyond))
}
