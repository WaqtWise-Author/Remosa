package app.remosa.ui

import app.remosa.connection.BluetoothAvailability
import app.remosa.connection.BluetoothDeviceInfo
import app.remosa.connection.Candidate
import app.remosa.connection.PairingUiState
import app.remosa.core.host.HostCapabilities
import app.remosa.core.host.HostInfo
import app.remosa.core.host.HostOs
import app.remosa.core.input.ConnectionState
import app.remosa.core.media.NowPlayingState
import app.remosa.core.trust.DeviceEntry
import app.remosa.core.trust.PairedDevice
import app.remosa.settings.UserPreferences
import app.remosa.ui.screens.devices.DevicesUiState
import app.remosa.ui.screens.remote.RemoteUiState

/** Fixed data for screenshots, so that pictures only change when the design does. */
object Fixtures {
    const val NOW = 1_760_000_000_000L
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    val desk = DeviceEntry("Desk PC", "192.168.1.20", 27631, "KEY-DESK", paired = true, online = true, lastConnectedMs = NOW - 2 * HOUR, os = HostOs.WINDOWS)
    val laptop = DeviceEntry("Maya’s laptop", "192.168.1.31", 27631, "KEY-LAPTOP", paired = true, online = true, lastConnectedMs = NOW - 3 * DAY, os = HostOs.WINDOWS)
    val tower = DeviceEntry("Living room tower", "192.168.1.44", 27631, "KEY-TOWER", paired = true, online = false, lastConnectedMs = NOW - 12 * DAY, os = HostOs.WINDOWS, wakeAddresses = listOf("A0:B1:C2:D3:E4:F5"))
    val guest = DeviceEntry("DESKTOP-9F2K1", "192.168.1.58", 27631, "KEY-GUEST", paired = false, online = true)

    /** A real-looking key (32 bytes, base64), so that fingerprints can be worked out from it. */
    private fun key(seed: Int) = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { (seed * 31 + it * 7).toByte() })

    val pairedDevices = listOf(
        PairedDevice(key(1), "Desk PC", "192.168.1.20", 27631, lastConnectedMs = NOW - 2 * HOUR, osName = "WINDOWS"),
        PairedDevice(key(2), "Maya’s laptop", "192.168.1.31", 27631, lastConnectedMs = NOW - 3 * DAY, osName = "WINDOWS"),
        PairedDevice(key(3), "Living room tower", "192.168.1.44", 27631, lastConnectedMs = NOW - 12 * DAY, osName = "WINDOWS"),
    )

    const val FINGERPRINT = "7F2A · B9C1 · 4E08 · 91D3 · 0AC7"

    val connectedToDesk = ConnectionState.Connected("Desk PC", ConnectionState.Transport.WIFI, latencyMs = 4)

    val devicesList = DevicesUiState(
        devices = listOf(desk, laptop, tower, guest),
        connection = ConnectionState.Disconnected,
        searching = false,
    )

    val devicesConnected = devicesList.copy(connection = connectedToDesk, activeId = "KEY-DESK")

    val bluetoothDevices = listOf(
        BluetoothDeviceInfo("Desk PC", "00:1A:7D:DA:71:13"),
        BluetoothDeviceInfo("Office laptop", "F4:5C:89:AB:12:90"),
    )

    val verify = PairingUiState.Verify(Candidate("DESKTOP-9F2K1", "192.168.1.58", 27631, "KEY-GUEST"), FINGERPRINT)
    val keyChanged = PairingUiState.Verify(
        Candidate("Desk PC", "192.168.1.20", 27631, "KEY-NEW"),
        "C617 · FAA4 · DC8A · 5E21 · B7F0",
        replaces = PairedDevice("KEY-DESK", "Desk PC", "192.168.1.20", 27631),
    )

    val playing = NowPlayingState(
        title = "Midnight City",
        artist = "M83",
        sourceApp = "Spotify",
        isPlaying = false,
        positionMs = 94_000,
        durationMs = 244_000,
        sampledAtMs = NOW,
    )

    fun remote(
        connection: ConnectionState = connectedToDesk,
        nowPlaying: Boolean = true,
        preferences: UserPreferences = UserPreferences(),
        pcClipboard: String? = null,
    ) = RemoteUiState(
        connection = connection,
        hostInfo = HostInfo(HostOs.WINDOWS, HostCapabilities(nowPlaying = nowPlaying, clipboard = true), "2.0.0"),
        preferences = preferences,
        nowPlaying = if (nowPlaying) playing else NowPlayingState.EMPTY,
        pcClipboard = pcClipboard,
    )

    val bluetoothReady = BluetoothAvailability.READY
}
