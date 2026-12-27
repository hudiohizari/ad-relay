package dev.hizari.adrelay

/** Chinese is written in two ways, and neither stands in for the other. `zh` alone is the simplified one. */
private const val TRADITIONAL = "zh-hant"
private val TRADITIONAL_IN = setOf("hant", "tw", "hk", "mo")

/** Letters for the language, then a script, a country or more: `en`, `pt-BR`, `zh-Hant-TW`. */
private val TAG = Regex("[A-Za-z]{2,3}([-_]#?[A-Za-z0-9]{1,8})*")

internal fun isTag(language: String) = TAG.matches(language.trim())

/** A language tag in one spelling. Android still says `in`, `iw` and `ji` for Indonesian, Hebrew and Yiddish. */
internal fun tag(language: String): String {
    val parts = language.trim().lowercase().replace("#", "").split('-', '_')
    if (parts[0] == "zh") return if (parts.any { it in TRADITIONAL_IN } && "hans" !in parts) TRADITIONAL else "zh"
    val first = when (parts[0]) {
        "in" -> "id"
        "iw" -> "he"
        "ji" -> "yi"
        "nb" -> "no"
        "tl" -> "fil"
        else -> parts[0]
    }
    return (listOf(first) + parts.drop(1)).joinToString("-")
}

/** The Spanish of every country but Spain. */
private const val LATIN_SPANISH = "es-419"

/** From the whole tag to the bare language: `pt-br-u-mu-celsius`, …, `pt-br`, `pt`. */
private fun spellings(language: String): List<String> {
    val all = generateSequence(tag(language)) { if (it == TRADITIONAL) null else it.substringBeforeLast('-', "").ifEmpty { null } }.toList()
    return if (all.last() == "es" && all.size > 1 && "es-es" !in all) (all.dropLast(1) + LATIN_SPANISH + "es").distinct() else all
}

/** English from anywhere will do for a player whose language has no text. */
private fun Words.english() = by["en"] ?: by.entries.firstOrNull { it.key.startsWith("en-") }?.value

/**
 * The text for [language] from [layers], strongest first: the player's language in every layer, then English in every layer. A text
 * that is the same for every language counts in both, but gives way to English from a stronger layer.
 */
internal fun pick(layers: List<Words>, language: String): String? {
    val spellings = spellings(language)
    fun Words.own() = spellings.firstNotNullOfOrNull(by::get)
    if (spellings.last() != "en") {
        var english = false
        for (words in layers) {
            if (words.all != null) {
                if (english) break
                return words.all
            }
            words.own()?.let { return it }
            english = english || words.english() != null
        }
    }
    return layers.firstNotNullOfOrNull { it.own() ?: it.english() ?: it.all }
}

private fun texts(
    label: String,
    button: String,
    watch: String,
    wait: String,
    earned: String,
    reward: String,
    close: String,
    closeIn: String,
    why: String,
    report: String,
) = mapOf(
    "label" to label, "button" to button, "watch" to watch, "wait" to wait, "earned" to earned, "reward" to reward, "close" to close,
    "closeIn" to closeIn, "why" to why, "report" to report,
)

/** The number comes after `wait`, in a ring. `closeIn` is only read out, so it names the unit where that needs no plural. */
private val BY_LANGUAGE: Map<String, Map<String, String>> = mapOf(
    "en" to texts(
        label = "Ad", button = "Open", watch = "Watch", wait = "Reward in", earned = "Reward earned", reward = "reward",
        close = "Close", closeIn = "Can be closed in {seconds}", why = "Shown because of your country", report = "Report this ad",
    ),
)

/** The languages with built-in texts. Any other gets English, until the game or the rules give it texts. */
internal val BUILT_IN_LANGUAGES: Set<String> = BY_LANGUAGE.keys

/** In the order of [TextOptions]. */
internal val BUILT_IN_TEXTS: Map<String, Words> =
    listOf("label", "heading", "note", "button", "watch", "wait", "earned", "reward", "close", "closeIn", "why", "report").associateWith { key ->
        if (key == "heading" || key == "note") words("") else Words(null, BY_LANGUAGE.mapValues { (_, texts) -> texts.getValue(key) })
    }

/** These may be empty; any other text falls back to the built-in one. */
internal val MAY_BE_EMPTY: Set<String> = setOf("heading", "note", "wait", "earned", "reward")
