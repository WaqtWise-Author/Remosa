package app.remosa.ui.theme

import app.remosa.R
import app.remosa.settings.UserPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The screen shown while the app starts has the colour of the app's first frame, so nothing flashes. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SplashColorTest {

    private fun assertSplash(dark: Boolean) {
        val surface = ThemeEngine.scheme(UserPreferences().accentColor.seed(), dark).surface
        val splash = RuntimeEnvironment.getApplication().getColor(R.color.splash_background)
        assertEquals("%08X".format(surface), "%08X".format(splash))
    }

    @Test fun `by day`() = assertSplash(dark = false)

    @Test @Config(qualifiers = "night") fun `by night`() = assertSplash(dark = true)
}
