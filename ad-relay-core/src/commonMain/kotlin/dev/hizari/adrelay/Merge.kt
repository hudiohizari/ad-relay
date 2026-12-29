package dev.hizari.adrelay

import androidx.compose.ui.graphics.Color
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** How a page looks, with every value set. */
public class PageLook internal constructor(
    public val name: String?,
    public val colors: PageColors,
    public val shape: CardShape,
    /** In dp, like every size here. */
    public val radius: Int,
    public val border: Int,
    public val shadow: Int,
    public val buttonShape: ButtonShape,
    public val buttonFill: ButtonFill,
    public val arrow: Boolean,
    public val picture: PictureEdge,
    public val layout: LayoutKind,
    public val spacing: Int,
    public val maxWidth: Int,
    public val backgroundTo: Color?,
    public val backgroundImage: String?,
    public val closeSide: Side,
    public val labelCorner: Corner,
    public val textScale: Float,
    public val opens: Opens,
    public val motion: Boolean,
)

internal class Times(
    val closeAfter: Duration,
    val rewardAfter: Duration,
    val closeOnTap: Boolean,
    val rewardOnTap: Boolean,
    val closeOnReturn: Boolean,
    val interstitialWait: Duration,
    val rewardedWait: Duration,
    val retryAfter: Duration,
    val keepFor: Duration,
) {
    fun wait(type: AdType) = if (type == AdType.Interstitial) interstitialWait else rewardedWait
}

/** Everything one show needs, worked out as it starts and fixed until it ends. */
internal class Plan(
    val type: AdType,
    val place: String,
    val settings: AdSettings,
    /** The sources to ask, in order; those that are switched off or not in this game are out. */
    val order: List<String>,
    /** The cards of each group in use. */
    val groups: List<List<CardRule>>,
    /** Whether the country's rule chose the cards. */
    val byCountry: Boolean,
    val perPage: Int,
    val audience: Audience,
    val look: PageLook,
    val times: Times,
    val language: String,
    val texts: Map<String, String>,
    private val values: List<Map<String, Any>>,
    /** What was corrected on the way. */
    val problems: List<String>,
) {
    val forChild get() = audience.age == Age.Child

    /** An option that only code can set. */
    fun <T : Any> code(name: String): T? = values.strongest(name)
}

/** The strongest value of an option in layers that go from weakest to strongest; null when it is not set or given back. */
@Suppress("UNCHECKED_CAST")
private fun <T : Any> List<Map<String, Any>>.strongest(path: String): T? = lastOrNull { path in it }?.get(path).takeIf { it !== Auto } as T?

/**
 * Merges the layers, from weakest to strongest: built in, the game's code, [defaults], the [texts] from remote config in their order,
 * the same again for the one place, and what the code locked.
 */
internal class Merge(private val defaults: RuleText, private val texts: List<RuleText>, private val inGame: Set<String>) {
    /** An answer that says something; until there is one, an `off` in the defaults counts. */
    private val answered = texts.any { it.readable && !it.empty }
    private val layers = listOf(defaults) + texts

    val off: Set<String> = (if (answered) texts else layers).flatMapTo(mutableSetOf()) { it.off }

    /** Every card that can come at some place; null until the rules have answered, for then more may follow. */
    val cards: List<CardRule>? = if (answered) layers.flatMap { listOf(it.main) + it.places.values }.flatMap { it.cards.values.flatten() } else null

    /** Sources that some order asks for, at any place. */
    val named: Set<String> = AdType.entries.flatMapTo(mutableSetOf()) { type ->
        order(type, null) + layers.flatMap { it.places.keys }.distinct().flatMap { order(type, it) }
    }

    /** The second text is the country's: a mistake there must not bring back a source that was left out. */
    private fun orderIn(index: Int, text: RuleText, block: Block?, type: AdType): List<String>? {
        val linksOnly = listOf(LINKS).takeIf { index == COUNTRY }
        if (!text.readable) return linksOnly
        if (block == null || type !in block.orders) return null
        return block.orders[type] ?: linksOnly
    }

    fun order(type: AdType, place: String?): List<String> {
        val general = layers.mapIndexedNotNull { index, text -> orderIn(index, text, text.main, type)?.let { index to it } }
        val usual = general.lastOrNull()?.second ?: BUILT_IN_ORDER
        val own = place?.let { name ->
            layers.mapIndexedNotNull { index, text -> text.places[name]?.let { orderIn(index, text, it, type) }?.let { index to it } }.lastOrNull()
        }
        val order = if (own == null) usual else {
            val (index, names) = own
            val later = general.filter { it.first > index }
            val left = names.filter { name -> later.all { name in it.second } }
            if (left.isEmpty() && names.isNotEmpty()) usual else left
        }
        return order.filter { it !in off && it in inGame }
    }

    fun plan(type: AdType, place: String, settings: AdSettings, appLanguage: String): Plan {
        val placed = settings.places[place]
        val name = listOf(settings, placed, settings.locks).mapNotNull { it?.values?.get("look.name") as String? }.lastOrNull()
        fun block(block: Block?) = listOfNotNull(block?.values, name?.let { block?.looks?.get(it) })
        val values = listOf<Map<String, Any>>(settings.values) + layers.flatMap { block(it.main) } +
            listOfNotNull(placed?.values) + layers.flatMap { block(it.places[place]) } + settings.locks.values

        val rating = values.strongest<Rating>("audience.maxRating") ?: settings.audience.maxRating
        val child = settings.audience.age == Age.Child
        val audience = settings.audience.copy(maxRating = if (child) Rating.G else rating)
        val problems = mutableListOf<String>()
        val language = values.strongest<String>("language") ?: appLanguage
        val (groups, byCountry) = groups(place)
        return Plan(
            type, place, settings, order(type, place), groups, byCountry,
            perPage = if (child) 1 else (values.strongest<Int>("look.layout.perPage") ?: 5).coerceIn(1, 5),
            audience,
            look(name, values, problems),
            times(values, child),
            language,
            texts = BUILT_IN_TEXTS.mapValues { (key, builtIn) ->
                val words = values.asReversed().mapNotNull { it["texts.$key"] as? Words }
                val text = pick(words + builtIn, language).orEmpty()
                if (text.isBlank() && key !in MAY_BE_EMPTY) pick(listOf(builtIn), language).orEmpty() else text
            },
            values,
            problems,
        )
    }

    /** The cards of the groups in use, and whether the country's text had a say in them. */
    private fun groups(place: String): Pair<List<List<CardRule>>, Boolean> {
        val blocks = layers.withIndex().map { (index, text) -> index to text.main } +
            layers.withIndex().mapNotNull { (index, text) -> text.places[place]?.let { index to it } }
        val cards = mutableMapOf<String, Pair<Int, List<CardRule>>>()
        blocks.forEach { (index, block) -> block.cards.forEach { (name, list) -> cards[name] = index to list } }
        val chosen = blocks.lastOrNull { (_, block) -> block.groups?.let { names -> names.isEmpty() || names.any { it in cards } } ?: false }
        val names = chosen?.second?.groups?.filter { it in cards } ?: cards.keys
        return names.map { cards.getValue(it).second } to (chosen?.first == COUNTRY || names.any { cards.getValue(it).first == COUNTRY })
    }

    private fun look(name: String?, values: List<Map<String, Any>>, problems: MutableList<String>): PageLook {
        fun <T : Any> of(path: String, builtIn: T): T = values.strongest<T>("look.$path") ?: builtIn
        val side = of("close.side", Side.End)
        val corner = of("label.corner", if (side == Side.End) Corner.TopStart else Corner.TopEnd)
        val taken = if (side == Side.End) Corner.TopEnd else Corner.TopStart
        return PageLook(
            name,
            mergeColors(values, problems::add),
            of<CardShape>("card.shape", CardShape.Stamp),
            of("card.radius", 18).coerceIn(0, 48),
            of("card.border", 0).coerceIn(0, 8),
            of("card.shadow", 0).coerceIn(0, 24),
            of("button.shape", ButtonShape.Pill),
            of("button.fill", ButtonFill.Filled),
            of("button.arrow", true),
            of("picture.edge", PictureEdge.Framed),
            of("layout.kind", LayoutKind.Auto),
            of("layout.spacing", 12).coerceIn(0, 32),
            of("layout.maxWidth", 640).coerceIn(280, 1200),
            values.strongest("look.background.to"),
            values.strongest<String>("look.background.image"),
            side,
            if (corner == taken) (if (side == Side.End) Corner.TopStart else Corner.TopEnd) else corner,
            of("text.scale", 1f).coerceIn(.8f, 1.5f),
            of("opens", Opens.Button),
            of("motion", true),
        )
    }

    private fun times(values: List<Map<String, Any>>, child: Boolean): Times {
        fun of(name: String, builtIn: Duration, limits: ClosedRange<Duration>) = (values.strongest<Duration>("times.$name") ?: builtIn).coerceIn(limits)
        return Times(
            closeAfter = of("closeAfter", 5.seconds, Duration.ZERO..(if (child) 5.seconds else 15.seconds)),
            rewardAfter = of("rewardAfter", 30.seconds, Duration.ZERO..30.seconds),
            closeOnTap = !child && values.strongest<Boolean>("times.closeOnTap") ?: false,
            rewardOnTap = !child && values.strongest<Boolean>("times.rewardOnTap") ?: false,
            closeOnReturn = values.strongest<Boolean>("times.closeOnReturn") ?: false,
            interstitialWait = of("interstitialWait", 15.seconds, 1.seconds..30.seconds),
            rewardedWait = of("rewardedWait", 20.seconds, 1.seconds..30.seconds),
            retryAfter = of("retryAfter", 30.seconds, 1.seconds..3600.seconds),
            keepFor = of("keepFor", 55.minutes, Duration.ZERO..55.minutes),
        )
    }

    private companion object {
        /** Where the country's text stands in [layers]: after the defaults and the first text. */
        const val COUNTRY = 2
        val BUILT_IN_ORDER = listOf("admob", LINKS)
    }
}
