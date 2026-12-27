package dev.hizari.adrelay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Duration
import kotlinx.coroutines.launch

/** Decides which source fills a show, one show at a time. The phone comes in through [Host], so every path can be tested. */
internal class AdEngine(
    private val host: Host,
    private val sources: List<AdSource>,
    defaults: String,
    private val track: (event: String, details: Map<String, Any>) -> Unit,
    private val onConsent: () -> Unit,
) : Ads, HostEvents {
    private val byName = sources.associateBy { it.name }
    private val names = KNOWN_SOURCES + byName.keys
    private val inGame = byName.keys + LINKS
    private val form = sources.filterIsInstance<ConsentForm>().firstOrNull()
    private val deck = CardDeck(host.phone, host.store, host::today)

    private val shipped = readRules(defaults, names)
    private var merge = Merge(shipped, emptyList(), inGame)
    private var ready = false
    private var settle: AdSettings.() -> Unit = {}

    private data class SlotKey(val source: String, val type: AdType, val unit: String)

    private val slots = mutableMapOf<SlotKey, AdSlot>()

    /** The place that asks a slot now; places without an ad id of their own share one. */
    private val askedFor = mutableMapOf<SlotKey, String>()
    private val started = mutableMapOf<String, Audience>()
    private var current: Attempt? = null
    private var reported = emptySet<String>()
    private var firstReport = true

    override var loading by mutableStateOf<AdType?>(null)
        private set
    override var showing by mutableStateOf(false)
        private set
    override var privacyOptions by mutableStateOf(form?.privacyOptions ?: false)
        private set

    /** Read by [canOfferRewarded], so that a screen draws itself again when the answer may have changed. */
    private var changes by mutableIntStateOf(0)

    fun start(rulesWait: Duration, rules: suspend () -> List<String>) = host.onMain {
        host.listen(this)
        form?.onAnswer { host.onMain(::answered) }
        warn("defaults", shipped)
        val timer = host.after(rulesWait.inWholeMilliseconds) { begin() }
        host.scope.launch {
            try {
                take(rules())
                // A timeout of the game's own is a CancellationException, and no more than an answer that did not come.
            } catch (e: Exception) {
                host.log("the rules did not come: ${e.message}")
            }
            timer.cancel()
            if (ready) renew() else begin()
        }
    }

    private fun begin() {
        if (ready) return
        ready = true
        changes++
        renew()
        current?.begin()
    }

    /** The rules are new, or can only now be followed. */
    private fun renew() {
        startSources()
        prefetch()
    }

    private fun answered() {
        privacyOptions = form?.privacyOptions ?: false
        changes++
        // Those that waited for the answer. The one with the form is not asked again here, or a form that fails would be asked for without end.
        startSources(sources.filter { it !== form })
        onConsent()
    }

    private fun take(texts: List<String>) {
        val read = texts.map { readRules(it, names) }
        merge = Merge(shipped, read, inGame)
        read.forEachIndexed { index, text -> warn("text ${index + 1}", text) }
        changes++
    }

    private fun warn(from: String, text: RuleText) = warn(text.problems.map { "$from: $it" })

    /** Each problem is named once, and only the first of a start goes to [track]. */
    private fun warn(problems: List<String>) {
        val new = problems - reported
        if (new.isEmpty()) return
        reported = reported + new
        host.warn(new)
        if (firstReport) track("ad_rules_problem", mapOf("problem" to new.first()))
        firstReport = false
    }

    private fun plan(type: AdType, place: String) = merge.plan(type, place, AdSettings().apply(settle), host.language)

    private fun keptOut(source: AdSource, audience: Audience): String? = when {
        audience.age == Age.Child && !source.forChildren -> "not_for_children"
        source !== form && form?.needed == true && source !is ReadsConsent -> "consent_needed"
        else -> null
    }

    private fun blocked(source: AdSource, audience: Audience): String? = keptOut(source, audience) ?: when {
        source.name !in started -> "not_started"
        !source.allowed -> "no_consent"
        else -> null
    }

    /** Starts the sources that the rules name, once the game is in front, and again for a new audience or while they may not run yet. */
    private fun startSources(which: List<AdSource> = sources) {
        val screen = host.screen ?: return
        // Not from the screen of an ad: a consent form would open over it.
        if (!ready || !host.online || current?.open == true) return
        val audience = plan(AdType.Interstitial, "").audience
        // The one with the consent form first, for only then can it say whether the others may start.
        for (source in which.sortedBy { it !== form }) {
            if (source.name !in merge.named || keptOut(source, audience) != null) continue
            val before = started[source.name]
            if (before == audience && source.allowed) continue
            val old = if (before == null || before == audience) emptyList() else slots.filterKeys { it.source == source.name }.values
            old.forEach { it.drop() }
            started[source.name] = audience
            guarded("${source.name} did not start") { source.start(screen, audience) }
            old.forEach { it.goOn() }
            changes++
        }
    }

    /** A source written by someone else must not take the game down. */
    private inline fun guarded(what: String, run: () -> Unit): String? = try {
        run()
        null
    } catch (e: Exception) {
        "$what: ${e.message}".also(host::log)
    }

    private fun slot(source: AdSource, type: AdType, place: String, times: Times): AdSlot {
        val key = SlotKey(source.name, type, (source as? AdUnits)?.unit(type, place).orEmpty())
        askedFor[key] = place
        return slots.getOrPut(key) {
            AdSlot(
                host::now,
                host::after,
                load = { loaded, failed -> source.load(type, askedFor.getValue(key), { host.onMain { loaded(it) } }, { host.onMain { failed(it) } }) },
                log = { host.log("${source.name} ${type.key}: $it") },
                arrived = { current?.arrived() },
            )
        }.also {
            it.keepForMs = times.keepFor.inWholeMilliseconds
            it.retryAfterMs = times.retryAfter.inWholeMilliseconds
        }
    }

    private fun cards(plan: Plan) = deck.next(plan.groups, plan.type, plan.place, plan.perPage, plan.forChild, merge.cards)

    /** The pictures of the next page load ahead, so that it opens complete. */
    private fun prefetch() {
        for (type in AdType.entries) {
            val plan = plan(type, "")
            if (!ready || LINKS !in plan.order || !host.online) continue
            val load = plan.settings.loadPicture ?: host::picture
            cards(plan).mapNotNull { it.picture(host.phone) }.forEach { url -> host.scope.launch { guarded("a picture did not load") { load(url) } } }
        }
    }

    override fun configure(set: AdSettings.() -> Unit) = host.onMain {
        settle = set
        changes++
        startSources()
    }

    override fun rules(texts: List<String>) = host.onMain {
        take(texts)
        renew()
    }

    override fun canOfferRewarded(place: String): Boolean {
        changes
        if (!host.online) return false
        val plan = plan(AdType.Rewarded, place)
        return plan.order.any { name ->
            val source = byName[name]
            if (source == null) cards(plan).isNotEmpty() else source.allowed && keptOut(source, plan.audience) == null
        }
    }

    override fun prepareInterstitial(place: String) = host.onMain {
        if (!ready || !host.online || current != null) return@onMain
        startSources()
        val plan = plan(AdType.Interstitial, place)
        // What stands after cards that can be shown is not asked at the show either.
        val before = plan.order.takeWhile { it != LINKS || cards(plan).isEmpty() }
        val usable = before.mapNotNull { byName[it] }.filter { blocked(it, plan.audience) == null }.map { slot(it, plan.type, place, plan.times) }
        if (usable.none { it.hasKept() }) usable.firstOrNull()?.prepare()
    }

    override fun showPrivacyOptions() = host.onMain {
        host.screen?.let { screen -> form?.showPrivacyOptions(screen) { host.onMain(::answered) } }
    }

    override fun cancel() = host.onMain { current?.leave() }

    override fun showInterstitial(place: String, onClosed: (Outcome) -> Unit, next: () -> Unit) = show(AdType.Interstitial, place, {}, RewardWhen.Earned) { outcome ->
        onClosed(outcome)
        if (outcome != Outcome.Left) next()
    }

    override fun showRewarded(place: String, onRewarded: () -> Unit, onNoAd: () -> Unit, rewardWhen: RewardWhen, onClosed: (Outcome) -> Unit) =
        show(AdType.Rewarded, place, onRewarded, rewardWhen) { outcome ->
            onClosed(outcome)
            if (outcome == Outcome.None || outcome == Outcome.Late) onNoAd()
        }

    private fun show(type: AdType, place: String, onRewarded: () -> Unit, rewardWhen: RewardWhen, onClosed: (Outcome) -> Unit) = host.onMain {
        val refused = when {
            current != null -> "busy"
            !host.online -> "offline"
            host.screen == null -> "not_in_front"
            else -> null
        }
        if (refused != null) {
            track("ad_skipped", mapOf("type" to type.key, "place" to place, "reason" to refused))
            return@onMain onClosed(Outcome.None)
        }
        val attempt = Attempt(type, place, onRewarded, rewardWhen, onClosed)
        current = attempt
        loading = type
        if (ready) attempt.begin() else attempt.awaitRules()
    }

    override fun connection(online: Boolean) {
        changes++
        if (online) {
            slots.values.forEach { it.reconnected() }
            renew()
        } else {
            slots.values.forEach { it.interrupted() }
            current?.lostConnection()
        }
    }

    override fun resumed(screen: Screen) {
        startSources()
        current?.resumed(screen)
    }

    override fun left() {
        current?.left()
        slots.values.forEach { it.interrupted() }
    }

    /** One show, from the call until it is over. */
    private inner class Attempt(
        private val type: AdType,
        private val place: String,
        private val onRewarded: () -> Unit,
        private val rewardWhen: RewardWhen,
        private val onClosed: (Outcome) -> Unit,
    ) {
        private var plan = plan(type, place)
        private val deadline = host.now() + plan.times.wait(type).inWholeMilliseconds
        private var rulesTimer: Cancel? = null
        private val left = mutableListOf<String>()

        /** The slots asked so far. An ad that comes to one while another is still asked is shown at once. */
        private val asked = mutableListOf<Pair<AdSource, AdSlot>>()
        private var waiting = true
        private var late = false
        private var done = false
        private var up: Presented? = null
        val open get() = up != null
        private var earned = false
        private var given = false

        /** The player went out of the game while an ad was being opened. */
        private var away = false

        fun awaitRules() {
            rulesTimer = host.after(deadline - host.now()) {
                skipped("", "no_rules")
                finish(Outcome.Late)
            }
        }

        fun begin() {
            if (rulesTimer != null) {
                rulesTimer?.cancel()
                plan = plan(type, place)
            } else {
                startSources()
            }
            warn(plan.problems)
            left += plan.order
            val kept = left.mapNotNull { byName[it] }.filter { blocked(it) == null }.map { it to slot(it, type, place, plan.times) }.find { it.second.hasKept() }
            if (kept != null) {
                left -= kept.first.name
                asked += kept
                kept.second.take()?.let { return present(kept.first.name, it, kept.second) }
            }
            next()
        }

        private fun blocked(source: AdSource) = blocked(source, plan.audience)

        private fun next() {
            while (!done) {
                val name = left.removeFirstOrNull() ?: return finish(if (late) Outcome.Late else Outcome.None)
                val source = byName[name]
                if (source == null) {
                    val cards = deck.shown(plan.groups, type, place, plan.perPage, plan.forChild, merge.cards)
                    if (cards.isNotEmpty()) return present(name, PageSession(host, plan, cards, track), null)
                    skipped(name, "no_cards")
                    continue
                }
                val reason = blocked(source)
                val time = deadline - host.now()
                when {
                    reason != null -> skipped(name, reason)
                    time <= 0 -> skipped(name, "no_time_left").also { late = true }
                    else -> return ask(source, time / (1 + left.count { other -> byName[other]?.let { blocked(it) == null } ?: false }))
                }
            }
        }

        private fun ask(source: AdSource, waitMs: Long) {
            val slot = slot(source, type, place, plan.times)
            asked += source to slot
            slot.obtain(waitMs) { answer ->
                when (answer) {
                    is AdSlot.Answer.Ad -> present(source.name, answer.ad, slot)
                    is AdSlot.Answer.No -> skipped(source.name, answer.reason).also { next() }
                    AdSlot.Answer.Late -> {
                        late = true
                        skipped(source.name, "timeout")
                        next()
                    }
                }
            }
        }

        /** An ad came to a slot that this show had already stopped waiting for. */
        fun arrived() {
            if (!waiting) return
            val (source, slot) = asked.find { it.second.hasKept() } ?: return
            asked.forEach { it.second.abandon() }
            slot.take()?.let { present(source.name, it, slot) }
        }

        private fun present(name: String, ad: LoadedAd, slot: AdSlot?) {
            waiting = false
            val screen = host.screen
            if (screen == null) {
                slot?.putBack()
                skipped(name, "not_in_front")
                return finish(Outcome.None)
            }
            val presented = Presented(name, ad, screen)
            up = presented
            guarded("$name did not show") { ad.show(screen, presented) }?.let(presented::failed)
        }

        private fun skipped(source: String, reason: String) = report("ad_skipped", source, "reason" to reason)

        private fun report(event: String, source: String, vararg more: Pair<String, Any>) =
            track(event, mapOf("source" to source, "type" to type.key, "place" to place) + more)

        fun resumed(screen: Screen) {
            away = false
            val shown = up ?: return
            if (shown.onScreen && sameScreen(screen, shown.over)) shown.gameIsBack(screen)
        }

        fun left() {
            away = true
            leave()
        }

        fun leave() {
            if (!waiting) return
            stopWaiting()
            finish(Outcome.Left)
        }

        /** Without a connection an ad cannot come in time or count. */
        fun lostConnection() {
            if (!waiting) return
            stopWaiting()
            skipped("", "offline")
            finish(Outcome.None)
        }

        private fun stopWaiting() {
            waiting = false
            rulesTimer?.cancel()
            asked.forEach { it.second.abandon() }
        }

        private fun give() {
            if (given) return
            given = true
            onRewarded()
        }

        private fun finish(outcome: Outcome) {
            if (done) return
            done = true
            waiting = false
            // Or the ad would hold on to the game's screen until the next one comes.
            asked.forEach { it.second.forget() }
            if (current === this) {
                current = null
                loading = null
                showing = false
            }
            if (earned) give()
            onClosed(outcome)
            if (outcome == Outcome.Shown) renew()
        }

        /** An ad that was given to the screen, and what it reports. */
        private inner class Presented(private val name: String, ad: LoadedAd, val over: Screen) : AdEvents {
            /** Only while it is up: an ad made in Swift holds on to this object, and the two would keep each other for good. */
            private var ad: LoadedAd? = ad
            var onScreen = false
                private set
            private var gone = false

            /** Should it never report back, the game must not wait forever. Nothing else is tried, or two ads could open. */
            private val watchdog = host.after(NO_REPORT_MS) {
                gone = true
                this.ad = null
                report("ad_show_failed", name, "reason" to "no_report")
                finish(if (away) Outcome.Left else Outcome.None)
            }

            override fun showed() = host.onMain {
                if (onScreen) return@onMain
                onScreen = true
                watchdog.cancel()
                host.covered(over) { !done }
                report("ad_shown", name, *if (done) arrayOf("late" to 1) else emptyArray())
                if (current === this@Attempt) {
                    loading = null
                    showing = true
                }
            }

            override fun impression() = host.onMain { report("ad_impression_cb", name) }

            override fun clicked() = host.onMain { report("ad_click_cb", name) }

            override fun paid(amount: Double, currency: String) = host.onMain { report("ad_paid", name, "value" to amount, "currency" to currency) }

            override fun rewarded() = host.onMain {
                if (earned) return@onMain
                earned = true
                report("ad_reward_cb", name)
                if (rewardWhen == RewardWhen.Earned || done) give()
            }

            override fun dismissed() = host.onMain {
                if (closed) return@onMain
                closed = true
                this.ad = null
                watchdog.cancel()
                report(if (type == AdType.Rewarded && !earned) "ad_closed_early" else "ad_closed", name)
                finish(Outcome.Shown)
            }

            private var closed = false

            override fun failed(reason: String) = host.onMain {
                if (gone || closed) return@onMain
                gone = true
                this.ad = null
                watchdog.cancel()
                report("ad_show_failed", name, "reason" to reason)
                if (onScreen) return@onMain finish(Outcome.Shown)
                up = null
                if (away) return@onMain finish(Outcome.Left)
                waiting = true
                next()
            }

            /**
             * With the game back in front the ad is closed: if it does not say so, the show ends anyway, or none could follow. A game that is
             * made anew under the ad, as when the phone turns, is in front only for a moment.
             */
            fun gameIsBack(screen: Screen) {
                host.after(UNREPORTED_CLOSE_MS) { if (!done && host.screen == screen) dismissed() }
            }
        }
    }

    internal companion object {
        const val NO_REPORT_MS = 5_000L
        const val UNREPORTED_CLOSE_MS = 1_000L
    }
}
