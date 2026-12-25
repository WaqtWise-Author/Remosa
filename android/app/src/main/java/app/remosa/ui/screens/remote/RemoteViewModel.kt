package app.remosa.ui.screens.remote

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.remosa.connection.ConnectionManager
import app.remosa.connection.Notice
import app.remosa.core.files.FilesView
import app.remosa.core.files.OpenResult
import app.remosa.core.files.PcFile
import app.remosa.core.host.HostInfo
import app.remosa.core.host.HostProfile
import app.remosa.core.host.ShortcutId
import app.remosa.connection.WakeState
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.FailureReason
import app.remosa.core.trust.DeviceEntry
import app.remosa.core.input.GestureConfig
import app.remosa.core.input.InputEvent
import app.remosa.core.input.KeyboardSession
import app.remosa.core.input.SensitivityCurve
import app.remosa.core.media.NowPlayingState
import app.remosa.core.screen.ScreenCursor
import app.remosa.core.screen.ScreenView
import app.remosa.settings.AccelerationCurve
import app.remosa.settings.SettingsRepository
import app.remosa.settings.UserPreferences
import app.remosa.ui.screens.files.FilesActions
import app.remosa.ui.screens.screen.PcScreenActions
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything the remote control screens need to know. */
@Immutable
data class RemoteUiState(
    val connection: ConnectionState = ConnectionState.Disconnected,
    val hostInfo: HostInfo = HostInfo.UNKNOWN,
    val preferences: UserPreferences = UserPreferences(),
    val nowPlaying: NowPlayingState = NowPlayingState.EMPTY,
    /** Text fetched from the PC's clipboard, waiting to be copied to the phone. */
    val pcClipboard: String? = null,
    /** The PC in use, if it went to sleep or was never awake. */
    val asleep: DeviceEntry? = null,
    /** A PC being woken, or that would not wake. */
    val wake: WakeState? = null,
) {
    val connected: Boolean get() = connection is ConnectionState.Connected
    val transport: ConnectionState.Transport?
        get() = when (connection) {
            is ConnectionState.Connected -> connection.transport
            is ConnectionState.Reconnecting -> connection.transport
            is ConnectionState.Connecting -> connection.transport
            is ConnectionState.Failed -> connection.transport
            ConnectionState.Disconnected -> null
        }
    /** Whether the PC's screen can be shown. */
    val screenAvailable: Boolean get() = overWifi && hostInfo.capabilities.screen
    /** Whether the PC's folders can be looked through. */
    val filesAvailable: Boolean get() = overWifi && hostInfo.capabilities.files
    /** Whether the PC can close the player or the window in front. */
    val canCloseWindow: Boolean get() = overWifi && hostInfo.capabilities.closeWindow
    /** Whether the PC can be put to sleep, restarted and shut down from here. */
    val powerAvailable: Boolean get() = overWifi && hostInfo.capabilities.power
    val overWifi: Boolean get() = transport == ConnectionState.Transport.WIFI

    /** Whether the phone and PC can swap clipboard text: needs Wi-Fi, the setting, and a server that supports it. */
    val clipboardAvailable: Boolean
        get() = overWifi && preferences.clipboardSync && hostInfo.capabilities.clipboard
}

/** What the remote screens can ask for. */
interface RemoteActions {
    fun send(event: InputEvent)
    fun disconnect()
    fun pasteFromPhone()
    fun copyFromPc()
    fun copyPcClipboardToPhone()
    fun dismissPcClipboard()
    fun mediaVisible(visible: Boolean)

    /** Puts a shortcut on the Commands page, or takes it off. */
    fun showShortcut(id: ShortcutId, shown: Boolean)

    /** The only thing that may wake a PC. */
    fun wake(entry: DeviceEntry)
    fun dismissWake()

    companion object {
        /** Does nothing; for previews and tests. */
        val None = object : RemoteActions {
            override fun send(event: InputEvent) = Unit
            override fun disconnect() = Unit
            override fun pasteFromPhone() = Unit
            override fun copyFromPc() = Unit
            override fun copyPcClipboardToPhone() = Unit
            override fun dismissPcClipboard() = Unit
            override fun mediaVisible(visible: Boolean) = Unit
            override fun showShortcut(id: ShortcutId, shown: Boolean) = Unit
            override fun wake(entry: DeviceEntry) = Unit
            override fun dismissWake() = Unit
        }
    }
}

/** The gesture engine's settings for these preferences. */
fun UserPreferences.toGestureConfig(): GestureConfig = GestureConfig(
    tapToClick = tapToClick,
    naturalScrolling = naturalScrolling,
    scrollSpeed = scrollSpeed,
    doubleTapDrag = doubleTapDrag,
    twoFingerRightClick = twoFingerRightClick,
    threeFingerMiddleClick = threeFingerMiddleClick,
    longPressRightClick = longPressRightClick,
    momentumScrolling = momentumScrolling,
    sensitivity = sensitivity,
    accelerationCurve = when (accelerationCurve) {
        AccelerationCurve.LINEAR -> SensitivityCurve.AccelCurve.LINEAR
        AccelerationCurve.MACOS -> SensitivityCurve.AccelCurve.MACOS
        AccelerationCurve.WINDOWS -> SensitivityCurve.AccelCurve.WINDOWS
        AccelerationCurve.FLAT -> SensitivityCurve.AccelCurve.FLAT
    },
)

class RemoteViewModel(application: Application) : AndroidViewModel(application), RemoteActions, PcScreenActions, FilesActions {

    private val manager = ConnectionManager.getInstance(application)
    private val settings = SettingsRepository(application)

    private val preferences: StateFlow<UserPreferences> =
        settings.preferences.stateIn(viewModelScope, SharingStarted.Eagerly, UserPreferences())

    private val connectionPart = combine(
        manager.connectionState, manager.hostInfo, preferences,
    ) { connection, hostInfo, prefs ->
        RemoteUiState(connection = connection, hostInfo = hostInfo, preferences = prefs)
    }

    /** The PC the connection is or was to. */
    private val current = combine(manager.devices, manager.activeId) { devices, id -> devices.firstOrNull { it.id == id } }

    val state: StateFlow<RemoteUiState> = combine(
        connectionPart, manager.nowPlayingState, manager.pcClipboard, current, manager.wake,
    ) { base, nowPlaying, clipboard, pc, wake ->
        val asleep = (base.connection as? ConnectionState.Failed)?.reason == FailureReason.ASLEEP
        base.copy(nowPlaying = nowPlaying, pcClipboard = clipboard, asleep = pc.takeIf { asleep }, wake = wake)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RemoteUiState())

    /** The PC's screen, while it is watched, and the pointer on it. */
    val screen: StateFlow<ScreenView> = manager.screen.view
    val screenCursor: StateFlow<ScreenCursor?> = manager.screen.cursor

    override fun watch() = manager.screen.start(PICTURE_WIDTH)
    override fun stopWatching() = manager.screen.stop()
    override fun showMonitor(index: Int) = manager.screen.showMonitor(index)

    /** The PC's folders, and how opening a file there went. */
    val files: StateFlow<FilesView> = manager.files.view
    val openResults: SharedFlow<OpenResult> = manager.files.results

    override fun showFiles() = manager.files.show()
    override fun goToFolder(path: String) = manager.files.go(path)
    override fun openFile(file: PcFile) = manager.files.open(file)

    /** Brief messages to show once, such as "copied". */
    val notices: SharedFlow<Notice> = manager.notices

    /** Keeps the modifier keys the person latched, across tabs and rotation. */
    val keyboard = KeyboardSession { manager.dispatch(it) }

    override fun send(event: InputEvent) = manager.dispatch(event)
    override fun disconnect() = manager.disconnect()
    override fun wake(entry: DeviceEntry) = manager.wake(entry)
    override fun dismissWake() = manager.dismissWake()

    /** Puts the phone's clipboard on the PC and pastes it there. */
    override fun pasteFromPhone() {
        manager.pushClipboardToPc()
        viewModelScope.launch {
            // Give the PC a moment to take the clipboard before the paste shortcut arrives.
            delay(CLIPBOARD_SETTLE_MS)
            keyboard.shortcut(HostProfile.chord(ShortcutId.PASTE))
        }
    }

    /** Copies what is selected on the PC and brings it to the phone. */
    override fun copyFromPc() {
        keyboard.shortcut(HostProfile.chord(ShortcutId.COPY))
        viewModelScope.launch {
            delay(CLIPBOARD_SETTLE_MS)
            manager.pullClipboardFromPc()
        }
    }

    override fun copyPcClipboardToPhone() = manager.copyPcClipboardToPhone()
    override fun dismissPcClipboard() = manager.clipboard.clearLatest()
    override fun mediaVisible(visible: Boolean) = manager.setNowPlayingActive(visible)

    override fun showShortcut(id: ShortcutId, shown: Boolean) {
        viewModelScope.launch {
            settings.update { it.copy(shortcuts = if (shown) it.shortcuts + id else it.shortcuts - id) }
        }
    }

    override fun onCleared() {
        manager.setNowPlayingActive(false)
    }

    private companion object {
        const val CLIPBOARD_SETTLE_MS = 180L

        /** More than this many pixels across are not worth sending, even for looking closely. */
        const val PICTURE_WIDTH = 1920
    }
}
