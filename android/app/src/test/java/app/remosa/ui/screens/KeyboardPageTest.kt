package app.remosa.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.remosa.R
import app.remosa.core.input.KeyboardSession
import app.remosa.ui.Fixtures
import app.remosa.ui.screens.remote.KeyboardTab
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

/** The keyboard page makes room for the phone's own keyboard while that is open. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi", application = PlainApplication::class)
class KeyboardPageTest {

    @get:Rule
    val compose = createComposeRule()

    private val line get() = compose.onNodeWithContentDescription(string(R.string.keys_field_description))
    private var phoneKeyboard by mutableStateOf(false)

    @Before
    fun setUp() = noAnimations()

    private fun open() = compose.show {
        KeyboardTab(Fixtures.remote(), KeyboardSession { }, rememberHaptics(enabled = false), phoneKeyboardOpen = phoneKeyboard)
    }

    @Test
    fun `the PC keyboard fills the page below the line`() {
        open()
        val density = compose.density.density
        val space = compose.onNodeWithContentDescription("Space").fetchSemanticsNode().boundsInRoot
        val page = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals("the last row ends where the page does", page.bottom / density, space.bottom / density, 2f)
        assertTrue("a key is ${space.height / density} dp high", space.height / density > 60)
    }

    @Test
    fun `while the phone's keyboard is open its missing keys stand right above it, and the line keeps the cursor`() {
        open()
        line.performClick()
        compose.settle()
        phoneKeyboard = true
        compose.settle()

        compose.onNodeWithContentDescription("q").assertDoesNotExist()
        compose.onNodeWithContentDescription(string(R.string.keys_function_keys)).assertIsDisplayed()
        line.assertIsDisplayed().assertIsFocused()
        val gap = compose.onNodeWithContentDescription("Esc").fetchSemanticsNode().boundsInRoot.top - line.fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("the line is $gap above the keys", gap / compose.density.density in 0f..30f)

        phoneKeyboard = false
        compose.settle()
        compose.onNodeWithContentDescription("q").assertIsDisplayed()
    }
}
