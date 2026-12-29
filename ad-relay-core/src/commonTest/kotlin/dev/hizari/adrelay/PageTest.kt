package dev.hizari.adrelay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageTest {
    private val links = """{"interstitial":["links"],"rewarded":["links"],$GAMES}"""

    @Test
    fun thePageAfterARoundCanBeClosedAfterFiveSecondsOnScreen() {
        val rig = Rig(rules = listOf(links))
        val show = rig.interstitial()
        val page = rig.host.pages.single()
        assertEquals(5, page.secondsLeft)
        page.tick(4_900)
        assertEquals(1, page.secondsLeft)
        page.close()
        assertFalse(page.over, "neither the button nor Back closes it yet")
        page.tick(100)
        assertEquals(0, page.secondsLeft)
        assertTrue(page.canClose)
        page.close()
        page.close()
        page.ended()
        assertEquals(listOf("Shown", "next"), show.log)
        assertEquals(1, rig.count("ad_closed"))
    }

    @Test
    fun theGameGoesOnOnlyWhenThePageIsGone() {
        val rig = Rig(rules = listOf(links))
        rig.host.closesAtOnce = false
        val show = rig.interstitial()
        rig.host.pages.single().apply {
            tick(5_000)
            close()
            assertTrue(over)
        }
        assertTrue(show.log.isEmpty() && rig.ads.showing, "it still slides away, and nothing else could open")
        rig.host.closing!!()
        assertEquals(listOf("Shown", "next"), show.log)
    }

    @Test
    fun aRewardPageGivesItsRewardWithoutATapAndCanBeClosedFromTheStart() {
        val rig = Rig(rules = listOf(links))
        val show = rig.rewarded()
        rig.host.pages.single().apply {
            assertTrue(canClose)
            tick(29_999)
            assertTrue(show.log.isEmpty())
            tick(1)
            assertTrue(earned)
            tick(100)
            assertEquals(listOf("reward"), show.log)
            close()
        }
        assertEquals(listOf("reward", "Shown"), show.log)

        val early = rig.rewarded()
        rig.host.pages.last().close()
        assertEquals(listOf("Shown"), early.log)
        assertEquals(1, rig.count("ad_closed_early"))
    }

    @Test
    fun aRewardWithoutAWaitIsEarnedAtOnce() {
        val rig = Rig(rules = listOf(links, """{"times":{"rewardAfter":0}}"""))
        assertEquals(listOf("reward"), rig.rewarded().log)
    }

    @Test
    fun aTapOpensTheLinkButNotInTheFirstSecond() {
        val rig = Rig(rules = listOf(links))
        rig.interstitial()
        val page = rig.host.pages.single()
        page.tick(999)
        page.tapped(page.cards[1])
        assertTrue(rig.host.links.isEmpty())
        page.tick(1)
        page.tapped(page.cards[1])
        assertEquals(listOf("https://play.google.com/store/apps/details?id=b"), rig.host.links)
        assertEquals(mapOf("source" to "links", "type" to "interstitial", "place" to "round_end", "id" to "b", "position" to 2), rig.events.last().second)
        assertEquals(listOf("ad_shown", "link_shown", "link_shown", "link_click"), rig.events.map { it.first })
        page.tick(5_000)
        page.close()
        page.tapped(page.cards[0])
        assertEquals(1, rig.host.links.size)
    }

    private fun Rig.onScreen(page: PageSession, ms: Long) = repeat((ms / 100).toInt()) {
        host.advance(100)
        page.count()
    }

    @Test
    fun theTimeAtALinkCountsForTheRewardWhichIsGivenOnTheWayBack() {
        val rig = Rig(rules = listOf(links))
        val show = rig.rewarded()
        val page = rig.host.pages.single()
        page.resumed()
        rig.onScreen(page, 1_000)
        page.tapped(page.cards[0])
        rig.onScreen(page, 200)
        rig.host.advance(2_000)
        page.resumed()
        page.count()
        assertEquals(27, page.secondsLeft)
        assertTrue(show.log.isEmpty(), "a tap alone earns nothing")

        page.tapped(page.cards[1])
        rig.host.advance(60_000)
        assertTrue(show.log.isEmpty())
        page.resumed()
        page.count()
        assertEquals(listOf("reward"), show.log)
    }

    @Test
    fun anyOtherTimeAwayDoesNotCount() {
        val rig = Rig(rules = listOf(links))
        rig.rewarded()
        val page = rig.host.pages.single()
        page.resumed()
        rig.onScreen(page, 1_000)
        rig.host.advance(60_000)
        page.resumed()
        page.count()
        assertEquals(29, page.secondsLeft, "left without a tap")

        page.tapped(page.cards[0])
        rig.onScreen(page, 2_500)
        rig.host.advance(60_000)
        page.resumed()
        page.count()
        assertEquals(27, page.secondsLeft, "the link did not open, and the player left later")

        page.close()
        rig.interstitial()
        val afterRound = rig.host.pages.last()
        afterRound.resumed()
        rig.onScreen(afterRound, 1_000)
        afterRound.tapped(afterRound.cards[0])
        rig.host.advance(60_000)
        afterRound.resumed()
        afterRound.count()
        assertEquals(4, afterRound.secondsLeft, "only a reward page counts it")
    }

    @Test
    fun aTapGivesTheRewardAtOnceOnlyWhenTheGameAsksForIt() {
        val rig = Rig(rules = listOf(links, """{"times":{"rewardOnTap":true}}"""))
        val show = rig.rewarded()
        rig.host.pages.single().apply {
            tick(999)
            tapped(cards[0])
            assertTrue(show.log.isEmpty() && !earned, "a tap in the first second was meant for the game")
            tick(1)
            tapped(cards[0])
            assertTrue(earned)
            tapped(cards[1])
            tick(30_000)
            assertEquals(listOf("reward"), show.log, "once")
            assertEquals(2, rig.host.links.size)
            close()
        }
        assertEquals(0, rig.count("ad_closed_early"))

        val waits = rig.rewarded()
        rig.host.pages.last().tick(30_000)
        assertEquals(listOf("reward"), waits.log, "without a tap, by waiting")

        val usual = Rig(rules = listOf(links, """{"times":{"closeOnTap":true}}"""))
        val none = usual.rewarded()
        usual.host.pages.single().apply { tick(1_000); tapped(cards[0]) }
        assertTrue(none.log.isEmpty(), "the other option is not for a reward page")
    }

    @Test
    fun aTapLetsThePageAfterARoundBeClosedOnlyWhenTheGameAsksForIt() {
        val rig = Rig(rules = listOf(links, """{"times":{"closeOnTap":true}}"""))
        val show = rig.interstitial()
        rig.host.pages.single().apply {
            tick(1_000)
            assertFalse(canClose)
            tapped(cards[0])
            assertTrue(canClose)
            assertFalse(over, "the player closes it")
            close()
        }
        assertEquals(listOf("Shown", "next"), show.log)

        val usual = Rig(rules = listOf(links, """{"times":{"rewardOnTap":true}}"""))
        usual.interstitial()
        usual.host.pages.single().apply { tick(1_000); tapped(cards[0]); assertFalse(canClose, "the other option is not for this page") }
    }

    @Test
    fun aGameThatClosesThePageAsItOpensTheLinkStillGivesTheReward() {
        val rig = Rig(rules = listOf(links, """{"times":{"rewardOnTap":true}}"""))
        rig.ads.configure { openLink = { rig.host.pages.single().close() } }
        val show = rig.rewarded()
        rig.host.pages.single().apply { tick(1_000); tapped(cards[0]) }
        assertEquals(listOf("reward", "Shown"), show.log)
    }

    @Test
    fun thePageClosesByItselfOnTheWayBackFromALinkOnlyWhenTheGameAsksForIt() {
        fun back(times: String, type: AdType, awayMs: Long = 100, tap: Boolean = true): Pair<PageSession, List<String>> {
            val rig = Rig(rules = listOf(links, """{"times":{$times}}"""))
            val show = if (type == AdType.Rewarded) rig.rewarded() else rig.interstitial()
            val page = rig.host.pages.single()
            page.resumed()
            rig.onScreen(page, 1_000)
            if (tap) page.tapped(page.cards[0])
            assertFalse(page.over, "not before the player is back")
            rig.host.advance(awayMs)
            page.resumed()
            return page to show.log
        }
        val taps = """"closeOnTap":true,"rewardOnTap":true"""
        assertEquals(listOf("Shown", "next"), back("""$taps,"closeOnReturn":true""", AdType.Interstitial).second)
        assertEquals(listOf("reward", "Shown"), back("""$taps,"closeOnReturn":true""", AdType.Rewarded).second)
        for (type in AdType.entries) {
            assertFalse(back(taps, type).first.over, "$type: not asked for")
            assertFalse(back("""$taps,"closeOnReturn":true""", type, tap = false).first.over, "$type: back from elsewhere")
            assertFalse(back(""""closeOnReturn":true""", type).first.over, "$type: still waiting")
        }
        assertEquals(listOf("reward", "Shown"), back(""""closeOnReturn":true""", AdType.Rewarded, awayMs = 29_000).second, "earned at the link")
    }

    @Test
    fun aTapOnAVideoEndsNoWait() {
        val video = """{"interstitial":["links"],"times":{"closeOnTap":true},"cards":{"g":[{"title":"V","url":"https://youtu.be/x"}]}}"""
        val rig = Rig(rules = listOf(video))
        rig.interstitial()
        rig.host.pages.single().apply { tick(1_000); tapped(cards.single()); assertFalse(canClose) }
        assertEquals(1, rig.host.links.size)
    }

    @Test
    fun theGameCanOpenTheLinkItself() {
        val rig = Rig(rules = listOf(links))
        val opened = mutableListOf<String>()
        rig.ads.configure { openLink = { opened += it } }
        rig.interstitial()
        rig.host.pages.single().apply { tick(1_000); tapped(cards[0]) }
        assertEquals(1, opened.size)
        assertTrue(rig.host.links.isEmpty())
    }

    @Test
    fun theSheetBehindTheLabelStopsTheTimeAndReportsACard() {
        val rig = Rig(rules = listOf(links))
        val reported = mutableListOf<String>()
        rig.interstitial()
        rig.host.pages.single().apply { ask(); assertFalse(asking, "off by default on Android"); ended() }
        rig.ads.configure { report = true; onReport = { reported += it.id } }
        rig.interstitial()
        rig.host.pages.last().apply {
            ask()
            assertTrue(asking)
            tick(10_000)
            assertEquals(5, secondsLeft)
            answerAsk(cards[0])
            assertFalse(asking)
            tick(5_000)
            assertTrue(canClose)
        }
        assertEquals(1, reported.size)
        assertEquals(1, rig.count("link_report"))
    }

    @Test
    fun theWayBackClosesTheSheetBeforeThePage() {
        val rig = Rig(rules = listOf(links))
        rig.ads.configure { report = true }
        rig.rewarded()
        rig.host.pages.single().apply {
            ask()
            back()
            assertFalse(asking || over)
            back()
            assertTrue(over)
        }
    }

    @Test
    fun turningThePhoneDoesNotOpenThePageAgain() {
        val rig = Rig(rules = listOf(links))
        rig.interstitial()
        rig.host.pages.single().opened()
        assertEquals(1, rig.count("ad_shown"))
        assertEquals(2, rig.count("link_shown"))
    }

    @Test
    fun textsHoldTheirNumbersAndTheCardsTheirWords() {
        val cards = """"cards":{"g":[{"title":{"id":"Lagu"},"url":"https://youtu.be/x","note":{"en":"n"}},{"title":"B","url":"https://b.example","button":"Go"}]}"""
        val rig = Rig(rules = listOf("""{"interstitial":["links"],"rewarded":["links"],"texts":{"wait":"{reward} in {seconds} s","reward":"Three lives"},$cards}"""))
        rig.interstitial()
        rig.host.pages.single().apply {
            assertEquals("Three lives in 5 s", texts.wait)
            assertEquals("Can be closed in 5", texts.closeIn)
            tick(2_000)
            assertEquals("Can be closed in 3", texts.closeIn)
            assertTrue(texts.waitSaysSeconds)
            assertEquals(listOf("Lagu", "B"), this.cards.map { it.title }, "a title in neither language takes the first one")
            assertEquals(listOf("Watch", "Go"), this.cards.map { it.button })
            assertEquals(listOf("n", ""), this.cards.map { it.note })
        }
    }

    @Test
    fun cardsFillThePageAndNoneGetsLowerThanItCanBeRead() {
        for (kind in LayoutKind.entries) for (count in 1..5) for ((width, height) in listOf(380f to 759f, 328f to 480f, 883f to 260f, 640f to 1000f, 300f to 100f)) for (scale in listOf(1f, 1.6f)) {
            val arrangement = arrange(count, width, height, kind, 12f, scale)
            val what = "$kind, $count cards in $width x $height"
            assertEquals(count, arrangement.spots.size, what)
            for ((index, spot) in arrangement.spots.withIndex()) {
                assertTrue(spot.x >= 0 && spot.x + spot.width <= width + .01f, what)
                assertTrue(spot.y >= 0 && spot.y + spot.height <= maxOf(height, arrangement.height) + .01f, what)
                assertTrue(spot.height >= 96 * scale, what)
                assertTrue(arrange(count, width, height, kind, 12f, scale, notes = true).spots[index].height >= 114 * scale, "$what with small print")
                val next = arrangement.spots.getOrNull(index + 1) ?: continue
                assertTrue(next.y >= spot.y + spot.height + 11.99f || next.x >= spot.x + spot.width + 11.99f, "$what: cards need space between them")
            }
        }
    }
}
