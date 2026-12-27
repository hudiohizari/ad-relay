package dev.hizari.adrelay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSBundle
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSLog
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNotificationName
import platform.Foundation.NSRunLoop
import platform.Foundation.NSRunLoopCommonModes
import platform.Foundation.NSSelectorFromString
import platform.Foundation.NSThread
import platform.Foundation.NSTimer
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.preferredLanguages
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIColor
import platform.UIKit.UIInterfaceOrientationMask
import platform.UIKit.UIInterfaceOrientationMaskLandscape
import platform.UIKit.UIInterfaceOrientationMaskPortrait
import platform.UIKit.UILabel
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.supportedInterfaceOrientations
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.posix.CLOCK_MONOTONIC_RAW
import platform.posix.clock_gettime_nsec_np

@OptIn(ExperimentalForeignApi::class, ExperimentalTextApi::class)
internal class IosHost(private val debug: Boolean) : Host {
    private val pictures = Pictures()
    private val network = nw_path_monitor_create()
    private var events: HostEvents? = null
    private val open = mutableMapOf<PageSession, AdPageController>()

    /** The app is in front, with nothing of the phone's own over it. */
    private var active by mutableStateOf(false)

    override val phone = Phone("ios", NSBundle.mainBundle.bundleIdentifier.orEmpty())
    override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override val screen: Screen? get() = if (active) window()?.front() else null

    /** The phone says so if not, a moment after the start. */
    override var online by mutableStateOf(true)
        private set
    override val language get() = NSLocale.preferredLanguages.firstOrNull() as? String ?: "en"
    override val offersReport = true
    override val titleFont = FontFamily(SystemFont("Avenir Next Condensed", FontWeight.Bold))

    override val store = object : Store {
        override fun read() = NSUserDefaults.standardUserDefaults.stringForKey(CARDS)
        override fun write(text: String) = NSUserDefaults.standardUserDefaults.setObject(text, CARDS)
    }

    override fun now() = (clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()) / 1_000_000u).toLong()

    override fun today() = NSDateFormatter().run {
        locale = NSLocale("en_US_POSIX")
        dateFormat = "yyyy-MM-dd"
        stringFromDate(NSDate())
    }

    override fun after(delayMs: Long, run: () -> Unit): Cancel {
        val timer = NSTimer.timerWithTimeInterval(delayMs / 1000.0, repeats = false) { run() }
        NSRunLoop.mainRunLoop.addTimer(timer, NSRunLoopCommonModes)
        return Cancel(timer::invalidate)
    }

    override fun onMain(run: () -> Unit) = if (NSThread.isMainThread) run() else dispatch_async(dispatch_get_main_queue(), run)

    override fun openPage(screen: Screen, page: PageSession) {
        val wanted = when (page.plan.settings.orientation) {
            PageOrientation.AsGame -> screen.supportedInterfaceOrientations()
            PageOrientation.Upright -> UIInterfaceOrientationMaskPortrait
            PageOrientation.Sideways -> UIInterfaceOrientationMaskLandscape
        }
        val controller = AdPageController(page, inApp(wanted), { active }) {
            open.remove(page)
            page.ended()
        }
        open[page] = controller
        screen.presentViewController(controller, animated = true, completion = null)
    }

    /** iOS ends an app that shows a screen in none of the directions it allows. What its delegate says counts before its Info.plist. */
    private fun inApp(wanted: UIInterfaceOrientationMask): UIInterfaceOrientationMask {
        val app = UIApplication.sharedApplication
        val asked = NSSelectorFromString("application:supportedInterfaceOrientationsForWindow:")
        val allowed = app.delegate?.takeIf { it.respondsToSelector(asked) }?.application(app, supportedInterfaceOrientationsForWindow = window())
            ?: app.supportedInterfaceOrientationsForWindow(window())
        return (wanted and allowed).takeIf { it != 0uL } ?: allowed
    }

    /** Only when it has slid away: until then nothing else can open over the game. */
    override fun closePage(page: PageSession, closed: () -> Unit) {
        val under = open.remove(page)?.presentingViewController
        if (under == null) closed() else under.dismissViewControllerAnimated(true, closed)
    }

    /** An ad is one of the app's own screens here, so nothing says that the game is back in front if the ad does not. */
    override fun covered(screen: Screen, still: () -> Boolean) {
        after(LOOK_MS) {
            if (!still()) return@after
            if (this.screen == screen) events?.resumed(screen)
            covered(screen, still)
        }
    }

    override fun openLink(url: String) {
        val address = NSURL.URLWithString(url) ?: return log("not an address: $url")
        UIApplication.sharedApplication.openURL(address, emptyMap<Any?, Any>()) { if (!it) log("nothing on this phone opens $url") }
    }

    override suspend fun picture(url: String) = pictures.load(url)

    /** Not by "%@": after the format, Kotlin hands over C strings, and those crash it. */
    override fun log(message: String) {
        if (debug) NSLog("AdRelay: $message".replace("%", "%%"))
    }

    override fun warn(problems: List<String>) {
        if (!debug) return
        problems.forEach(::log)
        // The rules of the app itself are read before its first screen is there.
        after(LOOK_MS) { window()?.tell("AdRelay\n" + problems.joinToString("\n")) }
    }

    private fun UIWindow.tell(text: String) {
        val label = UILabel(bounds.useContents { CGRectMake(16.0, 64.0, size.width - 32, 160.0) }).apply {
            this.text = text
            numberOfLines = 0
            textColor = UIColor.whiteColor
            backgroundColor = UIColor.blackColor.colorWithAlphaComponent(.8)
        }
        addSubview(label)
        after(TELL_MS, label::removeFromSuperview)
    }

    override fun listen(events: HostEvents) {
        this.events = events
        on(UIApplicationDidBecomeActiveNotification, ::becameActive)
        on(UIApplicationWillResignActiveNotification) { active = false }
        on(UIApplicationDidEnterBackgroundNotification, events::left)
        // Too late for the first of these when the app is already in front, and in the init of a SwiftUI app there is no UIApplication yet.
        dispatch_async(dispatch_get_main_queue()) {
            if (!active && UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive) becameActive()
        }
        nw_path_monitor_set_queue(network, dispatch_get_main_queue())
        nw_path_monitor_set_update_handler(network) { connected(nw_path_get_status(it) == nw_path_status_satisfied) }
        nw_path_monitor_start(network)
    }

    private fun on(name: NSNotificationName, run: () -> Unit) {
        NSNotificationCenter.defaultCenter.addObserverForName(name, null, null) { run() }
    }

    private fun becameActive() {
        active = true
        // The library's own page coming back to the front is not the game coming back.
        screen?.takeUnless { it is AdPageController }?.let { events?.resumed(it) }
    }

    private fun connected(now: Boolean) {
        if (now == online) return
        online = now
        events?.connection(now)
    }

    private companion object {
        const val CARDS = "ad-relay.cards"
        const val LOOK_MS = 1_000L
        const val TELL_MS = 5_000L

        fun window(): UIWindow? {
            val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
            val scene = scenes.find { it.activationState == UISceneActivationStateForegroundActive } ?: scenes.firstOrNull()
            val windows = scene?.windows?.filterIsInstance<UIWindow>().orEmpty()
            return windows.find { it.isKeyWindow() } ?: windows.firstOrNull()
        }

        /** The screen that nothing lies over: only that one can open another. */
        fun UIWindow.front(): UIViewController? {
            var front = rootViewController ?: return null
            while (true) front = front.presentedViewController?.takeUnless { it.isBeingDismissed() } ?: return front
        }
    }
}
