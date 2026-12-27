package dev.hizari.adrelay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
internal fun PageText(
    text: String,
    size: Int,
    color: Color,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    align: TextAlign = TextAlign.Start,
    lines: Int = 1,
    font: FontFamily? = null,
    /** Shrinks to this before it is cut, whatever the phone's text size. */
    least: Int = size,
) = BasicText(
    text,
    modifier,
    TextStyle(color, size.sp, weight, fontFamily = font ?: LocalAdFonts.current.text, textAlign = align, lineHeight = 1.15.em),
    maxLines = lines,
    overflow = TextOverflow.Ellipsis,
    autoSize = if (least < size) TextAutoSize.StepBased(min(least.toFloat(), least / LocalDensity.current.fontScale).sp, size.sp, 1.sp) else null,
)

/** Tells [seen] whether this is really on screen: large enough to be made out, and not scrolled or clipped away. */
@Composable
private fun Modifier.watched(seen: OnScreen?, leastWidth: Dp, leastHeight: Dp): Modifier {
    if (seen == null) return this
    val copy = remember { Any() }
    val density = LocalDensity.current
    DisposableEffect(seen) { onDispose { seen.set(copy, false) } }
    return onGloballyPositioned { part ->
        val bounds = part.boundsInWindow()
        with(density) { seen.set(copy, bounds.width >= leastWidth.toPx() && bounds.height >= leastHeight.toPx()) }
    }
}

/** Never narrower than its longest word, however little room an own page leaves. */
private fun Modifier.wideEnough() = layout { part, room ->
    val least = part.minIntrinsicWidth(room.maxHeight).coerceAtMost(120.dp.roundToPx())
    val placed = part.measure(room.copy(maxWidth = max(room.maxWidth, least)))
    layout(placed.width, placed.height) { placed.place(0, 0) }
}

@Composable
internal fun PageLabel(session: PageSession, seen: OnScreen? = null) {
    val colors = session.look.colors
    val asks = if (session.offersReport) Modifier.clickable(onClickLabel = session.texts.report, role = Role.Button, onClick = session::ask) else Modifier
    Box(Modifier.watched(seen, 20.dp, 16.dp).wideEnough().then(asks).heightIn(min = 48.dp), Alignment.Center) {
        PageText(
            session.texts.label, 14, colors.label,
            Modifier.background(colors.labelPlate, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 3.dp), FontWeight.SemiBold,
            lines = 2,
        )
    }
}

@Composable
internal fun PageClose(session: PageSession, seen: OnScreen? = null) {
    val colors = session.look.colors
    val plate = Modifier.watched(seen, 40.dp, 40.dp).requiredSize(48.dp).clip(CircleShape).background(colors.closePlate, CircleShape)
    if (!session.canClose) {
        val left = session.texts.closeIn
        Box(plate.clearAndSetSemantics { contentDescription = left }, Alignment.Center) {
            Ring(session.secondsLeft, session.totalSeconds, colors.close, colors.timeGone, colors.close, 44, number = true)
        }
        return
    }
    val close = session.texts.close
    Box(plate.clickable(role = Role.Button, onClick = session::close).semantics { contentDescription = close }, Alignment.Center) {
        Canvas(Modifier.size(16.dp)) {
            val stroke = 2.75.dp.toPx()
            drawLine(colors.close, Offset.Zero, Offset(size.width, size.height), stroke, StrokeCap.Round)
            drawLine(colors.close, Offset(size.width, 0f), Offset(0f, size.height), stroke, StrokeCap.Round)
        }
    }
}

/** The seconds left, one part of the ring for each while there are few enough. */
@Composable
internal fun Ring(left: Int, total: Int, color: Color, gone: Color, text: Color, size: Int, number: Boolean) {
    Box(Modifier.size(size.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
            val inset = stroke.width / 2 + 1.dp.toPx()
            val box = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            fun arc(from: Float, to: Float, color: Color) = drawArc(color, from * 360 - 90, (to - from) * 360, false, Offset(inset, inset), box, style = stroke)
            if (total in 2..10) {
                val gap = min(.028f, .16f / total)
                repeat(total) { arc(it / total.toFloat() + gap, (it + 1) / total.toFloat() - gap, if (it >= total - left) color else gone) }
            } else {
                arc(0f, 1f, gone)
                if (left > 0 && total > 0) arc(1 - left / total.toFloat(), 1f, color)
            }
        }
        // As large as the ring allows, whatever the phone's text size.
        val density = LocalDensity.current
        if (number) BasicText(left.toString(), style = TextStyle(text, with(density) { 19.dp.toSp() }, FontWeight.Bold, fontFamily = LocalAdFonts.current.text))
    }
}

/** The ring once the reward is earned. */
@Composable
internal fun Seal(color: Color, check: Color) = Canvas(Modifier.size(44.dp)) {
    drawCircle(color)
    val mark = Path().apply {
        moveTo(size.width * .31f, size.height * .52f)
        lineTo(size.width * .45f, size.height * .66f)
        lineTo(size.width * .7f, size.height * .36f)
    }
    drawPath(mark, check, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** A half round bite at every step of the edge, and whole corners. */
internal object StampShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { 2.9.dp.toPx() }
        val pitch = with(density) { 9.2.dp.toPx() }
        val across = max(1, (size.width / pitch).roundToInt())
        val down = max(1, (size.height / pitch).roundToInt())
        val path = Path().apply {
            fun bite(x: Float, y: Float, from: Float) = arcTo(Rect(Offset(x, y), r), from, -180f, false)
            moveTo(0f, 0f)
            repeat(across) { bite((it + .5f) * size.width / across, 0f, 180f) }
            lineTo(size.width, 0f)
            repeat(down) { bite(size.width, (it + .5f) * size.height / down, 270f) }
            lineTo(size.width, size.height)
            repeat(across) { bite(size.width - (it + .5f) * size.width / across, size.height, 0f) }
            lineTo(0f, size.height)
            repeat(down) { bite(0f, size.height - (it + .5f) * size.height / down, 90f) }
            close()
        }
        return Outline.Generic(path)
    }
}

private fun PageLook.outline(): Shape = when (val own = shape) {
    CardShape.Stamp -> StampShape
    CardShape.Rounded -> RoundedCornerShape(radius.dp)
    CardShape.Square -> RectangleShape
    is CardShape.Own -> own.shape
}

@Composable
internal fun LinkCard(session: PageSession, card: AdCard, spot: Spot) {
    val look = session.look
    val shape = remember(look) { look.outline() }
    val edge = if (look.border > 0 && look.shape != CardShape.Stamp) Modifier.border(look.border.dp, look.colors.outline, shape) else Modifier
    val opens = if (look.opens == Opens.Card) session.opens(card) else Modifier
    val whole = Modifier.fillMaxSize().shadow(look.shadow.dp, shape, clip = false).clip(shape).background(look.colors.card).then(edge).then(opens)
    val picture = rememberPicture(session, card.image)
    val margin = if (look.picture == PictureEdge.Full) 0.dp else 12.dp

    if (spot.width / spot.height > 1.35f) {
        val beside = spot.height - margin.value * 2
        val pictureWidth = min(spot.width * .5f, if (card.kind == CardKind.Video) beside * 1.6f else beside)
        Row(whole, verticalAlignment = Alignment.CenterVertically) {
            CardPicture(session, card, picture, Modifier.padding(margin).width(pictureWidth.dp).fillMaxHeight())
            val size = min(if (card.title.length > 18) 24f else 32f, max(18f, spot.height / 6)).toInt()
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(start = if (margin == 0.dp) 14.dp else 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                spacedBy(6.dp, Alignment.CenterVertically),
            ) {
                CardTitle(session, card, size, if (spot.height < 124) 1 else if (spot.height > 170) 3 else 2, Modifier.weight(1f, fill = false))
                OpenButton(session, card, Modifier.fillMaxWidth())
            }
        }
        return
    }
    Column(whole) {
        CardPicture(session, card, picture, Modifier.padding(start = margin, end = margin, top = margin).weight(1f).fillMaxWidth())
        if (spot.width > 300) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp), spacedBy(16.dp), Alignment.CenterVertically) {
                CardTitle(session, card, 24, 2, Modifier.weight(1f))
                OpenButton(session, card, Modifier.widthIn(min = 112.dp, max = max(112f, min(180f, spot.width * .4f)).dp))
            }
        } else {
            CardTitle(session, card, if (spot.width > 170) 20 else 18, 2, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp))
            OpenButton(session, card, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp), narrow = spot.width < 140)
        }
    }
}

/** The title, smaller when its longest word would break, and the small print. */
@Composable
private fun CardTitle(session: PageSession, card: AdCard, size: Int, lines: Int, modifier: Modifier) = BoxWithConstraints(modifier) {
    val color = session.look.colors.onCard
    val font = LocalAdFonts.current.title ?: session.titleFont
    val measurer = rememberTextMeasurer()
    val room = constraints.maxWidth
    val fitting = remember(measurer, card.title, size, font, room) {
        val word = measurer.measure(card.title, TextStyle(fontSize = size.sp, fontWeight = FontWeight.Bold, fontFamily = font)).multiParagraph.minIntrinsicWidth
        if (word <= room) size else max(14, (size * room / word).toInt())
    }
    Column {
        PageText(card.title, fitting, color, weight = FontWeight.Bold, lines = lines, font = font)
        if (card.note.isNotBlank()) PageText(card.note, 12, color, Modifier.padding(top = 2.dp), lines = 2)
    }
}

/** The picture; without one, a tinted panel in its place, so the card keeps its form. */
@Composable
private fun CardPicture(session: PageSession, card: AdCard, picture: Picture, modifier: Modifier) {
    val look = session.look
    val corner = if (look.picture == PictureEdge.Framed && look.shape == CardShape.Rounded) max(0, look.radius - 8) else 0
    val colors = look.colors
    val accent = if (colors.page.luminance() < .2f) colors.reward else colors.button
    Box(modifier.clip(RoundedCornerShape(corner.dp)).background(mix(colors.solidCard, accent, .22f)), Alignment.Center) {
        when {
            picture.bitmap != null -> Image(picture.bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            !picture.loading -> NoPicture(card.kind, mix(colors.solidCard, colors.onCard, .55f))
        }
    }
}

/** A plain mark of what the card leads to. */
@Composable
private fun BoxScope.NoPicture(kind: CardKind, color: Color) = Canvas(Modifier.align(Alignment.Center).size(48.dp)) {
    if (kind == CardKind.Video) play(color) else arrow(color, 5.dp.toPx())
}

private fun DrawScope.arrow(color: Color, width: Float) {
    val far = size.width - width / 2
    val near = width / 2
    drawLine(color, Offset(near, size.height - near), Offset(far, near), width, StrokeCap.Round)
    drawLine(color, Offset(size.width * .25f, near), Offset(far, near), width, StrokeCap.Round)
    drawLine(color, Offset(far, near), Offset(far, size.height * .75f), width, StrokeCap.Round)
}

private fun DrawScope.play(color: Color) = drawPath(
    Path().apply {
        moveTo(size.width * .15f, 0f)
        lineTo(size.width, size.height / 2)
        lineTo(size.width * .15f, size.height)
        close()
    },
    color,
)

/** 48 dp high to the finger, 40 to the eye. On a [narrow] card the word needs the room of the mark. */
@Composable
private fun OpenButton(session: PageSession, card: AdCard, modifier: Modifier, narrow: Boolean = false) {
    val look = session.look
    val colors = look.colors
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val outlined = look.buttonFill == ButtonFill.Outline
    val words = if (outlined) colors.outline else colors.onButton
    val shape = when (look.buttonShape) {
        ButtonShape.Pill -> CircleShape
        ButtonShape.Rounded -> RoundedCornerShape(10.dp)
        ButtonShape.Square -> RectangleShape
    }
    val fill = when {
        outlined -> Modifier.background(if (pressed) colors.outline.copy(alpha = .14f) else Color.Transparent, shape).border(2.dp, colors.outline, shape)
        else -> Modifier.background(if (pressed) mix(colors.button, colors.onButton, .16f) else colors.button, shape)
    }
    val name = "${card.button}, ${card.title}"
    val opens = if (look.opens == Opens.Button) {
        session.opens(card, touch).clearAndSetSemantics {
            contentDescription = name
            role = Role.Button
            onClick { session.tapped(card); true }
        }
    } else Modifier
    Box(modifier.heightIn(min = 48.dp).then(opens), Alignment.Center) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).then(fill).padding(horizontal = if (narrow) 8.dp else 14.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            if (card.kind == CardKind.Video && !narrow) Mark(12.dp) { play(words) }
            PageText(card.button, 16, words, Modifier.weight(1f, fill = false), FontWeight.SemiBold, least = 11)
            if (look.arrow && card.kind != CardKind.Video && !narrow) Mark(10.dp) { arrow(words, 2.dp.toPx()) }
        }
    }
}

@Composable
private fun Mark(size: Dp, draw: DrawScope.() -> Unit) = Canvas(Modifier.size(size), draw)
