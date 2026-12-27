package dev.hizari.adrelay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

expect fun testScreen(): Screen

internal class MemoryStore(var text: String? = null) : Store {
    override fun read() = text
    override fun write(text: String) {
        this.text = text
    }
}

/** A phone on a clock that only [advance] moves. */
internal class FakeHost : Host {
    private class Timer(val at: Long, val run: () -> Unit)

    private var time = 1_000_000L
    private val timers = mutableListOf<Timer>()
    private lateinit var events: HostEvents

    val pages = mutableListOf<PageSession>()
    val links = mutableListOf<String>()
    val warnings = mutableListOf<String>()
    val pictures = mutableListOf<String>()
    val game = testScreen()

    override val phone = Phone("android", "com.example.game")
    override val store = MemoryStore()
    override val scope = CoroutineScope(Dispatchers.Unconfined)
    override var screen: Screen? = game
    override var online by mutableStateOf(true)
    override var language = "en"
    override val offersReport = false
    override val titleFont = FontFamily.Default
    var date = "2027-01-15"

    /** False when the test draws the pages itself. */
    var drawsPages = true

    override fun now() = time
    override fun today() = date

    override fun after(delayMs: Long, run: () -> Unit): Cancel {
        val timer = Timer(time + delayMs, run)
        timers += timer
        return Cancel { timers -= timer }
    }

    fun advance(ms: Long) {
        val end = time + ms
        while (true) {
            val due = timers.filter { it.at <= end }.minByOrNull { it.at } ?: break
            timers -= due
            time = maxOf(time, due.at)
            due.run()
        }
        time = end
    }

    override fun onMain(run: () -> Unit) = run()

    override fun openPage(screen: Screen, page: PageSession) {
        pages += page
        if (drawsPages) page.opened()
    }

    /** What waits for the page to be gone, when [closesAtOnce] is false. */
    var closing: (() -> Unit)? = null
    var closesAtOnce = true

    override fun closePage(page: PageSession, closed: () -> Unit) = if (closesAtOnce) closed() else closing = closed

    val covered = mutableListOf<Pair<Screen, () -> Boolean>>()

    override fun covered(screen: Screen, still: () -> Boolean) {
        covered += screen to still
    }

    override fun openLink(url: String) {
        links += url
    }

    override suspend fun picture(url: String): ImageBitmap? = null.also { pictures += url }
    override fun log(message: String) = Unit
    override fun warn(problems: List<String>) {
        warnings += problems
    }

    override fun listen(events: HostEvents) {
        this.events = events
    }

    fun connect(online: Boolean) {
        this.online = online
        events.connection(online)
    }

    fun leave() {
        screen = null
        events.left()
    }

    fun comeBack(screen: Screen = game) {
        this.screen = screen
        events.resumed(screen)
    }
}

internal class FakeAd(private val onShow: (AdEvents) -> Unit = {}) : LoadedAd {
    var events: AdEvents? = null

    override fun show(screen: Screen, events: AdEvents) {
        check(this.events == null) { "an ad shows once" }
        this.events = events
        onShow(events)
    }
}

/** A network whose loads the test answers by hand. */
internal open class FakeSource(
    override val name: String,
    override var allowed: Boolean = true,
    override val forChildren: Boolean = true,
    private val units: Map<String, String> = emptyMap(),
) : AdSource, AdUnits {
    class Load(val type: AdType, val place: String, val loaded: (LoadedAd) -> Unit, val failed: (String) -> Unit)

    val loads = mutableListOf<Load>()
    val starts = mutableListOf<Audience>()

    override fun unit(type: AdType, place: String) = units[place] ?: type.name

    override fun start(screen: Screen, audience: Audience) {
        starts += audience
    }

    override fun load(type: AdType, place: String, loaded: (LoadedAd) -> Unit, failed: (reason: String) -> Unit) {
        loads += Load(type, place, loaded, failed)
    }

    /** The newest load brings an ad. */
    fun fill(ad: FakeAd = FakeAd()) = ad.also { loads.last().loaded(it) }

    fun fail(reason: String = "NO_FILL") = loads.last().failed(reason)
}

internal open class FakeForm(name: String = "admob") : FakeSource(name), ConsentForm {
    override var needed = false
    override var privacyOptions = false
    lateinit var changed: () -> Unit
    var closed: (() -> Unit)? = null

    override fun showPrivacyOptions(screen: Screen, closed: () -> Unit) {
        this.closed = closed
    }

    override fun onAnswer(changed: () -> Unit) {
        this.changed = changed
    }
}

internal const val GAMES = """"cards":{"games":[
    {"id":"a","title":"A","url":"https://play.google.com/store/apps/details?id=a"},
    {"id":"b","title":"B","url":"https://play.google.com/store/apps/details?id=b"}]}"""

/** An engine on a fake phone, and everything it says. */
internal class Rig(
    vararg sources: AdSource,
    rules: List<String> = listOf("{$GAMES}"),
    defaults: String = "{}",
    val host: FakeHost = FakeHost(),
    ask: (suspend () -> List<String>)? = null,
) {
    val events = mutableListOf<Pair<String, Map<String, Any>>>()
    var consents = 0
    val ads = AdEngine(host, sources.toList(), defaults, { event, details -> events += event to details }, { consents++ })

    init {
        ads.start(10.seconds, ask ?: { rules })
    }

    fun count(event: String) = events.count { it.first == event }
    fun reasons() = events.filter { it.first == "ad_skipped" }.map { "${it.second["source"]}: ${it.second["reason"]}" }

    fun interstitial(place: String = "round_end") = Show().also { show ->
        ads.showInterstitial(place, { show.log += it.name }) { show.log += "next" }
    }

    fun rewarded(rewardWhen: RewardWhen = RewardWhen.Earned, place: String = "revive") = Show().also { show ->
        ads.showRewarded(place, { show.log += "reward" }, { show.log += "no ad" }, rewardWhen) { show.log += it.name }
    }
}

/** What the game was told, in order. */
internal class Show {
    val log = mutableListOf<String>()
}
