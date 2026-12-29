package dev.hizari.adrelay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class RulesTest {
    private val everywhere = """{"interstitial":["admob","links"],"rewarded":["admob","links"],"groups":["games","videos"]}"""
    private val russia = """{"interstitial":["yandex","links"],"rewarded":["yandex","links"],"groups":["games"]}"""
    private val belarus = """{"interstitial":["admob","yandex","links"],"rewarded":["admob","yandex","links"],"groups":["games"]}"""
    private val indonesia = """{"interstitial":["links"],"rewarded":["links"],"groups":["shopee"]}"""

    private fun merge(vararg texts: String, defaults: String = everywhere, inGame: Set<String> = KNOWN_SOURCES) =
        Merge(readRules(defaults, KNOWN_SOURCES), texts.map { readRules(it, KNOWN_SOURCES) }, inGame)

    private fun order(vararg texts: String, defaults: String = everywhere, place: String? = null, inGame: Set<String> = KNOWN_SOURCES) =
        merge(*texts, defaults = defaults, inGame = inGame).order(AdType.Interstitial, place).joinToString()

    private fun plan(vararg texts: String, defaults: String = "{}", place: String = "p", language: String = "en", type: AdType = AdType.Interstitial, settle: AdSettings.() -> Unit = {}) =
        merge(*texts, defaults = defaults).plan(type, place, AdSettings().apply(settle), language)

    // Orders

    @Test
    fun theCountryDecidesWhoIsAsked() {
        assertEquals("admob, links", order(everywhere, "{}"))
        assertEquals("yandex, links", order(everywhere, russia))
        assertEquals("admob, yandex, links", order(everywhere, belarus))
        assertEquals("links", order(everywhere, indonesia))
        assertEquals("links", order(everywhere, russia, inGame = setOf("admob", LINKS)), "a source this game does not contain is skipped")
        assertEquals("admob, links", order(defaults = "{}"), "built in")
    }

    @Test
    fun offAddsUpOverTheTextsAndIsLiftedByClearingIt() {
        val off = """{"interstitial":["admob","links"],"off":["admob"]}"""
        assertEquals("links", order(off, "{}"))
        assertEquals("yandex, links", order(off, belarus))
        assertEquals("yandex, links", order(everywhere, """{"interstitial":["admob","yandex","links"],"off":"admob"}"""), "one text is a list of one")
        assertEquals("links", order(defaults = off), "shipped with the app, it counts until remote config answers")
        assertEquals("links", order("", "{}", defaults = off), "an empty text is no answer")
        assertEquals("admob, links", order(everywhere, "{}", defaults = off))
    }

    @Test
    fun aMistakeInTheCountrysOrderNeverBringsBackANetworkThatWasLeftOut() {
        for (bad in listOf("""{"interstitial":["yandx"]}""", """{"interstitial":5}""", """{"interstitial":["yandex",1]}""", """{"interstitial":null}""", """{"interstitial":["yandex"""", "[]")) {
            assertEquals("links", order(everywhere, bad), bad)
        }
        assertEquals("links", order(everywhere, """{"interstitial":["yandx","links"]}"""))
        assertEquals("yandex", order(everywhere, """{"interstitial":"yandex"}"""))
        assertEquals("", order(everywhere, """{"interstitial":[]}"""), "none on purpose")
        assertEquals("admob, links", order(everywhere, ""), "a key that is not made yet")
        assertEquals("admob, links", order(everywhere, """{"interstital":["yandex"]}"""), "a misspelt name is only reported")
    }

    @Test
    fun aMistakeInAnyOtherTextFallsBackToTheOneBelow() {
        assertEquals("admob, links", order("""{"interstitial":["admbo"]}""", "{}"))
        assertEquals("admob, links", order("""{"interstitial":["admob"""", "{}"))
        assertEquals("yandex, links", order(everywhere, russia, """{"look":{"""))
        assertEquals("yandex, links", order(everywhere, russia, """{"interstitial":["yandx"]}"""))
    }

    @Test
    fun anOrderForAPlaceCannotBringANetworkIntoACountryThatLeavesItOut() {
        fun place(order: String) = """{"interstitial":["admob","links"],"places":{"song_end":{"interstitial":$order}}}"""
        assertEquals("admob, links", order(place("""["admob","links"]"""), "{}", place = "song_end"))
        assertEquals("links", order(place("""["admob","links"]"""), russia, place = "song_end"))
        assertEquals("yandex, links", order(place("""["admob"]"""), russia, place = "song_end"), "nothing is left, so the general order counts")
        assertEquals("", order(place("[]"), russia, place = "song_end"), "none on purpose")
        assertEquals("links", order(place("""["admob","links"]"""), """{"inter""", place = "song_end"))
        assertEquals("yandex, links", order(everywhere, russia, defaults = place("""["admob"]"""), place = "song_end"))
        assertEquals("yandex", order(place("""["admob"]"""), """{"interstitial":["yandex","links"],"places":{"song_end":{"interstitial":["yandex"]}}}""", place = "song_end"))
        assertEquals("admob, links", order(place("""["links"]"""), "{}", place = "elsewhere"))
    }

    @Test
    fun noCombinationOfOrdersAsksASourceTheCountryLeavesOut() {
        val orders = listOf("""["admob","links"]""", """["links"]""", """["yandex","links"]""", """["admob","yandex","links"]""", """["admob"]""", "[]")
        for (general in orders) for (place in orders) for (country in orders) {
            val asked = order("""{"interstitial":$general,"places":{"p":{"interstitial":$place}}}""", """{"interstitial":$country}""", place = "p")
            val left = asked.split(", ").filter { it.isNotEmpty() && "\"$it\"" !in country }
            assertTrue(left.isEmpty(), "$general, place $place, country $country asks $left")
        }
    }

    // Values

    @Test
    fun aValueForAPlaceBeatsAGeneralOneAndALockedOneBeatsAll() {
        val texts = arrayOf("""{"times":{"closeAfter":7},"places":{"p":{"times":{"closeAfter":3}}}}""")
        assertEquals(3.seconds, plan(*texts).times.closeAfter)
        assertEquals(7.seconds, plan(*texts, place = "other").times.closeAfter)
        assertEquals(3.seconds, plan(*texts) { place("p") { times.closeAfter = 9.seconds } }.times.closeAfter)
        assertEquals(9.seconds, plan(texts[0], place = "other") { place("other") { times.closeAfter = 9.seconds } }.times.closeAfter)
        assertEquals(2.seconds, plan(*texts) { locked { times.closeAfter = 2.seconds } }.times.closeAfter)
        assertEquals(5.seconds, plan("""{"times":{"closeAfter":"auto"}}""") { times.closeAfter = 9.seconds }.times.closeAfter, "auto gives it back")
    }

    @Test
    fun aRoundWaitsFiveSecondsAndARewardThirtyWhenNothingIsSet() {
        val times = plan("{}").times
        assertEquals(5.seconds to 30.seconds, times.closeAfter to times.rewardAfter)
    }

    @Test
    fun aTapEndsNoWaitUnlessItIsSetAndNeverForAChild() {
        fun Times.taps() = closeOnTap to rewardOnTap
        assertEquals(false to false, plan("{}").times.taps())
        assertEquals(true to false, plan("{}") { times.closeOnTap = true }.times.taps())
        val both = """{"times":{"closeOnTap":true,"rewardOnTap":true}}"""
        assertEquals(true to true, plan(both).times.taps())
        assertEquals(false to false, plan(both) { audience = Audience(Age.Child) }.times.taps())
        assertEquals(true to false, plan(both) { locked { times.rewardOnTap = false } }.times.taps())
        assertEquals(listOf("times.rewardOnTap: expected true or false"), AdRules.check("""{"times":{"rewardOnTap":1}}"""))
    }

    @Test
    fun numbersOutsideTheirLimitsBecomeTheNearestAllowedOne() {
        val high = plan("""{"times":{"closeAfter":99,"rewardAfter":99,"interstitialWait":99,"rewardedWait":99,"retryAfter":99999,"keepFor":99999},"look":{"layout":{"perPage":99},"text":{"scale":9}}}""")
        assertEquals(listOf(15, 30, 30, 30, 3600, 3300), high.times.run { listOf(closeAfter, rewardAfter, interstitialWait, rewardedWait, retryAfter, keepFor) }.map { it.inWholeSeconds.toInt() })
        assertEquals(5, high.perPage)
        assertEquals(1.5f, high.look.textScale)
        val low = plan("""{"times":{"closeAfter":-1,"interstitialWait":0,"retryAfter":0,"keepFor":-5},"look":{"layout":{"perPage":0},"text":{"scale":0}}}""")
        assertEquals(listOf(0, 1, 1, 0), low.times.run { listOf(closeAfter, interstitialWait, retryAfter, keepFor) }.map { it.inWholeSeconds.toInt() })
        assertEquals(1, low.perPage)
        assertEquals(.8f, low.look.textScale)
    }

    @Test
    fun everyOptionOfTheRulesReachesThePage() {
        val look = plan(EVERY_OPTION).look
        assertEquals(Color(0xFF150A33), look.colors.page)
        assertEquals(CardShape.Rounded, look.shape)
        assertEquals(listOf(20, 1, 2), listOf(look.radius, look.border, look.shadow))
        assertEquals(ButtonShape.Square to ButtonFill.Outline, look.buttonShape to look.buttonFill)
        assertFalse(look.arrow)
        assertEquals(PictureEdge.Full, look.picture)
        assertEquals(LayoutKind.Grid, look.layout)
        assertEquals(listOf(8, 500), listOf(look.spacing, look.maxWidth))
        assertEquals(Color(0xFF3A1470) to "https://example.com/back.webp", look.backgroundTo to look.backgroundImage)
        assertEquals(Side.Start to Corner.BottomEnd, look.closeSide to look.labelCorner)
        assertEquals(1.2f, look.textScale)
        assertEquals(Opens.Card, look.opens)
        assertFalse(look.motion)
        val plan = plan(EVERY_OPTION)
        assertEquals(Rating.T, plan.audience.maxRating)
        assertEquals("Hello", plan.texts["heading"])
        assertEquals(emptyList(), AdRules.check(EVERY_OPTION))
    }

    @Test
    fun aLookOfItsOwnNameCountsOnlyForThatSkin() {
        val text = """{"look":{"card":{"radius":10}},"looks":{"cafe":{"card":{"radius":30}}}}"""
        assertEquals(10, plan(text).look.radius)
        assertEquals(30, plan(text) { look.name = "cafe" }.look.radius)
        assertEquals(10, plan(text) { look.name = "space" }.look.radius)
        assertEquals(30, plan(text) { place("p") { look.name = "cafe" } }.look.radius)
    }

    @Test
    fun theLabelNeverSharesTheCornerOfTheCloseButton() {
        assertEquals(Corner.TopStart, plan("""{"look":{"label":{"corner":"topEnd"}}}""").look.labelCorner)
        assertEquals(Corner.TopEnd, plan("""{"look":{"close":{"side":"start"}}}""").look.labelCorner)
        assertEquals(Corner.TopEnd, plan("""{"look":{"close":{"side":"start"},"label":{"corner":"topStart"}}}""").look.labelCorner)
    }

    // Colours

    @Test
    fun aTextColourFromAnotherLayerIsCorrectedAndAPairSetTogetherIsKept() {
        val skin: AdSettings.() -> Unit = {
            look.colors.page = Color(0xFFF4EBDD)
            look.colors.onPage = Color(0xFF3A2A1F)
        }
        val other = plan("""{"look":{"colors":{"page":"#150A33"}}}""", settle = skin)
        assertEquals(Color.White, other.look.colors.onPage)
        assertEquals(1, other.problems.size)
        assertEquals(Color(0xFF3A2A1F), plan("{}", settle = skin).look.colors.onPage)

        val pair = plan("""{"look":{"colors":{"card":"#FFFFFF","onCard":"#FFFFFF"}}}""")
        assertEquals(Color.White, pair.look.colors.onCard)
        assertEquals(1, pair.problems.size, "kept, but reported")

        val cafe = plan("""{"look":{"colors":{"page":"#150A33","onPage":"#FFFFFF"}},"looks":{"cafe":{"colors":{"page":"#F4EBDD"}}}}""") { look.name = "cafe" }
        assertEquals(Color.Black, cafe.look.colors.onPage, "a look of its own is another layer")
    }

    @Test
    fun aColourThatCanBeSeenThroughIsMeasuredAsThePlayerSeesIt() {
        val glass = plan("{}") { look.colors.card = Color.White.copy(alpha = .12f) }.look.colors
        val seen = glass.card.compositeOver(glass.page)
        assertEquals(.12f, glass.card.alpha, .01f, "it is still drawn as it was set")
        assertTrue(contrast(glass.onCard, seen) >= READABLE)
        assertTrue(contrast(glass.outline, seen) >= READABLE)
        val pale = plan("{}") { look.colors.onPage = Color.White.copy(alpha = .4f) }.look.colors
        assertTrue(contrast(pale.onPage, pale.page) >= READABLE && contrast(pale.label, pale.labelPlate) >= READABLE)
    }

    @Test
    fun whateverTheColoursTheLabelAndTheCloseButtonCanBeRead() {
        val steps = listOf("00", "55", "80", "AA", "FF")
        for (r in steps) for (g in steps) for (b in steps) for (text in listOf("#FFFFFF", "#000000", "#$r$g$b", "#808080")) {
            val colors = plan("""{"look":{"colors":{"page":"#$r$g$b","onPage":"$text"}}}""").look.colors
            assertTrue(contrast(colors.label, colors.labelPlate) >= READABLE, "label on #$r$g$b with $text")
            assertTrue(contrast(colors.close, colors.closePlate) >= VISIBLE, "close on #$r$g$b with $text")
            assertTrue(contrast(colors.reward, colors.page) >= VISIBLE || text != "#FFFFFF" && text != "#000000" || colors.reward == colors.onPage)
        }
    }

    @Test
    fun coloursThatFollowFromTheFourCanBeRead() {
        val steps = listOf("00", "33", "80", "CC", "FF")
        for (r in steps) for (g in steps) for (b in steps) {
            val c = "#$r$g$b"
            val colors = plan("""{"look":{"colors":{"page":"$c","card":"$c","button":"$c","reward":"$c"}}}""").look.colors
            for ((text, under) in listOf(colors.onPage to colors.page, colors.onCard to colors.card, colors.onButton to colors.button, colors.onReward to colors.reward, colors.outline to colors.card)) {
                assertTrue(contrast(text, under) >= READABLE, "$text on $under")
            }
        }
    }

    // Texts

    @Test
    fun aTextFollowsThePlayersLanguageThroughTheLayers() {
        fun button(language: String, fireBase: String, code: Words? = null) =
            plan("""{"texts":{"button":$fireBase}}""", language = language) { texts.button = code }.texts["button"]
        val both = """{"en":"Play","id":"Main"}"""
        assertEquals(listOf("Play", "Main", "Main"), listOf("en", "id", "in").map { button(it, both, words("Open it")) })
        assertEquals("Play", button("ru", both, words("Open it")), "one text for all gives way to English from a stronger layer")
        assertEquals("Открыть", button("ru", both), "the built-in Russian comes before a stronger English")
        assertEquals("Open", button("id", "\"Open\"", words("en" to "Go", "id" to "Ayo")), "one text for all is every language")
        assertEquals("Play", button("vi", both), "English for a language that has no text anywhere")
        assertEquals("Abrir", button("pt-BR", """{"en":"Open","pt":"Abrir"}"""))
        assertEquals("Abra", button("pt_BR", """{"pt":"Abrir","pt-br":"Abra"}"""))
        assertEquals("Open", button("en-GB", """{"id":"Main"}"""))
    }

    @Test
    fun everyLanguageHasEveryTextOfItsOwn() {
        assertEquals(setOf("en", "id", "es", "pt", "fr", "de", "it", "ru", "nl", "tr", "pl", "ja", "ko", "zh"), BUILT_IN_LANGUAGES)
        for ((key, words) in BUILT_IN_TEXTS) {
            if (key == "heading" || key == "note") continue
            assertEquals(BUILT_IN_LANGUAGES, words.by.keys, key)
            for ((language, text) in words.by) {
                assertEquals(text.trim(), text)
                assertTrue(text.isNotEmpty(), "$key in $language")
                assertEquals(key == "closeIn", "{seconds}" in text, "$key in $language")
                // Only two languages that share a word may share a text.
                if (language != "en") assertTrue(text != words.by["en"], "$key in $language is English")
            }
        }
    }

    @Test
    fun aPhonesLanguageFindsItsTextsHoweverItIsWritten() {
        fun label(language: String) = plan("{}", language = language).texts["label"]
        val expected = mapOf(
            "in-ID" to "Iklan", "id-ID-u-fw-mon" to "Iklan", "in_ID" to "Iklan", "pt-PT" to "Anúncio", "es-419" to "Anuncio", "de-AT-u-mu-celsius" to "Anzeige",
            "zh" to "广告", "zh-CN" to "广告", "zh-Hans-CN" to "广告", "zh-Hans-HK" to "广告", "zh_CN_#Hans" to "广告",
            "zh-TW" to "Ad", "zh-Hant-TW" to "Ad", "zh-HK" to "Ad", "zh_TW_#Hant" to "Ad", "vi-VN" to "Ad", "" to "Ad",
        )
        assertEquals(expected, expected.keys.associateWith(::label))
    }

    @Test
    fun aTextCanBeChangedForOneLanguageOrAddedForANewOne() {
        fun button(language: String, text: String = "{}", settle: AdSettings.() -> Unit = {}) = plan(text, language = language, settle = settle).texts["button"]
        val french = """{"texts":{"button":{"fr":"Jouer"}}}"""
        assertEquals(listOf("Jouer", "Öffnen", "Open"), listOf("fr-CA", "de", "en").map { button(it, french) })
        val more: AdSettings.() -> Unit = { texts.button = words("th" to "เล่น", "zh-TW" to "開啟", "nb" to "Åpne", "pt-BR" to "Jogar") }
        assertEquals(
            listOf("เล่น", "開啟", "打开", "Åpne", "Jogar", "Jogar", "Abrir", "Ouvrir"),
            listOf("th-TH", "zh-Hant-HK", "zh-Hans-CN", "nb-NO", "pt-BR", "pt-BR-u-mu-celsius", "pt-PT", "fr").map { button(it, settle = more) },
        )
        assertEquals("Jouer", button("fr", french) { texts.button = words("fr" to "Lancer") }, "the rules win over code")
        val american = """{"texts":{"button":{"en-US":"Play","es-419":"Jugar"}}}"""
        assertEquals(listOf("Play", "Play", "Play", "Ouvrir"), listOf("en-US", "en-GB", "vi", "fr").map { button(it, american) }, "any English is English")
        assertEquals(listOf("Jugar", "Jugar", "Abrir", "Abrir"), listOf("es-MX", "es-419", "es-ES", "es").map { button(it, american) })
        assertEquals("Lancer", button("fr", french) { locked { texts.button = words("fr" to "Lancer") } })
    }

    @Test
    fun theLanguageItselfCanBeChosen() {
        fun close(text: String, place: String = "p", settle: AdSettings.() -> Unit = {}) = plan(text, place = place, language = "de", settle = settle).texts["close"]
        assertEquals("Schließen", close("{}"))
        assertEquals("Fermer", close("{}") { language = "fr" })
        assertEquals("Tutup", close("""{"language":"id"}""") { language = "fr" })
        assertEquals("Schließen", close("""{"language":"auto"}""") { language = "fr" }, "auto is the app's own again")
        assertEquals("Fermer", close("""{"language":"id"}""") { locked { language = "fr" } })
        val shop = """{"places":{"shop":{"language":"ja"}}}"""
        assertEquals(listOf("Schließen", "閉じる"), listOf(close(shop), close(shop, "shop")))
        assertEquals(listOf("language: expected a language such as id or pt-BR"), AdRules.check("""{"language":"English"}"""))
        assertEquals(listOf("texts.button: expected a text, or one per language such as { \"en\": \"Open\" }"), AdRules.check("""{"texts":{"button":{"french":"Jouer"}}}"""))
    }

    @Test
    fun theLabelCannotBeEmptied() {
        val texts = plan("""{"texts":{"label":" ","close":"","heading":""}}""", language = "id").texts
        assertEquals("Iklan", texts["label"])
        assertEquals("Tutup", texts["close"])
        assertEquals("", texts["heading"])
    }

    // Cards and groups

    @Test
    fun groupsMergeAndAListReplacesTheOneBelow() {
        val general = """{"groups":["games"],"cards":{"games":[{"title":"A","url":"https://a.example/a"}],"shopee":[{"title":"S","url":"https://shopee.co.id/s"}]}}"""
        fun titles(vararg texts: String, place: String = "p") = plan(*texts, place = place).groups.map { group -> group.map { it.title.toString() } }
        assertEquals(listOf(listOf("A")), titles(general))
        assertEquals(listOf(listOf("S")), titles(general, """{"groups":["shopee"]}"""))
        assertEquals(listOf(listOf("A")), titles(general, """{"groups":["shoppe"]}"""), "no such group: the layer below counts")
        assertEquals(emptyList(), titles(general, """{"groups":[]}"""))
        assertEquals(listOf(listOf("B")), titles(general, """{"cards":{"games":[{"title":"B","url":"https://a.example/b"}]}}"""))
        assertEquals(listOf(listOf("S")), titles(general, """{"places":{"p":{"groups":["shopee"]}}}"""))
        assertEquals(listOf(listOf("A")), titles(general, """{"places":{"p":{"groups":["shopee"]}}}""", place = "q"))
        assertTrue(plan(general, """{"groups":["shopee"]}""").byCountry)
        assertFalse(plan(general, "{}").byCountry)
    }

    // Mistakes

    @Test
    fun oneWrongValueDoesNotSpoilTheRest() {
        val text = """{"interstitial":["yandx","links"],"rewardd":[],"times":{"closeAfter":"5","keepFor":60},"look":{"colors":{"page":"green","card":"#fff"},"card":{"shape":"star"},"motion":1},
            "texts":{"button":{"en":5}},"off":7,"groups":["game"],"places":{"p":4},"audience":{"maxRating":"R"},"cards":{"games":[
            {"id":"x","title":"X","url":"http://x.example"},{"title":"Y"},{"url":"https://y.example"},{"title":"Z","url":"https://z.example/z","from":"2027-02-30"},
            {"title":"W","url":"https://bit.ly/w","weight":"2","on":["rewarded"]},{"title":"V","url":"https://v.example","kind":"film"},7]}}"""
        assertEquals(
            listOf(
                "interstitial[0]: no source called yandx",
                "rewardd: no such name",
                "times.closeAfter: expected a number of seconds",
                "look.colors.page: expected a colour such as #14342B",
                "look.colors.card: expected a colour such as #14342B",
                "look.card.shape: expected one of stamp, rounded, square",
                "look.motion: expected true or false",
                "texts.button: expected a text, or one per language such as { \"en\": \"Open\" }",
                "audience.maxRating: expected one of G, PG, T, MA",
                "cards.games[0].url: expected an https address, or one per phone type, so this card is left out",
                "cards.games[1]: a card needs a url, so it is left out",
                "cards.games[2]: a card needs a title, so it is left out",
                "cards.games[3].from: expected a date such as 2027-01-31, so this card is left out",
                "cards.games[4].weight: expected a number of 0 or more",
                "cards.games[4].kind: not known from the link, so say it; until then the card stays off reward pages",
                "cards.games[5].kind: expected one of game, shop, video, other, so this card is left out",
                "cards.games[6]: expected { }",
                "places.p: expected { }",
                "off: expected a list of sources",
                "groups[0]: no cards called game here",
            ),
            AdRules.check(text),
        )
        val plan = plan(text)
        assertEquals(listOf("links"), plan.order)
        assertEquals(60.seconds, plan.times.keepFor)
        assertEquals(listOf("https://bit.ly/w"), plan.groups.single().map { it.id })
    }

    @Test
    fun placesAndSourcesOfTheGameAreCheckedWhenTheyAreGiven() {
        val text = """{"interstitial":["mine"],"places":{"song":{"rewarded":["admob"]}},"cards":{"a":[{"title":"A","url":"https://youtu.be/x","on":["song","rewarded"]}]}}"""
        assertEquals(listOf("interstitial[0]: no source called mine"), AdRules.check(text))
        assertEquals(emptyList(), AdRules.check(text, setOf("mine"), setOf("song")))
        assertEquals(
            listOf("cards.a[0].on[0]: the game has no place of this name", "places.song: the game has no place of this name"),
            AdRules.check(text, setOf("mine"), setOf("song_end")),
        )
        assertEquals(listOf("this is not a JSON object"), AdRules.check("nonsense"))
        assertEquals(emptyList(), AdRules.check(" "))
    }

    @Test
    fun whatWouldQuietlyDoNothingIsNamed() {
        assertEquals(
            listOf("places.p.audience: counts for the whole app, so it belongs at the top"),
            AdRules.check("""{"places":{"p":{"audience":{"maxRating":"G"}}}}"""),
        )
        val twice = """{"cards":{"g":[{"id":"a","title":"A","url":"https://youtu.be/a"},{"id":"a","title":"B","url":"https://youtu.be/b"}]}}"""
        assertEquals(listOf("cards.g[1]: a card above it has the same id, so this one never shows"), AdRules.check(twice))
    }

    @Test
    fun onlyRealColoursAndAddressesPass() {
        assertNotNull(color("#a0B1c2"))
        for (bad in listOf("", "#FFF", "123456", "#12345G", "#1234567", "red")) assertNull(color(bad), bad)
        assertTrue(isHttps("https://example.com/a?b=c"))
        for (bad in listOf("http://example.com", "https://", "https://localhost", "intent://x.y", "https://a b.com", "javascript:alert(1)")) assertFalse(isHttps(bad), bad)
    }

    private companion object {
        val EVERY_OPTION = """{
            "look":{"colors":{"page":"#150A33","card":"#FFFFFF","button":"#5A2BE0","reward":"#FFD94A","onPage":"#FFFFFF","onCard":"#150A33","onButton":"#FFFFFF","onReward":"#150A33"},
              "card":{"shape":"rounded","radius":20,"border":1,"shadow":2},"button":{"shape":"square","fill":"outline","arrow":false},"picture":{"edge":"full"},
              "layout":{"kind":"grid","perPage":4,"spacing":8,"maxWidth":500},"background":{"to":"#3A1470","image":"https://example.com/back.webp"},
              "close":{"side":"start"},"label":{"corner":"bottomEnd"},"text":{"scale":1.2},"opens":"card","motion":false},
            "looks":{"cafe":{"colors":{"page":"#F4EBDD"}}},
            "texts":{"label":"Ad","heading":"Hello","note":"","button":{"en":"Open","id":"Buka"},"watch":"Watch","wait":"Reward in","earned":"Reward earned","reward":"reward",
              "close":"Close","closeIn":"Can be closed in {seconds}","why":"Shown because of your country","report":"Report this ad"},
            "language":"id","audience":{"maxRating":"T"},
            "times":{"closeAfter":5,"rewardAfter":5,"closeOnTap":true,"rewardOnTap":true,"closeOnReturn":true,"interstitialWait":15,"rewardedWait":20,"retryAfter":30,"keepFor":3300},
            "places":{"song_end":{"interstitial":["links"],"times":{"closeAfter":3}}}}"""
    }
}
