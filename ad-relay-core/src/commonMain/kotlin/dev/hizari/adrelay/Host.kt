package dev.hizari.adrelay

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.CoroutineScope

internal fun interface Cancel {
    fun cancel()
}

/** What the library needs from the phone. Everything runs on the main thread. */
internal interface Host {
    val phone: Phone
    val store: Store
    val scope: CoroutineScope

    /** The screen of the game that is in front, or null while none is. */
    val screen: Screen?
    val online: Boolean
    val language: String

    /** Apple asks for a way to report an ad. */
    val offersReport: Boolean
    val titleFont: FontFamily

    /** Milliseconds that also count while the phone sleeps. */
    fun now(): Long

    /** By the phone's own date, as 2027-01-31. */
    fun today(): String
    fun after(delayMs: Long, run: () -> Unit): Cancel

    /** Runs at once when already on the main thread. */
    fun onMain(run: () -> Unit)
    fun openPage(screen: Screen, page: PageSession)

    /** Takes [page] away. [closed] runs once the game can open something else. */
    fun closePage(page: PageSession, closed: () -> Unit)

    /** [screen] has an ad over it for as long as [still] says so. A phone that does not tell when the ad is gone looks for itself. */
    fun covered(screen: Screen, still: () -> Boolean) = Unit
    fun openLink(url: String)
    suspend fun picture(url: String): ImageBitmap?
    fun log(message: String)

    /** Shows what is wrong in the rules, in a debug build. */
    fun warn(problems: List<String>)
    fun listen(events: HostEvents)
}

internal interface HostEvents {
    fun connection(online: Boolean)

    /** [screen] is in front again, or for the first time. */
    fun resumed(screen: Screen)

    /** The player left: no screen of the app is visible. */
    fun left()
}
