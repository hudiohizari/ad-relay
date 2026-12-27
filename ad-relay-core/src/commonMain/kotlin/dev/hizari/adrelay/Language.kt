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
    "id" to texts(
        label = "Iklan", button = "Buka", watch = "Tonton", wait = "Hadiah dalam", earned = "Hadiah didapat", reward = "hadiah",
        close = "Tutup", closeIn = "Bisa ditutup dalam {seconds} detik", why = "Ditampilkan sesuai negaramu", report = "Laporkan iklan ini",
    ),
    "es" to texts(
        label = "Anuncio", button = "Abrir", watch = "Ver", wait = "Recompensa en", earned = "Recompensa conseguida", reward = "recompensa",
        close = "Cerrar", closeIn = "Se puede cerrar en {seconds}", why = "Se muestra según tu país", report = "Denunciar este anuncio",
    ),
    "pt" to texts(
        label = "Anúncio", button = "Abrir", watch = "Assistir", wait = "Recompensa em", earned = "Recompensa recebida", reward = "recompensa",
        close = "Fechar", closeIn = "Pode ser fechado em {seconds}", why = "Exibido por causa do seu país", report = "Denunciar este anúncio",
    ),
    "fr" to texts(
        label = "Publicité", button = "Ouvrir", watch = "Regarder", wait = "Récompense dans", earned = "Récompense obtenue", reward = "récompense",
        close = "Fermer", closeIn = "Fermeture possible dans {seconds}", why = "Affichée en fonction de votre pays", report = "Signaler cette publicité",
    ),
    "de" to texts(
        label = "Anzeige", button = "Öffnen", watch = "Ansehen", wait = "Belohnung in", earned = "Belohnung erhalten", reward = "Belohnung",
        close = "Schließen", closeIn = "Schließen möglich in {seconds}", why = "Für dein Land ausgewählt", report = "Diese Anzeige melden",
    ),
    "it" to texts(
        label = "Pubblicità", button = "Apri", watch = "Guarda", wait = "Premio tra", earned = "Premio ottenuto", reward = "premio",
        close = "Chiudi", closeIn = "Si può chiudere tra {seconds}", why = "Mostrata in base al tuo Paese", report = "Segnala questa pubblicità",
    ),
    "ru" to texts(
        label = "Реклама", button = "Открыть", watch = "Смотреть", wait = "Награда через", earned = "Награда получена", reward = "награда",
        close = "Закрыть", closeIn = "Можно закрыть через {seconds}", why = "Показано с учётом вашей страны", report = "Пожаловаться на рекламу",
    ),
    "nl" to texts(
        label = "Advertentie", button = "Openen", watch = "Bekijken", wait = "Beloning over", earned = "Beloning verdiend", reward = "beloning",
        close = "Sluiten", closeIn = "Kan worden gesloten over {seconds}", why = "Weergegeven vanwege je land", report = "Deze advertentie melden",
    ),
    "tr" to texts(
        label = "Reklam", button = "Aç", watch = "İzle", wait = "Ödüle kalan", earned = "Ödül kazanıldı", reward = "ödül",
        close = "Kapat", closeIn = "{seconds} saniye sonra kapatılabilir", why = "Bulunduğun ülke nedeniyle gösteriliyor", report = "Bu reklamı bildir",
    ),
    "pl" to texts(
        label = "Reklama", button = "Otwórz", watch = "Obejrzyj", wait = "Nagroda za", earned = "Nagroda zdobyta", reward = "nagroda",
        close = "Zamknij", closeIn = "Można zamknąć za {seconds}", why = "Wyświetlane ze względu na Twój kraj", report = "Zgłoś tę reklamę",
    ),
    "ja" to texts(
        label = "広告", button = "開く", watch = "見る", wait = "報酬まで", earned = "報酬を獲得しました", reward = "報酬",
        close = "閉じる", closeIn = "あと{seconds}秒で閉じられます", why = "お住まいの国に応じて表示しています", report = "この広告を報告",
    ),
    "ko" to texts(
        label = "광고", button = "열기", watch = "보기", wait = "보상까지", earned = "보상을 받았어요", reward = "보상",
        close = "닫기", closeIn = "{seconds}초 후에 닫을 수 있어요", why = "이용 중인 국가에 따라 표시돼요", report = "이 광고 신고",
    ),
    "zh" to texts(
        label = "广告", button = "打开", watch = "观看", wait = "奖励倒计时", earned = "已获得奖励", reward = "奖励",
        close = "关闭", closeIn = "{seconds} 秒后可关闭", why = "根据你所在的国家或地区展示", report = "举报此广告",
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
