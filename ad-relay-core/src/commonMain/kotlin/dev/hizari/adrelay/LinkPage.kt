package dev.hizari.adrelay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal val LocalAdFonts = staticCompositionLocalOf { AdFonts() }

/** The page of link cards. Its time runs while it is [visible], see [PageSession.resumed] for the time away. */
@Composable
internal fun LinkPage(session: PageSession, visible: Boolean) {
    LaunchedEffect(session, visible) {
        if (!visible) return@LaunchedEffect
        session.resumed()
        while (!session.over) {
            delay(TICK_MS)
            session.count()
        }
    }
    val plan = session.plan
    val wrap = plan.code<@Composable (@Composable () -> Unit) -> Unit>("wrap") ?: { it() }
    wrap {
        val fonts = plan.code<@Composable () -> AdFonts>("look.fonts")?.invoke() ?: AdFonts()
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalAdFonts provides fonts,
            LocalDensity provides Density(density.density, density.fontScale * session.look.textScale),
        ) {
            // Nobody touches the phone during a long wait, and a locked one would stop the time.
            Box(Modifier.fillMaxSize().then(if (session.waits) Modifier.keepScreenOn() else Modifier)) {
                Background(session)
                val own = plan.code<@Composable (AdPage) -> Unit>("page")
                if (own != null) own(session) else UsualPage(session)
                MissingParts(session)
                if (session.asking) AskSheet(session)
            }
        }
    }
}

private const val TICK_MS = 100L

@Composable
private fun Background(session: PageSession) {
    val look = session.look
    val fill = look.backgroundTo?.let { Brush.verticalGradient(listOf(look.colors.page, it)) }
    Box(Modifier.fillMaxSize().then(if (fill == null) Modifier.background(look.colors.page) else Modifier.background(fill)))
    if (look.backgroundImage != null) {
        rememberPicture(session, look.backgroundImage).bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** With something behind it that the page colour does not know, a text stands on a plate of that colour. */
private fun Modifier.plate(look: PageLook) =
    if (look.backgroundTo == null && look.backgroundImage == null) this
    else background(look.colors.page, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp)

@Composable
private fun UsualPage(session: PageSession) {
    val look = session.look
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp)) {
        val top = session.plan.code<@Composable (AdPage) -> Unit>("top")
        if (top != null) top(session) else UsualTop(session)
        Cards(session, Modifier.weight(1f).padding(top = 20.dp, bottom = 14.dp))
        val bottomLabel = look.labelCorner == Corner.BottomStart || look.labelCorner == Corner.BottomEnd
        if (session.texts.note.isNotBlank() || bottomLabel && top == null) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), spacedBy(12.dp), Alignment.CenterVertically) {
                if (bottomLabel && top == null && look.labelCorner == Corner.BottomStart) session.Label()
                Box(Modifier.weight(1f), Alignment.Center) {
                    if (session.texts.note.isNotBlank()) {
                        PageText(session.texts.note, 12, look.colors.onPage, Modifier.plate(look), align = TextAlign.Center, lines = 3)
                    }
                }
                if (bottomLabel && top == null && look.labelCorner == Corner.BottomEnd) session.Label()
            }
        }
    }
}

/**
 * The label, what the page is about, and the close button. A long label ends before the close button. The middle stands in the centre and
 * gives way to both; when not even its longest word fits beside them, it gets a line of its own.
 */
@Composable
private fun UsualTop(session: PageSession) {
    val look = session.look
    val closeFirst = look.closeSide == Side.Start
    Layout(
        content = {
            Box { if (closeFirst) session.Close() else if (look.labelCorner == Corner.TopStart) session.Label() }
            Box { Middle(session) }
            Box { if (!closeFirst) session.Close() else if (look.labelCorner == Corner.TopEnd) session.Label() }
        },
        Modifier.fillMaxWidth().padding(top = 8.dp),
    ) { (first, middle, last), constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val loose = Constraints(maxWidth = width)
        val close = (if (closeFirst) first else last).measure(loose)
        val label = (if (closeFirst) last else first).measure(Constraints(maxWidth = (width - close.width - gap).coerceAtLeast(0)))
        val start = if (closeFirst) close else label
        val end = if (closeFirst) label else close
        val left = width - start.width - end.width - gap * 2
        val beside = middle.minIntrinsicWidth(Constraints.Infinity) <= left
        val centre = middle.measure(if (beside) Constraints(maxWidth = left) else loose)
        val row = maxOf(start.height, end.height, if (beside) centre.height else 0, 48.dp.roundToPx())
        layout(width, if (beside) row else row + gap + centre.height) {
            start.placeRelative(0, (row - start.height) / 2)
            end.placeRelative(width - end.width, (row - end.height) / 2)
            val x = (width - centre.width) / 2
            if (beside) centre.placeRelative(x.coerceIn(start.width + gap, width - end.width - gap - centre.width), (row - centre.height) / 2)
            else centre.placeRelative(x, row + gap)
        }
    }
}

@Composable
private fun Middle(session: PageSession) {
    val look = session.look
    val texts = session.texts
    if (session.type == AdType.Interstitial) {
        if (texts.heading.isNotBlank()) PageText(texts.heading, 18, look.colors.onPage, Modifier.plate(look), FontWeight.SemiBold, TextAlign.Center, 2)
        return
    }
    Row(Modifier.plate(look).semantics { if (session.earned) liveRegion = LiveRegionMode.Polite }, spacedBy(10.dp), Alignment.CenterVertically) {
        val text = if (session.earned) texts.earned else texts.wait
        if (text.isNotBlank()) PageText(text, 16, look.colors.onPage, Modifier.weight(1f, fill = false), FontWeight.Medium, TextAlign.End, 2)
        if (session.earned) Seal(look.colors.reward, look.colors.onReward)
        else Ring(session.secondsLeft, session.totalSeconds, look.colors.reward, mix(look.colors.page, look.colors.onPage, .22f), look.colors.onPage, 44, !texts.waitSaysSeconds)
    }
}

@Composable
private fun Cards(session: PageSession, modifier: Modifier) = BoxWithConstraints(modifier.fillMaxWidth(), Alignment.TopCenter) {
    val look = session.look
    val width = minOf(maxWidth, look.maxWidth.dp)
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    val arrangement = remember(width, maxHeight, scale) { 
        arrange(session.cards.size, width.value, maxHeight.value, look.layout, look.spacing.toFloat(), scale, session.cards.any { it.note.isNotBlank() })
    }
    val own = session.plan.code<@Composable (AdPage, AdCard) -> Unit>("card")
    Box(Modifier.verticalScroll(rememberScrollState()).width(width).height(maxOf(arrangement.height.dp, maxHeight))) {
        session.cards.forEachIndexed { index, card ->
            val spot = arrangement.spots[index]
            Box(Modifier.offset(spot.x.dp, spot.y.dp).size(spot.width.dp, spot.height.dp).slideIn(session, index).semantics { isTraversalGroup = true }) {
                if (own != null) own(session, card) else LinkCard(session, card, spot)
            }
        }
    }
}

private val EaseOut = CubicBezierEasing(.16f, 1f, .3f, 1f)

@Composable
private fun Modifier.slideIn(session: PageSession, index: Int): Modifier {
    if (!session.look.motion) return this
    val way = remember { Animatable(if (session.entering) 0f else 1f) }
    LaunchedEffect(Unit) { way.animateTo(1f, tween(420, delayMillis = index * 45, easing = EaseOut)) }
    return graphicsLayer {
        alpha = way.value
        translationY = (1 - way.value) * 28.dp.toPx()
    }
}

/** An own page may forget the ad label or the close button; neither can be left out. */
@Composable
private fun BoxScope.MissingParts(session: PageSession) {
    if (!session.checksParts) return
    val look = session.look
    val top = Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp, vertical = 8.dp)
    if (!session.label.any) {
        LaunchedEffect(Unit) { session.report("the own page does not show Label(), so the library draws it") }
        Box(top.align(if (look.closeSide == Side.End) Alignment.TopStart else Alignment.TopEnd)) { PageLabel(session) }
    }
    if (session.canClose && !session.closeButton.any) {
        LaunchedEffect(Unit) { session.report("the own page does not show Close(), so the library draws it") }
        Box(top.align(if (look.closeSide == Side.End) Alignment.TopEnd else Alignment.TopStart)) { PageClose(session) }
    }
}

/** Behind the ad label: why these cards show, and a way to report one. */
@Composable
private fun AskSheet(session: PageSession) {
    val colors = session.look.colors
    val texts = session.texts
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)).semantics { contentDescription = texts.close }.clickable(null, null) { session.answerAsk() }
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)), Alignment.BottomCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().background(colors.solidCard, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .pointerInput(Unit) { detectTapGestures {} }.windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(20.dp),
            spacedBy(4.dp),
        ) {
            if (session.plan.byCountry) PageText(texts.why, 16, colors.onCard, Modifier.padding(bottom = 8.dp), lines = 3)
            for (card in session.cards) {
                Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { session.answerAsk(card) }.padding(vertical = 8.dp)) {
                    PageText(texts.report, 16, colors.onCard, weight = FontWeight.SemiBold, lines = 2)
                    PageText(card.title, 14, colors.onCard)
                }
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { session.answerAsk() }, Alignment.CenterStart) {
                PageText(texts.close, 16, colors.onCard, weight = FontWeight.SemiBold)
            }
        }
    }
}

/** A picture on its way, there, or missing. */
internal class Picture(val bitmap: ImageBitmap?, val loading: Boolean)

@Composable
internal fun rememberPicture(session: PageSession, url: String?): Picture {
    val picture: State<Picture> = produceState(Picture(null, loading = url != null), url) {
        value = Picture(url?.let { session.load(it) }, loading = false)
    }
    return picture.value
}
