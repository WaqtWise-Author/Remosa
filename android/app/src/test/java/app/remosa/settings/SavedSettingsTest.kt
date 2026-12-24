package app.remosa.settings

import app.remosa.core.host.ShortcutId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SavedSettingsTest {

    @Test
    fun `the blue that every phone had saved becomes orange`() {
        assertEquals(AccentColor.ORANGE, savedAccent(AccentColor.CYAN, look = null))
    }

    @Test
    fun `a colour that was chosen stays`() {
        assertEquals(AccentColor.GREEN, savedAccent(AccentColor.GREEN, look = null))
        assertEquals("blue, chosen since the change", AccentColor.CYAN, savedAccent(AccentColor.CYAN, look = LOOK))
    }

    @Test
    fun `shortcuts this version does not know are left out, and none saved is not the same as none chosen`() {
        assertEquals(setOf(ShortcutId.SAVE), savedShortcuts(setOf("SAVE", "SOMETHING_NEWER")))
        assertEquals(emptySet<ShortcutId>(), savedShortcuts(emptySet()))
        assertNull(savedShortcuts(null))
    }

    @Test
    fun `what is chosen is read back`() = runBlocking {
        val settings = SettingsRepository(RuntimeEnvironment.getApplication())
        settings.update { it.copy(accentColor = AccentColor.CYAN, shortcuts = emptySet(), sendKeysAtOnce = true) }
        // Any later change saves everything again.
        settings.update { it.copy(tapToClick = false) }

        val read = settings.preferences.first()
        assertEquals(AccentColor.CYAN, read.accentColor)
        assertEquals(emptySet<ShortcutId>(), read.shortcuts)
        assertEquals(true, read.sendKeysAtOnce)
    }
}
