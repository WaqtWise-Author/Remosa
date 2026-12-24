package app.remosa.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import app.remosa.R
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.InputEvent
import app.remosa.core.input.InputEvent.PointerAction
import app.remosa.core.input.KeyboardSession
import app.remosa.core.screen.ScreenState
import app.remosa.core.screen.ScreenView
import app.remosa.ui.Fixtures
import app.remosa.ui.screens.remote.RemoteUiState
import app.remosa.ui.screens.screen.PcScreen
import app.remosa.ui.screens.screen.PcScreenActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land-320dpi", application = PlainApplication::class)
class PcScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val sent = mutableListOf<InputEvent>()
    private val shown = mutableListOf<Int>()
    private var closed = 0

    private val actions = object : PcScreenActions {
        override fun send(event: InputEvent) { sent += event }
        override fun watch() = Unit
        override fun stopWatching() = Unit
        override fun showMonitor(index: Int) { shown += index }
    }

    @Before
    fun setUp() = noAnimations()

    private fun show(view: ScreenView, state: RemoteUiState = Fixtures.remoteWithScreen()) = compose.show {
        PcScreen(state, view, cursor = null, actions, KeyboardSession { sent += it }, onClose = { closed++ })
    }

    private val picture get() = compose.onNodeWithContentDescription(string(R.string.screen_description, "Desk PC"))
    private fun button(label: Int, vararg args: Any) = compose.onNodeWithContentDescription(string(label, *args))
    private val pointers get() = sent.filterIsInstance<InputEvent.ScreenPointer>()

    @Test
    fun `a tap clicks the same place on the PC`() {
        show(Fixtures.screen())
        picture.performTouchInput { click(center) }
        compose.settle()
        val click = pointers.single()
        assertEquals(PointerAction.CLICK, click.action)
        assertEquals(InputEvent.Button.LEFT, click.button)
        assertEquals(0.5f, click.x, 0.01f)
        assertEquals(0.5f, click.y, 0.01f)
    }

    @Test
    fun `a long press is a right click`() {
        show(Fixtures.screen())
        picture.performTouchInput { longClick(center, 700) }
        compose.settle()
        assertEquals(InputEvent.Button.RIGHT, pointers.single().button)
    }

    @Test
    fun `beside the picture nothing is clicked`() {
        show(Fixtures.screen(picture = Fixtures.desktop(1000, 1000)))
        picture.performTouchInput { click(Offset(30f, centerY)) }
        compose.settle()
        assertTrue(sent.toString(), sent.isEmpty())
    }

    @Test
    fun `zoomed in, a click lands where the finger is, and the whole picture is one touch away`() {
        show(Fixtures.screen())
        picture.performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(250f, 0f), center + Offset(50f, 0f), center + Offset(250f, 0f))
        }
        compose.settle()
        picture.performTouchInput { click(center + Offset(200f, 0f)) }
        compose.settle()
        val zoomed = pointers.last()
        assertTrue("$zoomed", zoomed.x > 0.51f)

        button(R.string.screen_whole).performClick()
        compose.settle()
        picture.performTouchInput { click(center + Offset(200f, 0f)) }
        compose.settle()
        assertTrue("further from the middle than when zoomed", pointers.last().x > zoomed.x + 0.02f)
        button(R.string.screen_whole).assertDoesNotExist()
    }

    @Test
    fun `typing goes to the PC at once`() {
        show(Fixtures.screen())
        button(R.string.screen_keyboard).performClick()
        compose.settle()
        compose.onNode(hasSetTextAction()).performTextInput("a")
        compose.settle()
        assertTrue(sent.toString(), sent.isNotEmpty())
        // The picture is still there, and still takes clicks.
        sent.clear()
        picture.performTouchInput { click(Offset(centerX, 60f)) }
        compose.settle()
        assertEquals(1, pointers.size)
    }

    @Test
    fun `a locked PC says so and offers to type the PIN, hidden`() {
        show(Fixtures.screen(ScreenState.LOCKED))
        compose.onNodeWithText(string(R.string.screen_locked)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.screen_type_pin)).performClick()
        compose.settle()
        button(R.string.keys_show_text).assertIsDisplayed()
    }

    @Test
    fun `what keeps the picture away is said`() {
        show(Fixtures.screen(ScreenState.BUSY, picture = null))
        compose.onNodeWithText(string(R.string.screen_busy)).assertIsDisplayed()
    }

    @Test
    fun `a lost connection is said over the picture`() {
        show(Fixtures.screen(), Fixtures.remoteWithScreen(ConnectionState.Reconnecting("Desk PC", ConnectionState.Transport.WIFI, 1)))
        compose.onNodeWithText(string(R.string.remote_reconnecting)).assertIsDisplayed()
    }

    @Test
    fun `the next monitor is offered when there is one, and comes around again`() {
        show(Fixtures.screen(monitors = 2).copy(monitor = 1))
        button(R.string.screen_next_monitor, 2, 2).performClick()
        assertEquals(listOf(0), shown)
    }

    @Test
    fun `how to use it is explained`() {
        show(Fixtures.screen())
        button(R.string.screen_help).performClick()
        compose.settle()
        compose.onNodeWithText(string(R.string.screen_help_hold)).assertIsDisplayed()
    }

    @Test
    fun `the way out`() {
        show(Fixtures.screen())
        button(R.string.screen_next_monitor, 1, 1).assertDoesNotExist()
        button(R.string.screen_close).performClick()
        assertEquals(1, closed)
    }
}
