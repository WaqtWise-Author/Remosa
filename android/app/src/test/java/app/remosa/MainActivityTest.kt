package app.remosa

import android.view.View
import app.remosa.ui.screens.PlainApplication
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = PlainApplication::class)
class MainActivityTest {

    /** A phone in Arabic would otherwise mirror the PC's keyboard, with Q on the right. */
    @Test
    @Config(qualifiers = "ar-ldrtl-night", fontScale = 1.5f)
    fun `the app reads from left to right in every language, and keeps the phone's other choices`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        val config = activity.resources.configuration
        assertEquals(View.LAYOUT_DIRECTION_LTR, config.layoutDirection)
        assertEquals("12 items", activity.resources.getQuantityString(R.plurals.files_items, 12, 12))
        assertEquals(1.5f, config.fontScale)
        assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_YES, config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)
    }
}
