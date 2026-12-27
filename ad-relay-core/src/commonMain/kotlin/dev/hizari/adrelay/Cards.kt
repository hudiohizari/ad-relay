package dev.hizari.adrelay

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull

/** What a card leads to. */
public enum class CardKind { Game, Shop, Video, Other }

/** A card on a page, with its texts in the player's language. */
public class AdCard internal constructor(
    public val id: String,
    public val title: String,
    /** What its button says. */
    public val button: String,
    /** Small print, or empty. */
    public val note: String,
    public val kind: CardKind,
    /** The https address of its picture, or null. */
    public val image: String?,
    public val url: String,
)

internal const val YOUTUBE = "youtube"
internal const val EVERY_PHONE = "every"

/** A card as the rules give it. [url] and [image] are by phone type. */
internal class CardRule(
    val id: String,
    val title: Words,
    val url: Map<String, String>,
    val image: Map<String, String>,
    val button: Words?,
    val note: Words?,
    /** As the rules say it; null when it has to be read from the link. */
    val kind: CardKind?,
    val weight: Double,
    val perDay: Int?,
    val from: String?,
    val until: String?,
    val on: Set<String>?,
)

/** The phone a card has to work on. [app] is the id of the game itself, whose own card is hidden. */
internal class Phone(val system: String, val app: String)

internal fun CardRule.link(phone: Phone): String? = (url[phone.system] ?: url[EVERY_PHONE])
    ?.takeUnless { phone.system == "ios" && host(it) == "play.google.com" }
    ?.takeUnless { host(it) == "play.google.com" && query(it, "id") == phone.app }

internal fun CardRule.picture(phone: Phone): String? {
    val image = image[phone.system] ?: image[EVERY_PHONE] ?: return null
    if (image != YOUTUBE) return image
    return link(phone)?.let(::videoId)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
}

/** `www.` and `m.` are left out. */
internal fun host(url: String): String = url.substringAfter("://").takeWhile { it !in "/?#" }.substringAfterLast('@').substringBefore(':')
    .lowercase().removePrefix("www.").removePrefix("m.")

private fun query(url: String, name: String): String? = url.substringBefore('#').substringAfter('?', "").split('&')
    .firstOrNull { it.startsWith("$name=") }?.substringAfter('=')

private fun videoId(url: String): String? {
    val path = url.substringAfter("://").substringAfter('/', "").takeWhile { it !in "?#" }
    val id = if (host(url) == "youtu.be") path else query(url, "v") ?: path.substringAfter("shorts/", "")
    return id.substringBefore('/').takeIf { it.isNotEmpty() && it.all { char -> char.isLetterOrDigit() || char in "-_" } }
}

private val STORES = setOf("play.google.com", "apps.apple.com", "itunes.apple.com")
private val VIDEOS = setOf("youtube.com", "youtu.be", "music.youtube.com", "youtube-nocookie.com")
private val SHOPS = listOf("shopee", "shope", "tokopedia", "lazada", "aliexpress", "amazon", "amzn", "ebay", "etsy", "ozon", "wildberries")

/** What a link leads to where its address tells; null for any other. */
internal fun kindOf(url: String): CardKind? = host(url).let { host ->
    when {
        host in STORES -> CardKind.Game
        host in VIDEOS -> CardKind.Video
        host.split('.').any { it in SHOPS } -> CardKind.Shop
        else -> null
    }
}

/** A video link is a video whatever the rules call it: YouTube bans giving something for views. */
internal fun CardRule.kindOn(phone: Phone): CardKind? {
    val read = link(phone)?.let(::kindOf)
    return if (read == CardKind.Video) read else kind ?: read
}

/** What remains of the cards on this phone between two starts of the app. */
internal interface Store {
    fun read(): String?
    fun write(text: String)
}

/** Which cards are due: the groups take turns, and within a group the one this phone has seen least comes first. */
internal class CardDeck(private val phone: Phone, private val store: Store, private val today: () -> String) {
    private class Seen(val turn: Int, val views: Map<String, Double>, val day: String, val dayViews: Map<String, Int>)

    private var seen = load()

    /**
     * The next cards from [groups], each of at most [count]. [childrenOnly] leaves only games. Nothing is counted yet. What was seen of cards
     * outside [all] is forgotten; null while that is not known.
     */
    fun next(groups: List<List<CardRule>>, type: AdType, place: String, count: Int, childrenOnly: Boolean, all: List<CardRule>?): List<CardRule> =
        draw(groups, type, place, count, childrenOnly, all).first

    fun shown(groups: List<List<CardRule>>, type: AdType, place: String, count: Int, childrenOnly: Boolean, all: List<CardRule>?): List<CardRule> {
        val (cards, after) = draw(groups, type, place, count, childrenOnly, all)
        seen = after
        save()
        return cards
    }

    private fun draw(from: List<List<CardRule>>, type: AdType, place: String, count: Int, childrenOnly: Boolean, all: List<CardRule>?): Pair<List<CardRule>, Seen> {
        val day = today()
        val inDay = if (seen.day == day) seen.dayViews else emptyMap()
        val groups = from.map { group -> group.filter { usable(it, day) } }
        val live = groups.flatten().mapTo(mutableSetOf()) { it.id }

        val known = all?.filter { usable(it, day) }?.mapTo(mutableSetOf()) { it.id }
        fun <T> Map<String, T>.known() = if (known == null) this else filterKeys { it in known }

        // A card that is new or was away starts level with the others, or it would now come again and again.
        val views = seen.views.known().toMutableMap()
        val level = live.mapNotNull { views[it] }.minOrNull() ?: 0.0
        live.forEach { if (it !in views) views[it] = level }

        val queues = groups.map { group ->
            group.filter { fits(it, type, place, childrenOnly) && (type == AdType.Rewarded || it.perDay == null || (inDay[it.id] ?: 0) < it.perDay) }
                .distinctBy { it.id }.sortedBy { views.getValue(it.id) }.toMutableList()
        }
        val picked = mutableListOf<CardRule>()
        var turn = seen.turn
        while (picked.size < count && queues.any { it.isNotEmpty() }) {
            val card = queues[turn % queues.size].removeFirstOrNull()
            turn++
            if (card != null && picked.none { it.id == card.id }) picked += card
        }
        picked.forEach { views[it.id] = views.getValue(it.id) + 1 / it.weight }
        val dayViews = inDay.known() + picked.associate { it.id to (inDay[it.id] ?: 0) + 1 }
        return picked to Seen(turn % queues.size.coerceAtLeast(1), views, day, dayViews)
    }

    private fun usable(card: CardRule, day: String) = card.weight > 0 && card.link(phone) != null &&
        (card.from == null || day >= card.from) && (card.until == null || day <= card.until)

    private fun fits(card: CardRule, type: AdType, place: String, childrenOnly: Boolean): Boolean {
        val kind = card.kindOn(phone)
        return (card.on == null || type.key in card.on || place in card.on) &&
            (!childrenOnly || kind == CardKind.Game) &&
            (type != AdType.Rewarded || (kind != null && kind != CardKind.Video))
    }

    private fun load(): Seen {
        val json = try {
            store.read()?.let { Json.parseToJsonElement(it) } as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        fun numbers(name: String) = (json?.get(name) as? JsonObject).orEmpty().mapNotNull { (id, value) -> (value as? JsonPrimitive)?.doubleOrNull?.let { id to it } }.toMap()
        fun single(name: String) = json?.get(name) as? JsonPrimitive
        return Seen(single("turn")?.doubleOrNull?.toInt()?.coerceAtLeast(0) ?: 0, numbers("views"), single("day")?.content.orEmpty(), numbers("dayViews").mapValues { it.value.toInt() })
    }

    private fun save() = store.write(
        buildJsonObject {
            put("turn", JsonPrimitive(seen.turn))
            put("day", JsonPrimitive(seen.day))
            put("views", JsonObject(seen.views.mapValues { JsonPrimitive(it.value) }))
            put("dayViews", JsonObject(seen.dayViews.mapValues { JsonPrimitive(it.value) }))
        }.toString(),
    )
}
