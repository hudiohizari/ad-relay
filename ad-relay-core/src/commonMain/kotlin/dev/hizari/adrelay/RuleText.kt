package dev.hizari.adrelay

import androidx.compose.ui.graphics.Color
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

internal const val LINKS = "links"

/** Gives a value back to the built-in one. */
internal object Auto

/** The options, orders and cards of a rule text, or of one place in it. */
internal class Block(
    val values: Map<String, Any> = emptyMap(),
    /** By the name of the look. */
    val looks: Map<String, Map<String, Any>> = emptyMap(),
    /** An order that is there but makes no sense is null. */
    val orders: Map<AdType, List<String>?> = emptyMap(),
    val groups: List<String>? = null,
    val cards: Map<String, List<CardRule>> = emptyMap(),
)

internal class RuleText(
    val main: Block = Block(),
    val places: Map<String, Block> = emptyMap(),
    val off: Set<String> = emptySet(),
    val readable: Boolean = true,
    val empty: Boolean = false,
    val problems: List<String> = emptyList(),
)

/** How one kind of value is read, and what to say when it is wrong. */
private class Reader(val expected: String, val read: (JsonElement) -> Any?)

private val JsonElement.string get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
private val JsonElement.number get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }

private val COLOR = Reader("a colour such as #14342B") { it.string?.let(::color) }
private val YES_NO = Reader("true or false") { (it as? JsonPrimitive)?.takeIf { value -> !value.isString }?.booleanOrNull }
private val WHOLE = Reader("a number") { it.number?.toInt() }
private val SECONDS = Reader("a number of seconds") { it.number?.seconds }
private val WORDS = Reader("a text, or one per language such as { \"en\": \"Open\" }", ::readWords)
private val PICTURE = Reader("an https address") { it.string?.takeIf(::isHttps) }

private inline fun <reified E : Enum<E>> oneOf(): Reader {
    val names = enumValues<E>().associateBy { it.key() }
    return Reader("one of ${names.keys.joinToString()}") { names[it.string] }
}

private fun Enum<*>.key() = name.replaceFirstChar { it.lowercase() }

private val SHAPES = mapOf("stamp" to CardShape.Stamp, "rounded" to CardShape.Rounded, "square" to CardShape.Square)

/** Every option the rules can set, under the name it also has in code. */
private val OPTIONS: Map<String, Reader> = buildMap {
    for (name in listOf("page", "card", "button", "reward", "onPage", "onCard", "onButton", "onReward")) put("look.colors.$name", COLOR)
    put("look.card.shape", Reader("one of ${SHAPES.keys.joinToString()}") { SHAPES[it.string] })
    for (name in listOf("radius", "border", "shadow")) put("look.card.$name", WHOLE)
    put("look.button.shape", oneOf<ButtonShape>())
    put("look.button.fill", oneOf<ButtonFill>())
    put("look.button.arrow", YES_NO)
    put("look.picture.edge", oneOf<PictureEdge>())
    put("look.layout.kind", oneOf<LayoutKind>())
    for (name in listOf("perPage", "spacing", "maxWidth")) put("look.layout.$name", WHOLE)
    put("look.background.to", COLOR)
    put("look.background.image", PICTURE)
    put("look.close.side", oneOf<Side>())
    put("look.label.corner", oneOf<Corner>())
    put("look.text.scale", Reader("a number") { it.number?.toFloat() })
    put("look.opens", oneOf<Opens>())
    put("look.motion", YES_NO)
    for (name in listOf("closeAfter", "rewardAfter", "interstitialWait", "rewardedWait", "retryAfter", "keepFor")) put("times.$name", SECONDS)
    for (name in listOf("closeOnTap", "rewardOnTap", "closeOnReturn")) put("times.$name", YES_NO)
    for (name in BUILT_IN_TEXTS.keys) put("texts.$name", WORDS)
    put("language", Reader("a language such as id or pt-BR") { it.string?.takeIf(::isTag) })
    put("audience.maxRating", Reader("one of ${Rating.entries.joinToString()}") { json -> Rating.entries.find { it.name == json.string } })
}

/** `look` for `look.colors.page`, and `look.colors` too. */
private val OPTION_GROUPS: Set<String> = OPTIONS.keys.flatMapTo(mutableSetOf()) { path ->
    path.indices.filter { path[it] == '.' }.map { path.substring(0, it) }
}

internal fun color(text: String): Color? {
    if (text.length != 7 || text[0] != '#' || text.drop(1).any { it.lowercaseChar() !in "0123456789abcdef" }) return null
    return Color(0xFF000000 or text.drop(1).toLong(16))
}

internal fun isHttps(url: String) = url.startsWith("https://") && host(url).let { '.' in it && it.none(Char::isWhitespace) }

private fun readWords(json: JsonElement): Words? {
    json.string?.let { return words(it) }
    val texts = (json as? JsonObject)?.map { (language, text) -> (language.takeIf(::isTag) ?: return null) to (text.string ?: return null) } ?: return null
    return if (texts.isEmpty()) null else words(*texts.toTypedArray())
}

/** One text where a list belongs is a list of one. */
private fun readNames(json: JsonElement): List<String>? {
    json.string?.let { return listOf(it) }
    return (json as? JsonArray)?.map { it.string ?: return null }
}

/**
 * Reads a rule text. One wrong value never spoils the rest: it is left out and named in [RuleText.problems].
 * [sources] are the names an order may hold; [places] the places the game knows, or null when they are not to be checked.
 */
internal fun readRules(text: String, sources: Set<String>, places: Set<String>? = null): RuleText {
    if (text.isBlank()) return RuleText(empty = true)
    val json = try {
        Json.parseToJsonElement(text)
    } catch (_: IllegalArgumentException) {
        null
    }
    if (json !is JsonObject) return RuleText(readable = false, problems = listOf("this is not a JSON object"))
    return RuleReader(sources, places).read(json)
}

private class RuleReader(private val sources: Set<String>, private val places: Set<String>?) {
    private val problems = mutableListOf<String>()

    private fun problem(path: String, what: String) {
        problems += "$path: $what"
    }

    fun read(json: JsonObject): RuleText {
        val main = block(json, "", top = true)
        val placed = group(json, "places", "").mapNotNull { (name, value) ->
            val path = "places.$name"
            if (places != null && name !in places) problem(path, "the game has no place of this name")
            if (value is JsonObject) name to block(value, "$path.", top = false) else null.also { problem(path, "expected { }") }
        }.toMap()
        val off = json["off"]?.let { names -> readNames(names) ?: null.also { problem("off", "expected a list of sources") } }.orEmpty()
        off.forEachIndexed { index, name -> if (name !in sources) problem("off[$index]", "no source called $name") }
        val known = main.cards.keys + placed.values.flatMap { it.cards.keys }
        if (known.isNotEmpty()) checkGroups(main, "", known)
        if (known.isNotEmpty()) placed.forEach { (name, block) -> checkGroups(block, "places.$name.", known) }
        return RuleText(main, placed, off.toSet(), empty = json.isEmpty(), problems = problems)
    }

    private fun checkGroups(block: Block, at: String, known: Set<String>) {
        block.groups?.forEachIndexed { index, name -> if (name !in known) problem("${at}groups[$index]", "no cards called $name here") }
    }

    private fun group(json: JsonObject, key: String, at: String): JsonObject = when (val value = json[key]) {
        null -> JsonObject(emptyMap())
        is JsonObject -> value
        else -> JsonObject(emptyMap()).also { problem(at + key, "expected { }") }
    }

    private fun block(json: JsonObject, at: String, top: Boolean): Block {
        val values = mutableMapOf<String, Any>()
        val orders = mutableMapOf<AdType, List<String>?>()
        for ((key, value) in json) {
            val type = AdType.entries.find { it.key == key }
            when {
                type != null -> orders[type] = order(value, at + key)
                !top && key == "audience" -> problem(at + key, "counts for the whole app, so it belongs at the top")
                key in OPTION_GROUPS || key in OPTIONS -> options(value, key, at, values)
                key == "looks" || key == "cards" || key == "groups" -> Unit
                top && (key == "places" || key == "off") -> Unit
                else -> problem(at + key, "no such name")
            }
        }
        return Block(
            values,
            looks = group(json, "looks", at).mapValues { (name, look) ->
                mutableMapOf<String, Any>().also { options(look, "look", at, it, shownAs = "looks.$name") }
            },
            orders,
            groups = json["groups"]?.let { names -> readNames(names) ?: null.also { problem("${at}groups", "expected a list of names") } },
            cards = group(json, "cards", at).mapNotNull { (name, list) -> cards(list, "${at}cards.$name")?.let { name to it } }.toMap(),
        )
    }

    private fun options(json: JsonElement, path: String, at: String, into: MutableMap<String, Any>, shownAs: String = path) {
        val option = OPTIONS[path]
        when {
            option != null -> {
                val value = if (json.string == "auto" && !path.startsWith("texts.")) Auto else option.read(json)
                if (value == null) problem(at + shownAs, "expected ${option.expected}") else into[path] = value
            }
            path !in OPTION_GROUPS -> problem(at + shownAs, "no such name")
            json is JsonObject -> json.forEach { (key, value) -> options(value, "$path.$key", at, into, "$shownAs.$key") }
            else -> problem(at + shownAs, "expected { }")
        }
    }

    private fun order(json: JsonElement, path: String): List<String>? {
        val names = readNames(json) ?: return null.also { problem(path, "expected a list of sources") }
        val known = names.filterIndexed { index, name -> (name in sources).also { if (!it) problem("$path[$index]", "no source called $name") } }
        return known.distinct().takeIf { it.isNotEmpty() || names.isEmpty() }
    }

    private fun cards(json: JsonElement, path: String): List<CardRule>? {
        val list = json as? JsonArray ?: return null.also { problem(path, "expected a list of cards") }
        val ids = mutableSetOf<String>()
        return list.mapIndexedNotNull { index, json ->
            card(json, "$path[$index]")?.also { if (!ids.add(it.id)) problem("$path[$index]", "a card above it has the same id, so this one never shows") }
        }
    }

    private fun card(json: JsonElement, path: String): CardRule? {
        if (json !is JsonObject) return null.also { problem(path, "expected { }") }
        var usable = true
        json.keys.filter { it !in CARD_KEYS }.forEach { problem("$path.$it", "no such name") }

        /** A wrong value of a field that [needed] leaves the card out; any other wrong field counts as not set. */
        fun <T : Any> field(name: String, expected: String, needed: Boolean = false, read: (JsonElement) -> T?): T? {
            val value = json[name]?.takeIf { it !is JsonNull } ?: return null
            return read(value) ?: null.also {
                problem("$path.$name", "expected $expected" + if (needed) ", so this card is left out" else "")
                if (needed) usable = false
            }
        }

        val url = field("url", "an https address, or one per phone type", needed = true) { byPhone(it, ::isHttps) }
        val title = field("title", WORDS.expected, needed = true, ::readWords)
        if (json["url"] == null) problem(path, "a card needs a url, so it is left out")
        if (json["title"] == null) problem(path, "a card needs a title, so it is left out")
        val kind = field("kind", "one of ${CardKind.entries.joinToString { it.key() }}", needed = true) { value -> CardKind.entries.find { it.key() == value.string } }
        val from = field("from", "a date such as 2027-01-31", needed = true) { it.string?.takeIf(::isDate) }
        val until = field("until", "a date such as 2027-01-31", needed = true) { it.string?.takeIf(::isDate) }
        val on = field("on", "interstitial, rewarded or names of places", needed = true, ::readNames)
        on?.forEachIndexed { index, name ->
            if (places != null && name !in places && AdType.entries.none { it.key == name }) problem("$path.on[$index]", "the game has no place of this name")
        }
        val image = field("image", "an https address, or \"youtube\"") { value -> byPhone(value) { isHttps(it) || it == YOUTUBE } }
        val button = field("button", WORDS.expected, read = ::readWords)
        val note = field("note", WORDS.expected, read = ::readWords)
        val weight = field("weight", "a number of 0 or more") { value -> value.number?.takeIf { it >= 0 } }
        val perDay = field("perDay", "a number of 1 or more") { value -> value.number?.toInt()?.takeIf { it >= 1 } }
        val id = field("id", "a text") { it.string?.takeIf(String::isNotBlank) }
        if (!usable || url == null || title == null) return null
        if (kind == null && url.values.any { kindOf(it) == null }) {
            problem("$path.kind", "not known from the link, so say it; until then the card stays off reward pages")
        }
        return CardRule(id ?: url.values.first(), title, url, image.orEmpty(), button, note, kind, weight ?: 1.0, perDay, from, until, on?.toSet())
    }

    private fun byPhone(json: JsonElement, good: (String) -> Boolean): Map<String, String>? {
        val texts = json.string?.let { mapOf(EVERY_PHONE to it) }
            ?: (json as? JsonObject)?.mapValues { (phone, text) -> text.string?.takeIf { phone in PHONES } ?: return null }
            ?: return null
        return texts.takeIf { it.isNotEmpty() && it.values.all(good) }
    }
}

private val CARD_KEYS = setOf("id", "title", "url", "image", "button", "note", "kind", "weight", "perDay", "from", "until", "on")
private val PHONES = setOf("android", "ios")
private val DAYS = listOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

private fun isDate(text: String): Boolean {
    if (text.length != 10 || text[4] != '-' || text[7] != '-') return false
    val (year, month, day) = text.split('-').map { part -> part.takeIf { it.all(Char::isDigit) }?.toIntOrNull() ?: return false }
    val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    return month in 1..12 && day in 1..(if (month == 2 && leap) 29 else DAYS[month - 1])
}

/** Checks a rule text before it goes into remote config. */
public object AdRules {
    /**
     * Lists what is wrong in [text], in words, or nothing. [sources] are the names of the game's own sources besides `admob`, `yandex` and
     * `links`; [places] the names of its places, or null to leave them unchecked.
     */
    public fun check(text: String, sources: Set<String> = emptySet(), places: Set<String>? = null): List<String> =
        readRules(text, KNOWN_SOURCES + sources, places).problems
}

internal val KNOWN_SOURCES: Set<String> = setOf("admob", "yandex", LINKS)
