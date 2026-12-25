package app.remosa.ui.screens

import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import app.remosa.R
import app.remosa.core.host.ShortcutId
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.HidKeyCodes
import app.remosa.core.input.InputEvent
import app.remosa.core.input.KeyboardSession
import app.remosa.settings.UserPreferences
import app.remosa.ui.Fixtures
import app.remosa.ui.screens.remote.RemoteActions
import app.remosa.ui.screens.remote.RemoteScreen
import app.remosa.ui.screens.remote.RemoteUiState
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
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi", application = PlainApplication::class)
class RemoteScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val sent = mutableListOf<InputEvent>()
    private var disconnected = 0
    private var wentToDevices = 0
    private var pasted = 0
    private val shortcutChoices = mutableListOf<Pair<ShortcutId, Boolean>>()

    private val actions = object : RemoteActions {
        override fun send(event: InputEvent) { sent += event }
        override fun disconnect() { disconnected++ }
        override fun pasteFromPhone() { pasted++ }
        override fun copyFromPc() {}
        override fun copyPcClipboardToPhone() {}
        override fun dismissPcClipboard() {}
        override fun mediaVisible(visible: Boolean) {}
        override fun showShortcut(id: ShortcutId, shown: Boolean) { shortcutChoices += id to shown }
        val woken = mutableListOf<app.remosa.core.trust.DeviceEntry>()
        var wakesDismissed = 0
        override fun wake(entry: app.remosa.core.trust.DeviceEntry) { woken += entry }
        override fun dismissWake() { wakesDismissed++ }
    }

    /** The keyboard shares the same record of what was sent as everything else. */
    private val keyboard = KeyboardSession { sent += it }

    @Before
    fun setUp() = noAnimations()

    private fun show(state: RemoteUiState) =
        compose.show {
            RemoteScreen(state, actions, keyboard, onGoToDevices = { wentToDevices++ }, screenPage = { Text(SCREEN_PAGE) }, filesPage = { Text(FILES_PAGE) })
        }

    private fun openTab(label: Int) {
        compose.onNodeWithText(string(label)).performClick()
        compose.settle()
    }

    /**
     * Clicks by the control's own click action, so that a control scrolled out of view (it is
     * not on screen, but it is there) can be used. Scrolling in a test with a frozen clock would
     * never finish.
     */
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.activate() {
        val click = fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action
        compose.runOnUiThread { click?.invoke() }
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.settle()
    }

    private fun tap(usage: Int, mods: InputEvent.Modifiers = InputEvent.Modifiers.EMPTY) =
        listOf(InputEvent.KeyPress(usage, mods), InputEvent.KeyRelease(usage, mods))

    // ── A PC that sleeps ─────────────────────────────────────────────

    private val asleep = RemoteUiState(
        connection = ConnectionState.Failed(Fixtures.tower.name, ConnectionState.Transport.WIFI, app.remosa.core.input.FailureReason.ASLEEP),
        asleep = Fixtures.tower,
    )

    @Test
    fun `a sleeping PC leaves one thing to do, which is to wake it`() {
        show(asleep)
        compose.onNodeWithText(string(R.string.failure_asleep_title, Fixtures.tower.name)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.remote_mode_media)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.remote_wake, Fixtures.tower.name)).performClick()
        assertEquals(listOf(Fixtures.tower), actions.woken)
        assertTrue(sent.isEmpty())
        compose.onNodeWithText(string(R.string.remote_go_to_devices)).performClick()
        assertEquals(1, wentToDevices)
    }

    @Test
    fun `a sleeping PC that never said how to wake it has no such button`() {
        show(asleep.copy(asleep = Fixtures.tower.copy(wakeAddresses = emptyList())))
        compose.onNodeWithText(string(R.string.remote_wake, Fixtures.tower.name)).assertDoesNotExist()
    }

    @Test
    fun `waking can be watched and stopped from the remote`() {
        show(RemoteUiState(wake = app.remosa.connection.WakeState.Waking(Fixtures.tower)))
        compose.onNodeWithText(string(R.string.remote_waking, Fixtures.tower.name)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.devices_wake_stop)).performClick()
        assertEquals(1, actions.wakesDismissed)
    }

    @Test
    fun `a PC that did not wake says what to check and can be tried again from the remote`() {
        show(RemoteUiState(wake = app.remosa.connection.WakeState.NoAnswer(Fixtures.tower)))
        compose.onNodeWithText(string(R.string.devices_wake_failed_title, Fixtures.tower.name)).assertExists()
        compose.onNodeWithText(string(R.string.devices_wake_help_1)).assertExists()
        compose.onNodeWithText(string(R.string.remote_wake, Fixtures.tower.name)).activate()
        assertEquals(listOf(Fixtures.tower), actions.woken)
    }

    // ── Shell ────────────────────────────────────────────────────────

    /** On a phone the chip is a dot and an icon, so that the pad gets the room. */
    private val chip get() = compose.onNodeWithContentDescription("Desk PC")

    @Test
    fun `the connection chip leads to the PC's name and its latency`() {
        show(Fixtures.remote())
        chip.assertIsDisplayed().performClick()
        compose.settle()
        compose.onNodeWithText("Desk PC").assertExists()
        compose.onNodeWithText(string(R.string.devices_latency, 4), substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-240dpi")
    fun `where there is room the chip names the PC itself`() {
        show(Fixtures.remote())
        compose.onNodeWithText("Desk PC").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.devices_latency, 4)).assertIsDisplayed()
    }

    @Test
    fun `one row of controls stands above the pad, which has the rest`() {
        show(Fixtures.remoteWithScreen())
        val pad = compose.onNodeWithContentDescription(string(R.string.pad_description)).fetchSemanticsNode().boundsInRoot
        val density = compose.density.density
        assertTrue("the pad begins at ${pad.top / density} dp", pad.top / density <= 76f)
    }

    /** The name of a page is written in full: as wide as it is on its own. */
    private fun assertNamesWhole() {
        for (label in listOf(R.string.remote_mode_pad, R.string.remote_mode_keys, R.string.remote_mode_commands, R.string.remote_mode_media, R.string.remote_mode_files, R.string.remote_screen)) {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(string(label), useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val text = results.single()
            val room = text.layoutInput.constraints.maxWidth
            assertTrue("${string(label)} needs ${text.multiParagraph.maxIntrinsicWidth} and has $room", text.multiParagraph.maxIntrinsicWidth <= room)
        }
    }

    @Test
    fun `the names of the pages are whole on an ordinary phone`() {
        show(Fixtures.remoteWithEverything())
        assertNamesWhole()
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-420dpi")
    fun `the names of the pages are whole on a narrow phone`() {
        show(Fixtures.remoteWithEverything())
        assertNamesWhole()
    }

    @Test
    @Config(fontScale = 1.5f)
    fun `the names of the pages are whole with large letters`() {
        show(Fixtures.remoteWithEverything())
        assertNamesWhole()
    }

    @Test
    fun `the page that is open is marked`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_media)
        compose.onNodeWithText(string(R.string.remote_mode_media)).assertIsSelected()
        compose.onNodeWithText(string(R.string.remote_mode_pad)).assertIsNotSelected()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-420dpi")
    fun `held sideways every page can be reached`() {
        show(Fixtures.remoteWithEverything())
        for (label in listOf(R.string.remote_mode_pad, R.string.remote_mode_keys, R.string.remote_mode_commands, R.string.remote_mode_media, R.string.remote_screen)) {
            compose.onNodeWithText(string(label)).assertIsDisplayed()
        }
    }

    @Test
    fun `the gestures are explained behind the chip`() {
        show(Fixtures.remote())
        chip.performClick()
        compose.settle()
        compose.onNodeWithText(string(R.string.pad_gestures_title)).performClick()
        compose.settle()
        compose.onNodeWithText(string(R.string.pad_gesture_move)).assertExists()
    }

    @Test
    fun `the screen is offered when the PC can show it, and only then`() {
        show(Fixtures.remoteWithScreen())
        openTab(R.string.remote_screen)
        compose.onNodeWithText(SCREEN_PAGE).assertIsDisplayed()
    }

    @Test
    fun `the files are offered when the PC can list them, and only then`() {
        show(Fixtures.remoteWithEverything())
        openTab(R.string.remote_mode_files)
        compose.onNodeWithText(FILES_PAGE).assertIsDisplayed()
        assertTrue(!Fixtures.remoteWithScreen().filesAvailable)
        assertTrue(!Fixtures.remoteWithEverything(ConnectionState.Connected("Desk PC", ConnectionState.Transport.BLUETOOTH)).filesAvailable)
    }

    @Test
    fun `an older PC has no files to offer`() {
        show(Fixtures.remoteWithScreen())
        compose.onNodeWithText(string(R.string.remote_mode_files)).assertDoesNotExist()
    }

    @Test
    fun `an older PC, or one over Bluetooth, has no screen to offer`() {
        assertTrue(!Fixtures.remote().screenAvailable)
        assertTrue(!Fixtures.remoteWithScreen(ConnectionState.Connected("Desk PC", ConnectionState.Transport.BLUETOOTH)).screenAvailable)
        show(Fixtures.remote())
        compose.onNodeWithText(string(R.string.remote_screen)).assertDoesNotExist()
    }

    @Test
    fun `without a connection the remote points back to the devices`() {
        show(Fixtures.remote(connection = ConnectionState.Disconnected))
        compose.onNodeWithText(string(R.string.remote_not_connected_title)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.remote_go_to_devices)).performClick()
        assertEquals(1, wentToDevices)
    }

    @Test
    fun `a failed connection explains why on the remote too`() {
        val failed = ConnectionState.Failed("Desk PC", ConnectionState.Transport.WIFI, app.remosa.core.input.FailureReason.CONNECTION_LOST)
        show(Fixtures.remote(connection = failed))
        compose.onNodeWithText(string(R.string.failure_lost_title, "Desk PC")).assertIsDisplayed()
    }

    @Test
    fun `while reconnecting the controls are covered and say why`() {
        show(Fixtures.remote(connection = ConnectionState.Reconnecting("Desk PC", ConnectionState.Transport.WIFI, 2)))
        compose.onNodeWithText(string(R.string.remote_reconnecting)).assertIsDisplayed()
    }

    @Test
    fun `the connection details can end the connection`() {
        show(Fixtures.remote())
        chip.performClick()
        compose.settle()
        compose.onNodeWithText(string(R.string.devices_disconnect)).performClick()
        assertEquals(1, disconnected)
    }

    @Test
    fun `there is a page for each kind of control`() {
        show(Fixtures.remoteWithScreen())
        compose.onNodeWithContentDescription(string(R.string.pad_description)).assertIsDisplayed()

        openTab(R.string.remote_mode_keys)
        compose.onNodeWithContentDescription("q").assertIsDisplayed()

        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.keys_section_shortcuts)).assertIsDisplayed()

        openTab(R.string.remote_mode_media)
        compose.onNodeWithText(string(R.string.media_volume)).assertIsDisplayed()

        openTab(R.string.remote_mode_pad)
        compose.onNodeWithContentDescription(string(R.string.pad_description)).assertIsDisplayed()
    }

    // ── Mouse buttons ────────────────────────────────────────────────

    @Test
    fun `the left button goes down and up like a real one`() {
        show(Fixtures.remote())
        compose.onNodeWithContentDescription(string(R.string.pad_action_left_click)).performClick()
        assertEquals(
            listOf<InputEvent>(
                InputEvent.MouseButton(InputEvent.Button.LEFT, true),
                InputEvent.MouseButton(InputEvent.Button.LEFT, false),
            ),
            sent.filterIsInstance<InputEvent.MouseButton>(),
        )
    }

    @Test
    fun `the mouse buttons can be hidden`() {
        show(Fixtures.remote(preferences = app.remosa.settings.UserPreferences(showTouchpadButtons = false)))
        compose.onNodeWithContentDescription(string(R.string.pad_action_left_click)).assertDoesNotExist()
    }

    // ── Keyboard ─────────────────────────────────────────────────────

    private val typingField get() = compose.onNodeWithContentDescription(string(R.string.keys_field_description))

    @Test
    fun `typed text is sent as it is typed`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_keys)
        typingField.performTextInput("hello")
        assertEquals(listOf<InputEvent>(InputEvent.TextInput("hello")), sent)
    }

    @Test
    fun `autocorrect becomes backspaces and the new ending`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_keys)
        typingField.performTextInput("hello")
        sent.clear()

        typingField.performTextReplacement("help")
        assertEquals(tap(HidKeyCodes.BACKSPACE) + tap(HidKeyCodes.BACKSPACE) + InputEvent.TextInput("p"), sent)
    }

    @Test
    fun `a latched control key turns the next letter into a shortcut`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_keys)
        compose.onNodeWithContentDescription("Control").performClick()
        compose.settle()
        typingField.performTextInput("c")
        assertEquals(tap(HidKeyCodes.C, InputEvent.Modifiers(leftCtrl = true)), sent)
    }

    @Test
    fun `Enter sends the line and the field starts afresh`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_keys)
        typingField.performTextInput("ls\n")
        assertEquals(listOf<InputEvent>(InputEvent.TextInput("ls\n")), sent)
        compose.settle() // the field empties itself

        // Nothing is left in the field to be compared with the next line.
        sent.clear()
        typingField.performTextInput("a")
        assertEquals(listOf<InputEvent>(InputEvent.TextInput("a")), sent)
    }

    @Test
    fun `the bar above the phone's keyboard sends keys and takes part in chords`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_keys)

        compose.onNodeWithContentDescription("Tab").performClick()
        assertEquals(tap(HidKeyCodes.TAB), sent)

        // Win, then a letter typed on the phone's own keyboard: Win+Q.
        sent.clear()
        compose.onNodeWithContentDescription("Windows").performClick()
        compose.settle()
        typingField.performTextInput("q")
        assertEquals(tap(HidKeyCodes.Q, InputEvent.Modifiers(leftMeta = true)), sent)
    }

    @Test
    fun `the keyboard page is a whole keyboard, with no shortcuts and no menu`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_keys)
        compose.onNodeWithContentDescription("F12").assertIsDisplayed()
        compose.onNodeWithContentDescription("PrtSc").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.shortcut_copy)).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(R.string.action_more)).assertDoesNotExist()
    }

    @Test
    fun `text typed on the line reaches the PC before a key of the keyboard`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_keys)
        // A word the phone's keyboard may still change is held back until something follows it.
        typingField.performTextInput("dir")
        compose.onNodeWithContentDescription("Enter").performClick()
        assertEquals(listOf<InputEvent>(InputEvent.TextInput("dir")) + tap(HidKeyCodes.ENTER), sent)
    }

    @Test
    fun `a modifier that is still on is shown on the other tabs, and one tap lets go`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_keys)
        compose.onNodeWithContentDescription("Control").performClick()
        compose.settle()

        openTab(R.string.remote_mode_pad)
        compose.onNodeWithText(string(R.string.keys_chord_active, "Ctrl")).assertIsDisplayed()

        compose.onNodeWithContentDescription(string(R.string.keys_release_modifiers)).performClick()
        compose.settle()
        compose.onNodeWithText(string(R.string.keys_chord_active, "Ctrl")).assertDoesNotExist()
        assertTrue(!keyboard.hasModifiers)
    }

    @Test
    fun `the shortcuts send the keys Windows uses`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.shortcut_copy)).activate()
        assertEquals(tap(HidKeyCodes.C, InputEvent.Modifiers(leftCtrl = true)), sent)
    }

    @Test
    fun `only the chosen shortcuts are shown`() {
        show(Fixtures.remote(preferences = UserPreferences(shortcuts = setOf(ShortcutId.SAVE, ShortcutId.REFRESH))))
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.shortcut_save)).assertExists()
        compose.onNodeWithText(string(R.string.shortcut_refresh)).assertExists()
        compose.onNodeWithText(string(R.string.shortcut_copy)).assertDoesNotExist()
    }

    @Test
    fun `at first the shortcuts are the few that everyone uses`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.shortcut_undo)).assertExists()
        compose.onNodeWithText(string(R.string.shortcut_close_tab)).assertDoesNotExist()
    }

    @Test
    fun `the shortcuts to show are chosen from a list of all of them`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.keys_choose_shortcuts)).performClick()
        compose.settle()
        compose.activate(compose.onNodeWithText(string(R.string.shortcut_find)))
        compose.activate(compose.onNode(hasText(string(R.string.shortcut_copy)) and isToggleable()))
        assertEquals(listOf(ShortcutId.FIND to true, ShortcutId.COPY to false), shortcutChoices)
    }

    @Test
    fun `clipboard buttons only appear where the clipboard can be shared`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.keys_paste_phone)).assertExists()
        // Below the keyboard, off the first screenful: use the node's own click action.
        compose.activate(compose.onNodeWithText(string(R.string.keys_paste_phone)))
        assertEquals(1, pasted)
    }

    @Test
    fun `over bluetooth there is no clipboard and the limits are stated`() {
        show(Fixtures.remote(connection = ConnectionState.Connected("PC", ConnectionState.Transport.BLUETOOTH)))
        openTab(R.string.remote_mode_keys)
        compose.onNodeWithText(string(R.string.keys_bt_limits)).assertIsDisplayed()
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.keys_paste_phone)).assertDoesNotExist()
    }

    // ── Media ────────────────────────────────────────────────────────

    @Test
    fun `media buttons send media commands`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_media)
        compose.onNodeWithContentDescription(string(R.string.media_play_pause)).performClick()
        compose.onNodeWithContentDescription(string(R.string.media_next)).performClick()
        compose.onNodeWithContentDescription(string(R.string.media_previous)).performClick()
        assertEquals(
            listOf<InputEvent>(
                InputEvent.MediaCommand(InputEvent.MediaAction.PLAY_PAUSE),
                InputEvent.MediaCommand(InputEvent.MediaAction.NEXT),
                InputEvent.MediaCommand(InputEvent.MediaAction.PREV),
            ),
            sent,
        )
    }

    @Test
    fun `volume buttons send volume commands`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_media)
        compose.onNodeWithContentDescription(string(R.string.media_volume_up)).performClick()
        compose.onNodeWithContentDescription(string(R.string.media_mute)).performClick()
        assertTrue(sent.containsAll(listOf(InputEvent.VolumeCommand(InputEvent.VolumeDirection.UP), InputEvent.VolumeCommand(InputEvent.VolumeDirection.MUTE))))
    }

    @Test
    fun `rewind and forward press the arrow keys, which is how MPC-HC skips`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_media)
        compose.onNodeWithContentDescription(string(R.string.media_rewind)).performClick()
        compose.onNodeWithContentDescription(string(R.string.media_forward)).performClick()
        assertEquals(tap(HidKeyCodes.LEFT) + tap(HidKeyCodes.RIGHT), sent)
    }

    @Test
    fun `one button goes to full screen and back`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_media)
        compose.onNodeWithText(string(R.string.media_full_screen)).performClick()
        assertEquals(tap(HidKeyCodes.ENTER, InputEvent.Modifiers(leftAlt = true)), sent)
    }

    @Test
    fun `close window asks the PC, which knows what is open`() {
        show(Fixtures.remoteWithEverything())
        openTab(R.string.remote_mode_media)
        compose.onNodeWithText(string(R.string.media_close_window)).performClick()
        assertEquals(listOf<InputEvent>(InputEvent.LaunchAction(InputEvent.SystemAction.CLOSE_WINDOW)), sent)
    }

    @Test
    fun `a PC that cannot close a window safely is not asked to`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_media)
        compose.onNodeWithText(string(R.string.media_full_screen)).assertExists()
        compose.onNodeWithText(string(R.string.media_close_window)).assertDoesNotExist()
    }

    @Test
    fun `the media buttons are in the middle of the page`() {
        show(Fixtures.remoteWithEverything())
        openTab(R.string.remote_mode_media)
        val top = compose.onNodeWithContentDescription(string(R.string.media_play_pause)).fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNodeWithText(string(R.string.media_close_window)).fetchSemanticsNode().boundsInRoot.bottom
        val density = compose.density.density
        val page = compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom / density
        val above = top / density - 72
        val below = page - 12 - bottom / density
        assertTrue("above $above dp, below $below dp", kotlin.math.abs(above - below) < 32)
    }

    @Test
    fun `there is nothing about slides, subtitles or what is playing`() {
        show(Fixtures.remote(nowPlaying = true))
        openTab(R.string.remote_mode_media)
        compose.onNodeWithText("Midnight City").assertDoesNotExist()
        compose.onNodeWithText("Slides").assertDoesNotExist()
    }

    // ── The PC itself ────────────────────────────────────────────────

    @Test
    fun `over wifi every system action is offered`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.action_task_view)).assertExists()
        compose.onNodeWithText(string(R.string.action_task_manager)).assertExists()
        compose.onNodeWithText(string(R.string.action_browser)).assertExists()
    }

    @Test
    fun `over bluetooth only actions with a shortcut are offered`() {
        show(
            Fixtures.remote(
                connection = ConnectionState.Connected("Office laptop", ConnectionState.Transport.BLUETOOTH),
                nowPlaying = false,
            ),
        )
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.action_lock)).assertExists()
        compose.onNodeWithText(string(R.string.action_browser)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.action_file_manager)).assertExists()
    }

    private fun asked(action: InputEvent.SystemAction) = sent.contains(InputEvent.LaunchAction(action))

    @Test
    fun `the PC sleeps and hibernates at one tap`() {
        show(Fixtures.remoteWithEverything())
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.power_sleep)).activate()
        assertTrue(asked(InputEvent.SystemAction.SLEEP))
        compose.onNodeWithText(string(R.string.power_hibernate)).activate()
        assertTrue(asked(InputEvent.SystemAction.HIBERNATE))
    }

    @Test
    fun `restarting and shutting down are asked about first`() {
        show(Fixtures.remoteWithEverything())
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.power_shut_down)).activate()
        compose.onNodeWithText(string(R.string.power_shut_down_title, "Desk PC")).assertExists()
        assertTrue(sent.isEmpty())
        compose.onNodeWithText(string(R.string.action_cancel)).activate()
        assertTrue(sent.isEmpty())

        compose.onNodeWithText(string(R.string.power_restart)).activate()
        compose.onNodeWithText(string(R.string.power_restart_title, "Desk PC")).assertExists()
        compose.onNode(hasText(string(R.string.power_restart)) and hasAnyAncestor(isDialog())).activate()
        assertEquals(listOf<InputEvent>(InputEvent.LaunchAction(InputEvent.SystemAction.RESTART)), sent)
        compose.onNodeWithText(string(R.string.power_restart_title, "Desk PC")).assertDoesNotExist()
    }

    @Test
    fun `hibernation that is off in Windows says how to switch it on`() {
        val pc = Fixtures.remoteWithEverything()
        show(pc.copy(hostInfo = pc.hostInfo.copy(capabilities = pc.hostInfo.capabilities.copy(hibernate = false))))
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.power_hibernate)).activate()
        compose.onNodeWithText(string(R.string.power_hibernate_off_title)).assertExists()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `an older PC has no power buttons`() {
        show(Fixtures.remoteWithScreen())
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.power_shut_down)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.power_sleep)).assertDoesNotExist()
    }

    @Test
    fun `locking the screen is always possible`() {
        show(Fixtures.remote())
        openTab(R.string.remote_mode_commands)
        compose.onNodeWithText(string(R.string.action_lock)).activate()
        assertTrue(sent.contains(InputEvent.LockScreen))
    }

    private companion object {
        const val SCREEN_PAGE = "the screen page"
        const val FILES_PAGE = "the files page"
    }
}
