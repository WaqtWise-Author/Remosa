package app.remosa.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.remosa.R
import app.remosa.core.files.FileProblem
import app.remosa.core.files.FileStatus
import app.remosa.core.files.FilesView
import app.remosa.core.files.PcFile
import app.remosa.ui.Fixtures
import app.remosa.ui.screens.files.FilesActions
import app.remosa.ui.screens.files.FilesPage
import app.remosa.ui.screens.files.sizeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi", application = PlainApplication::class)
class FilesPageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val wentTo = mutableListOf<String>()
    private val opened = mutableListOf<PcFile>()
    private val actions = object : FilesActions {
        override fun showFiles() = Unit
        override fun goToFolder(path: String) { wentTo += path }
        override fun openFile(file: PcFile) { opened += file }
    }
    private var view by mutableStateOf(Fixtures.films)

    @Before
    fun setUp() = noAnimations()

    private fun show(what: FilesView = Fixtures.films) {
        view = what
        compose.show { FilesPage(view, actions) }
    }

    private fun change(to: FilesView) {
        compose.runOnUiThread { view = to }
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.settle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.settle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.settle()
    }

    private fun search(words: String) {
        compose.onNodeWithContentDescription(string(R.string.files_search)).performClick()
        compose.settle()
        compose.onNode(hasSetTextAction()).performTextInput(words)
        compose.settle()
    }

    @Test
    fun `a folder is gone into and a file is opened on the PC`() {
        show()
        compose.onNodeWithText("12 items").assertIsDisplayed()
        compose.onNodeWithText("1 item").assertIsDisplayed()
        compose.onNodeWithText("1.4 GB").assertIsDisplayed()
        tap("Series")
        assertEquals(listOf("D:\\Movies\\2026\\Series"), wentTo)
        tap("Movie night.mkv")
        assertEquals(listOf("Movie night.mkv"), opened.map { it.name })
        assertEquals(1, wentTo.size)
    }

    @Test
    fun `every step of the way leads back to it`() {
        show()
        tap("Movies")
        assertEquals(listOf("D:\\Movies"), wentTo)
    }

    @Test
    fun `the drives and folders are one tap away and the one in use is marked`() {
        show()
        compose.onNodeWithText("Downloads").assertIsDisplayed()
        tap("Downloads")
        assertEquals(listOf("C:\\Users\\Sam\\Downloads"), wentTo)
        change(view.copy(path = "C:\\Users\\Sam\\Desktop\\Work"))
        compose.onNode(androidx.compose.ui.test.hasText("Desktop") and androidx.compose.ui.test.isSelectable()).assertIsSelected()
    }

    @Test
    fun `going back goes up, and from the beginning out of the page`() {
        show()
        back()
        assertEquals(listOf("D:\\Movies"), wentTo)
        change(FilesView(Fixtures.places, path = "D:\\", entries = emptyList()))
        back()
        assertEquals("", wentTo.last())
        change(FilesView(Fixtures.places, entries = Fixtures.places))
        assertFalse(compose.runOnUiThread<Boolean> { compose.activity.onBackPressedDispatcher.hasEnabledCallbacks() })
        tap("D:")
        assertEquals("D:\\", wentTo.last())
    }

    @Test
    fun `a folder of the person that is a whole drive is listed beside it`() {
        val places = Fixtures.places.dropLast(1) + Fixtures.places.last().copy(path = "D:\\")
        show(FilesView(places, entries = places))
        tap("Downloads")
        assertEquals(listOf("D:\\"), wentTo)
    }

    @Test
    fun `searching leaves what has every word in its name`() {
        show()
        search("NIGHT mov")
        compose.onNodeWithText("Movie night.mkv").assertIsDisplayed()
        compose.onNodeWithText("Playlist.mp3").assertDoesNotExist()
        // Going back ends the search first.
        back()
        compose.onNodeWithText("Playlist.mp3").assertIsDisplayed()
        assertEquals(emptyList<String>(), wentTo)
        search("nothing like it")
        compose.onNodeWithText(string(R.string.files_none_called, "nothing like it")).assertIsDisplayed()
    }

    @Test
    fun `another folder is not searched for the old words`() {
        show()
        search("night")
        change(view.copy(path = "D:\\Movies\\2026\\Series"))
        compose.onNodeWithText("Playlist.mp3").assertIsDisplayed()
    }

    @Test
    fun `what is wrong is said, with a way to try again`() {
        show(Fixtures.films.copy(entries = null, problem = FileProblem.Refused(FileStatus.LOCKED)))
        compose.onNodeWithText(string(R.string.files_locked)).assertIsDisplayed()
        tap(string(R.string.files_try_again))
        assertEquals(listOf("D:\\Movies\\2026"), wentTo)
    }

    @Test
    fun `an empty folder says so once it is known to be`() {
        show(Fixtures.films.copy(entries = emptyList(), loading = true))
        compose.onNodeWithText(string(R.string.files_empty)).assertDoesNotExist()
        change(view.copy(loading = false))
        compose.onNodeWithText(string(R.string.files_empty)).assertIsDisplayed()
    }

    @Test
    fun `sizes read like in Explorer`() {
        val mb = 1024L * 1024
        assertEquals(
            listOf("0 KB", "1 KB", "820 KB", "1 MB", "9.4 MB", "15 MB", "1.4 GB", "2 TB"),
            listOf(0, 5, 820 * 1024L, mb, 9 * mb + 400_000, 15 * mb, 1434 * mb, 2 * mb * mb).map(::sizeText),
        )
    }
}
