package dev.hizari.adrelay

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance

/** The screen of the link cards. The game pauses under it, as it does under any other ad. */
internal class AdPageActivity : ComponentActivity() {
    private var inFront by mutableStateOf(false)
    private var session: PageSession? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = next.also { session = it }
        if (page == null || page.over) {
            // Android brought the page back after it had ended the app: there is no show left to go on with.
            finish()
            return
        }
        requestedOrientation = intent.getIntExtra(ORIENTATION, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        val darkIcons = page.plan.settings.darkStatusIcons ?: (page.look.colors.onPage.luminance() < .5f)
        val bars = if (darkIcons) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT) else SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        onBackPressedDispatcher.addCallback(this) { page.back() }
        setContent {
            LinkPage(page, inFront)
            LaunchedEffect(page.over) { if (page.over) finish() }
        }
    }

    override fun onResume() {
        super.onResume()
        inFront = true
    }

    override fun onPause() {
        inFront = false
        super.onPause()
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) {
            session?.ended()
            if (next === session) next = null
        }
        super.onDestroy()
    }

    internal companion object {
        const val ORIENTATION = "orientation"

        /** The page to draw. It holds no Activity, and is let go when its screen ends. */
        var next: PageSession? = null
    }
}
