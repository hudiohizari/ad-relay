package dev.hizari.adrelay

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.net.toUri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

internal class AndroidHost(private val app: Application, private val debug: Boolean) : Host {
    private val main = Handler(Looper.getMainLooper())
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val pictures = Pictures(app)
    private var events: HostEvents? = null

    /** Activities that can be seen, those of the ad networks included, so that an ad over the game is not taken for the player leaving. */
    private val started = mutableSetOf<Activity>()

    private var toldOfRepaint = false

    override val phone = Phone("android", app.packageName)
    override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override var screen: Activity? = null
        private set
    override var online by mutableStateOf(asked(true) { connectivity.getNetworkCapabilities(connectivity.activeNetwork).hasInternet() })
        private set
    override val language: String get() = (screen ?: app).resources.configuration.locales[0].toLanguageTag()
    override val offersReport = false
    override val titleFont = FontFamily(Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Bold))

    override val store = object : Store {
        private val saved by lazy { app.getSharedPreferences("ad-relay", Context.MODE_PRIVATE) }
        override fun read() = saved.getString("cards", null)
        override fun write(text: String) = saved.edit().putString("cards", text).apply()
    }

    override fun now() = SystemClock.elapsedRealtime()

    override fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())

    override fun after(delayMs: Long, run: () -> Unit): Cancel {
        val runnable = Runnable(run)
        main.postDelayed(runnable, delayMs)
        return Cancel { main.removeCallbacks(runnable) }
    }

    override fun onMain(run: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run)
    }

    override fun openPage(screen: Screen, page: PageSession) {
        if (debug && !toldOfRepaint && screen.mayBeRepainted()) {
            toldOfRepaint = true
            warn(listOf("the theme of ${screen.javaClass.simpleName} has to set android:forceDarkAllowed to false, or some phones in dark mode make the ad label unreadable"))
        }
        AdPageActivity.next = page
        val upright = when (page.plan.settings.orientation) {
            PageOrientation.AsGame -> screen.requestedOrientation
            PageOrientation.Upright -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            PageOrientation.Sideways -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        screen.startActivity(Intent(screen, AdPageActivity::class.java).putExtra(AdPageActivity.ORIENTATION, upright))
    }

    /** Its Activity ends by itself, and Android lets another one open over it meanwhile. */
    override fun closePage(page: PageSession, closed: () -> Unit) = closed()

    override fun openLink(url: String) {
        try {
            app.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            log("nothing on this phone opens $url: ${e.message}")
        }
    }

    override suspend fun picture(url: String) = pictures.load(url)

    override fun log(message: String) {
        if (debug) Log.d(TAG, message)
    }

    override fun warn(problems: List<String>) {
        if (!debug) return
        problems.forEach { Log.w(TAG, it) }
        Toast.makeText(app, "AdRelay\n" + problems.joinToString("\n"), Toast.LENGTH_LONG).show()
    }

    override fun listen(events: HostEvents) {
        this.events = events
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                started += activity
            }

            override fun onActivityResumed(activity: Activity) {
                screen = activity
                // The library's own page coming back to the front is not the game coming back.
                if (activity !is AdPageActivity) events.resumed(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                if (screen === activity) screen = null
            }

            override fun onActivityStopped(activity: Activity) {
                started -= activity
                // One that is made anew for a change of the phone starts again at once.
                if (started.isEmpty() && !activity.isChangingConfigurations) events.left()
            }

            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        asked(Unit) {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = connected(capabilities.hasInternet())
                override fun onLost(network: Network) = connected(false)
            })
        }
    }

    /** Some phones refuse to tell about the network although the app may know; the ad networks then find out for themselves. */
    private fun <T> asked(unknown: T, ask: () -> T): T = try {
        ask()
    } catch (e: SecurityException) {
        log("the phone does not tell about its network: ${e.message}")
        unknown
    }

    private fun connected(now: Boolean) = onMain {
        if (now == online) return@onMain
        online = now
        events?.connection(now)
    }

    private companion object {
        const val TAG = "AdRelay"

        /** Android has checked that it reaches the internet, so a Wi-Fi behind a login page does not count. */
        fun NetworkCapabilities?.hasInternet() = this != null &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

/**
 * Xiaomi's forced dark mode marks the canvases of a screen that allows it. Compose takes used ones, so the marks then repaint text on the
 * page of the link cards too, whatever its own theme says.
 */
internal fun Activity.mayBeRepainted(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val set = theme.obtainStyledAttributes(intArrayOf(android.R.attr.forceDarkAllowed))
    return set.getBoolean(0, true).also { set.recycle() }
}
