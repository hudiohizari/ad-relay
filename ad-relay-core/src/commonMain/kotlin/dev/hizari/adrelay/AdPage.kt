package dev.hizari.adrelay

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role

/** The page of link cards that is on screen, for a page, card or top row of your own. Its values are Compose state. */
public interface AdPage {
    public val type: AdType
    public val place: String
    public val cards: List<AdCard>

    /** Until the page can be closed, or until the reward is earned on a reward page. */
    public val secondsLeft: Int
    public val canClose: Boolean
    public val earned: Boolean
    public val look: PageLook

    /** In the player's language, with the numbers filled in. */
    public val texts: PageTexts

    /** The ad label. A page without it gets one from the library. */
    @Composable
    public fun Label()

    /** The countdown and then the close button. A page without it gets one from the library. */
    @Composable
    public fun Close()

    /** Goes on a plain box and opens the link of [card] on a tap. Do not put a `Button` inside: it would swallow the tap. */
    public fun opens(card: AdCard): Modifier

    /** The picture of [card], or null while it loads and when it cannot. */
    @Composable
    public fun picture(card: AdCard): ImageBitmap?

    /** Does nothing until [canClose]. */
    public fun close()
}

/** The words of a page. */
public class PageTexts internal constructor(private val texts: Map<String, String>, private val seconds: () -> Int) {
    public val label: String get() = text("label")
    public val heading: String get() = text("heading")
    public val note: String get() = text("note")
    public val button: String get() = text("button")
    public val watch: String get() = text("watch")
    public val wait: String get() = text("wait")
    public val earned: String get() = text("earned")
    public val reward: String get() = texts.getValue("reward")
    public val close: String get() = text("close")
    public val closeIn: String get() = text("closeIn")
    public val why: String get() = text("why")
    public val report: String get() = text("report")

    /** The words of [wait] already hold the number, so the ring is drawn without it. */
    internal val waitSaysSeconds = SECONDS in texts.getValue("wait")

    private fun text(name: String) = texts.getValue(name).let {
        val named = it.replace(REWARD, texts.getValue("reward"))
        if (SECONDS in named) named.replace(SECONDS, seconds().toString()) else named
    }

    private companion object {
        const val SECONDS = "{seconds}"
        const val REWARD = "{reward}"
    }
}

/** The copies of a part on an own page that can really be seen; the library draws a part that has none. */
internal class OnScreen {
    private val copies = mutableStateListOf<Any>()
    val any get() = copies.isNotEmpty()

    fun set(copy: Any, seen: Boolean) {
        if (!seen) copies -= copy else if (copy !in copies) copies += copy
    }
}

/** One page of cards, from its opening to its end. It outlives the screen that draws it, so turning the phone starts nothing again. */
internal class PageSession(
    private val host: Host,
    val plan: Plan,
    rules: List<CardRule>,
    private val track: (event: String, details: Map<String, Any>) -> Unit,
) : LoadedAd, AdPage {
    override val type get() = plan.type
    override val place get() = plan.place
    override val look get() = plan.look

    override val texts = PageTexts(plan.texts) { secondsLeft }
    override val cards = rules.map { rule ->
        val kind = rule.kindOn(host.phone) ?: CardKind.Other
        val usual = if (kind == CardKind.Video) texts.watch else texts.button
        AdCard(
            rule.id,
            title = pick(listOf(rule.title), plan.language) ?: rule.title.by.values.first(),
            button = rule.button?.let { pick(listOf(it), plan.language) }?.takeIf { it.isNotBlank() } ?: usual,
            note = rule.note?.let { pick(listOf(it), plan.language) }.orEmpty(),
            kind,
            image = rule.picture(host.phone),
            url = checkNotNull(rule.link(host.phone)),
        )
    }

    private val total = (if (type == AdType.Rewarded) plan.times.rewardAfter else plan.times.closeAfter).inWholeMilliseconds

    private val tapEndsWait = if (type == AdType.Rewarded) plan.times.rewardOnTap else plan.times.closeOnTap

    /** Time on screen, and on a reward page also at a link. Otherwise it stands still while the page is away or a sheet covers it. */
    private var elapsed by mutableLongStateOf(0L)
    private val timeLeft get() = (total - elapsed).coerceAtLeast(0)
    val totalSeconds get() = seconds(total)

    // Derived, so that a page draws itself again when one of these changes and not at every tick.
    override val secondsLeft by derivedStateOf { seconds(timeLeft) }
    override val canClose by derivedStateOf { type == AdType.Rewarded || timeLeft == 0L }
    override val earned by derivedStateOf { type == AdType.Rewarded && timeLeft == 0L }

    /** Something is still counted down. */
    val waits by derivedStateOf { timeLeft > 0 }

    /** The sheet behind the ad label is open. */
    var asking by mutableStateOf(false)
        private set
    var over by mutableStateOf(false)
        private set
    val offersReport = plan.settings.report ?: host.offersReport
    val titleFont get() = host.titleFont
    val darkStatusIcons get() = plan.settings.darkStatusIcons ?: (look.colors.onPage.luminance() < .5f)

    val label = OnScreen()
    val closeButton = OnScreen()
    val checksParts by derivedStateOf { elapsed >= PARTS_AFTER_MS }

    /** The cards slide in only as the page opens, not when the phone is turned. */
    val entering get() = elapsed < ENTER_MS

    private var events: AdEvents? = null
    private var wasOpened = false
    private var toldEarned = false
    private var countedTo = 0L
    private var linkOpenedAt: Long? = null

    override fun show(screen: Screen, events: AdEvents) {
        this.events = events
        host.openPage(screen, this)
    }

    /** The page is drawn for the first time, or again after the phone was turned. */
    fun opened() {
        if (wasOpened || over) return
        wasOpened = true
        events?.showed()
        cards.forEachIndexed { index, card -> track("link_shown", card, index) }
        tick(0)
    }

    /** The page is in front, for the first time or again. The time at a link of a reward page counts, any other time away does not. */
    fun resumed() {
        opened()
        val wasAtLink = linkOpenedAt?.let { countedTo - it <= LEAVES_WITHIN_MS } ?: false
        linkOpenedAt = null
        if (!wasAtLink || type != AdType.Rewarded) countedTo = now()
        if (!wasAtLink || !plan.times.closeOnReturn) return
        count()
        if (!waits) close()
    }

    /** Counts the time since the last call. */
    fun count() {
        val now = now()
        tick(now - countedTo)
        countedTo = now
    }

    fun tick(ms: Long) {
        if (asking || over) return
        elapsed += ms
        if (!earned || toldEarned) return
        toldEarned = true
        events?.rewarded()
    }

    override fun close() {
        if (!canClose || over) return
        over = true
        host.closePage(this) { events?.dismissed() }
    }

    /** The phone's own way back. */
    fun back() = if (asking) answerAsk() else close()

    /** The system took the page away, so it cannot be waited for any longer. */
    fun ended() {
        if (over) return
        over = true
        events?.dismissed()
    }

    fun tapped(card: AdCard) {
        if (over || elapsed < NO_TAP_MS) return
        track("link_click", card, cards.indexOf(card))
        linkOpenedAt = now()
        // Video sites forbid paying for a view, and a page that closes sooner is a payment too.
        if (tapEndsWait && card.kind != CardKind.Video) tick(timeLeft)
        val open = plan.settings.openLink ?: host::openLink
        open(card.url)
    }

    fun ask() {
        if (offersReport) asking = true
    }

    fun answerAsk(report: AdCard? = null) {
        asking = false
        if (report == null) return
        track("link_report", report, cards.indexOf(report))
        plan.settings.onReport(report)
    }

    private fun track(event: String, card: AdCard, index: Int) =
        track(event, mapOf("source" to LINKS, "type" to type.key, "place" to place, "id" to card.id, "position" to index + 1))

    fun now() = host.now()

    suspend fun load(url: String): ImageBitmap? = try {
        (plan.settings.loadPicture ?: host::picture)(url)
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (e: Exception) {
        null.also { host.log("a picture did not load: ${e.message}") }
    }

    fun report(problem: String) = host.warn(listOf(problem))

    @Composable
    override fun Label() = PageLabel(this, label)

    @Composable
    override fun Close() = PageClose(this, closeButton)

    @Composable
    override fun picture(card: AdCard) = rememberPicture(this, card.image).bitmap

    override fun opens(card: AdCard) = opens(card, null)

    /** A null [source] draws the usual mark of a press. */
    fun opens(card: AdCard, source: MutableInteractionSource?): Modifier =
        if (source == null) Modifier.clickable(onClickLabel = card.button, role = Role.Button) { tapped(card) }
        else Modifier.clickable(source, null, onClickLabel = card.button, role = Role.Button) { tapped(card) }

    private companion object {
        /** A tap meant for the game must not open a link. */
        const val NO_TAP_MS = 1_000L

        /** Who leaves later than this after a tap did not leave for the link: it did not open. */
        const val LEAVES_WITHIN_MS = 2_000L
        const val PARTS_AFTER_MS = 1_000L
        const val ENTER_MS = 300L

        fun seconds(ms: Long) = ((ms + 999) / 1000).toInt()
    }
}
