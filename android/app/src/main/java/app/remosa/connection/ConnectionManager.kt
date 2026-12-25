package app.remosa.connection

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import app.remosa.core.bluetooth.BluetoothInputDispatcher
import app.remosa.core.bluetooth.HidController
import app.remosa.core.clipboard.ClipboardSync
import app.remosa.core.crypto.Fingerprint
import app.remosa.core.crypto.PairingStore
import app.remosa.core.trust.LazyTrustStore
import app.remosa.core.trust.TrustStore
import app.remosa.core.wifi.DeviceDiscovery
import app.remosa.core.host.HostInfo
import app.remosa.core.host.HostOs
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.ConnectionTarget
import app.remosa.core.input.FailureReason
import app.remosa.core.input.InputDispatcher
import app.remosa.core.input.InputEvent
import app.remosa.core.media.NowPlayingClient
import app.remosa.core.media.NowPlayingState
import app.remosa.core.files.FilesClient
import app.remosa.core.screen.ScreenClient
import app.remosa.core.trust.DeviceEntry
import app.remosa.core.trust.DeviceList
import app.remosa.core.trust.LegacyFavorites
import app.remosa.core.trust.PairedDevice
import app.remosa.core.trust.TrustDecision
import app.remosa.core.trust.TrustResolver
import app.remosa.core.wifi.DiscoveryService
import app.remosa.core.wifi.LanNetworks
import app.remosa.core.wifi.LocalNetworks
import app.remosa.core.wifi.NetworkHint
import app.remosa.core.wifi.SystemLocalNetworks
import app.remosa.core.wifi.PairingIntro
import app.remosa.core.wifi.PairingInvite
import app.remosa.core.wifi.ServerMessage
import app.remosa.core.wifi.WakeOnLan
import app.remosa.core.wifi.WifiInputDispatcher
import app.remosa.core.wifi.WifiPerformanceManager
import app.remosa.service.RemosaConnectionService
import app.remosa.settings.SettingsRepository
import app.remosa.settings.UserPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Base64

/**
 * The one place that knows about connections: which PC (or Bluetooth host) the phone
 * is talking to, how, and how that is going.
 *
 * It lives for the whole process, so a connection survives the screen rotating, the
 * user moving between screens, and the app going to the background. The UI never touches
 * a socket: it observes the flows below and calls the functions.
 *
 *  - **Who to trust** is decided here, from what the PC proves and what is already paired
 *    ([TrustResolver]). A PC is only remembered after the user has confirmed its
 *    fingerprint *and* the encrypted connection has actually been established.
 *  - **Staying connected** is the Wi-Fi dispatcher's job ([WifiInputDispatcher]); this class
 *    nudges it when the network changes or the app returns to the foreground.
 *  - **The device list** merges what is paired with what discovery sees ([DeviceList]).
 */
class ConnectionManager internal constructor(
    private val app: Application,
    private val store: TrustStore,
    private val discovery: DeviceDiscovery,
    private val lan: LanNetworks = LanNetworks(app),
    wifiTiming: WifiInputDispatcher.Timing = WifiInputDispatcher.Timing(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** The phone's own networks, to say whether a PC that does not answer is on the same one. */
    private val localNetworks: LocalNetworks = SystemLocalNetworks,
    private val wakeTiming: WakeTiming = WakeTiming(),
    /** Sends the packet that wakes a PC: its network cards, then where to. A seam, so that tests can listen. */
    private val sendWakeUp: (addresses: List<String>, destinations: List<String>) -> Unit =
        { addresses, destinations -> WakeOnLan.send(addresses, destinations, prepare = lan::bind) },
) {

    /** How long to go on trying to wake a PC. Waking from sleep takes seconds; starting up takes a minute or more. */
    data class WakeTiming(
        val everyMs: Long = 1_500,
        val giveUpAfterMs: Long = 90_000,
        /** How long Windows may take to end after it was asked to. What is heard of it until then does not count. */
        val endingTakesMs: Long = 15_000,
    )

    private val settings = SettingsRepository(app)
    private val hid = HidController(app)
    private val wifiPerformance = WifiPerformanceManager(app)

    private val prefs: StateFlow<UserPreferences> =
        settings.preferences.stateIn(scope, SharingStarted.Eagerly, UserPreferences())

    // ── Transports ───────────────────────────────────────────────────

    private val _activeTransport = MutableStateFlow(ConnectionState.Transport.WIFI)
    val activeTransport: StateFlow<ConnectionState.Transport> = _activeTransport.asStateFlow()

    private val wifi = WifiInputDispatcher(
        identity = store,
        prepareSocket = lan::bind,
        timing = wifiTiming,
        onServerMessage = { onServerMessage(it) },
        localNetworks = localNetworks,
        whenHeard = ::whenHeard,
    )
    private val bluetooth = BluetoothInputDispatcher(hid)

    private val activeDispatcher: InputDispatcher
        get() = if (_activeTransport.value == ConnectionState.Transport.WIFI) wifi else bluetooth

    // ── Observable state ─────────────────────────────────────────────

    val connectionState: StateFlow<ConnectionState> = combine(
        wifi.connectionState, bluetooth.connectionState, _activeTransport,
    ) { w, b, active -> if (active == ConnectionState.Transport.WIFI) w else b }
        .stateIn(scope, SharingStarted.Eagerly, ConnectionState.Disconnected)

    /** What the connected PC says about itself. Unknown over Bluetooth and for older servers. */
    val hostInfo: StateFlow<HostInfo> = wifi.hostInfo

    private val _paired = MutableStateFlow<List<PairedDevice>>(emptyList())
    val pairedDevices: StateFlow<List<PairedDevice>> = _paired.asStateFlow()

    /** Paired PCs and PCs found on the network, merged. */
    val devices: StateFlow<List<DeviceEntry>> = combine(_paired, discovery.servers) { paired, found ->
        DeviceList.build(paired, found)
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** True for the first moments of a search, while the list may still be filling. */
    val searching: StateFlow<Boolean> = discovery.searching

    private val _activeId = MutableStateFlow<String?>(null)

    /**
     * Which device the connection is to: the PC's public key, or a Bluetooth address. It matches
     * [DeviceEntry.id] for PCs, so the list can mark the row that is connecting or connected.
     */
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    private val _pairing = MutableStateFlow<PairingUiState?>(null)
    val pairing: StateFlow<PairingUiState?> = _pairing.asStateFlow()

    private val _wake = MutableStateFlow<WakeState?>(null)

    /** The PC being woken, or that would not wake; null when that is not going on. */
    val wake: StateFlow<WakeState?> = _wake.asStateFlow()

    private val _bluetoothDevices = MutableStateFlow<List<BluetoothDeviceInfo>>(emptyList())
    val bluetoothDevices: StateFlow<List<BluetoothDeviceInfo>> = _bluetoothDevices.asStateFlow()

    private val _bluetoothReady = MutableStateFlow(BluetoothAvailability.UNKNOWN)
    val bluetoothAvailability: StateFlow<BluetoothAvailability> = _bluetoothReady.asStateFlow()

    private val _notices = MutableSharedFlow<Notice>(extraBufferCapacity = 8)
    val notices: SharedFlow<Notice> = _notices.asSharedFlow()

    val clipboard = ClipboardSync(app, enabled = { prefs.value.clipboardSync }) { activeDispatcher }
    val nowPlaying = NowPlayingClient(sendQuery = wifi::queryNowPlaying)
    val nowPlayingState: StateFlow<NowPlayingState> = nowPlaying.state
    val pcClipboard: StateFlow<String?> = clipboard.latestFromPc

    /** Watches the PC's screen, while something shows it. */
    val screen = ScreenClient(CoroutineScope(SupervisorJob() + Dispatchers.Default), send = wifi::sendMessage)

    private val filesScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Looks through the PC's folders. */
    val files = FilesClient(filesScope, send = wifi::sendMessage)

    // ── Internal bookkeeping ─────────────────────────────────────────

    private var connectJob: Job? = null
    private var wakeJob: Job? = null
    private var retry: (() -> Unit)? = null
    private var discoveryWanted = false
    private var autoConnectDone = false
    private var userDisconnected = false
    private var onScreen = true

    init {
        scope.launch(Dispatchers.IO) {
            if (store.needsMigration) {
                store.migrateLegacy(LegacyFavorites.read(app))
                LegacyFavorites.delete(app)
            }
            _paired.value = store.all()
        }
        observeConnectionState()
        observeAutoConnect()
        observeReturn()
        observeNetwork()
        scope.launch { bluetooth.untypeableCharacters.collect { _notices.tryEmit(Notice.UntypeableText(it)) } }
    }

    // ── Discovery ────────────────────────────────────────────────────

    /** Start looking for PCs. Call while the device list is on screen. */
    fun startDiscovery() {
        discoveryWanted = true
        updateDiscovery()
    }

    fun stopDiscovery() {
        discoveryWanted = false
        updateDiscovery()
    }

    /** Listens while the device list is on screen, and while a PC that went quiet or sleeps may come back. */
    private fun updateDiscovery() {
        val waiting = when (val state = wifi.connectionState.value) {
            is ConnectionState.Reconnecting -> true
            is ConnectionState.Failed -> onScreen && !userDisconnected && state.reason in COMES_BACK
            else -> false
        }
        if (discoveryWanted || waiting) discovery.start() else discovery.stop()
    }

    /** Waits until discovery hears [pc] after [sinceMs]; returns where it is now. */
    private suspend fun whenHeard(pc: ConnectionTarget.Wifi, sinceMs: Long): ConnectionTarget.Wifi {
        val seen = discovery.servers.mapNotNull { servers -> servers.firstOrNull { it.publicKey == pc.pubkeyBase64 && it.lastSeenMs >= sinceMs } }.first()
        return pc.copy(host = seen.host, port = seen.port)
    }

    /** Look again right now, including a sweep of the local subnet. */
    fun refreshDiscovery() = discovery.refresh()

    // ── Connecting over Wi-Fi ────────────────────────────────────────

    /**
     * Connect to a PC from the device list. A paired PC connects straight away; a new
     * one first goes through key verification.
     *
     * A PC that sleeps is not contacted, because that might wake it, and only [wake] may. It is said to be asleep, and
     * connected to once it is heard again.
     */
    fun connect(entry: DeviceEntry) {
        val now = devices.value.firstOrNull { it.id == entry.id } ?: entry
        if (now.canWake && now.publicKey != null) {
            // Nor is a connection that works given up for one that cannot be made.
            if (connectionState.value is ConnectionState.Connected) return
            retry = { connect(entry) }
            beginAttempt()
            bluetooth.disconnect()
            _activeTransport.value = ConnectionState.Transport.WIFI
            _activeId.value = now.publicKey
            wifi.reportAsleep(ConnectionTarget.Wifi(now.host, now.port, now.publicKey, now.name))
        } else {
            contact(entry)
        }
    }

    private fun contact(entry: DeviceEntry) {
        retry = { connect(entry) }
        beginAttempt()
        connectJob = scope.launch {
            val key = entry.publicKey ?: run {
                _pairing.value = PairingUiState.Contacting(entry.name)
                val fetched = PairingIntro.fetchPublicKey(entry.host, entry.port, prepare = lan::bind)
                if (fetched == null) {
                    _pairing.value = PairingUiState.Failed(entry.name, FailureReason.UNREACHABLE, hint = hintFor(entry.host))
                    return@launch
                }
                Base64.getEncoder().encodeToString(fetched)
            }
            decide(entry.name, entry.host, entry.port, key)
        }
    }

    /** Connect to an address typed in by hand, asking the PC who it is first. */
    fun connectToAddress(host: String, port: Int) {
        retry = { connectToAddress(host, port) }
        beginAttempt()
        connectJob = scope.launch {
            _pairing.value = PairingUiState.Contacting(host)
            val identity = PairingIntro.identify(host, port, prepare = lan::bind)
            if (identity == null) {
                _pairing.value = PairingUiState.Failed(host, FailureReason.UNREACHABLE, hint = hintFor(host))
                return@launch
            }
            decide(identity.name ?: host, host, port, identity.publicKeyBase64, resolverName = identity.name)
        }
    }

    /**
     * Pair with the PC whose QR code was scanned.
     *
     * The code was read off the PC's own screen and carries the PC's key, so there is nothing for
     * the person to compare: seeing it is the proof, and this is the one way a PC is trusted without
     * the fingerprint step. It also carries a one-time token, which goes to the PC inside the encrypted
     * handshake and lets this phone pair although the PC is not otherwise open to new phones.
     *
     * If a PC was paired before at the same address under the same name but with another key (it was
     * reinstalled), the code replaces it: the person is looking at the PC that says so.
     *
     * That proof exists only for the scanner. A `remosa://pair` link opened from outside the app (a web
     * page, a message, another app) proves nothing about where it came from, so it must go through
     * [handlePairingLink] and never straight here.
     */
    fun pairWithInvite(invite: PairingInvite) {
        retry = { pairWithInvite(invite) }
        beginAttempt()
        val label = invite.name ?: invite.hosts.firstOrNull() ?: "PC"
        connectJob = scope.launch {
            _pairing.value = PairingUiState.Contacting(label)
            val reached = locate(invite)
            if (reached == null) {
                _pairing.value = PairingUiState.Failed(label, FailureReason.UNREACHABLE, hint = NetworkHint.betweenAny(localNetworks.ipv4(), invite.hosts))
                return@launch
            }
            val key = invite.publicKeyBase64
            val paired = withContext(Dispatchers.IO) { store.all() }
            val replacing = (TrustResolver.resolve(key, reached.host, invite.name, paired) as? TrustDecision.KeyChanged)?.expected
            val candidate = Candidate(invite.name ?: reached.host, reached.host, reached.port, key)
            _pairing.value = PairingUiState.Connecting(candidate)
            attemptWifi(candidate, replacing, pairingToken = invite.token)
        }
    }

    /**
     * A `remosa://pair` link that something outside the app's own scanner opened (a camera app, a message,
     * a web page).
     *
     * Anyone can send a link, and the key and address in it are whatever its sender wrote, so unlike a code
     * scanned off the PC's screen it proves nothing. Acting on one would hand this phone's typing and
     * clipboard to whoever made it. So a link never pairs a PC that is not already paired: it opens a sheet
     * that sends the person to the scanner, and until they use it nothing is contacted, saved or changed,
     * and the connection the phone has now is left alone.
     *
     * A PC this phone has already paired is different: its key is already trusted, a link cannot name
     * another PC under it, and connecting proves the PC holds that key. That goes through as before.
     */
    fun handlePairingLink(invite: PairingInvite) {
        // A pairing already under way is abandoned for the link just opened; the connection in use is not.
        val current = _pairing.value
        if (current is PairingUiState.Contacting || current is PairingUiState.Connecting) connectJob?.cancel()
        scope.launch {
            val paired = withContext(Dispatchers.IO) { store.all() }
            if (paired.any { it.publicKey == invite.publicKeyBase64 }) {
                pairWithInvite(invite)
            } else {
                _pairing.value = PairingUiState.ScanInstead
            }
        }
    }

    private class Reached(val host: String, val port: Int)

    /**
     * Where the PC in a QR code can be reached right now: the first address in the code that answers
     * with the code's key, else wherever discovery has seen that key. An address may be stale, or
     * on a network this phone is not on; the key is what identifies the PC.
     */
    private suspend fun locate(invite: PairingInvite): Reached? = withContext(Dispatchers.IO) {
        // Off the main thread: this waits, and waiting is not the interface's business.
        val wanted = invite.publicKeyBase64
        for (host in invite.hosts) {
            val key = PairingIntro.fetchPublicKey(host, invite.port, prepare = lan::bind)
            if (key != null && Base64.getEncoder().encodeToString(key) == wanted) return@withContext Reached(host, invite.port)
        }
        discovery.refresh()
        val seen = withTimeoutOrNull(DISCOVERY_WAIT_MS) {
            discovery.servers.first { servers -> servers.any { it.publicKey == wanted } }
        }
        seen?.firstOrNull { it.publicKey == wanted }?.let { Reached(it.host, it.port) }
    }

    /**
     * Decide what the PC's key means: trusted already, new, or changed. Trusted PCs
     * connect; the others wait for the user.
     */
    private suspend fun decide(
        name: String,
        host: String,
        port: Int,
        key: String,
        resolverName: String? = name,
    ) {
        val paired = withContext(Dispatchers.IO) { store.all() }
        val candidate = Candidate(name, host, port, key)
        when (val decision = TrustResolver.resolve(key, host, resolverName, paired)) {
            is TrustDecision.Connect -> {
                _pairing.value = null
                attemptWifi(candidate.copy(name = decision.device.name.ifBlank { name }), replacing = null)
            }
            is TrustDecision.Verify ->
                _pairing.value = PairingUiState.Verify(candidate, formatFingerprint(key))
            is TrustDecision.KeyChanged ->
                _pairing.value = PairingUiState.Verify(candidate, formatFingerprint(key), replaces = decision.expected)
        }
    }

    /** The user compared the fingerprints and agrees: connect, and remember the PC if that works. */
    fun confirmPairing() {
        val verify = _pairing.value as? PairingUiState.Verify ?: return
        _pairing.value = PairingUiState.Connecting(verify.candidate)
        retry = { _pairing.value = PairingUiState.Verify(verify.candidate, verify.fingerprint, verify.replaces); confirmPairing() }
        connectJob?.cancel()
        connectJob = scope.launch { attemptWifi(verify.candidate, replacing = verify.replaces) }
    }

    /** Close the pairing sheet, abandoning an attempt that has not finished. */
    fun dismissPairing() {
        val current = _pairing.value
        _pairing.value = null
        if (current is PairingUiState.Connecting || current is PairingUiState.Contacting) {
            connectJob?.cancel()
            if (connectionState.value is ConnectionState.Connecting) wifi.disconnect()
        }
    }

    /** Try the last attempt again (after a failure the user may have fixed on the PC). */
    fun retry() {
        retry?.invoke()
    }

    private fun beginAttempt() {
        userDisconnected = false
        connectJob?.cancel()
        dismissWake()
        _pairing.value = null
    }

    private suspend fun attemptWifi(candidate: Candidate, replacing: PairedDevice?, pairingToken: ByteArray? = null) {
        if (bluetooth.connectionState.value !is ConnectionState.Disconnected) bluetooth.disconnect()
        _activeTransport.value = ConnectionState.Transport.WIFI
        _activeId.value = candidate.publicKey

        val target = ConnectionTarget.Wifi(candidate.host, candidate.port, candidate.publicKey, candidate.name)
        when (val outcome = wifi.connectTo(target, pairingToken)) {
            WifiInputDispatcher.ConnectOutcome.Connected -> onWifiConnected(candidate, replacing)
            is WifiInputDispatcher.ConnectOutcome.Failed -> onWifiFailed(candidate, outcome.reason)
            WifiInputDispatcher.ConnectOutcome.Superseded -> Unit
        }
    }

    /** The encrypted connection is up: only now is the PC remembered. */
    private suspend fun onWifiConnected(candidate: Candidate, replacing: PairedDevice?) {
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val existing = store.all().firstOrNull { it.publicKey == candidate.publicKey }
            // What is already known about it (what it runs, how to wake it) stays until it says otherwise.
            store.put(
                (existing ?: PairedDevice(candidate.publicKey, candidate.name, candidate.host, candidate.port, pairedAtMs = now)).copy(
                    name = candidate.name,
                    host = candidate.host,
                    port = candidate.port,
                    lastConnectedMs = now,
                ),
            )
            if (replacing != null && replacing.publicKey != candidate.publicKey) store.remove(replacing.publicKey)
            _paired.value = store.all()
        }
        _pairing.value = null
        rememberHostInfo(candidate.publicKey)
    }

    /** Once the PC says what it runs and how to wake it, keep that with the paired device. */
    private fun rememberHostInfo(publicKey: String) {
        scope.launch {
            val info = withTimeoutOrNull(OS_WAIT_MS) { wifi.hostInfo.first { it.os != HostOs.UNKNOWN } } ?: return@launch
            withContext(Dispatchers.IO) {
                val device = store.all().firstOrNull { it.publicKey == publicKey } ?: return@withContext
                val updated = device.copy(
                    osName = info.os.name,
                    wakeAddresses = info.wakeAddresses.ifEmpty { device.wakeAddresses },
                )
                if (updated != device) {
                    store.put(updated)
                    _paired.value = store.all()
                }
            }
        }
    }

    /** What the phone's own networks say about a PC at [host] that did not answer. */
    private fun hintFor(host: String): NetworkHint = NetworkHint.between(localNetworks.ipv4(), host)

    private suspend fun onWifiFailed(candidate: Candidate, reason: FailureReason) {
        when (reason) {
            FailureReason.KEY_CHANGED -> {
                // The PC answers, but not with the key we hold. Ask for the new one and let
                // the user decide whether it is the same PC reinstalled.
                val fresh = PairingIntro.fetchPublicKey(candidate.host, candidate.port, prepare = lan::bind)
                if (fresh == null) {
                    _pairing.value = PairingUiState.Failed(candidate.name, FailureReason.UNREACHABLE, candidate, hintFor(candidate.host))
                } else {
                    decide(candidate.name, candidate.host, candidate.port, Base64.getEncoder().encodeToString(fresh))
                }
            }
            FailureReason.NOT_PAIRED ->
                _pairing.value = PairingUiState.Failed(candidate.name, reason, candidate)
            else ->
                // The sheet is only open if the user is in the middle of pairing; otherwise
                // the device list reports the failure through the connection state.
                if (_pairing.value != null) {
                    val hint = if (reason == FailureReason.UNREACHABLE) hintFor(candidate.host) else NetworkHint.Unknown
                    _pairing.value = PairingUiState.Failed(candidate.name, reason, candidate, hint)
                }
        }
    }

    private fun formatFingerprint(key: String): String =
        Fingerprint.format(Fingerprint.ofBase64(key))

    // ── Connecting over Bluetooth ────────────────────────────────────

    /** Re-read the Bluetooth state and the list of devices paired in Android's settings. */
    fun refreshBluetooth() {
        _bluetoothReady.value = when {
            !hid.hasAdapter -> BluetoothAvailability.UNSUPPORTED
            !hid.hasConnectPermission() -> BluetoothAvailability.NEEDS_PERMISSION
            !hid.isEnabled -> BluetoothAvailability.OFF
            else -> BluetoothAvailability.READY
        }
        _bluetoothDevices.value = if (_bluetoothReady.value == BluetoothAvailability.READY) {
            hid.bondedDevices().map { BluetoothDeviceInfo(safeName(it), it.address) }
                .sortedBy { it.name.lowercase() }
        } else {
            emptyList()
        }
    }

    private fun safeName(device: android.bluetooth.BluetoothDevice): String =
        try { device.name ?: device.address } catch (_: SecurityException) { device.address }

    fun connectBluetooth(address: String, name: String) {
        retry = { connectBluetooth(address, name) }
        beginAttempt()
        connectJob = scope.launch {
            wifi.disconnect()
            _activeTransport.value = ConnectionState.Transport.BLUETOOTH
            _activeId.value = address
            bluetooth.connect(ConnectionTarget.Bluetooth(address, name))
        }
    }

    // ── Waking a sleeping PC ─────────────────────────────────────────

    /**
     * Wake a paired PC that is asleep, and connect to it once it is back. The packet is repeated until the PC
     * answers, because one is easily lost and nothing ever confirms it.
     */
    fun wake(entry: DeviceEntry) {
        val key = entry.publicKey ?: return
        if (entry.wakeAddresses.isEmpty()) return
        beginAttempt()
        // The message that it could not be reached is what led here; it has been dealt with.
        if (connectionState.value is ConnectionState.Failed) disconnectTransports()
        _wake.value = WakeState.Waking(entry)
        wakeJob = scope.launch {
            // Off the main thread: this goes on for a while, and none of it is the interface's business.
            val back = withContext(Dispatchers.IO) {
                withTimeoutOrNull(wakeTiming.giveUpAfterMs) { untilAwake(entry, key) }
            }
            if (back == null) {
                _wake.value = WakeState.NoAnswer(entry)
            } else {
                _wake.value = null
                contact(back)
            }
        }
    }

    /** Asks [entry] to wake until it answers with its [key]; returns where it answered from. */
    private suspend fun untilAwake(entry: DeviceEntry, key: String): DeviceEntry {
        while (true) {
            // Where discovery sees it now, else where it was last: it may come back with another address.
            val now = devices.value.firstOrNull { it.id == entry.id } ?: entry
            sendWakeUp(entry.wakeAddresses, WakeOnLan.destinations(localNetworks.ipv4(), now.host))
            val answer = PairingIntro.fetchPublicKey(
                now.host, now.port, attempts = 1, timeoutPerAttemptMs = wakeTiming.everyMs.toInt(), prepare = lan::bind,
            )
            if (answer != null && Base64.getEncoder().encodeToString(answer) == key) return now
            // Asking a PC that is off can fail at once instead of timing out.
            delay(wakeTiming.everyMs / 3)
        }
    }

    /** Stop trying to wake the PC, or put away the message that it did not wake. */
    fun dismissWake() {
        wakeJob?.cancel()
        _wake.value = null
    }

    // ── Ending and housekeeping ──────────────────────────────────────

    fun disconnect() {
        userDisconnected = true
        _activeId.value = null
        connectJob?.cancel()
        dismissWake()
        _pairing.value = null
        disconnectTransports()
        nowPlaying.stop()
        clipboard.clearLatest()
    }

    private fun disconnectTransports() {
        wifi.disconnect()
        bluetooth.disconnect()
    }

    /** Forget a paired PC. The PC will have to be verified again to reconnect. */
    fun forget(device: PairedDevice) {
        scope.launch(Dispatchers.IO) {
            store.remove(device.publicKey)
            _paired.value = store.all()
        }
        if (_wake.value?.entry?.publicKey == device.publicKey) dismissWake()
        val connected = connectionState.value
        if (connected is ConnectionState.Connected && connected.deviceName == device.name) disconnect()
    }

    fun forgetAll() {
        scope.launch(Dispatchers.IO) {
            store.clear()
            _paired.value = store.all()
        }
        disconnect()
    }

    /** Give this phone a new identity. Every PC will have to pair with it again. */
    fun resetIdentity() {
        disconnect()
        scope.launch(Dispatchers.IO) { store.resetLocalIdentity() }
    }

    /** Called when the app comes to the foreground: check at once that the PC is still there. */
    fun onAppForegrounded() {
        onScreen = true
        updateDiscovery()
        wifi.verifyNow()
        refreshBluetooth()
    }

    /** Called when the app is no longer on screen: listening for a sleeping PC costs battery. */
    fun onAppBackgrounded() {
        onScreen = false
        updateDiscovery()
    }

    /** Start or stop asking the PC what is playing (only while that is on screen). */
    fun setNowPlayingActive(active: Boolean) {
        val supported = hostInfo.value.capabilities.nowPlaying
        val connected = connectionState.value is ConnectionState.Connected &&
            _activeTransport.value == ConnectionState.Transport.WIFI
        if (active && supported && connected) nowPlaying.start() else nowPlaying.stop()
    }

    fun dispatch(event: InputEvent) {
        if (event is InputEvent.LaunchAction && event.action in ENDS_WINDOWS) endedAtMs = System.nanoTime() / 1_000_000
        activeDispatcher.dispatch(event)
    }

    /** When the person last restarted or shut down a PC from here. */
    @Volatile private var endedAtMs: Long? = null

    fun pushClipboardToPc() {
        _notices.tryEmit(
            when (clipboard.pushToPc()) {
                ClipboardSync.PushResult.SENT -> Notice.ClipboardSent
                ClipboardSync.PushResult.EMPTY -> Notice.ClipboardEmpty
                ClipboardSync.PushResult.DISABLED -> Notice.ClipboardDisabled
            },
        )
    }

    fun pullClipboardFromPc() = clipboard.pullFromPc()

    fun copyPcClipboardToPhone() {
        clipboard.copyPcClipboardToPhone()
        _notices.tryEmit(Notice.ClipboardFromPc)
    }

    // ── Reactions ────────────────────────────────────────────────────

    private fun onServerMessage(message: ServerMessage) {
        when (message) {
            is ServerMessage.Clipboard -> clipboard.onClipboardReceived(message.text)
            is ServerMessage.NowPlaying -> nowPlaying.onUpdate(message.state)
            is ServerMessage.Tile -> screen.onTile(message.packet)
            is ServerMessage.Screen -> screen.onInfo(message.info)
            is ServerMessage.Cursor -> screen.onCursor(message.cursor)
            is ServerMessage.Files -> files.onPage(message.page)
            is ServerMessage.Opened -> files.onOpened(message.file)
            is ServerMessage.Host, ServerMessage.GoingToSleep -> Unit // handled by the dispatcher
        }
    }

    /** Wi-Fi radio locks, the background notification and now-playing follow the connection. */
    private fun observeConnectionState() {
        scope.launch {
            connectionState.map { it is ConnectionState.Connected }.distinctUntilChanged().collect {
                if (it) {
                    screen.reconnected()
                    files.reconnected()
                }
            }
        }
        scope.launch { activeId.collect { files.forget() } }
        scope.launch {
            combine(connectionState, prefs.map { it.keepConnectionAlive }.distinctUntilChanged()) { state, keepAlive ->
                state to keepAlive
            }.collect { (state, keepAlive) ->
                val online = state is ConnectionState.Connected || state is ConnectionState.Reconnecting
                val overWifi = _activeTransport.value == ConnectionState.Transport.WIFI
                if (online && overWifi) wifiPerformance.acquire() else wifiPerformance.release()

                if (state is ConnectionState.Connected && keepAlive) {
                    try { RemosaConnectionService.start(app) } catch (t: Exception) {
                        // Starting a foreground service from the background can be refused.
                        Log.w(TAG, "could not start the connection service: ${t.javaClass.simpleName}")
                    }
                } else if (state !is ConnectionState.Reconnecting) {
                    RemosaConnectionService.stop(app)
                }

                if (state !is ConnectionState.Connected) nowPlaying.stop()
            }
        }
    }

    /** Opening the app connects to the PC used last, if it is on the network. */
    private fun observeAutoConnect() {
        scope.launch {
            combine(devices, connectionState, prefs) { list, state, p -> Triple(list, state, p) }
                .collect { (list, state, p) ->
                    if (autoConnectDone || userDisconnected || !p.autoConnect || !p.onboardingShown) return@collect
                    if (!discoveryWanted || state !is ConnectionState.Disconnected || _pairing.value != null) return@collect
                    val candidate = DeviceList.autoConnectCandidate(list) ?: return@collect
                    autoConnectDone = true
                    connect(candidate)
                }
        }
    }

    /** A PC that went to sleep, or was lost, is connected to again when it is heard on the network. */
    private fun observeReturn() {
        scope.launch { wifi.connectionState.collect { updateDiscovery() } }
        scope.launch {
            combine(wifi.connectionState, discovery.servers, ::Pair).collect { (state, servers) ->
                if (state !is ConnectionState.Failed || state.reason !in COMES_BACK || userDisconnected) return@collect
                if (_activeTransport.value != ConnectionState.Transport.WIFI) return@collect
                val since = maxOf(wifi.failedAtMs, endedAtMs?.plus(wakeTiming.endingTakesMs) ?: Long.MIN_VALUE)
                val heard = servers.firstOrNull { it.publicKey == _activeId.value && it.lastSeenMs >= since } ?: return@collect
                val entry = devices.value.firstOrNull { it.id == _activeId.value } ?: return@collect
                contact(entry.copy(host = heard.host, port = heard.port, online = true))
            }
        }
    }

    /** A Wi-Fi network appearing or disappearing is the cue to check the link now. */
    private fun observeNetwork() {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        try {
            cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = onNetworkChanged()
                override fun onLost(network: Network) = onNetworkChanged()
            })
        } catch (t: Exception) {
            Log.w(TAG, "network callback unavailable: ${t.javaClass.simpleName}")
        }
    }

    private fun onNetworkChanged() {
        wifi.verifyNow()
        if (discoveryWanted) discovery.refresh()
    }

    /** Stops everything. Only for tests and process teardown. */
    fun shutdown() {
        discovery.stop()
        nowPlaying.shutdown()
        screen.shutdown()
        filesScope.cancel()
        hid.cleanup()
        wifi.shutdown()
        wifiPerformance.release()
    }

    companion object {
        private const val TAG = "ConnectionManager"
        private const val OS_WAIT_MS = 4_000L

        private val ENDS_WINDOWS = setOf(InputEvent.SystemAction.RESTART, InputEvent.SystemAction.SHUT_DOWN)

        /** The ways of losing a PC after which it is worth listening for it. */
        private val COMES_BACK = setOf(FailureReason.ASLEEP, FailureReason.CONNECTION_LOST)

        /** How long to wait for discovery to show a PC whose QR code gave no address that answered. */
        private const val DISCOVERY_WAIT_MS = 4_000L

        @Volatile private var INSTANCE: ConnectionManager? = null

        fun getInstance(app: Application): ConnectionManager =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: LazyTrustStore { PairingStore.get(app) }.let { store ->
                    // Only those that can be woken: any other is found by asking it, as before.
                    val mayBeAsleep = { store.all().filter { it.wakeAddresses.isNotEmpty() }.mapTo(HashSet()) { it.host } }
                    ConnectionManager(app, store, DiscoveryService(app, LanNetworks(app), mayBeAsleep))
                }.also { INSTANCE = it }
            }
    }
}

/** Whether this phone can act as a Bluetooth keyboard right now, and if not, why. */
enum class BluetoothAvailability { UNKNOWN, READY, OFF, NEEDS_PERMISSION, UNSUPPORTED }
