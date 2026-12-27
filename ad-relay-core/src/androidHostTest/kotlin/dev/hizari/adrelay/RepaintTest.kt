package dev.hizari.adrelay

import android.app.Activity
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RepaintTest {
    private fun mayBeRepainted(style: Int) = Robolectric.buildActivity(Activity::class.java).get().apply { setTheme(style) }.mayBeRepainted()

    @Test
    fun onlyAThemeThatForbidsForcedDarkModeIsSafe() {
        assertEquals(true, mayBeRepainted(android.R.style.Theme_Material_Light_NoActionBar))
        assertEquals(false, mayBeRepainted(R.style.AdRelayPage))
    }
}
