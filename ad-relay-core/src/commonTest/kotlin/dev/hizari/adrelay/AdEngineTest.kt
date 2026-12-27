package dev.hizari.adrelay

import androidx.compose.runtime.derivedStateOf
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred

class AdEngineTest {
    private val admob = FakeSource("admob")
    private val yandex = FakeSource("yandex")
    private val both = """{"interstitial":["admob","yandex","links"],"rewarded":["admob","yandex","links"],$GAMES}"""
    private val networksOnly = """{"interstitial":["admob","yandex"],"rewarded":["admob","yandex"]}"""

    @Test
    fun anAdThatComesInTimeShowsAndTheGameGoesOnWhenItCloses() {
        val rig = Rig(admob)
        val show = rig.interstitial()
        assertEquals(AdType.Interstitial, rig.ads.loading)
        val ad = admob.fill()
        assertEquals(AdType.Interstitial, rig.ads.loading, "the spinner stays until the ad is on screen")
        ad.events!!.showed()
        assertNull(rig.ads.loading)
        assertTrue(rig.ads.showing)
        ad.events!!.impression()
        ad.events!!.clicked()
        ad.events!!.paid(.01, "USD")
        assertTrue(show.log.isEmpty())
        ad.events!!.dismissed()
        assertFalse(rig.ads.showing)
        assertEquals(listOf("Shown", "next"), show.log)
        assertEquals(listOf("ad_shown", "ad_impression_cb", "ad_click_cb", "ad_paid", "ad_closed"), rig.events.map { it.first })
        assertEquals(mapOf("source" to "admob", "type" to "interstitial", "place" to "round_end", "value" to .01, "currency" to "USD"), rig.events[3].second)
        rig.host.advance(60_000)
        assertEquals(listOf("Shown", "next"), show.log)
        assertEquals(0, rig.count("ad_show_failed"), "the watchdog was let go")
    }

    @Test
    fun aRewardComesWhenItIsEarnedOrAsTheAdClosesAsTheGameChose() {
        val rig = Rig(admob)
        val earned = rig.rewarded()
        admob.fill().events!!.apply {
            showed()
            rewarded()
            assertEquals(listOf("reward"), earned.log)
            rewarded()
            dismissed()
        }
        assertEquals(listOf("reward", "Shown"), earned.log)

        val closed = rig.rewarded(RewardWhen.Closed)
        admob.fill().events!!.apply {
            showed()
            rewarded()
            assertTrue(closed.log.isEmpty())
            dismissed()
        }
        assertEquals(listOf("reward", "Shown"), closed.log)
        assertEquals(2, rig.count("ad_reward_cb"))
    }

    @Test
    fun aRewardedAdClosedEarlyGivesNothing() {
        val rig = Rig(admob)
        val show = rig.rewarded()
        admob.fill().events!!.apply { showed(); dismissed() }
        assertEquals(listOf("Shown"), show.log)
        assertEquals(1, rig.count("ad_closed_early"))
        assertEquals(0, rig.count("ad_closed"))
    }

    @Test
    fun theNextSourceIsAskedWhenOneHasNoAdAndTheCardsComeLast() {
        val rig = Rig(admob, yandex, rules = listOf(both))
        val show = rig.interstitial()
        admob.fail()
        assertEquals(1, yandex.loads.size)
        yandex.fail("NETWORK_ERROR")
        assertEquals(listOf("a", "b"), rig.host.pages.single().cards.map { it.id })
        assertEquals(listOf("admob: NO_FILL", "yandex: NETWORK_ERROR"), rig.reasons())
        assertTrue(rig.ads.showing)
        rig.host.pages.single().apply { tick(5_000); close() }
        assertEquals(listOf("Shown", "next"), show.log)
    }

    @Test
    fun withNothingToShowTheGameGoesOnAndARewardSaysSo() {
        val rig = Rig(admob, rules = listOf("{}"))
        val round = rig.interstitial()
        admob.fail()
        assertEquals(listOf("None", "next"), round.log)
        rig.host.advance(30_000)
        val reward = rig.rewarded()
        admob.fail()
        assertEquals(listOf("None", "no ad"), reward.log)
        assertNull(rig.ads.loading)
    }

    @Test
    fun theWaitIsSharedBetweenTheNetworksAndAQuickNoPassesItsTimeOn() {
        val slow = Rig(admob, yandex, rules = listOf(networksOnly))
        val show = slow.interstitial()
        slow.host.advance(7_499)
        assertEquals(0, yandex.loads.size)
        slow.host.advance(1)
        assertEquals(1, yandex.loads.size, "half of the 15 seconds each")
        slow.host.advance(7_499)
        assertTrue(show.log.isEmpty())
        slow.host.advance(1)
        assertEquals(listOf("Late", "next"), show.log)

        val quick = Rig(admob, yandex, rules = listOf(networksOnly))
        val second = quick.interstitial()
        quick.host.advance(1_000)
        admob.fail()
        quick.host.advance(13_999)
        assertTrue(second.log.isEmpty())
        quick.host.advance(1)
        assertEquals(listOf("Late", "next"), second.log)
    }

    @Test
    fun anAdOfAnEarlierSourceThatComesWhileALaterOneIsAskedShowsAtOnce() {
        val rig = Rig(admob, yandex, rules = listOf(networksOnly))
        val show = rig.interstitial()
        rig.host.advance(8_000)
        val ad = admob.fill()
        ad.events!!.showed()
        val spare = yandex.fill()
        assertNull(spare.events, "the other one is kept")
        ad.events!!.dismissed()
        assertEquals(listOf("Shown", "next"), show.log)
        rig.interstitial()
        assertTrue(spare.events != null, "and shows next time")
        assertEquals(1, admob.loads.size)
    }

    @Test
    fun aLateAdIsKeptAndUsedFirstEvenFromASourceFurtherDown() {
        val rig = Rig(admob, yandex, rules = listOf(networksOnly))
        val first = rig.interstitial()
        admob.fail()
        rig.host.advance(15_000)
        assertEquals(listOf("Late", "next"), first.log)
        val late = yandex.fill()
        rig.host.advance(54 * 60_000)
        rig.interstitial()
        late.events!!.showed()
        assertEquals(1, admob.loads.size, "no new request while a kept ad is there")
    }

    @Test
    fun aKeptAdIsDroppedAfter55Minutes() {
        val rig = Rig(admob, rules = listOf(networksOnly))
        rig.interstitial()
        rig.host.advance(15_000)
        val late = admob.fill()
        rig.host.advance(55 * 60_000)
        rig.interstitial()
        assertNull(late.events)
        assertEquals(2, admob.loads.size)
    }

    @Test
    fun offlineNothingIsAskedForAndTheGameGoesOnAtOnce() {
        val rig = Rig(admob)
        rig.host.connect(false)
        assertEquals(listOf("None", "next"), rig.interstitial().log)
        assertTrue(admob.loads.isEmpty())
        assertTrue(rig.host.pages.isEmpty(), "no cards either")
        assertFalse(rig.ads.canOfferRewarded("revive"))
    }

    @Test
    fun losingTheConnectionStopsTheWholeChainAndKeepsTheAdThatStillComes() {
        val rig = Rig(admob, yandex, rules = listOf(both))
        val show = rig.interstitial()
        rig.host.connect(false)
        assertEquals(listOf("None", "next"), show.log)
        assertTrue(yandex.loads.isEmpty())
        assertTrue(rig.host.pages.isEmpty())
        val ad = admob.fill()
        rig.host.connect(true)
        rig.interstitial()
        assertTrue(ad.events != null)
    }

    @Test
    fun aFailureThatTheConnectionCausedDoesNotHoldBackTheNextShow() {
        val rig = Rig(admob, rules = listOf(networksOnly))
        rig.interstitial()
        rig.host.connect(false)
        rig.host.connect(true)
        admob.fail()
        rig.interstitial()
        assertEquals(2, admob.loads.size)
        admob.fail()
        rig.interstitial()
        assertEquals(2, admob.loads.size, "a real no-fill does, for 30 seconds")
        rig.host.advance(30_000)
        rig.interstitial()
        assertEquals(3, admob.loads.size)
    }

    @Test
    fun aPlayerWhoLeavesWhileAnAdLoadsIsNotFollowedByTheGame() {
        val rig = Rig(admob)
        val round = rig.interstitial()
        rig.host.leave()
        assertEquals(listOf("Left"), round.log)
        assertNull(rig.ads.loading)
        val ad = admob.fill()
        rig.host.comeBack()
        rig.interstitial()
        ad.events!!.apply { showed(); dismissed() }

        val reward = rig.rewarded()
        rig.host.leave()
        assertEquals(listOf("Left"), reward.log, "not told that there was no ad")
    }

    @Test
    fun cancelEndsAWaitButNotAnOpenAd() {
        val rig = Rig(admob)
        rig.ads.cancel()
        val waiting = rig.interstitial()
        rig.ads.cancel()
        assertEquals(listOf("Left"), waiting.log)

        val open = rig.interstitial()
        val ad = admob.fill()
        rig.ads.cancel()
        ad.events!!.showed()
        rig.ads.cancel()
        assertTrue(open.log.isEmpty())
        ad.events!!.dismissed()
        assertEquals(listOf("Shown", "next"), open.log)
    }

    @Test
    fun aSecondShowIsTurnedAwayWhileOneRuns() {
        val rig = Rig(admob)
        rig.interstitial()
        assertEquals(listOf("None", "no ad"), rig.rewarded().log)
        assertEquals("busy", rig.events.single().second["reason"])
        assertEquals(1, admob.loads.size)
    }

    @Test
    fun aShowFromAScreenThatIsNotInFrontIsTurnedAwayAndAnAdThatComesThenGoesBack() {
        val rig = Rig(admob)
        val show = rig.interstitial()
        rig.host.screen = null
        val ad = admob.fill()
        assertEquals(listOf("None", "next"), show.log)
        assertEquals(listOf("None", "next"), rig.interstitial().log)
        rig.host.comeBack()
        rig.interstitial()
        assertTrue(ad.events != null)
        assertEquals(1, admob.loads.size)
    }

    @Test
    fun anAdThatCannotOpenIsFollowedByTheNextSource() {
        val rig = Rig(admob, yandex, rules = listOf(both))
        val show = rig.interstitial()
        admob.fill(FakeAd { it.failed("limit reached") })
        assertEquals(1, yandex.loads.size)
        assertEquals("limit reached", rig.events.single { it.first == "ad_show_failed" }.second["reason"])
        yandex.fill().events!!.apply { showed(); dismissed() }
        assertEquals(listOf("Shown", "next"), show.log)
    }

    @Test
    fun aKeptAdThatCannotOpenIsFollowedByTheOtherSources() {
        val rig = Rig(admob, yandex, rules = listOf(both))
        rig.interstitial()
        rig.ads.cancel()
        admob.fill(FakeAd { it.failed("expired") })
        rig.interstitial()
        assertEquals(1, yandex.loads.size)
        assertEquals(1, admob.loads.size)
    }

    @Test
    fun anAdThatBreaksWhileItIsUpStillCountsAsShownAndNothingFollows() {
        val rig = Rig(admob, yandex, rules = listOf(both))
        val show = rig.interstitial()
        admob.fill().events!!.apply { showed(); failed("crashed"); dismissed() }
        assertEquals(listOf("Shown", "next"), show.log)
        assertTrue(yandex.loads.isEmpty() && rig.host.pages.isEmpty())
    }

    @Test
    fun anAdThatNeverReportsBackEndsTheShowAfterFiveSecondsAndNothingElseIsTried() {
        val rig = Rig(admob, yandex, rules = listOf(both))
        val show = rig.rewarded()
        val ad = admob.fill()
        rig.host.advance(5_000)
        assertEquals(listOf("None", "no ad"), show.log)
        assertTrue(yandex.loads.isEmpty() && rig.host.pages.isEmpty())

        rig.interstitial()
        ad.events!!.showed()
        assertEquals(1, rig.events.single { it.first == "ad_shown" }.second["late"])
        assertEquals(AdType.Interstitial, rig.ads.loading, "a late ad does not take down the next show's spinner")
        ad.events!!.rewarded()
        ad.events!!.dismissed()
        ad.events!!.failed("after all")
        assertEquals(listOf("None", "no ad", "reward"), show.log, "a reward earned late is given at once")
    }

    @Test
    fun aCloseThatIsNeverReportedEndsTheShowASecondAfterTheGameIsBack() {
        val rig = Rig(admob)
        val show = rig.rewarded(RewardWhen.Closed)
        val ad = admob.fill()
        rig.host.comeBack()
        rig.host.advance(1_000)
        assertTrue(show.log.isEmpty(), "not on screen yet: the watchdog guards it")
        ad.events!!.showed()
        ad.events!!.rewarded()
        rig.host.comeBack()
        rig.host.advance(999)
        assertTrue(show.log.isEmpty())
        rig.host.advance(1)
        assertEquals(listOf("reward", "Shown"), show.log)
        ad.events!!.dismissed()
        assertEquals(1, rig.count("ad_closed"))
        rig.interstitial()
        assertEquals(2, admob.loads.size, "later shows are not blocked")
    }

    @Test
    fun thePhoneIsToldWhichScreenAnAdLiesOver() {
        val rig = Rig(admob)
        rig.interstitial()
        val ad = admob.fill()
        assertTrue(rig.host.covered.isEmpty())
        ad.events!!.showed()
        ad.events!!.showed()
        val (screen, still) = rig.host.covered.single()
        assertTrue(screen === rig.host.game && still())
        ad.events!!.dismissed()
        assertFalse(still())
    }

    @Test
    fun aGameThatIsMadeAnewUnderAnAdDoesNotEndIt() {
        val rig = Rig(admob)
        val show = rig.interstitial()
        val ad = admob.fill()
        ad.events!!.showed()
        rig.host.comeBack()
        rig.host.screen = null
        rig.host.advance(5_000)
        assertTrue(show.log.isEmpty() && rig.ads.showing)
        ad.events!!.dismissed()
        assertEquals(listOf("Shown", "next"), show.log)
    }

    @Test
    fun aPlayerWhoLeavesWhileAnAdOpensIsNotFollowedEither() {
        val rig = Rig(admob, yandex, rules = listOf(both))
        for (end in listOf<(FakeAd) -> Unit>({ it.events!!.failed("APP_NOT_FOREGROUND") }, { rig.host.advance(5_000) })) {
            val show = rig.interstitial()
            val ad = admob.fill()
            rig.host.leave()
            assertTrue(show.log.isEmpty())
            end(ad)
            assertEquals(listOf("Left"), show.log)
            rig.host.comeBack()
        }
        assertTrue(yandex.loads.isEmpty() && rig.host.pages.isEmpty())

        val back = rig.interstitial()
        val ad = admob.fill()
        rig.host.leave()
        rig.host.comeBack()
        ad.events!!.failed("expired")
        assertTrue(back.log.isEmpty() && yandex.loads.size == 1, "one who came back is still waiting")
    }

    @Test
    fun noSourceStartsBeforeTheRulesAreThereAndAShowWaitsForThem() {
        val answer = CompletableDeferred<List<String>>()
        val rig = Rig(admob, yandex, ask = { answer.await() })
        val show = rig.interstitial()
        assertTrue(admob.starts.isEmpty() && admob.loads.isEmpty())
        assertEquals(AdType.Interstitial, rig.ads.loading)
        rig.host.advance(3_000)
        answer.complete(listOf("{}", """{"interstitial":["yandex"]}"""))
        assertTrue(admob.loads.isEmpty())
        assertEquals(1, yandex.loads.size)
        rig.host.advance(11_999)
        assertTrue(show.log.isEmpty())
        rig.host.advance(1)
        assertEquals(listOf("Late", "next"), show.log, "the wait for the rules counts")
    }

    @Test
    fun withoutAnAnswerTheDefaultsCountAndALateAnswerCountsFromTheNextShow() {
        val answer = CompletableDeferred<List<String>>()
        val rig = Rig(admob, yandex, defaults = """{"interstitial":["admob"]}""", ask = { answer.await() })
        rig.host.advance(10_000)
        val show = rig.interstitial()
        assertEquals(1, admob.loads.size)
        answer.complete(listOf("""{"interstitial":["yandex"]}"""))
        admob.fail()
        assertEquals(listOf("None", "next"), show.log, "a show keeps the rules it began with")
        rig.interstitial()
        assertEquals(1, yandex.loads.size)
    }

    @Test
    fun rulesThatCannotBeFetchedAreTheSameAsNoAnswer() {
        val rig = Rig(admob, defaults = """{"interstitial":["admob"]}""", ask = { error("no network") })
        rig.interstitial()
        assertEquals(1, admob.loads.size)
    }

    @Test
    fun aTimeoutOfTheGamesOwnIsNoAnswerEither() {
        val rig = Rig(admob, ask = { throw CancellationException("timed out") })
        rig.interstitial()
        assertEquals(1, admob.loads.size)
    }

    @Test
    fun rulesThatComeLateStartWhatTheyName() {
        val answer = CompletableDeferred<List<String>>()
        val rig = Rig(admob, yandex, ask = { answer.await() })
        rig.host.advance(10_000)
        assertTrue(yandex.starts.isEmpty())
        answer.complete(listOf("""{"rewarded":["yandex","links"],$GAMES}""".replace("}]}", ""","image":"https://example.com/b.webp"}]}""")))
        assertEquals(1, yandex.starts.size)
        assertEquals(setOf("https://example.com/b.webp"), rig.host.pictures.toSet())
    }

    @Test
    fun aRewardButtonAppearsWhenASourceStartsAsTheGameComesToTheFront() {
        val source = object : FakeSource("yandex", allowed = false) {
            override fun start(screen: Screen, audience: Audience) {
                allowed = true
            }
        }
        val rig = Rig(source, rules = listOf("""{"rewarded":["yandex"]}"""), host = FakeHost().apply { screen = null })
        val offered = derivedStateOf { rig.ads.canOfferRewarded("revive") }
        assertFalse(offered.value)
        rig.host.comeBack()
        assertTrue(offered.value)
    }

    @Test
    fun aShowDuringARulesWaitThatOutlastsItEndsLate() {
        val rig = Rig(admob, defaults = """{"times":{"interstitialWait":4}}""", ask = { CompletableDeferred<List<String>>().await() })
        val show = rig.interstitial()
        rig.host.advance(4_000)
        assertEquals(listOf("Late", "next"), show.log)
        val left = rig.interstitial()
        rig.host.leave()
        assertEquals(listOf("Left"), left.log)
        rig.host.comeBack()
        rig.host.advance(10_000)
        assertTrue(admob.loads.isEmpty())
    }

    @Test
    fun onlySourcesThatTheRulesNameAreStartedAndOnlyOnce() {
        val rig = Rig(admob, yandex, rules = listOf("{$GAMES}"))
        rig.interstitial()
        rig.host.comeBack()
        assertEquals(1, admob.starts.size)
        assertTrue(yandex.starts.isEmpty())
        rig.ads.rules(listOf("""{"off":["admob"],"places":{"shop":{"rewarded":["yandex"]}}}"""))
        assertEquals(1, yandex.starts.size, "a single place is enough")
    }

    @Test
    fun aSourceStartsOnlyWithTheGameInFrontAndOnline() {
        val host = FakeHost().apply { screen = null }
        val rig = Rig(admob, host = host)
        assertTrue(admob.starts.isEmpty())
        host.online = false
        host.comeBack()
        assertTrue(admob.starts.isEmpty())
        host.connect(true)
        assertEquals(1, admob.starts.size)
        rig.ads.configure { audience = Audience(maxRating = Rating.PG) }
        assertEquals(listOf(null, Rating.PG), admob.starts.map { it.maxRating })
    }

    @Test
    fun aSourceThatMayNotRunYetIsSkippedAndStartedAgainAtTheNextShow() {
        admob.allowed = false
        val rig = Rig(admob)
        rig.interstitial()
        assertEquals(listOf("admob: no_consent"), rig.reasons())
        assertEquals(1, rig.host.pages.size, "the cards do not wait for consent")
        assertEquals(2, admob.starts.size)
    }

    @Test
    fun aNewAudienceStartsTheSourcesAgainAndDropsTheAdsOfTheOldOne() {
        val rig = Rig(admob, rules = listOf(networksOnly))
        rig.interstitial()
        rig.ads.cancel()
        val old = admob.fill()
        rig.ads.configure { audience = Audience() }
        assertEquals(1, admob.starts.size, "the same values are no change")
        rig.ads.configure { audience = Audience(Age.Teen) }
        assertEquals(2, admob.starts.size)
        rig.interstitial()
        assertNull(old.events)
        assertEquals(2, admob.loads.size)
        admob.loads.first().loaded(FakeAd { error("an ad asked for the old audience") })
        admob.fill().events!!.showed()
    }

    @Test
    fun consentKeepsOtherNetworksOutUnlessTheyReadItThemselves() {
        val form = FakeForm().apply { needed = true }
        val reader = object : FakeSource("reader"), ReadsConsent {}
        val rig = Rig(form, yandex, reader, rules = listOf("""{"interstitial":["admob","yandex","reader"]}"""))
        rig.interstitial()
        form.fail()
        assertTrue(yandex.starts.isEmpty() && yandex.loads.isEmpty())
        assertEquals(1, reader.loads.size)
        assertEquals(listOf("admob: NO_FILL", "yandex: consent_needed"), rig.reasons())
    }

    @Test
    fun theSourceWithTheFormStartsFirstWhateverTheOrder() {
        val form = object : FakeForm() {
            override fun start(screen: Screen, audience: Audience) {
                needed = true
            }
        }
        Rig(yandex, form, rules = listOf(networksOnly))
        assertTrue(yandex.starts.isEmpty())
    }

    @Test
    fun whoWaitedForTheAnswerStartsWithIt() {
        val form = FakeForm().apply { needed = true }
        val rig = Rig(form, yandex, rules = listOf(networksOnly))
        assertTrue(yandex.starts.isEmpty())
        form.allowed = false
        form.needed = false
        form.changed()
        assertEquals(1, yandex.starts.size)
        assertEquals(1, form.starts.size, "a form that failed is not asked for again at once")
        rig.host.comeBack()
        assertEquals(2, form.starts.size)
    }

    @Test
    fun noSourceStartsOverAnOpenAd() {
        val answer = CompletableDeferred<List<String>>()
        val rig = Rig(admob, yandex, defaults = both, ask = { answer.await() })
        rig.host.advance(10_000)
        rig.interstitial()
        val ad = admob.fill()
        ad.events!!.showed()
        rig.ads.configure { audience = Audience(maxRating = Rating.PG) }
        rig.host.comeBack(testScreen())
        assertEquals(1, admob.starts.size)
        ad.events!!.dismissed()
        assertEquals(listOf(null, Rating.PG), admob.starts.map { it.maxRating })
    }

    @Test
    fun aNewAudienceDoesNotCostAWaitingShowItsAd() {
        val rig = Rig(admob)
        val show = rig.interstitial()
        rig.ads.configure { audience = Audience(maxRating = Rating.G) }
        assertEquals(2, admob.loads.size)
        admob.fill().events!!.apply { showed(); dismissed() }
        assertEquals(listOf("Shown", "next"), show.log)
    }

    @Test
    fun theAnswerToTheFormReachesTheGame() {
        val form = FakeForm()
        val rig = Rig(form)
        assertFalse(rig.ads.privacyOptions)
        form.privacyOptions = true
        form.changed()
        assertTrue(rig.ads.privacyOptions)
        assertEquals(1, rig.consents)
        rig.ads.showPrivacyOptions()
        form.closed!!()
        assertEquals(2, rig.consents)
        Rig(admob).ads.showPrivacyOptions()
    }

    @Test
    fun aChildGetsOnlySourcesAndCardsMeantForOne() {
        val adults = FakeSource("yandex", forChildren = false)
        val rules = """{"interstitial":["yandex","links"],"times":{"closeAfter":15},"look":{"layout":{"perPage":5}},"cards":{
            "shop":[{"id":"s","title":"S","url":"https://shopee.co.id/x"}],
            "games":[{"id":"a","title":"A","url":"https://play.google.com/store/apps/details?id=a"},{"id":"b","title":"B","url":"https://play.google.com/store/apps/details?id=b"}]}}"""
        val rig = Rig(adults, rules = listOf(rules))
        rig.ads.configure { audience = Audience(Age.Child, Rating.MA) }
        rig.interstitial()
        assertTrue(adults.loads.isEmpty())
        val page = rig.host.pages.single()
        assertEquals(listOf("a"), page.cards.map { it.id })
        page.tick(5_000)
        assertTrue(page.canClose)
        assertEquals(Rating.G, page.plan.audience.maxRating)
    }

    @Test
    fun aPlaceWithItsOwnAdIdNeverUsesAnAdOfAnother() {
        val source = FakeSource("admob", units = mapOf("song_end" to "own"))
        val rig = Rig(source, rules = listOf(networksOnly))
        rig.interstitial()
        rig.ads.cancel()
        val general = source.fill()
        rig.interstitial("song_end")
        assertNull(general.events)
        assertEquals(2, source.loads.size)
        rig.ads.cancel()
        rig.interstitial("elsewhere")
        assertTrue(general.events != null)
    }

    @Test
    fun aRewardIsOfferedOnlyWhenSomethingMayHaveOne() {
        assertTrue(Rig(admob).ads.canOfferRewarded("revive"))
        val links = """{"rewarded":["links"],$GAMES}"""
        assertTrue(Rig(admob, rules = listOf(links)).ads.canOfferRewarded("revive"))
        assertFalse(Rig(admob, rules = listOf("""{"rewarded":["links"]}""")).ads.canOfferRewarded("revive"), "no card")
        assertFalse(Rig(admob, rules = listOf("""{"off":["admob"]}""")).ads.canOfferRewarded("revive"))
        assertFalse(Rig(FakeSource("admob", allowed = false), rules = listOf("{}")).ads.canOfferRewarded("revive"))
    }

    @Test
    fun preparingLoadsTheFirstSourceOnce() {
        val rig = Rig(admob, yandex, rules = listOf(networksOnly))
        rig.ads.prepareInterstitial("round_end")
        rig.ads.prepareInterstitial("round_end")
        assertEquals(1, admob.loads.size)
        assertNull(rig.ads.loading)
        val ad = admob.fill()
        rig.ads.prepareInterstitial("round_end")
        assertEquals(1, admob.loads.size)
        assertTrue(yandex.loads.isEmpty())
        rig.interstitial()
        assertTrue(ad.events != null)
        rig.ads.prepareInterstitial("round_end")
        assertEquals(1, admob.loads.size, "not under an open ad")
    }

    @Test
    fun preparingAsksOnlyWhatTheShowWouldAsk() {
        val cardsFirst = Rig(admob, rules = listOf("""{"interstitial":["links","admob"],$GAMES}"""))
        cardsFirst.ads.prepareInterstitial("round_end")
        assertTrue(admob.loads.isEmpty())
        val noCards = Rig(admob, rules = listOf("""{"interstitial":["links","admob"]}"""))
        noCards.ads.prepareInterstitial("round_end")
        assertEquals(1, admob.loads.size)

        val behind = Rig(yandex, rules = listOf("""{"interstitial":["yandex"]}"""), host = FakeHost().apply { screen = null })
        behind.ads.prepareInterstitial("round_end")
        assertTrue(yandex.loads.isEmpty(), "not before its start")
        behind.host.comeBack()
        behind.ads.prepareInterstitial("round_end")
        assertEquals(1, yandex.loads.size)
    }

    @Test
    fun aSourceIsToldThePlaceThatAsks() {
        val rig = Rig(admob)
        for (place in listOf("round_end", "song_end")) {
            rig.interstitial(place)
            admob.fill().events!!.apply { showed(); dismissed() }
        }
        assertEquals(listOf("round_end", "song_end"), admob.loads.map { it.place })
    }

    @Test
    fun aSourceThatThrowsDoesNotTakeTheGameDown() {
        val broken = object : FakeSource("admob") {
            override fun start(screen: Screen, audience: Audience) = error("start")
            override fun load(type: AdType, place: String, loaded: (LoadedAd) -> Unit, failed: (reason: String) -> Unit) = error("load")
        }
        val rig = Rig(broken, yandex, rules = listOf(both))
        val show = rig.interstitial()
        yandex.fill(FakeAd { error("show") })
        assertEquals(1, rig.host.pages.size)
        assertTrue(show.log.isEmpty())
    }

    @Test
    fun aPictureIsLoadedBeforeItsPageOpens() {
        val card = """{"cards":{"games":[{"title":"A","url":"https://play.google.com/store/apps/details?id=a","image":"https://example.com/a.webp"}]}}"""
        assertEquals(setOf("https://example.com/a.webp"), Rig(admob, rules = listOf(card)).host.pictures.toSet())
        assertTrue(Rig(admob, rules = listOf(card, """{"interstitial":["admob"],"rewarded":["admob"]}""")).host.pictures.isEmpty(), "no source asks for cards")
    }

    @Test
    fun mistakesInTheRulesAreNamedOnceAndSentOncePerStart() {
        val rig = Rig(admob, rules = listOf("""{"interstitial":["yandx","admob"],"looks":5}"""))
        assertEquals(listOf("text 1: interstitial[0]: no source called yandx", "text 1: looks: expected { }"), rig.host.warnings)
        assertEquals(1, rig.count("ad_rules_problem"))
        rig.ads.rules(listOf("""{"interstitial":["yandx","admob"]}"""))
        assertEquals(2, rig.host.warnings.size)
    }

    @Test
    fun theStandInLetsTheGameGoOn() {
        val log = mutableListOf<String>()
        NoAds.showInterstitial("x", { log += it.name }) { log += "next" }
        NoAds.showRewarded("x", { log += "reward" }, { log += "no ad" }) { log += it.name }
        assertEquals(listOf("None", "next", "None", "no ad"), log)
        assertFalse(NoAds.canOfferRewarded("x"))
        assertSame(null, NoAds.loading)
    }
}
