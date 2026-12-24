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
import androidx.compose.ui.test.pinch
import com.github.takahirom.roborazzi.captureRoboImage
import app.remosa.connection.BluetoothAvailability
import app.remosa.connection.PairingUiState
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.FailureReason
import app.remosa.core.input.InputEvent
import app.remosa.core.input.KeyboardSession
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
import app.remosa.ui.screens.screen.PcScreen
import app.remosa.ui.screens.screen.PcScreenActions
import app.remosa.ui.screens.settings.AboutScreen
import app.remosa.ui.screens.settings.AppearanceSettingsScreen
import app.remosa.ui.screens.settings.ConnectionSettingsScreen
import app.remosa.ui.screens.settings.KeyboardSettingsScreen
import app.remosa.ui.screens.settings.PrivacySettingsScreen
import app.remosa.ui.screens.settings.SettingsActions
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
        accent: AccentColor = AccentColor.CYAN,
        interact: () -> Unit = {},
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
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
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

    @Test fun remote_with_screen() = shot("remote-with-screen") {
        RemoteScreen(Fixtures.remoteWithScreen(), RemoteActions.None, KeyboardSession {}, onGoToDevices = {})
    }

    @Config(qualifiers = PHONE_LANDSCAPE)
    @Test fun remote_with_screen_landscape() = shot("remote-with-screen-landscape") {
        RemoteScreen(Fixtures.remoteWithScreen(), RemoteActions.None, KeyboardSession {}, onGoToDevices = {})
    }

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

    private fun remote(state: app.remosa.ui.screens.remote.RemoteUiState) = @Composable {
        RemoteScreen(state, RemoteActions.None, androidx.compose.runtime.remember { KeyboardSession { } }, onGoToDevices = {})
    }

    @Test fun remote_pad() = shot("remote-pad", content = remote(Fixtures.remote()))

    @Test fun remote_pad_dark() = shot("remote-pad-dark", dark = true, content = remote(Fixtures.remote()))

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

    @Test fun settings_touchpad() = shot("settings-touchpad") {
        TouchpadSettingsScreen(UserPreferences(), SettingsActions.None, onBack = {})
    }

    @Test fun settings_keyboard() = shot("settings-keyboard") { KeyboardSettingsScreen(UserPreferences(), SettingsActions.None, onBack = {}) }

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

    @Test fun remote_keys() = shot("remote-keys", interact = openTab("Keys"), content = remote(Fixtures.remote()))

    @Test fun remote_keys_dark() = shot("remote-keys-dark", dark = true, interact = openTab("Keys"), content = remote(Fixtures.remote()))

    /** Win is on for the next key and Shift is locked: both must look on. */
    @Test fun remote_keys_chord() = shot(
        "remote-keys-chord",
        dark = true,
        interact = {
            openTab("Keys")()
            compose.mainClock.advanceTimeBy(800) // the tab's content arrives with a short animation
            compose.onNodeWithContentDescription("Windows").performClick()
            compose.onNodeWithContentDescription("Shift").performClick()
            compose.onNodeWithContentDescription("Shift").performClick()
            compose.mainClock.advanceTimeBy(400)
        },
        content = remote(Fixtures.remote()),
    )

    /** Fn opens the function keys above the bar. */
    @Test fun remote_keys_functions() = shot(
        "remote-keys-functions",
        interact = {
            openTab("Keys")()
            compose.mainClock.advanceTimeBy(800)
            compose.onNodeWithContentDescription("Function keys").performClick()
            compose.mainClock.advanceTimeBy(400)
        },
        content = remote(Fixtures.remote()),
    )

    /** The PC keyboard: every key of a real one, for keybinds that need them. */
    @Test fun remote_keys_pc() = shot(
        "remote-keys-pc",
        dark = true,
        interact = {
            openTab("Keys")()
            compose.mainClock.advanceTimeBy(800)
            compose.onNodeWithContentDescription("More options").performClick()
            compose.mainClock.advanceTimeBy(400)
            compose.onNodeWithText("PC keyboard").performClick()
            compose.mainClock.advanceTimeBy(400)
        },
        content = remote(Fixtures.remote()),
    )

    /** Held sideways, the phone's own keyboard would fill the screen, so the PC keyboard is shown. */
    @Test @Config(qualifiers = PHONE_LANDSCAPE) fun remote_keys_landscape() = shot(
        "remote-keys-landscape",
        interact = openTab("Keys"),
        content = remote(Fixtures.remote()),
    )

    /** Ctrl was left on in the Keys tab. The Pad says so, so that it is not forgotten. */
    @Test fun remote_pad_modifier() = shot(
        "remote-pad-modifier",
        interact = {
            openTab("Keys")()
            compose.mainClock.advanceTimeBy(800)
            compose.onNodeWithContentDescription("Control").performClick()
            compose.mainClock.advanceTimeBy(400)
            openTab("Pad")()
        },
        content = remote(Fixtures.remote()),
    )

    // The media pictures show what the desktop server offers today, which has no Now Playing card.
    @Test fun remote_media() = shot("remote-media", interact = openTab("Media"), content = remote(Fixtures.remote(nowPlaying = false)))

    @Test fun remote_media_dark() = shot("remote-media-dark", dark = true, interact = openTab("Media"), content = remote(Fixtures.remote(nowPlaying = false)))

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
