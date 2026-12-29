package dev.hizari.adrelay

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the pages really draw. Every page is also saved to `build/pages`, to look at. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class LinkPageTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val games = """{"cards":{"games":[
        {"id":"a","title":"Piano Rush","url":"https://play.google.com/store/apps/details?id=a"},
        {"id":"b","title":"Tidy Desk","url":"https://play.google.com/store/apps/details?id=b","note":"New: 40 more rooms"},
        {"id":"c","title":"How to win the last level","url":"https://youtu.be/c"},
        {"id":"d","title":"Wireless earbuds with a very long name that does not fit","url":"https://shopee.co.id/d"},
        {"id":"e","title":"Cat Maze","url":"https://play.google.com/store/apps/details?id=e"}]}}"""
    private val night = """{"look":{"colors":{"page":"#150A33","card":"#2A1A5E","button":"#FFD94A","reward":"#62E6A7"},"card":{"shape":"rounded"}}}"""

    private val events = mutableListOf<String>()
    private var shown by mutableStateOf<PageSession?>(null)
    private val session get() = checkNotNull(shown)
    private var visible by mutableStateOf(false)
    private lateinit var phone: FakeHost

    @Before
    fun drawUnderTheBars() = compose.activity.window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)

    /** A drawing in place of a picture from the network. */
    private fun drawing(url: String) = ImageBitmap(320, 180).also { image ->
        val hue = (url.last().code * 67).mod(360).toFloat()
        val canvas = Canvas(image)
        canvas.drawRect(0f, 0f, 320f, 180f, Paint().apply { color = Color.hsv(hue, .4f, .95f) })
        canvas.drawCircle(Offset(205f, 70f), 34f, Paint().apply { color = Color.hsv(hue, .1f, 1f) })
        canvas.drawOval(-60f, 105f, 230f, 300f, Paint().apply { color = Color.hsv(hue, .7f, .75f) })
        canvas.drawOval(120f, 125f, 400f, 320f, Paint().apply { color = Color.hsv(hue, .8f, .55f) })
    }

    private fun open(vararg texts: String, type: AdType = AdType.Interstitial, language: String = "en", settle: AdSettings.() -> Unit = {}) {
        val rules = Merge(readRules("{}", KNOWN_SOURCES), (listOf(games) + texts).map { readRules(it, KNOWN_SOURCES) }, KNOWN_SOURCES)
        val plan = rules.plan(type, "p", AdSettings().apply(settle), language)
        phone = FakeHost().apply { drawsPages = false }
        val cards = CardDeck(phone.phone, phone.store) { phone.today() }.shown(plan.groups, type, "p", plan.perPage, false, null)
        val first = shown == null
        val opened = PageSession(phone, plan, cards) { event, _ -> events += event }
        opened.show(phone.game, object : AdEvents {
            override fun showed() = Unit
            override fun impression() = Unit
            override fun clicked() = Unit
            override fun paid(value: Double, currency: String) = Unit
            override fun rewarded() = Unit
            override fun dismissed() = Unit
            override fun failed(reason: String) = Unit
        })
        shown = opened
        if (first) compose.setContent { key(session) { LinkPage(session, visible) } }
        compose.waitForIdle()
    }

    private fun pass(ms: Long) {
        compose.runOnIdle { session.tick(ms) }
        compose.waitForIdle()
    }

    private fun save(name: String) {
        val file = File("build/pages/$name.png").apply { parentFile.mkdirs() }
        file.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun theUsualPageShowsTheLabelTheCardsAndTheCountdownAndThenTheCloseButton() {
        open()
        compose.onNodeWithText("Ad").assertIsDisplayed()
        compose.onNodeWithContentDescription("Can be closed in 5").assertIsDisplayed()
        for (title in listOf("Piano Rush", "Tidy Desk", "How to win the last level", "Cat Maze")) compose.onNodeWithText(title).assertIsDisplayed()
        save("round-counting")
        pass(5_000)
        val close = compose.onNodeWithContentDescription("Close").assertIsDisplayed()
        assertTrue(close.getBoundsInRoot().run { width >= 48.dp && height >= 48.dp })
        save("round")
        close.performClick()
        assertTrue(session.over)
    }

    @Test
    fun aTapOnTheButtonOpensThatCardAndATapBesideItDoesNot() {
        open()
        pass(1_000)
        compose.onNodeWithText("Tidy Desk").performClick()
        assertTrue(phone.links.isEmpty())
        compose.onNodeWithContentDescription("Open, Tidy Desk").performClick()
        assertEquals(listOf("https://play.google.com/store/apps/details?id=b"), phone.links)
    }

    @Test
    fun theWholeCardCanBeTheButton() {
        open("""{"look":{"opens":"card"}}""")
        pass(1_000)
        compose.onNodeWithText("Tidy Desk").performClick()
        assertEquals(listOf("https://play.google.com/store/apps/details?id=b"), phone.links)
    }

    @Test
    fun theRewardPageSaysWhenTheRewardIsEarned() {
        open(night, type = AdType.Rewarded)
        compose.onNodeWithContentDescription("Close").assertIsDisplayed()
        compose.onNodeWithText("Reward in").assertIsDisplayed()
        compose.onAllNodesWithText("How to win the last level").assertCountEquals(0)
        save("reward-counting")
        pass(30_000)
        compose.onNodeWithText("Reward earned").assertIsDisplayed()
        save("reward")
    }

    @Test
    fun theScreenStaysOnOnlyWhileThePlayerWaits() {
        fun View.staysOn(): Boolean = keepScreenOn || this is ViewGroup && (0 until childCount).any { getChildAt(it).staysOn() }
        for ((type, wait) in listOf(AdType.Interstitial to 5_000L, AdType.Rewarded to 30_000L)) {
            open(type = type)
            pass(wait - 100)
            assertTrue(compose.activity.window.decorView.staysOn(), "$type")
            pass(100)
            assertFalse(compose.activity.window.decorView.staysOn(), "$type")
        }
    }

    @Test
    fun picturesFillTheirPlace() {
        val pictures = """{"cards":{"games":[
            {"id":"a","title":"Piano Rush","url":"https://play.google.com/store/apps/details?id=a","image":"https://e.example/one"},
            {"id":"b","title":"Tidy Desk","url":"https://play.google.com/store/apps/details?id=b","image":"https://e.example/two"},
            {"id":"c","title":"How to win","url":"https://youtu.be/c","image":"youtube"}]}}"""
        open(pictures) { loadPicture = ::drawing }
        pass(5_000)
        save("round-pictures")
        val drawn = compose.onRoot().captureToImage()
        val pixels = IntArray(drawn.width * drawn.height).also { drawn.readPixels(it) }.toSet()
        for (url in listOf("https://e.example/one", "https://e.example/two", "https://i.ytimg.com/vi/c/hqdefault.jpg")) {
            val expected = IntArray(1).also { drawing(url).readPixels(it, width = 1, height = 1) }.single()
            assertTrue(expected in pixels, url)
        }
    }

    /** The pages in `docs/pages.png`. */
    @Test
    fun pagesForTheReadme() {
        val cards = """{"cards":{"games":[
            {"id":"a","title":"Piano Rush","url":"https://play.google.com/store/apps/details?id=a","image":"https://e.example/a"},
            {"id":"b","title":"Tidy Desk","url":"https://play.google.com/store/apps/details?id=b","image":"https://e.example/b"},
            {"id":"c","title":"Cat Maze","url":"https://play.google.com/store/apps/details?id=c","image":"https://e.example/c"}]}}"""
        val shop = """{"cards":{"games":[
            {"id":"d","title":"Gelas kopi","url":"https://shopee.co.id/d","image":"https://e.example/d"},
            {"id":"e","title":"Lampu meja","url":"https://shopee.co.id/e","image":"https://e.example/e"},
            {"id":"f","title":"Tas belanja","url":"https://shopee.co.id/f","image":"https://e.example/f"},
            {"id":"g","title":"Buku tulis","url":"https://shopee.co.id/g","image":"https://e.example/g"}]}}"""
        val cafe = """{"look":{"colors":{"page":"#F4EBDD","card":"#FFFDF8","button":"#B4472E"},"card":{"shape":"square","border":1},"button":{"shape":"rounded"},"picture":{"edge":"full"},
            "layout":{"kind":"list"}},"texts":{"heading":"More to play"}}"""
        val times = """{"times":{"rewardAfter":5}}"""
        open(cards) { loadPicture = ::drawing }
        save("readme-1")
        open(cards, times, night, type = AdType.Rewarded) { loadPicture = ::drawing }
        pass(2_000)
        save("readme-2")
        open(shop, times, """{"look":{"card":{"shape":"rounded"}}}""", type = AdType.Rewarded, language = "id") { loadPicture = ::drawing }
        pass(5_000)
        save("readme-3")
        open(cards, cafe) { loadPicture = ::drawing }
        pass(5_000)
        save("readme-4")
    }

    @Test
    fun aGridInAnotherShape() {
        open("""{"look":{"layout":{"kind":"grid","perPage":4},"card":{"shape":"square","border":2,"shadow":0},"button":{"fill":"outline","shape":"rounded"},"picture":{"edge":"full"}},"texts":{"heading":"More to play","note":"Thanks for playing"}}""")
        pass(5_000)
        compose.onNodeWithText("More to play").assertIsDisplayed()
        compose.onNodeWithText("Thanks for playing").assertIsDisplayed()
        save("grid")
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-xhdpi")
    fun sideways() {
        open(night)
        pass(5_000)
        for (title in listOf("Piano Rush", "Tidy Desk", "Cat Maze")) compose.onNodeWithText(title).assertIsDisplayed()
        save("sideways")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun aSmallPhoneWithLargeTextInRussian() {
        RuntimeEnvironment.setFontScale(1.6f)
        open(language = "ru")
        compose.onNodeWithText("Реклама").assertIsDisplayed()
        save("small-large-text")
        pass(5_000)
        compose.onNodeWithContentDescription("Закрыть").assertIsDisplayed()
        RuntimeEnvironment.setFontScale(1f)
    }

    /** Fails when [text] ends in "…" or, with [whole], when a word goes on in the next line. */
    private fun assertNotCut(node: SemanticsNodeInteraction, what: String, whole: Boolean = true) {
        val found = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(found) }
        found.single().run {
            val lines = List(lineCount) { line -> assertTrue(!isLineEllipsized(line), "cut off: $what"); layoutInput.text.text.substring(getLineStart(line), getLineEnd(line)) }
            if (whole) assertTrue(lines.dropLast(1).all { it.last() == ' ' }, "a word is broken: $lines, $what")
        }
    }

    private fun everyButtonFits(size: String) {
        for (language in BUILT_IN_LANGUAGES) {
            // Here the card is the button, for a button of its own tells its words only through its name.
            open("""{"look":{"opens":"card"}}""", language = language)
            save("language/sideways-$size-$language")
            for (word in listOf(session.texts.button, session.texts.watch)) {
                assertNotCut(compose.onAllNodesWithText(word, useUnmergedTree = true).onFirst(), "$word in $language, $size", whole = false)
            }
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi")
    fun everyButtonFitsANarrowCard() = everyButtonFits("usual")

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi")
    fun everyButtonFitsANarrowCardWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        everyButtonFits("large")
        RuntimeEnvironment.setFontScale(1f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun aLongWordInATitleIsNotBroken() {
        for (count in 1..5) for (title in listOf("Minesweeper", "Backgammon Adventure", "Crossword Champions", "Wortschatzspiel")) {
            val cards = List(count) { """{"id":"$it","title":"$title","url":"https://play.google.com/store/apps/details?id=$it"}""" }
            open("""{"cards":{"games":[${cards.joinToString()}]}}""")
            assertNotCut(compose.onAllNodesWithText(title).onFirst(), "$title on $count cards")
            save("title-$count")
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi")
    fun theSmallPrintOfAListCanBeRead() {
        open("""{"look":{"layout":{"kind":"list","perPage":3}}}""")
        val box = compose.onNodeWithText("New: 40 more rooms").getBoundsInRoot()
        assertTrue(box.height >= 13.dp, "$box")
        save("list-sideways")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun aLongLabelEndsBeforeTheCloseButton() {
        for (side in listOf("start", "end")) {
            open("""{"look":{"close":{"side":"$side"}},"texts":{"label":"Реклама. ООО «Ромашка», ИНН 0000000000, erid 2VtzqwJ9abcdef"}}""")
            pass(5_000)
            val label = compose.onNodeWithText("Реклама", substring = true).getBoundsInRoot()
            val close = compose.onNodeWithContentDescription("Close").getBoundsInRoot()
            assertTrue(if (side == "end") label.right <= close.left else close.right <= label.left, "$side: $label, $close")
            save("long-label-$side")
        }
    }

    /** The words of some languages are twice as long as the English ones. */
    private fun everyLanguageFits(size: String) {
        for (language in BUILT_IN_LANGUAGES) for (type in AdType.entries) {
            open(night, """{"texts":{"heading":"More to play"}}""", language = language, type = type)
            for (part in listOf("counting", "done")) {
                val texts = session.texts
                val label = compose.onNodeWithText(texts.label).assertIsDisplayed().getBoundsInRoot()
                val close = compose.onNodeWithContentDescription(if (session.canClose) texts.close else texts.closeIn).assertIsDisplayed().getBoundsInRoot()
                val middle = compose.onNodeWithText(if (type == AdType.Interstitial) texts.heading else if (session.earned) texts.earned else texts.wait)
                val box = middle.assertIsDisplayed().getBoundsInRoot()
                val what = "$language, $type, $part, $size: label $label, middle $box, close $close"
                assertTrue(label.right <= close.left, what)
                if (box.top < close.bottom) assertTrue(label.right < box.left && box.right < close.left, what)
                assertNotCut(middle, what, whole = language !in setOf("ja", "ko", "zh"))
                save("language/$size-${type.key}-$language-$part")
                pass(30_000)
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun everyLanguageFitsASmallPhone() = everyLanguageFits("usual")

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun everyLanguageFitsASmallPhoneWithLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        everyLanguageFits("large")
        RuntimeEnvironment.setFontScale(1f)
    }

    @Test
    fun aBackgroundPutsTheTextsOnAPlate() {
        open("""{"look":{"colors":{"page":"#14342B"},"background":{"to":"#F4EBDD"},"card":{"shape":"rounded"},"label":{"corner":"bottomEnd"},"close":{"side":"start"}},"texts":{"note":"These links support the game"}}""")
        pass(5_000)
        assertTrue(compose.onNodeWithContentDescription("Close").getBoundsInRoot().left < 100.dp)
        assertTrue(compose.onNodeWithText("Ad").getBoundsInRoot().top > 700.dp)
        save("background")
    }

    @Test
    fun aPageOfTheGameThatForgetsTheLabelAndTheCloseButtonGetsThem() {
        open { page = { ad -> Column(Modifier.fillMaxSize().background(Color.White)) { ad.cards.forEach { BasicText(it.title, ad.opens(it).height(48.dp)) } } } }
        compose.onAllNodesWithText("Ad").assertCountEquals(0)
        pass(1_000)
        compose.onNodeWithText("Ad").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Close").assertCountEquals(0)
        pass(4_000)
        compose.onNodeWithContentDescription("Close").assertIsDisplayed()
        assertEquals(2, phone.warnings.size)
        compose.onNodeWithText("Tidy Desk").performClick()
        assertEquals(1, phone.links.size)
        save("own-page")
    }

    @Test
    fun aPageOfTheGameThatShowsBothGetsNoSecondOne() {
        open { page = { ad -> Column(Modifier.fillMaxSize()) { ad.Label(); ad.Close() } } }
        pass(5_000)
        compose.onAllNodesWithText("Ad").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Close").assertCountEquals(1)
        assertTrue(phone.warnings.isEmpty())
    }

    @Test
    fun aLabelMadeInvisiblySmallCountsAsForgotten() {
        open { page = { ad -> Box(Modifier.size(5.dp).clipToBounds()) { ad.Label() } } }
        pass(1_000)
        assertEquals(1, phone.warnings.size)
    }

    @Test
    fun aCloseButtonWithoutRoomKeepsItsSize() {
        open { page = { ad -> Row { ad.Label(); Box(Modifier.width(100.dp)); Box(Modifier.width(10.dp)) { ad.Close() } } } }
        pass(5_000)
        val close = compose.onNodeWithContentDescription("Close").fetchSemanticsNode().size
        assertEquals(with(compose.density) { 48.dp.roundToPx() }, close.width)
        assertTrue(phone.warnings.isEmpty(), "${phone.warnings}")
    }

    @Test
    fun aLabelWithoutRoomKeepsItsWord() {
        open { page = { ad -> Row { BasicText("A heading that takes all the room there is in this row", Modifier.width(390.dp)); ad.Label() } } }
        assertNotCut(compose.onNodeWithText("Ad"), "the label")
        save("own-page-narrow-label")
    }

    @Test
    fun oneLabelInSightIsEnough() {
        open { page = { ad -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { ad.Close(); repeat(5) { ad.Label(); Box(Modifier.height(400.dp)) } } } }
        pass(5_000)
        assertTrue(phone.warnings.isEmpty(), "${phone.warnings}")
    }

    @Test
    fun theLabelOpensTheReportSheetWhenItIsOn() {
        open { report = true }
        compose.onNodeWithText("Ad").performClick()
        compose.onNodeWithText("Shown because of your country").assertDoesNotExist()
        compose.onAllNodesWithText("Report this ad").assertCountEquals(5)
        save("report")
        compose.onNode(hasClickAction() and hasText("Close")).performClick()
        assertEquals(false, session.asking)
        assertEquals(0, events.count { it == "link_report" })
    }

    @Test
    fun thePageCountsOnlyWhileItIsInFront() {
        open()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue(events.isEmpty(), "nothing is shown yet")
        Snapshot.withMutableSnapshot { visible = true }
        compose.mainClock.advanceTimeBy(200)
        assertEquals(5, events.count { it == "link_shown" })
        phone.advance(5_000)
        compose.mainClock.advanceTimeBy(200)
        assertTrue(session.canClose)
        compose.runOnUiThread { session.close() }
        compose.mainClock.advanceTimeBy(200)
        compose.mainClock.autoAdvance = true
    }
}
