package dev.hizari.adrelay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import platform.Foundation.NSData
import platform.Foundation.NSRunLoop
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate

/** What of the phone can be asked without an app. The rest is tried by hand with the sample. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosHostTest {
    private val host = IosHost(debug = true)

    @Test
    fun aDayAndALanguageAreWrittenAsTheRulesReadThem() {
        assertTrue(Regex("20\\d\\d-[01]\\d-[0-3]\\d").matches(host.today()), host.today())
        assertTrue(Regex("[a-z]{2,3}(-.+)?").matches(host.language), host.language)
    }

    @Test
    fun aTimerRunsOnceUnlessItIsCancelled() {
        val ran = mutableListOf<String>()
        host.after(20) { ran += "kept" }
        host.after(20) { ran += "cancelled" }.cancel()
        val from = host.now()
        NSRunLoop.currentRunLoop.runUntilDate(platform.Foundation.NSDate.dateWithTimeIntervalSinceNow(.2))
        assertEquals(listOf("kept"), ran)
        assertTrue(host.now() - from in 150..5_000, "milliseconds")
    }

    @Test
    fun whatTheCardsRememberIsKept() {
        host.store.write("seen")
        assertEquals("seen", IosHost(debug = false).store.read())
        NSUserDefaults.standardUserDefaults.removeObjectForKey("ad-relay.cards")
    }

    @Test
    fun aLargePictureIsMadeSmallerAndAnythingElseIsNone() {
        val large = decode(data(picture(2_560, 1_000)))!!
        assertEquals(1_280 to 500, large.width to large.height)
        val small = assertNotNull(decode(data(picture(40, 30))))
        assertEquals(40 to 30, small.width to small.height)
        assertNull(decode(data("<html>".encodeToByteArray())))
        assertNull(decode(NSData()))
    }

    private fun picture(width: Int, height: Int) =
        Surface.makeRasterN32Premul(width, height).makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes

    private fun data(bytes: ByteArray) = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
}
