package dev.hizari.adrelay

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import kotlin.reflect.KProperty
import kotlin.time.Duration

@DslMarker
public annotation class AdRelayDsl

/** A group of options. An option that is null is not set, and a weaker layer or the built-in value counts. */
@AdRelayDsl
public abstract class AdOptions internal constructor(internal val values: MutableMap<String, Any>, internal val path: String)

/** One option, kept under the same name that the rules use for it. */
private class Option<T : Any> {
    @Suppress("UNCHECKED_CAST")
    operator fun getValue(group: AdOptions, property: KProperty<*>): T? = group.values[group.path + property.name] as T?

    operator fun setValue(group: AdOptions, property: KProperty<*>, value: T?) {
        if (value == null) group.values -= group.path + property.name else group.values[group.path + property.name] = value
    }
}

private fun <T : Any> option() = Option<T>()

/** What can be set for every ad page, for one place, or locked. */
public open class PageSettings internal constructor(values: MutableMap<String, Any> = mutableMapOf()) : AdOptions(values, "") {
    public val look: LookOptions = LookOptions(values)
    public val times: TimeOptions = TimeOptions(values)
    public val texts: TextOptions = TextOptions(values)

    /**
     * The language of the pages as a tag such as `pt-BR`; null takes the app's own. Set it when the game has its own language switch, or
     * speaks fewer languages than the ad pages do.
     */
    public var language: String? by option()

    /** Goes around every ad page: a theme, fonts, a reading direction. It must not hold on to an Activity. */
    public var wrap: (@Composable (content: @Composable () -> Unit) -> Unit)? by option()

    /** A page of your own. */
    public var page: (@Composable (page: AdPage) -> Unit)? by option()

    /** A card of your own on the library's page. Put [AdPage.opens] on what opens the link. */
    public var card: (@Composable (page: AdPage, card: AdCard) -> Unit)? by option()

    /** A top row of your own on the library's page. */
    public var top: (@Composable (page: AdPage) -> Unit)? by option()
}

/** Everything a game can set in [Ads.configure]. */
public class AdSettings internal constructor() : PageSettings() {
    public var audience: Audience = Audience()

    /** Which way the page is held. */
    public var orientation: PageOrientation = PageOrientation.AsGame

    /** Whether the status bar icons are dark; null picks what can be read on the page colour. */
    public var darkStatusIcons: Boolean? = null

    /** Opens a tapped link; null uses the app that belongs to it, or the browser. */
    public var openLink: ((url: String) -> Unit)? = null

    /** Loads a picture; null uses the library's own small loader. */
    public var loadPicture: (suspend (url: String) -> ImageBitmap?)? = null

    /** Whether a tap on the ad label offers to report the ad; null: on iOS only, where Apple asks for it. */
    public var report: Boolean? = null
    public var onReport: (AdCard) -> Unit = {}

    internal val places = mutableMapOf<String, PageSettings>()
    internal val locks = PageSettings()

    /** Settings for one place, which win over the general ones. */
    public fun place(name: String, set: PageSettings.() -> Unit) {
        places.getOrPut(name) { PageSettings() }.set()
    }

    /** Settings that remote config cannot change. */
    public fun locked(set: PageSettings.() -> Unit) {
        locks.set()
    }
}

public enum class PageOrientation { AsGame, Upright, Sideways }

public class LookOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.") {
    /** The name of the look now in use, such as a skin. The rules can then change this one alone, under `looks`. */
    public var name: String? by option()
    public val colors: ColorOptions = ColorOptions(values)
    public val card: CardOptions = CardOptions(values)
    public val button: ButtonOptions = ButtonOptions(values)
    public val picture: PictureOptions = PictureOptions(values)
    public val layout: LayoutOptions = LayoutOptions(values)
    public val background: BackgroundOptions = BackgroundOptions(values)
    public val close: CloseOptions = CloseOptions(values)
    public val label: LabelOptions = LabelOptions(values)
    public val text: TextSizeOptions = TextSizeOptions(values)

    /** What opens the link: the button, or the whole card. */
    public var opens: Opens? by option()

    /** Whether the cards slide in. They never do when the phone is set to no animations. */
    public var motion: Boolean? by option()
    public var fonts: (@Composable () -> AdFonts)? by option()
}

/** The fonts of the ad pages; null keeps the phone's own. */
public class AdFonts(public val title: FontFamily? = null, public val text: FontFamily? = null)

/** Four colours are enough. Each `on` colour is the text on that colour, and is worked out when it is not set. */
public class ColorOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.colors.") {
    public var page: Color? by option()
    public var card: Color? by option()
    public var button: Color? by option()
    public var reward: Color? by option()
    public var onPage: Color? by option()
    public var onCard: Color? by option()
    public var onButton: Color? by option()
    public var onReward: Color? by option()
}

public class CardOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.card.") {
    public var shape: CardShape? by option()

    /** Of [CardShape.Rounded], in dp. */
    public var radius: Int? by option()

    /** In dp. A stamp has none. */
    public var border: Int? by option()
    public var shadow: Int? by option()
}

public sealed class CardShape {
    /** The perforated edge of a postage stamp. */
    public data object Stamp : CardShape()
    public data object Rounded : CardShape()
    public data object Square : CardShape()

    /** Any shape, from code only. */
    public class Own(public val shape: Shape) : CardShape()
}

public class ButtonOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.button.") {
    public var shape: ButtonShape? by option()
    public var fill: ButtonFill? by option()
    public var arrow: Boolean? by option()
}

public enum class ButtonShape { Pill, Rounded, Square }

public enum class ButtonFill { Filled, Outline }

public class PictureOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.picture.") {
    public var edge: PictureEdge? by option()
}

/** With a margin around the picture, or up to the edge of the card. */
public enum class PictureEdge { Framed, Full }

public class LayoutOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.layout.") {
    public var kind: LayoutKind? by option()

    /** Most cards on a page, 1 to 5. */
    public var perPage: Int? by option()

    /** Between the cards, in dp. */
    public var spacing: Int? by option()

    /** Of the cards on a wide screen, in dp. */
    public var maxWidth: Int? by option()
}

public enum class LayoutKind { Auto, List, Grid }

public class BackgroundOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.background.") {
    /** A second colour the page runs into. */
    public var to: Color? by option()

    /** The https address of a picture behind the cards. */
    public var image: String? by option()
}

public class CloseOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.close.") {
    public var side: Side? by option()
}

public enum class Side { Start, End }

public class LabelOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.label.") {
    /** If the close button is there, the label goes to the other side. */
    public var corner: Corner? by option()
}

public enum class Corner { TopStart, TopEnd, BottomStart, BottomEnd }

public class TextSizeOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "look.text.") {
    /** Times the phone's own text size, 0.8 to 1.5. */
    public var scale: Float? by option()
}

public enum class Opens { Button, Card }

public class TimeOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "times.") {
    /** Until a page after a round can be closed: 0 to 15 seconds and 5 when not set, at most 5 for a child. */
    public var closeAfter: Duration? by option()

    /** Until the reward of a card page is earned: 0 to 30 seconds, and 30 when not set. */
    public var rewardAfter: Duration? by option()

    /**
     * A tap on a link ends the wait of [closeAfter], so that the player can close the page on coming back. Off when not set, and always off
     * for a video and for a child.
     */
    public var closeOnTap: Boolean? by option()

    /**
     * A tap on a link gives the reward at once, without the wait of [rewardAfter]. Off when not set, and always off for a child. It pays for
     * a tap, which shops and ad networks often forbid: Amazon does, and AdMob may close the account of an app that does.
     */
    public var rewardOnTap: Boolean? by option()

    /**
     * The page closes by itself as the player comes back from a link, once nothing is waited for any more: after a tap that ended the wait, or
     * when the time was up. Off when not set: the player closes it.
     */
    public var closeOnReturn: Boolean? by option()

    /** The longest a player waits for an ad, over all sources: 1 to 30 seconds. */
    public var interstitialWait: Duration? by option()
    public var rewardedWait: Duration? by option()

    /** Until a source that had no ad is asked again: 1 second to 1 hour. */
    public var retryAfter: Duration? by option()

    /** How long an ad that came too late is kept: up to 55 minutes. */
    public var keepFor: Duration? by option()
}

/**
 * The words on the ad pages, built in for 14 languages. Each can be changed for one language, for several or for all of them, see [words].
 * `{seconds}` and `{reward}` are filled in.
 */
public class TextOptions internal constructor(values: MutableMap<String, Any>) : AdOptions(values, "texts.") {
    /** The ad label. It cannot be left out. */
    public var label: Words? by option()

    /** Above the cards after a round; empty by default. */
    public var heading: Words? by option()

    /** Small print under the cards, such as an advertiser's name; empty by default. */
    public var note: Words? by option()
    public var button: Words? by option()

    /** The button of a video. */
    public var watch: Words? by option()

    /** While the reward is not yet earned. */
    public var wait: Words? by option()
    public var earned: Words? by option()

    /** The name of the reward, for `{reward}`. */
    public var reward: Words? by option()

    /** Read out by a screen reader. */
    public var close: Words? by option()
    public var closeIn: Words? by option()

    /** In the sheet behind the ad label, when the country's rule chose the card. */
    public var why: Words? by option()
    public var report: Words? by option()
}

/** A text in one or more languages. Make one with [words]. */
public class Words internal constructor(internal val all: String?, internal val by: Map<String, String>) {
    override fun equals(other: Any?): Boolean = other is Words && all == other.all && by == other.by
    override fun hashCode(): Int = 31 * all.hashCode() + by.hashCode()
    override fun toString(): String = all ?: by.toString()
}

/** The same text for every language. */
public fun words(text: String): Words = Words(text, emptyMap())

/**
 * One text per language: `words("en" to "Play", "th" to "เล่น")`. A language that is not named keeps the text it had, and one that has none
 * gets English. `pt` counts for every kind of Portuguese, `pt-BR` only for that of Brazil.
 */
public fun words(vararg texts: Pair<String, String>): Words = Words(null, texts.associate { (language, text) -> tag(language) to text })
