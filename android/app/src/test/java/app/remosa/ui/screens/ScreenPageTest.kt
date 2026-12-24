package app.remosa.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.remosa.R
import app.remosa.core.input.InputEvent
import app.remosa.core.input.KeyboardSession
import app.remosa.core.screen.ScreenView
import app.remosa.ui.Fixtures
import app.remosa.ui.screens.screen.PcScreenActions
import app.remosa.ui.screens.screen.ScreenPage
import app.remosa.ui.theme.rememberHaptics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The PC's screen among the other pages: the picture on top, and the pad to work it with. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi", application = PlainApplication::class)
class ScreenPageTest {

    @get:Rule
    val compose = createComposeRule()

    private val sent = mutableListOf<InputEvent>()
    private val shown = mutableListOf<Int>()
    private var fullView = 0

    private val actions = object : PcScreenActions {
        override fun send(event: InputEvent) { sent += event }
        override fun watch() = Unit
        override fun stopWatching() = Unit
        override fun showMonitor(index: Int) { shown += index }
    }

    @Before
    fun setUp() = noAnimations()

    private fun show(view: ScreenView = Fixtures.screen()) = compose.show {
        ScreenPage(
            Fixtures.remoteWithScreen(), view, cursor = null, actions, KeyboardSession { sent += it },
            rememberHaptics(enabled = false), onFullView = { fullView++ },
        )
    }

    private val picture get() = compose.onNodeWithContentDescription(string(R.string.screen_description, "Desk PC"))
    private val pad get() = compose.onNodeWithContentDescription(string(R.string.pad_description))

    @Test
    fun `the pad is under the picture, with the mouse buttons`() {
        show()
        picture.assertIsDisplayed()
        pad.assertIsDisplayed()
        compose.onNodeWithContentDescription(string(R.string.pad_action_left_click)).assertIsDisplayed()
        assertTrue(picture.fetchSemanticsNode().boundsInRoot.bottom <= pad.fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    fun `the picture takes taps as it does in the full view`() {
        show()
        picture.performTouchInput { click(center) }
        compose.settle()
        val click = sent.filterIsInstance<InputEvent.ScreenPointer>().single()
        assertEquals(0.5f, click.x, 0.01f)
    }

    @Test
    fun `the full view is one touch away`() {
        show()
        compose.onNodeWithText(string(R.string.screen_full_view)).performClick()
        assertEquals(1, fullView)
    }

    @Test
    fun `another monitor is offered when there is one`() {
        show()
        compose.onNodeWithText(string(R.string.screen_monitor_of, 1, 1)).assertDoesNotExist()
    }

    @Test
    fun `the next monitor comes around again`() {
        show(Fixtures.screen(monitors = 2).copy(monitor = 1))
        compose.onNodeWithText(string(R.string.screen_monitor_of, 2, 2)).performClick()
        assertEquals(listOf(0), shown)
    }

    @Test
    fun `typing takes the pad's place under the picture`() {
        show()
        compose.onNodeWithText(string(R.string.screen_type)).performClick()
        compose.settle()
        pad.assertDoesNotExist()
        picture.assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("a")
        assertTrue(sent.isNotEmpty())

        compose.onNodeWithContentDescription(string(R.string.action_close)).performClick()
        compose.settle()
        pad.assertIsDisplayed()
    }

    @Test
    fun `without a picture the page says why`() {
        show(Fixtures.screen(app.remosa.core.screen.ScreenState.BUSY, picture = null))
        compose.onNodeWithText(string(R.string.screen_busy)).assertIsDisplayed()
        pad.assertIsDisplayed()
    }
}
