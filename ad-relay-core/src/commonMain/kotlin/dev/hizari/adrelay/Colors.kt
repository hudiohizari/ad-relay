package dev.hizari.adrelay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

/** The colours of a page, all set and readable. */
public class PageColors internal constructor(
    public val page: Color,
    public val card: Color,
    public val button: Color,
    /** Of the countdown to a reward; it can always be told from [page]. */
    public val reward: Color,
    public val onPage: Color,
    public val onCard: Color,
    public val onButton: Color,
    public val onReward: Color,
) {
    /** The plate under the ad label, and the word on it. */
    internal val labelPlate = onPage
    internal val label = page.takeIf { contrast(it, labelPlate) >= READABLE } ?: strongest(labelPlate)

    /** The plate under the close button, and its cross. */
    internal val closePlate = mix(page, onPage, .13f)
    internal val close = onPage.takeIf { contrast(it, closePlate) >= VISIBLE } ?: strongest(closePlate)
    internal val timeGone = mix(closePlate, close, .22f)

    /** The card as it looks on the page, when it can be seen through. */
    internal val solidCard = card.compositeOver(page)

    /** An outlined button has no fill of its own, so its words stand on the card. */
    internal val outline = button.takeIf { contrast(it.compositeOver(solidCard), solidCard) >= READABLE } ?: onCard
}

/** WCAG: 4.5 to 1 for text, 3 to 1 for shapes. */
internal const val READABLE = 4.5f
internal const val VISIBLE = 3f

internal fun contrast(a: Color, b: Color): Float {
    val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
    return (light + .05f) / (dark + .05f)
}

internal fun mix(a: Color, b: Color, share: Float) =
    Color(a.red + (b.red - a.red) * share, a.green + (b.green - a.green) * share, a.blue + (b.blue - a.blue) * share)

private fun strongest(under: Color, light: Color = Color.White, dark: Color = Color.Black) = if (contrast(light, under) > contrast(dark, under)) light else dark

/** Softer than pure black or white where that can still be read. */
private fun textOn(under: Color) = strongest(under, Color(0xFFF8FAF7), Color(0xFF14181A)).takeIf { contrast(it, under) >= READABLE } ?: strongest(under)

private val BUILT_IN = mapOf("page" to Color(0xFF14342B), "card" to Color(0xFFF6F9F4), "button" to Color(0xFF10291F), "reward" to Color(0xFF7DF0B4))

/**
 * Works out the colours from [layers], weakest first. A text colour that came from another layer than the colour under it is corrected
 * when it cannot be read; a pair that was set together is kept. Both are named to [report].
 */
internal fun mergeColors(layers: List<Map<String, Any>>, report: (String) -> Unit): PageColors {
    fun found(name: String): Pair<Color, Int>? {
        val at = layers.indexOfLast { "look.colors.$name" in it }
        return (layers.getOrNull(at)?.get("look.colors.$name") as? Color)?.let { it to at }
    }

    fun set(name: String) = found(name)?.first ?: BUILT_IN.getValue(name)

    // Code may set a colour that can be seen through; what counts for reading is what the player sees.
    val page = set("page").copy(alpha = 1f)
    val card = set("card").compositeOver(page)
    val button = set("button").compositeOver(card)
    val wanted = set("reward").compositeOver(page)
    val solid = mapOf("page" to page, "card" to card, "button" to button, "reward" to wanted)

    fun text(name: String, under: String, unset: Color): Color {
        val below = solid.getValue(under)
        val (set, layer) = found(name) ?: return unset
        val color = set.compositeOver(below)
        if (contrast(color, below) >= READABLE) return color
        val together = found(under)?.second == layer
        report("look.colors.$name: hard to read on $under" + if (together) "" else ", so it is corrected")
        return if (together) color else strongest(below)
    }

    val onPage = text("onPage", "page", textOn(page))
    val reward = wanted.takeIf { contrast(it, page) >= VISIBLE } ?: onPage.also {
        if (found("reward") != null) report("look.colors.reward: cannot be told from page, so the text colour is used")
    }
    return PageColors(
        page, set("card"), set("button"), reward, onPage,
        onCard = text("onCard", "card", button.takeIf { contrast(it, card) >= 10 } ?: textOn(card)),
        onButton = text("onButton", "button", textOn(button)),
        onReward = if (reward == wanted) text("onReward", "reward", textOn(reward)) else textOn(reward),
    )
}
