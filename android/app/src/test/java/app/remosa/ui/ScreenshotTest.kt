package app.remosa.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import app.remosa.connection.BluetoothAvailability
import app.remosa.connection.PairingUiState
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.FailureReason
import app.remosa.core.input.InputEvent
import app.remosa.core.files.FileProblem
import app.remosa.core.files.FileStatus
import app.remosa.core.files.FilesView
import app.remosa.core.input.KeyboardSession
import app.remosa.ui.screens.files.FilesActions
import app.remosa.ui.screens.files.FilesPage
import app.remosa.core.screen.ScreenCursor
import app.remosa.core.screen.ScreenState
import app.remosa.core.screen.ScreenView
import app.remosa.settings.AccentColor
import app.remosa.connection.WakeState
import app.remosa.settings.ThemeMode
import app.remosa.settings.UserPreferences
import app.remosa.ui.screens.devices.AddDeviceContent
import app.remosa.ui.screens.devices.AddTab
import app.remosa.ui.screens.devices.DevicesActions
import app.remosa.ui.screens.devices.DevicesScreen
import app.remosa.ui.screens.devices.DevicesUiState
import app.remosa.ui.screens.devices.PairingSheetContent
import app.remosa.ui.screens.onboarding.OnboardingScreen
import app.remosa.ui.screens.remote.RemoteActions
import app.remosa.ui.screens.remote.RemoteScreen
import app.remosa.ui.screens.remote.RemoteUiState
import app.remosa.ui.screens.remote.KeyboardTab
import app.remosa.ui.screens.screen.PcScreen
import app.remosa.ui.screens.screen.ScreenPage
import app.remosa.ui.theme.rememberHaptics
import app.remosa.ui.screens.screen.PcScreenActions
import app.remosa.ui.screens.settings.AboutScreen
import app.remosa.ui.screens.settings.AppearanceSettingsScreen
import app.remosa.ui.screens.settings.ConnectionSettingsScreen
import app.remosa.ui.screens.settings.PrivacySettingsScreen
import app.remosa.ui.screens.settings.SettingsActions
import app.remosa.ui.screens.settings.GesturesScreen
import app.remosa.ui.screens.settings.SettingsHomeScreen
import app.remosa.ui.screens.settings.TouchpadSettingsScreen
import app.remosa.ui.theme.RemosaTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w411dp-h891dp-normal-long-notround-any-320dpi-keyshidden-nonav"
private const val PHONE_LANDSCAPE = "w891dp-h411dp-normal-long-notround-land-any-320dpi-keyshidden-nonav"
private const val TABLET = "w800dp-h1280dp-large-notlong-notround-any-240dpi-keyshidden-nonav"

/**
 * Pictures of every screen, in light and dark and in the awkward shapes (landscape, tablet),
 * produced with real rendering and no device: every screen has to draw without failing.
 *
 * `./gradlew recordRoborazziDebug` also saves them, in `app/build/screenshots`, to look at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE, application = Application::class)
@OptIn(ExperimentalMaterial3Api::class)
class ScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun noAnimations() {
        // The same switch a person turns off in Developer options: nothing animates, nothing loops.
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        compose.mainClock.autoAdvance = false
    }

    private fun shot(
        name: String,
        dark: Boolean = false,
        accent: AccentColor = AccentColor.ORANGE,
        interact: () -> Unit = {},
        /** With the dialog that is open over the page. */
        wholeScreen: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            RemosaTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, accent = accent) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(1_500)
        interact()
        compose.mainClock.advanceTimeBy(1_500)
        val file = "build/screenshots/$name.png"
        if (wholeScreen) captureScreenRoboImage(file) else compose.onRoot().captureRoboImage(file)
    }

    private fun openTab(label: String) = { compose.onNodeWithText(label).performClick(); Unit }

    // ── Devices ──────────────────────────────────────────────────────

    @Test fun devices_list() = shot("devices-list") {
        DevicesScreen(Fixtures.devicesList, DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    @Test fun devices_waking() = shot("devices-waking") {
        DevicesScreen(Fixtures.devicesList.copy(wake = WakeState.Waking(Fixtures.tower)), DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    @Test fun devices_list_dark() = shot("devices-list-dark", dark = true) {
        DevicesScreen(Fixtures.devicesList, DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    @Test fun devices_connected() = shot("devices-connected") {
        DevicesScreen(Fixtures.devicesConnected, DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    @Test fun devices_empty() = shot("devices-empty") {
        DevicesScreen(DevicesUiState(searching = true), DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    @Test fun devices_unreachable() = shot("devices-unreachable") {
        val failed = ConnectionState.Failed("Desk PC", ConnectionState.Transport.WIFI, FailureReason.UNREACHABLE)
        DevicesScreen(Fixtures.devicesList.copy(connection = failed), DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    @Test fun devices_reconnecting() = shot("devices-reconnecting") {
        val state = ConnectionState.Reconnecting("Desk PC", ConnectionState.Transport.WIFI, 2)
        DevicesScreen(Fixtures.devicesList.copy(connection = state, activeId = "KEY-DESK"), DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    // ── The PC's screen ──────────────────────────────────────────────

    private val screenActions = object : PcScreenActions {
        override fun send(event: InputEvent) = Unit
        override fun watch() = Unit
        override fun stopWatching() = Unit
        override fun showMonitor(index: Int) = Unit
    }

    @Composable
    private fun Screen(view: ScreenView, state: RemoteUiState = Fixtures.remoteWithScreen()) =
        PcScreen(state, view, ScreenCursor(1, true, 0.45f, 0.4f), screenActions, KeyboardSession {}, onClose = {})

    @Config(qualifiers = PHONE_LANDSCAPE)
    @Test fun screen_landscape() = shot("screen-landscape") { Screen(Fixtures.screen(monitors = 2)) }

    @Test fun screen_portrait() = shot("screen-portrait") { Screen(Fixtures.screen(picture = Fixtures.desktop(1080, 1920))) }

    @Config(qualifiers = PHONE_LANDSCAPE)
    @Test fun screen_zoomed() = shot("screen-zoomed", interact = {
        compose.onNodeWithContentDescription("The screen of Desk PC").performTouchInput {
            pinch(center - Offset(40f, 0f), center - Offset(200f, 0f), center + Offset(40f, 0f), center + Offset(200f, 0f))
        }
        compose.waitForIdle()
    }) { Screen(Fixtures.screen()) }

    @Config(qualifiers = PHONE_LANDSCAPE)
    @Test fun screen_typing() = shot("screen-typing", interact = {
        compose.onNodeWithContentDescription("Keyboard").performClick()
    }) { Screen(Fixtures.screen()) }

    @Config(qualifiers = PHONE_LANDSCAPE)
    @Test fun screen_locked() = shot("screen-locked") { Screen(Fixtures.screen(ScreenState.LOCKED)) }

    @Config(qualifiers = PHONE_LANDSCAPE)
    @Test fun screen_waiting() = shot("screen-waiting") { Screen(ScreenView(watching = true)) }

    @Test fun remote_screen() = shot("remote-screen", interact = openTab("Screen"), content = remote(Fixtures.remoteWithEverything()))

    @Test fun remote_screen_locked() =
        shot("remote-screen-locked", interact = openTab("Screen"), content = remote(Fixtures.remoteWithEverything(), Fixtures.screen(ScreenState.LOCKED)))

    @Config(qualifiers = PHONE_LANDSCAPE)
    @Test fun remote_screen_landscape() = shot("remote-screen-landscape", interact = openTab("Screen"), content = remote(Fixtures.remoteWithEverything()))

    @Test fun pairing_verify() = shot("pairing-verify") { SheetOver { PairingSheetContent(Fixtures.verify, {}, {}, {}) } }

    @Test fun pairing_verify_dark() = shot("pairing-verify-dark", dark = true) { SheetOver { PairingSheetContent(Fixtures.verify, {}, {}, {}) } }

    @Test fun pairing_key_changed() = shot("pairing-key-changed") { SheetOver { PairingSheetContent(Fixtures.keyChanged, {}, {}, {}) } }

    @Test fun pairing_not_paired() = shot("pairing-not-paired") {
        SheetOver { PairingSheetContent(PairingUiState.Failed("Desk PC", FailureReason.NOT_PAIRED), {}, {}, {}) }
    }

    @Test fun add_address() = shot("add-address") {
        SheetOver { AddDeviceContent(AddTab.ADDRESS, {}, emptyList(), BluetoothAvailability.READY, { _, _ -> }, {}) }
    }

    @Test fun add_bluetooth() = shot("add-bluetooth") {
        SheetOver { AddDeviceContent(AddTab.BLUETOOTH, {}, Fixtures.bluetoothDevices, BluetoothAvailability.READY, { _, _ -> }, {}) }
    }

    /** Draws [content] the way a bottom sheet does: over a dimmed screen, with the handle on top. */
    @Composable
    private fun SheetOver(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)), contentAlignment = Alignment.BottomCenter) {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    BottomSheetDefaults.DragHandle()
                    content()
                }
            }
        }
    }

    // ── The QR scanner ───────────────────────────────────────────────

    private fun scan(access: app.remosa.ui.screens.scan.CameraAccess, problem: app.remosa.ui.screens.scan.ScanProblem? = null) = @Composable {
        app.remosa.ui.screens.scan.ScanScreen(
            access = access,
            problem = problem,
            onAllow = {},
            onOpenSettings = {},
            onClose = {},
            // A stand-in for the camera's picture: a dim, plain surface.
            camera = { modifier -> Box(modifier.background(Color(0xFF2B3238))) },
        )
    }

    @Test fun scan_camera() = shot("scan-camera", dark = true, content = scan(app.remosa.ui.screens.scan.CameraAccess.GRANTED))

    @Test fun scan_not_a_code() = shot(
        "scan-problem",
        dark = true,
        content = scan(app.remosa.ui.screens.scan.CameraAccess.GRANTED, app.remosa.ui.screens.scan.ScanProblem.NOT_REMOSA),
    )

    @Test fun scan_allow_camera() = shot("scan-permission", content = scan(app.remosa.ui.screens.scan.CameraAccess.NEEDED))

    @Test fun scan_camera_denied() = shot("scan-denied", content = scan(app.remosa.ui.screens.scan.CameraAccess.DENIED))

    // ── Remote ───────────────────────────────────────────────────────

    private fun remote(state: RemoteUiState, view: ScreenView = Fixtures.screen(monitors = 2), files: FilesView = Fixtures.films) = @Composable {
        val keyboard = androidx.compose.runtime.remember { KeyboardSession { } }
        RemoteScreen(
            state, RemoteActions.None, keyboard, onGoToDevices = {},
            screenPage = { haptics -> ScreenPage(state, view, ScreenCursor(1, true, 0.45f, 0.4f), screenActions, keyboard, haptics, onFullView = {}) },
            filesPage = { FilesPage(files, FilesActions.None) },
        )
    }

    private fun files(name: String, view: FilesView = Fixtures.films, dark: Boolean = false) =
        shot(name, dark = dark, interact = openTab("Files"), content = remote(Fixtures.remoteWithEverything(), files = view))

    @Test fun files() = files("remote-files", Fixtures.films.copy(opening = "D:\\Movies\\2026\\Movie night.mkv"))

    @Test fun files_dark() = files("remote-files-dark", dark = true)

    @Test fun files_start() = files("remote-files-start", FilesView(Fixtures.places, entries = Fixtures.places))

    @Test fun files_problem() = files("remote-files-problem", Fixtures.films.copy(entries = null, problem = FileProblem.Refused(FileStatus.LOCKED)))

    @Test @Config(qualifiers = PHONE_LANDSCAPE) fun files_landscape() = files("remote-files-landscape")

    @Test fun remote_everything() = shot("remote-everything", content = remote(Fixtures.remoteWithEverything()))

    @Test @Config(qualifiers = PHONE_LANDSCAPE)
    fun remote_everything_landscape() = shot("remote-everything-landscape", content = remote(Fixtures.remoteWithEverything()))

    @Test @Config(fontScale = 1.5f)
    fun remote_large_letters() = shot("remote-large-letters", interact = openTab("Commands"), content = remote(Fixtures.remoteWithEverything()))

    @Test fun remote_commands() = shot("remote-commands", interact = openTab("Commands"), content = remote(Fixtures.remoteWithEverything()))

    /** Down to the end of the Commands page. */
    private fun toPower() {
        openTab("Commands")()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNode(androidx.compose.ui.test.hasScrollAction()).performTouchInput { swipeUp() }
        compose.mainClock.advanceTimeBy(2_000)
    }

    @Test fun remote_commands_power() = shot("remote-commands-power", interact = ::toPower, content = remote(Fixtures.remoteWithEverything()))

    @Test fun remote_commands_shut_down() = shot(
        "remote-commands-shut-down",
        interact = {
            toPower()
            compose.onNodeWithText("Shut down").performClick()
        },
        wholeScreen = true,
        content = remote(Fixtures.remoteWithEverything()),
    )

    @Test @Config(qualifiers = PHONE_LANDSCAPE)
    fun remote_commands_landscape() = shot("remote-commands-landscape", interact = openTab("Commands"), content = remote(Fixtures.remoteWithEverything()))

    @Test @Config(qualifiers = PHONE_LANDSCAPE)
    fun remote_media_landscape() = shot("remote-media-landscape", interact = openTab("Media"), content = remote(Fixtures.remoteWithEverything()))

    @Test fun remote_pad() = shot("remote-pad", content = remote(Fixtures.remote()))

    @Test fun remote_pad_dark() = shot("remote-pad-dark", dark = true, content = remote(Fixtures.remote()))

    @Test fun remote_asleep() = shot(
        "remote-asleep",
        content = remote(
            app.remosa.ui.screens.remote.RemoteUiState(
                connection = ConnectionState.Failed(Fixtures.tower.name, ConnectionState.Transport.WIFI, FailureReason.ASLEEP),
                asleep = Fixtures.tower,
            ),
        ),
    )

    @Test fun remote_waking() = shot("remote-waking", content = remote(app.remosa.ui.screens.remote.RemoteUiState(wake = WakeState.Waking(Fixtures.tower))))

    @Test fun remote_not_woken() = shot("remote-not-woken", content = remote(app.remosa.ui.screens.remote.RemoteUiState(wake = WakeState.NoAnswer(Fixtures.tower))))

    @Test fun devices_asleep() = shot("devices-asleep") {
        val asleep = ConnectionState.Failed(Fixtures.tower.name, ConnectionState.Transport.WIFI, FailureReason.ASLEEP)
        DevicesScreen(Fixtures.devicesList.copy(connection = asleep, activeId = Fixtures.tower.id), DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    @Test fun remote_not_connected() = shot("remote-not-connected", content = remote(Fixtures.remote(connection = ConnectionState.Disconnected)))

    @Test fun remote_reconnecting() = shot(
        "remote-reconnecting",
        content = remote(Fixtures.remote(connection = ConnectionState.Reconnecting("Desk PC", ConnectionState.Transport.WIFI, 1))),
    )

    @Test @Config(qualifiers = PHONE_LANDSCAPE) fun remote_pad_landscape() = shot("remote-pad-landscape", content = remote(Fixtures.remote()))

    @Test @Config(qualifiers = TABLET) fun remote_pad_tablet() = shot("remote-pad-tablet", content = remote(Fixtures.remote()))

    // ── Onboarding and settings ──────────────────────────────────────

    @Test fun onboarding() = shot("onboarding") { OnboardingScreen(onFinish = {}) }

    @Test fun settings_home() = shot("settings-home") { SettingsHomeScreen(SettingsActions.None, onOpen = {}) }

    @Test fun settings_gestures() = shot("settings-gestures") { GesturesScreen(onBack = {}) }

    @Test fun settings_touchpad() = shot("settings-touchpad") {
        TouchpadSettingsScreen(UserPreferences(), SettingsActions.None, onBack = {})
    }

    @Test fun settings_connection() = shot("settings-connection") { ConnectionSettingsScreen(UserPreferences(), SettingsActions.None, onBack = {}) }

    @Test fun settings_appearance() = shot("settings-appearance") { AppearanceSettingsScreen(UserPreferences(), SettingsActions.None, onBack = {}) }

    @Test fun settings_privacy() = shot("settings-privacy") { PrivacySettingsScreen(Fixtures.pairedDevices, SettingsActions.None, onBack = {}) }

    @Test fun settings_about() = shot("settings-about") { AboutScreen(onBack = {}, onLicenses = {}) }

    // ── Themes ───────────────────────────────────────────────────────

    @Test fun accent_purple() = shot("devices-purple", accent = AccentColor.PURPLE) {
        DevicesScreen(Fixtures.devicesConnected, DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    @Test fun accent_orange_dark() = shot("devices-orange-dark", dark = true, accent = AccentColor.ORANGE) {
        DevicesScreen(Fixtures.devicesConnected, DevicesActions.None, onOpenRemote = {}, nowMs = Fixtures.NOW)
    }

    @Test fun remote_keys() = shot("remote-keys", interact = openTab("Keyboard"), content = remote(Fixtures.remote()))

    @Test fun remote_keys_dark() = shot("remote-keys-dark", dark = true, interact = openTab("Keyboard"), content = remote(Fixtures.remote()))

    /** Win is on for the next key and Shift is locked: both must look on. */
    @Test fun remote_keys_chord() = shot(
        "remote-keys-chord",
        dark = true,
        interact = {
            openTab("Keyboard")()
            compose.mainClock.advanceTimeBy(800) // the tab's content arrives with a short animation
            compose.onNodeWithContentDescription("Windows").performClick()
            compose.onNodeWithContentDescription("Shift").performClick()
            compose.onNodeWithContentDescription("Shift").performClick()
            compose.mainClock.advanceTimeBy(400)
        },
        content = remote(Fixtures.remote()),
    )

    /** With the phone's own keyboard open (it is not in the picture), the keys it lacks stand above it. */
    @Test fun remote_keys_typing() = shot(
        "remote-keys-typing",
        interact = {
            compose.onNodeWithContentDescription("Function keys").performClick()
            compose.mainClock.advanceTimeBy(400)
        },
    ) { KeyboardTab(Fixtures.remote(), androidx.compose.runtime.remember { KeyboardSession { } }, rememberHaptics(false), phoneKeyboardOpen = true) }

    /** Held sideways, the phone's own keyboard would fill the screen, so the PC keyboard is shown. */
    @Test @Config(qualifiers = PHONE_LANDSCAPE) fun remote_keys_landscape() = shot(
        "remote-keys-landscape",
        interact = openTab("Keyboard"),
        content = remote(Fixtures.remote()),
    )

    /** Ctrl was left on in the Keys tab. The Pad says so, so that it is not forgotten. */
    @Test fun remote_pad_modifier() = shot(
        "remote-pad-modifier",
        interact = {
            openTab("Keyboard")()
            compose.mainClock.advanceTimeBy(800)
            compose.onNodeWithContentDescription("Control").performClick()
            compose.mainClock.advanceTimeBy(400)
            openTab("Pad")()
        },
        content = remote(Fixtures.remote()),
    )

    @Test fun remote_media() = shot("remote-media", interact = openTab("Media"), content = remote(Fixtures.remoteWithEverything()))

    @Test fun remote_media_dark() = shot("remote-media-dark", dark = true, interact = openTab("Media"), content = remote(Fixtures.remoteWithEverything()))

    @Test fun remote_media_bluetooth() = shot(
        "remote-media-bluetooth",
        interact = openTab("Media"),
        content = remote(
            Fixtures.remote(
                connection = ConnectionState.Connected("Office laptop", ConnectionState.Transport.BLUETOOTH),
                nowPlaying = false,
            ),
        ),
    )
}
