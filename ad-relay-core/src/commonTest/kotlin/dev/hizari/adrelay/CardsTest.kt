package dev.hizari.adrelay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardsTest {
    private val phone = Phone("android", "com.example.game")
    private val iphone = Phone("ios", "com.example.game")
    private var date = "2027-01-15"
    private val store = MemoryStore()

    private fun card(id: String, url: String = "https://play.google.com/store/apps/details?id=$id", more: String = "") =
        """{"id":"$id","title":"$id","url":"$url"$more}"""

    private fun group(vararg cards: String) =
        readRules("""{"cards":{"g":[${cards.joinToString()}]}}""", KNOWN_SOURCES).main.cards.getValue("g")

    private fun deck(phone: Phone = this.phone) = CardDeck(phone, store) { date }

    private fun CardDeck.page(vararg groups: List<CardRule>, type: AdType = AdType.Interstitial, count: Int = 5, place: String = "p", child: Boolean = false, all: List<CardRule> = groups.toList().flatten()) =
        shown(groups.toList(), type, place, count, child, all).joinToString("") { it.id }

    @Test
    fun theLeastSeenCardComesFirst() {
        val cards = group(card("a"), card("b"), card("c"))
        val deck = deck()
        assertEquals(listOf("ab", "ca", "bc", "ab"), List(4) { deck.page(cards, count = 2) })
    }

    @Test
    fun whatWasSeenIsRememberedOverARestart() {
        val cards = group(card("a"), card("b"), card("c"))
        deck().page(cards, count = 2)
        assertEquals("ca", deck().page(cards, count = 2))
        store.text = "broken"
        assertEquals("ab", deck().page(cards, count = 2))
        store.text = """{"turn":-4,"views":[],"day":5}"""
        assertEquals("ab", deck().page(cards, count = 2))
    }

    @Test
    fun lookingAheadCountsNothing() {
        val cards = group(card("a"), card("b"))
        val deck = deck()
        repeat(3) { assertEquals("a", deck.next(listOf(cards), AdType.Interstitial, "p", 1, false, cards).single().id) }
        assertEquals("a", deck.page(cards, count = 1))
    }

    @Test
    fun aCardOfWeightTwoComesTwiceAsOftenAndOneOfWeightZeroNever() {
        val cards = group(card("a", more = ""","weight":2"""), card("b"), card("c"), card("d", more = ""","weight":0"""))
        val deck = deck()
        val seen = List(400) { deck.page(cards, count = 1) }.groupingBy { it }.eachCount()
        assertEquals(mapOf("a" to 200, "b" to 100, "c" to 100), seen)
    }

    @Test
    fun aCardThatWasAwayDoesNotComeAgainAndAgain() {
        val away = group(card("a"), card("b", more = ""","until":"2027-01-15""""), card("c"))
        val deck = deck()
        repeat(6) { deck.page(away, count = 1) }
        date = "2027-01-20"
        repeat(60) { deck.page(away, count = 1) }
        val back = group(card("a"), card("b"), card("c"))
        val seen = List(30) { deck.page(back, count = 1) }
        assertTrue(seen.zipWithNext().none { (a, b) -> a == b }, seen.toString())
    }

    @Test
    fun groupsTakeTurnsAndTheTurnGoesOnFromPageToPage() {
        val games = group(card("a"), card("b"), card("c"), card("d"))
        val videos = group(card("V", "https://youtu.be/v"))
        val deck = deck()
        assertEquals(listOf("a", "V", "b", "V"), List(4) { deck.page(games, videos, count = 1) })
        assertEquals("cVdab", deck.page(games, videos))
    }

    @Test
    fun aPageOfOtherCardsDoesNotMakeTheDeckForget() {
        val once = ""","perDay":1"""
        val games = group(card("a", more = once), card("b", more = once), card("c"), card("d"))
        val videos = group(card("V", "https://youtu.be/v"))
        val deck = deck()
        val pages = List(3) { deck.page(games, count = 2, all = games + videos) + deck.page(videos, count = 2, all = games + videos) }
        assertEquals(listOf("abV", "cdV", "cdV"), pages)
        assertTrue("\"a\"" in store.text!!)
        store.text = null
        val free = group(card("e"), card("f"), card("g"), card("h"))
        val fresh = deck()
        val turns = List(3) { fresh.page(free, count = 2, all = free + videos) + fresh.page(videos, all = free + videos) }
        assertEquals(listOf("efV", "ghV", "efV"), turns)
        store.text = """{"views":{"a":1}}"""
        deck().page(videos)
        assertFalse("\"a\"" in store.text!!, "a card that left the rules is forgotten")
    }

    @Test
    fun noCardStandsTwiceOnAPage() {
        val games = group(card("a"), card("b"))
        assertEquals("ab", deck().page(games, group(card("a"))))
        assertEquals("", deck().page())
    }

    @Test
    fun aDailyLimitCountsAfterARoundAndNeverCostsAReward() {
        val cards = group(card("a", more = ""","perDay":2"""))
        val deck = deck()
        assertEquals(listOf("a", "a", ""), List(3) { deck.page(cards) })
        assertEquals("a", deck.page(cards, type = AdType.Rewarded))
        date = "2027-01-16"
        assertEquals("a", deck.page(cards))
    }

    @Test
    fun datesCountToTheLastDay() {
        val cards = group(card("a", more = ""","from":"2027-01-10","until":"2027-01-20""""))
        val seen = listOf("2027-01-09", "2027-01-10", "2027-01-20", "2027-01-21").map { date = it; deck().page(cards) }
        assertEquals(listOf("", "a", "a", ""), seen)
    }

    @Test
    fun theGamesOwnCardAndOneWithoutALinkForThisPhoneStayOut() {
        val cards = group(card("com.example.game"), card("a"), """{"id":"i","title":"I","url":{"ios":"https://apps.apple.com/app/id1"}}""")
        assertEquals("a", deck().page(cards))
        assertEquals("i", deck(iphone).page(cards), "an iPhone has no use for a Google Play link")
    }

    @Test
    fun aRewardPageShowsNoVideoAndNoLinkOfUnknownKind() {
        val cards = group(
            card("v", "https://www.youtube.com/watch?v=x"), card("w", "https://youtu.be/x", ""","kind":"game""""), card("x", "https://bit.ly/x"),
            card("y", "https://bit.ly/y", ""","kind":"other""""), card("s", "https://s.shopee.co.id/s"),
        )
        assertEquals("ys", deck().page(cards, type = AdType.Rewarded))
        assertEquals(5, deck().page(cards).length)
    }

    @Test
    fun aCardCanBeLimitedToAKindOfPageOrToPlaces() {
        val cards = group(card("r", more = ""","on":["rewarded"]"""), card("i", more = ""","on":"interstitial""""), card("p", more = ""","on":["song_end"]"""), card("a"))
        assertEquals("ra", deck().page(cards, type = AdType.Rewarded).toList().sorted().reversed().joinToString(""))
        assertEquals("ia", deck().page(cards))
        assertTrue('p' in deck().page(cards, place = "song_end"))
    }

    @Test
    fun aChildSeesOnlyGames() {
        val cards = group(card("s", "https://shopee.co.id/s"), card("o", "https://o.example", ""","kind":"other""""), card("g"))
        assertEquals("g", deck().page(cards, child = true))
    }

    @Test
    fun aLinkTellsWhatItLeadsTo() {
        val kinds = mapOf(
            "https://play.google.com/store/apps/details?id=x" to CardKind.Game, "https://apps.apple.com/app/id1" to CardKind.Game, "https://m.youtube.com/watch?v=x" to CardKind.Video,
            "https://YOUTU.BE/x" to CardKind.Video, "https://shopee.co.id/x" to CardKind.Shop, "https://s.shopee.co.id/x" to CardKind.Shop, "https://shope.ee/x" to CardKind.Shop,
            "https://bit.ly/x" to null, "https://notyoutube.com.example/x" to null, "https://user@youtube.com:443/x" to CardKind.Video, "https://example.com/youtube.com" to null,
        )
        assertEquals(kinds, kinds.keys.associateWith(::kindOf))
    }

    @Test
    fun aVideosPictureComesFromItsLinkWhenAskedFor() {
        fun picture(url: String) = group(card("v", url, ""","image":"youtube"""")).single().picture(phone)
        val expected = "https://i.ytimg.com/vi/abc-_1/hqdefault.jpg"
        for (url in listOf("https://youtu.be/abc-_1?t=3", "https://www.youtube.com/watch?a=b&v=abc-_1", "https://youtube.com/shorts/abc-_1")) assertEquals(expected, picture(url), url)
        assertNull(picture("https://youtube.com/@channel"))
        assertNull(picture("https://play.google.com/store/apps/details?id=x"))
        assertEquals("https://e.example/i.webp", group(card("v", more = ""","image":{"ios":"https://e.example/i.webp"}""")).single().picture(iphone))
        assertNull(group(card("v")).single().picture(phone))
    }
}
