package app.remosa.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import app.remosa.R
import app.remosa.core.host.HostProfile
import app.remosa.core.input.HidKeyCodes
import app.remosa.core.input.InputEvent
import app.remosa.core.input.KeyboardSession
import app.remosa.ui.screens.remote.KeyGrid
import app.remosa.ui.theme.rememberHaptics
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The on-screen keyboard as it is used: a modifier that is on has to look on, and stay looking on. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi", application = PlainApplication::class)
class KeyGridTest {

    @get:Rule
    val compose = createComposeRule()

    private val sent = mutableListOf<InputEvent>()
    private val keyboard = KeyboardSession { sent += it }
    private val winKey = HostProfile.meta.spokenName

    @Before
    fun setUp() = noAnimations()

    @Composable
    private fun Grid() {
        KeyGrid(keyboard, rememberHaptics(enabled = false))
    }

    private fun stateOf(name: String): String? =
        compose.onNodeWithContentDescription(name).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun off(name: String) = string(R.string.keys_modifier_off, name)
    private fun armed(name: String) = string(R.string.keys_modifier_armed, name)
    private fun locked(name: String) = string(R.string.keys_modifier_locked, name)

    @Test
    fun `a tapped modifier stays on until the next key uses it`() {
        compose.show { Grid() }
        assertEquals(off(winKey), stateOf(winKey))

        compose.onNodeWithContentDescription(winKey).performClick()
        compose.settle()
        assertEquals("it stays lit after the finger lifts", armed(winKey), stateOf(winKey))

        compose.onNodeWithContentDescription("q").performClick()
        compose.settle()
        assertEquals(off(winKey), stateOf(winKey))
        assertEquals(
            listOf(
                InputEvent.KeyPress(HidKeyCodes.Q, InputEvent.Modifiers(leftMeta = true)),
                InputEvent.KeyRelease(HidKeyCodes.Q, InputEvent.Modifiers(leftMeta = true)),
            ),
            sent,
        )
    }

    @Test
    fun `two quick taps lock it, and it stays locked through other keys until tapped again`() {
        compose.show { Grid() }
        compose.onNodeWithContentDescription(winKey).performClick()
        compose.onNodeWithContentDescription(winKey).performClick()
        compose.settle()
        assertEquals(locked(winKey), stateOf(winKey))

        compose.onNodeWithContentDescription("1").performClick()
        compose.settle()
        assertEquals("a lock outlives the keys pressed under it", locked(winKey), stateOf(winKey))
    }

    @Test
    fun `a touch at the very edge of a key still presses it`() {
        compose.show { Grid() }
        // The key's touch area is its whole cell, gap included, so a finger between two keys never hits nothing.
        compose.onNodeWithContentDescription("q").performTouchInput {
            down(androidx.compose.ui.geometry.Offset(1f, height / 2f))
            up()
        }
        assertEquals(
            listOf(
                InputEvent.KeyPress(HidKeyCodes.Q, InputEvent.Modifiers()),
                InputEvent.KeyRelease(HidKeyCodes.Q, InputEvent.Modifiers()),
            ),
            sent,
        )
    }

    @Test
    fun `shift changes the letters the keys show`() {
        compose.show { Grid() }
        compose.onNodeWithText("q").assertExists()

        compose.onNodeWithContentDescription(HostProfile.shift.spokenName).performClick()
        compose.settle()
        compose.onNodeWithText("Q").assertExists()
    }
}
