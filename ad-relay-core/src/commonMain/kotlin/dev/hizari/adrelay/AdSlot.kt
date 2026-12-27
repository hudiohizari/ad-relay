package dev.hizari.adrelay

/**
 * One ad id of one source, so that a request ends in a show whenever it can: at most one ad loading and at most one kept, never both on
 * purpose, and no new request while either is there. An ad that arrives after its wait is kept for the next show.
 */
internal class AdSlot(
    private val now: () -> Long,
    private val after: (delayMs: Long, run: () -> Unit) -> Cancel,
    private val load: (loaded: (LoadedAd) -> Unit, failed: (reason: String) -> Unit) -> Unit,
    private val log: (String) -> Unit,
    /** An ad came that no show was waiting for here. */
    private val arrived: () -> Unit = {},
) {
    sealed interface Answer {
        class Ad(val ad: LoadedAd) : Answer
        class No(val reason: String) : Answer

        /** The wait is over; the load runs on. */
        data object Late : Answer
    }

    private class Kept(val ad: LoadedAd, val at: Long)
    private class Waiter(val then: (Answer) -> Unit, val timer: Cancel)

    var keepForMs = 55 * 60_000L
    var retryAfterMs = 30_000L

    private var kept: Kept? = null
    private var handed: Kept? = null
    private var waiter: Waiter? = null
    private var blockedUntil = Long.MIN_VALUE

    private var loading = false
    private var loadStartedAt = 0L

    /** Which load is current, so that an answer from one given up on is told apart. */
    private var generation = 0

    /** Ads of loads before this one were asked for under other terms and are thrown away. */
    private var validFrom = 0

    /** The load that the player or the connection left: if it fails, that is to blame and not the source. */
    private var cutOff = 0

    /** The last wait ran out and nothing has come since, as on a Wi-Fi without internet. */
    private var slow = false

    /** The kept ad, if it is still fresh. */
    fun take(): LoadedAd? {
        val ad = kept ?: return null
        kept = null
        if (now() - ad.at >= keepForMs) {
            log("a kept ad was too old")
            return null
        }
        handed = ad
        return ad.ad
    }

    fun hasKept(): Boolean = kept?.let { now() - it.at < keepForMs } ?: false

    /** Gets an ad within [waitMs]. [then] is called once, maybe at once. */
    fun obtain(waitMs: Long, then: (Answer) -> Unit) {
        take()?.let { return then(Answer.Ad(it)) }
        giveUpLostLoad()
        if (!loading && now() < blockedUntil) return then(Answer.No("waiting after a failed load"))
        val patience = if (slow) minOf(waitMs, SLOW_WAIT_MS) else waitMs
        lateinit var timer: Cancel
        timer = after(patience) {
            if (waiter?.timer !== timer) return@after
            waiter = null
            slow = true
            log("no ad within $patience ms")
            then(Answer.Late)
        }
        // Before the load starts, so that a source that answers at once still reaches this show.
        waiter = Waiter(then, timer)
        if (!loading) start()
    }

    fun prepare() {
        giveUpLostLoad()
        if (!loading && !hasKept() && now() >= blockedUntil) start()
    }

    /** The connection is back: what failed without it says nothing about the source. */
    fun reconnected() {
        blockedUntil = Long.MIN_VALUE
        slow = false
        interrupted()
    }

    fun interrupted() {
        if (loading) cutOff = generation
    }

    /** The show stops waiting; an ad that still comes is kept. */
    fun abandon() {
        waiter?.timer?.cancel()
        waiter = null
    }

    /** The ad last handed out could not be shown: it goes back, as old as it is. */
    fun putBack() {
        kept = handed ?: return
        handed = null
    }

    /** The ad last handed out had its show. */
    fun forget() {
        handed = null
    }

    /** The audience changed: ads asked for the old one are not shown any more. A show that waits is served by [goOn]. */
    fun drop() {
        kept = null
        validFrom = generation + 1
        loading = false
        blockedUntil = Long.MIN_VALUE
    }

    /** Asks anew for a show whose load was dropped. */
    fun goOn() {
        if (waiter != null && !loading) start()
    }

    private fun giveUpLostLoad() {
        if (!loading || now() - loadStartedAt < LOAD_LOST_MS) return
        log("a load never answered")
        loading = false
    }

    private fun start() {
        loading = true
        loadStartedAt = now()
        val mine = ++generation
        var came = false
        log("asked for an ad")
        try {
            load({ if (!came) loaded(mine, it).also { came = true } }, { failed(mine, it) })
        } catch (e: Exception) {
            failed(mine, "crashed: ${e.message}")
        }
    }

    private fun loaded(load: Int, ad: LoadedAd) {
        if (load < validFrom) return
        blockedUntil = Long.MIN_VALUE
        slow = false
        val current = load == generation && loading
        if (current) loading = false
        log("an ad came after ${now() - loadStartedAt} ms")
        val waiting = waiter
        when {
            waiting != null -> {
                abandon()
                handed = Kept(ad, now())
                waiting.then(Answer.Ad(ad))
            }
            current || kept == null -> {
                kept = Kept(ad, now())
                arrived()
            }
        }
    }

    private fun failed(load: Int, reason: String) {
        if (load != generation || !loading) return
        loading = false
        if (load != cutOff) blockedUntil = now() + retryAfterMs
        log("no ad: $reason")
        val waiting = waiter ?: return
        abandon()
        waiting.then(Answer.No(reason))
    }

    companion object {
        /** SDKs give up on a load well before this. */
        const val LOAD_LOST_MS = 90_000L

        /** One long wait for nothing is enough: the next ones are short until an ad comes again. */
        const val SLOW_WAIT_MS = 3_000L
    }
}
