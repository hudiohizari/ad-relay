package dev.hizari.adrelay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AdSlotTest {
    /** A slot on a fake clock, whose loads the test answers by hand. */
    private class Rig {
        val host = FakeHost()
        val loads = mutableListOf<Pair<(LoadedAd) -> Unit, (String) -> Unit>>()
        var arrived = 0
        val slot = AdSlot(host::now, host::after, { loaded, failed -> loads += loaded to failed }, {}, { arrived++ })

        /** Every answer is kept, so a second one is caught. */
        fun obtain(waitMs: Long = 10_000) = mutableListOf<String>().also { log -> slot.obtain(waitMs) { log += name(it) } }

        val ads = mutableListOf<FakeAd>()
        fun ad() = FakeAd().also { ads += it }

        fun name(answer: AdSlot.Answer) = when (answer) {
            is AdSlot.Answer.Ad -> "ad ${ads.indexOf(answer.ad)}"
            is AdSlot.Answer.No -> "no"
            AdSlot.Answer.Late -> "late"
        }
    }

    @Test
    fun anAdThatLoadsInTimeGoesToTheShowThatAskedForIt() {
        val rig = Rig()
        val answer = rig.obtain()
        rig.loads.single().first(rig.ad())
        rig.host.advance(10_000)
        assertEquals(listOf("ad 0"), answer)
        assertEquals(0, rig.arrived)
    }

    @Test
    fun aShowWhileTheLastLoadStillRunsWaitsForItInsteadOfAskingAgain() {
        val rig = Rig()
        assertEquals(listOf("late"), rig.obtain().also { rig.host.advance(10_000) })
        val second = rig.obtain()
        assertEquals(1, rig.loads.size)
        rig.loads.single().first(rig.ad())
        assertEquals(listOf("ad 0"), second)
    }

    @Test
    fun afterOneLongWaitForNothingTheNextIsShortUntilAnAdComes() {
        val rig = Rig()
        rig.obtain()
        rig.host.advance(10_000)
        val short = rig.obtain()
        rig.host.advance(3_000)
        assertEquals(listOf("late"), short)
        rig.loads.single().first(rig.ad())
        rig.obtain()
        val long = rig.obtain()
        rig.host.advance(9_999)
        assertTrue(long.isEmpty())
    }

    @Test
    fun anAdPutBackUnshownIsUsedNextAndKeepsItsAge() {
        val rig = Rig()
        rig.obtain()
        rig.loads.single().first(rig.ad())
        rig.slot.putBack()
        rig.host.advance(50 * 60_000)
        assertEquals(listOf("ad 0"), rig.obtain())
        rig.slot.putBack()
        assertTrue(rig.slot.hasKept())
        rig.host.advance(5 * 60_000)
        assertFalse(rig.slot.hasKept())
        rig.obtain()
        assertEquals(2, rig.loads.size)
        rig.slot.putBack()
    }

    @Test
    fun anAdThatHadItsShowIsLetGo() {
        val rig = Rig()
        rig.obtain()
        rig.loads.single().first(rig.ad())
        rig.slot.forget()
        rig.slot.putBack()
        assertFalse(rig.slot.hasKept())
    }

    @Test
    fun aFailedLoadHoldsBackTheNextOneForItsTime() {
        val rig = Rig()
        val first = rig.obtain()
        rig.loads.single().second("NO_FILL")
        assertEquals(listOf("no"), first)
        assertEquals(listOf("no"), rig.obtain())
        rig.slot.prepare()
        assertEquals(1, rig.loads.size)
        rig.host.advance(30_000)
        rig.obtain()
        assertEquals(2, rig.loads.size)
    }

    @Test
    fun aLoadThatFailsAfterItsWaitCallsNoOneTwice() {
        val rig = Rig()
        val answer = rig.obtain()
        rig.host.advance(10_000)
        rig.loads.single().second("NO_FILL")
        rig.loads.single().second("NO_FILL")
        assertEquals(listOf("late"), answer)
    }

    @Test
    fun anAbandonedWaitKeepsTheAdForLater() {
        val rig = Rig()
        rig.slot.abandon()
        val answer = rig.obtain()
        rig.slot.abandon()
        rig.loads.single().first(rig.ad())
        rig.host.advance(10_000)
        assertTrue(answer.isEmpty())
        assertEquals(1, rig.arrived)
        assertEquals(listOf("ad 0"), rig.obtain())
    }

    @Test
    fun aLoadThatNeverAnswersIsGivenUpAfter90SecondsAndItsAdIsStillUsed() {
        val rig = Rig()
        rig.obtain()
        rig.host.advance(89_999)
        rig.slot.prepare()
        assertEquals(1, rig.loads.size)
        rig.host.advance(1)
        val answer = rig.obtain()
        assertEquals(2, rig.loads.size)
        rig.loads[0].first(rig.ad())
        assertEquals(listOf("ad 0"), answer, "an ad in hand beats one that is still to come")
        rig.loads[1].first(rig.ad())
        assertEquals(listOf("ad 1"), rig.obtain())
    }

    @Test
    fun aLostLoadsAdDoesNotReplaceTheOneThatIsKept() {
        val rig = Rig()
        rig.obtain()
        rig.host.advance(90_000)
        rig.slot.prepare()
        rig.loads[1].first(rig.ad())
        rig.loads[0].first(rig.ad())
        assertEquals(listOf("ad 0"), rig.obtain())
    }

    @Test
    fun aSourceThatRepeatsItselfDoesNotMakeASecondAd() {
        val rig = Rig()
        rig.obtain()
        val ad = rig.ad()
        rig.loads.single().first(ad)
        rig.loads.single().first(ad)
        rig.loads.single().second("after all")
        rig.slot.forget()
        rig.loads.single().first(ad)
        assertNull(rig.slot.take())
        rig.obtain()
        assertEquals(2, rig.loads.size, "and its late failure holds nothing back")
    }

    @Test
    fun aSourceThatAnswersAtOnceStillReachesTheShow() {
        val host = FakeHost()
        val ad = FakeAd()
        val slot = AdSlot(host::now, host::after, { loaded, _ -> loaded(ad) }, {})
        var got: LoadedAd? = null
        slot.obtain(1_000) { got = (it as AdSlot.Answer.Ad).ad }
        assertSame(ad, got)
    }

    @Test
    fun aLoadThatThrowsIsAFailedLoad() {
        val host = FakeHost()
        val slot = AdSlot(host::now, host::after, { _, _ -> error("broken") }, {})
        var answer: AdSlot.Answer? = null
        slot.obtain(1_000) { answer = it }
        assertTrue(answer is AdSlot.Answer.No)
    }

    @Test
    fun aShowThatWaitsGoesOnWithANewLoadWhenTheOldOneIsDropped() {
        val rig = Rig()
        val answer = rig.obtain()
        rig.slot.drop()
        rig.slot.goOn()
        assertEquals(2, rig.loads.size)
        rig.loads[0].first(rig.ad())
        assertTrue(answer.isEmpty())
        rig.loads[1].first(rig.ad())
        assertEquals(listOf("ad 1"), answer)
        rig.slot.drop()
        rig.slot.goOn()
        assertEquals(2, rig.loads.size, "no one waits")
    }

    @Test
    fun droppedAdsDoNotComeBack() {
        val rig = Rig()
        rig.slot.prepare()
        rig.slot.drop()
        rig.loads[0].first(rig.ad())
        assertFalse(rig.slot.hasKept())
        rig.slot.prepare()
        rig.loads[1].first(rig.ad())
        assertTrue(rig.slot.hasKept())
        rig.slot.drop()
        assertFalse(rig.slot.hasKept())
    }
}
