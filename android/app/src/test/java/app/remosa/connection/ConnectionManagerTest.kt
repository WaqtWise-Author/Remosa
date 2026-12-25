package app.remosa.connection

import android.app.Application
import android.os.Looper
import app.remosa.core.host.HostOs
import app.remosa.core.input.ConnectionState
import app.remosa.core.input.FailureReason
import app.remosa.core.input.InputEvent
import app.remosa.core.trust.DeviceEntry
import app.remosa.core.trust.PairedDevice
import app.remosa.core.wifi.DiscoveredServer
import app.remosa.core.wifi.LanNetworks
import app.remosa.core.wifi.LocalNetwork
import app.remosa.core.wifi.LocalNetworks
import app.remosa.core.wifi.NetworkHint
import app.remosa.core.wifi.PairingInvite
import app.remosa.core.wifi.WifiInputDispatcher
import app.remosa.settings.SettingsRepository
import app.remosa.testing.FakeDiscovery
import app.remosa.testing.InMemoryTrustStore
import app.remosa.testing.NoiseTestServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Base64

/**
 * The connection logic end to end: the manager, the real Wi-Fi dispatcher and a stand-in PC
 * speaking the real protocol on loopback. Only the Keystore and the network discovery are
 * replaced. These are the rules that decide who is trusted, so they are the ones worth testing
 * as a whole: a PC is remembered only after it was confirmed *and* really connected, a changed
 * key is never accepted silently, and nothing is kept from a failed attempt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConnectionManagerTest {

    private val app get() = RuntimeEnvironment.getApplication()
    private val servers = mutableListOf<NoiseTestServer>()
    private lateinit var store: InMemoryTrustStore
    private lateinit var discovery: FakeDiscovery
    private lateinit var manager: ConnectionManager

    private val quick = WifiInputDispatcher.Timing(
        firstAttemptMs = 400, secondAttemptMs = 400, reconnectAttemptMs = 400,
        tickMs = 20, hearWithinMs = 500, diagnosisAttempts = 2, diagnosisTimeoutMs = 150,
    )

    @Before
    fun setUp() {
        build(emptyList())
    }

    private val wakeUps = java.util.concurrent.CopyOnWriteArrayList<Pair<List<String>, List<String>>>()
    private var onWakeUp: () -> Unit = {}

    private fun build(initial: List<PairedDevice>, localNetworks: LocalNetworks = LocalNetworks { emptyList() }) {
        if (::manager.isInitialized) manager.shutdown()
        store = InMemoryTrustStore(initial)
        discovery = FakeDiscovery()
        manager = ConnectionManager(
            app, store, discovery, LanNetworks(app), quick, localNetworks = localNetworks,
            wakeTiming = ConnectionManager.WakeTiming(everyMs = 60, giveUpAfterMs = 1_200, endingTakesMs = 1_500),
            sendWakeUp = { addresses, destinations -> wakeUps += addresses to destinations; onWakeUp() },
        )
        settle()
    }

    @After
    fun tearDown() {
        manager.shutdown()
        servers.forEach { it.close() }
    }

    private fun server(
        allow: (ByteArray) -> Boolean = { true },
        name: String = "Test-PC",
        hostInfo: ByteArray = byteArrayOf(0x82.toByte(), 1, 0x02, 2, 1, 0),
    ) = NoiseTestServer(allowClient = allow, hostInfoReply = hostInfo, hostname = name).also { servers += it }

    private fun entryFor(pc: NoiseTestServer, name: String = "Test-PC", paired: Boolean = false, key: String? = null) =
        DeviceEntry(name, "127.0.0.1", pc.port, key, paired = paired, online = true)

    private fun pairedDevice(pc: NoiseTestServer, name: String = "Test-PC", key: String = pc.publicKeyBase64) =
        PairedDevice(key, name, "127.0.0.1", pc.port, pairedAtMs = 1, lastConnectedMs = 1)

    private fun randomKey() = Base64.getEncoder().encodeToString(ByteArray(32).also { java.security.SecureRandom().nextBytes(it) })

    /** Lets the main thread run what the manager has posted to it. */
    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    private fun await(timeoutMs: Long = 6_000, what: String = "condition", condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            settle()
            if (System.currentTimeMillis() > deadline) fail("timed out waiting for $what; state=${manager.connectionState.value}, pairing=${manager.pairing.value}")
            Thread.sleep(10)
        }
    }

    private fun awaitConnected() = await(what = "a connection") { manager.connectionState.value is ConnectionState.Connected }

    // ── A PC seen for the first time ─────────────────────────────────

    @Test
    fun `a new PC is shown for verification and nothing is remembered yet`() {
        val pc = server()
        manager.connect(entryFor(pc))
        await(what = "the verification sheet") { manager.pairing.value is PairingUiState.Verify }

        val verify = manager.pairing.value as PairingUiState.Verify
        assertEquals("Test-PC", verify.candidate.name)
        assertEquals(pc.publicKeyBase64, verify.candidate.publicKey)
        assertNull("an ordinary new PC is not a changed identity", verify.replaces)
        assertEquals(5, verify.fingerprint.split("·").size)
        assertTrue("nothing remembered", store.all().isEmpty())
        assertEquals(ConnectionState.Disconnected, manager.connectionState.value)
    }

    @Test
    fun `confirming the fingerprint connects and only then remembers the PC`() {
        val pc = server()
        manager.connect(entryFor(pc))
        await { manager.pairing.value is PairingUiState.Verify }

        manager.confirmPairing()
        awaitConnected()
        await(what = "the PC to be saved") { store.all().isNotEmpty() }

        val saved = store.all().single()
        assertEquals(pc.publicKeyBase64, saved.publicKey)
        assertEquals("Test-PC", saved.name)
        assertEquals("127.0.0.1", saved.host)
        assertEquals(pc.port, saved.port)
        assertTrue("last connected is set", saved.lastConnectedMs > 0)
        await(what = "the sheet to close") { manager.pairing.value == null }
        assertEquals(pc.publicKeyBase64, manager.activeId.value)
    }

    @Test
    fun `cancelling the verification leaves no trace`() {
        val pc = server()
        manager.connect(entryFor(pc))
        await { manager.pairing.value is PairingUiState.Verify }

        manager.dismissPairing()
        settle()
        assertNull(manager.pairing.value)
        assertTrue(store.all().isEmpty())
        assertEquals(0, pc.handshakes.get())
    }

    @Test
    fun `a PC that has not paired this phone is not remembered`() {
        val pc = server(allow = { false })
        manager.connect(entryFor(pc))
        await { manager.pairing.value is PairingUiState.Verify }

        manager.confirmPairing()
        await(what = "the refusal") { manager.pairing.value is PairingUiState.Failed }
        val failed = manager.pairing.value as PairingUiState.Failed
        assertEquals(FailureReason.NOT_PAIRED, failed.reason)
        assertTrue("a refused PC must not be remembered", store.all().isEmpty())
    }

    @Test
    fun `a PC that does not answer on the phone's own network is said to be a firewall matter`() {
        build(emptyList(), LocalNetworks { listOf(LocalNetwork("127.0.0.2", 8)) })
        val pc = server()
        pc.silent = true
        manager.connectToAddress("127.0.0.1", pc.port)
        await(what = "the failure") { manager.pairing.value is PairingUiState.Failed }
        assertEquals(NetworkHint.SameNetwork("127.0.0.1"), (manager.pairing.value as PairingUiState.Failed).hint)
    }

    @Test
    fun `a PC on another network is said to be on another network`() {
        build(emptyList(), LocalNetworks { listOf(LocalNetwork("192.168.5.20", 24)) })
        val pc = server()
        pc.silent = true
        manager.connectToAddress("127.0.0.1", pc.port)
        await(what = "the failure") { manager.pairing.value is PairingUiState.Failed }
        assertEquals(NetworkHint.DifferentNetwork("192.168.5.20", "127.0.0.1"), (manager.pairing.value as PairingUiState.Failed).hint)
    }

    @Test
    fun `a PC that is off is reported in the sheet and not remembered`() {
        val pc = server()
        pc.silent = true
        manager.connectToAddress("127.0.0.1", pc.port)
        await(what = "the failure") { manager.pairing.value is PairingUiState.Failed }
        assertEquals(FailureReason.UNREACHABLE, (manager.pairing.value as PairingUiState.Failed).reason)
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `an address typed in is looked up and the PC names itself`() {
        val pc = server(name = "Living-Room-PC")
        manager.connectToAddress("127.0.0.1", pc.port)
        await { manager.pairing.value is PairingUiState.Verify }
        assertEquals("Living-Room-PC", (manager.pairing.value as PairingUiState.Verify).candidate.name)
    }

    // ── A PC already paired ──────────────────────────────────────────

    @Test
    fun `a paired PC connects without asking and its last use is updated`() {
        val pc = server()
        build(listOf(pairedDevice(pc).copy(lastConnectedMs = 1)))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        awaitConnected()
        assertNull("no sheet for a trusted PC", manager.pairing.value)
        await(what = "last use to be saved") { store.all().single().lastConnectedMs > 1 }
    }

    @Test
    fun `the connected PC tells the phone what it runs and the list remembers it`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        awaitConnected()
        await(what = "the operating system") { manager.hostInfo.value.os == HostOs.WINDOWS }
        await(what = "the OS to be saved") { store.all().single().osName == "WINDOWS" }
    }

    @Test
    fun `a trusted PC that moved to another address is still trusted`() {
        val pc = server()
        build(listOf(pairedDevice(pc).copy(host = "192.168.99.99")))
        // It is now found at loopback, not where it was paired.
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        awaitConnected()
        await(what = "the new address to be saved") { store.all().single().host == "127.0.0.1" }
    }

    @Test
    fun `a PC that is off is reported as unreachable without opening any sheet`() {
        val pc = server()
        pc.silent = true
        build(listOf(pairedDevice(pc)))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        await(what = "the failure") { manager.connectionState.value is ConnectionState.Failed }
        assertEquals(FailureReason.UNREACHABLE, (manager.connectionState.value as ConnectionState.Failed).reason)
        assertNull(manager.pairing.value)
        assertEquals("the PC stays paired", 1, store.all().size)
    }

    // ── A key that changed ───────────────────────────────────────────

    @Test
    fun `a paired PC that now has another key is a warning, never a silent connection`() {
        val pc = server()
        val oldKey = randomKey()
        build(listOf(pairedDevice(pc, key = oldKey)))

        manager.connect(entryFor(pc, paired = true, key = oldKey))
        await(what = "the key-change warning") { manager.pairing.value is PairingUiState.Verify }

        val warning = manager.pairing.value as PairingUiState.Verify
        assertNotNull("this is a changed identity", warning.replaces)
        assertEquals(oldKey, warning.replaces!!.publicKey)
        assertEquals(pc.publicKeyBase64, warning.candidate.publicKey)
        assertEquals("nothing was trusted meanwhile", listOf(oldKey), store.all().map { it.publicKey })
        assertEquals(0, pc.handshakes.get())
    }

    @Test
    fun `trusting the new key replaces the old one`() {
        val pc = server()
        val oldKey = randomKey()
        build(listOf(pairedDevice(pc, key = oldKey)))
        manager.connect(entryFor(pc, paired = true, key = oldKey))
        await { manager.pairing.value is PairingUiState.Verify }

        manager.confirmPairing()
        awaitConnected()
        await(what = "the keys to be swapped") { store.all().map { it.publicKey } == listOf(pc.publicKeyBase64) }
    }

    @Test
    fun `refusing the new key keeps the old one`() {
        val pc = server()
        val oldKey = randomKey()
        build(listOf(pairedDevice(pc, key = oldKey)))
        manager.connect(entryFor(pc, paired = true, key = oldKey))
        await { manager.pairing.value is PairingUiState.Verify }

        manager.dismissPairing()
        settle()
        assertEquals(listOf(oldKey), store.all().map { it.publicKey })
        assertNull(manager.pairing.value)
    }

    // ── Staying in control ───────────────────────────────────────────

    @Test
    fun `input goes through to the connected PC`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        awaitConnected()
        manager.dispatch(InputEvent.RightClick)
        val deadline = System.currentTimeMillis() + 3000
        while (pc.receivedOfType(0x02).isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(pc.receivedOfType(0x02).isNotEmpty())
    }

    @Test
    fun `disconnecting ends the connection and clears what was shown`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        awaitConnected()
        manager.disconnect()
        settle()
        assertEquals(ConnectionState.Disconnected, manager.connectionState.value)
        assertNull(manager.activeId.value)
    }

    @Test
    fun `forgetting the connected PC disconnects from it`() {
        val pc = server()
        val device = pairedDevice(pc)
        build(listOf(device))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        awaitConnected()
        manager.forget(device)
        await(what = "the PC to be forgotten") { store.all().isEmpty() }
        // The connection state is derived on the main thread, which has to run before it shows the change.
        await(what = "the connection to end") { manager.connectionState.value == ConnectionState.Disconnected }
    }

    @Test
    fun `forgetting everything empties the list`() {
        val pc = server()
        build(listOf(pairedDevice(pc), pairedDevice(pc, name = "Other", key = randomKey())))
        manager.forgetAll()
        await { store.all().isEmpty() }
        await { manager.pairedDevices.value.isEmpty() }
    }

    @Test
    fun `replacing the phone's identity is passed to the store`() {
        manager.resetIdentity()
        await { store.identityResets == 1 }
    }

    @Test
    fun `retry repeats the last attempt`() {
        val pc = server()
        pc.silent = true
        build(listOf(pairedDevice(pc)))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        await { manager.connectionState.value is ConnectionState.Failed }

        pc.silent = false
        manager.retry()
        awaitConnected()
    }

    // ── Waking a sleeping PC ─────────────────────────────────────────

    private val card = "A0:B1:C2:D3:E4:F5"

    /** A paired PC that does not answer until it has been sent [packets] wake-up packets. */
    private fun sleeping(packets: Int): NoiseTestServer {
        val pc = server()
        pc.silent = true
        onWakeUp = { if (wakeUps.size >= packets) pc.silent = false }
        build(listOf(pairedDevice(pc).copy(wakeAddresses = listOf(card))), LocalNetworks { listOf(LocalNetwork("192.168.1.7", 24)) })
        await(what = "the list") { manager.devices.value.isNotEmpty() }
        return pc
    }

    @Test
    fun `a sleeping PC is asked until it answers, and then connected to`() {
        val pc = sleeping(packets = 3)
        manager.wake(manager.devices.value.single())
        assertTrue(manager.wake.value is WakeState.Waking)
        awaitConnected()
        assertNull(manager.wake.value)
        assertEquals(1, pc.handshakes.get())
        assertEquals(listOf(card) to listOf("255.255.255.255", "192.168.1.255", "127.0.0.1"), wakeUps.first())
    }

    @Test
    fun `a PC that never answers is given up on, and said so`() {
        sleeping(packets = Int.MAX_VALUE)
        val entry = manager.devices.value.single()
        manager.wake(entry)
        await(what = "giving up") { manager.wake.value is WakeState.NoAnswer }
        assertEquals(entry, manager.wake.value?.entry)
        val sent = wakeUps.size
        assertTrue("asked more than once", sent > 1)
        Thread.sleep(200); settle()
        assertEquals("nothing more is sent", sent, wakeUps.size)
        manager.dismissWake()
        assertNull(manager.wake.value)
    }

    @Test
    fun `waking can be stopped`() {
        val pc = sleeping(packets = Int.MAX_VALUE)
        manager.wake(manager.devices.value.single())
        await(what = "the first packet") { wakeUps.isNotEmpty() }
        manager.dismissWake()
        pc.silent = false
        Thread.sleep(300); settle()
        assertNull(manager.wake.value)
        assertEquals(ConnectionState.Disconnected, manager.connectionState.value)
    }

    @Test
    fun `another PC at the address of the sleeping one is not mistaken for it`() {
        val other = server()
        build(listOf(pairedDevice(other, key = randomKey()).copy(wakeAddresses = listOf(card))))
        await(what = "the list") { manager.devices.value.isNotEmpty() }
        manager.wake(manager.devices.value.single())
        await(what = "giving up") { manager.wake.value is WakeState.NoAnswer }
        assertEquals(0, other.handshakes.get())
    }

    @Test
    fun `a PC that has said nothing about waking is left alone`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        await(what = "the list") { manager.devices.value.isNotEmpty() }
        manager.wake(manager.devices.value.single())
        assertNull(manager.wake.value)
        assertTrue(wakeUps.isEmpty())
    }

    @Test
    fun `how to wake a PC is remembered from what it says, and kept when it says nothing`() {
        val pc = server(hostInfo = byteArrayOf(0x82.toByte(), 1, 2, 2, 1, 0, 1, 0xA0.toByte(), 0xB1.toByte(), 0xC2.toByte(), 0xD3.toByte(), 0xE4.toByte(), 0xF5.toByte()))
        build(listOf(pairedDevice(pc)))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        await(what = "the address") { store.all().single().wakeAddresses == listOf(card) }

        val quiet = server()
        build(listOf(pairedDevice(quiet).copy(wakeAddresses = listOf(card))))
        discovery.found(announced(quiet))
        manager.connect(entryFor(quiet, paired = true, key = quiet.publicKeyBase64))
        await(what = "what it runs") { store.all().single().osName == "WINDOWS" }
        assertEquals(listOf(card), store.all().single().wakeAddresses)
    }

    // ── Only the Wake button wakes ───────────────────────────────────

    /** Lets time pass in which nothing should happen. */
    private fun quietly(ms: Long = 500) {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) { settle(); Thread.sleep(10) }
    }

    private fun failure() = (manager.connectionState.value as? ConnectionState.Failed)?.reason

    @Test
    fun `choosing a sleeping PC sends it nothing and says that it sleeps`() {
        val pc = sleeping(packets = Int.MAX_VALUE)
        manager.connect(manager.devices.value.single())
        await(what = "the answer") { failure() == FailureReason.ASLEEP }
        manager.retry()
        manager.onAppForegrounded()
        manager.dispatch(InputEvent.Click)
        quietly()
        assertEquals(0, pc.datagrams.get())
        assertTrue(wakeUps.isEmpty())
        assertEquals(pc.publicKeyBase64, manager.activeId.value)
    }

    @Test
    fun `a PC that was chosen while it slept is connected to when it is heard`() {
        val pc = sleeping(packets = Int.MAX_VALUE)
        manager.connect(manager.devices.value.single())
        await(what = "the answer") { failure() == FailureReason.ASLEEP }
        assertTrue("listening for it", discovery.started)
        pc.silent = false
        discovery.found(announced(pc))
        awaitConnected()
        assertTrue("no wake-up packet was needed", wakeUps.isEmpty())
        await(what = "the end of the listening") { !discovery.started }
    }

    @Test
    fun `a PC that went to sleep is not called back by what it said before`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        discovery.found(announced(pc))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        awaitConnected()
        val old = announced(pc)
        Thread.sleep(20)
        pc.broadcast(byteArrayOf(0x86.toByte()))
        await(what = "the goodbye") { failure() == FailureReason.ASLEEP }
        discovery.found(old)
        quietly()
        assertEquals(1, pc.handshakes.get())
        discovery.found(announced(pc))
        awaitConnected()
    }

    @Test
    fun `a PC that the person shut down is not called back while Windows is still ending`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        awaitConnected()
        manager.dispatch(InputEvent.LaunchAction(InputEvent.SystemAction.SHUT_DOWN))
        val pressed = System.nanoTime()
        Thread.sleep(20)
        pc.broadcast(byteArrayOf(0x86.toByte()))
        await(what = "the goodbye") { failure() == FailureReason.ASLEEP }
        // The sign-in screen's service can be heard for a moment between the end of the session and that of Windows.
        discovery.found(announced(pc))
        quietly()
        assertEquals(1, pc.handshakes.get())
        while (System.nanoTime() - pressed < 1_600_000_000) Thread.sleep(10)
        discovery.found(announced(pc))
        awaitConnected()
    }

    @Test
    fun `a sleeping PC that the person put away does not come back by itself`() {
        val pc = sleeping(packets = Int.MAX_VALUE)
        manager.connect(manager.devices.value.single())
        await(what = "the answer") { failure() == FailureReason.ASLEEP }
        manager.disconnect()
        settle()
        assertTrue("no more listening", !discovery.started)
        pc.silent = false
        discovery.found(announced(pc))
        quietly()
        assertEquals(ConnectionState.Disconnected, manager.connectionState.value)
    }

    @Test
    fun `listening for a sleeping PC pauses while the app is not on screen`() {
        sleeping(packets = Int.MAX_VALUE)
        manager.connect(manager.devices.value.single())
        await(what = "the listening") { discovery.started }
        manager.onAppBackgrounded()
        settle()
        assertTrue(!discovery.started)
        manager.onAppForegrounded()
        settle()
        assertTrue(discovery.started)
    }

    @Test
    fun `an online PC is connected to by choosing it, whatever it said about waking`() {
        val pc = server()
        build(listOf(pairedDevice(pc).copy(wakeAddresses = listOf(card))))
        discovery.found(announced(pc))
        await(what = "the list") { manager.devices.value.singleOrNull()?.online == true }
        manager.connect(manager.devices.value.single())
        awaitConnected()
    }

    // ── The device list and automatic connection ─────────────────────

    private fun announced(pc: NoiseTestServer, name: String = "Test-PC") =
        DiscoveredServer(name, "127.0.0.1", pc.port, pc.publicKeyBase64, lastSeenMs = System.nanoTime() / 1_000_000)

    @Test
    fun `the list merges paired PCs with what discovery sees`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        discovery.found(announced(pc), DiscoveredServer("Stranger", "10.0.0.9", 27631, randomKey(), 0))
        // Until the paired PCs have been read, what discovery sees is a list of two as well.
        await(what = "the merged list") { manager.devices.value.let { list -> list.size == 2 && list.any { it.paired } } }
        val byName = manager.devices.value.associateBy { it.name }
        assertTrue(byName.getValue("Test-PC").paired && byName.getValue("Test-PC").online)
        assertTrue(!byName.getValue("Stranger").paired)
    }

    @Test
    fun `opening the app connects to the PC used last, once`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        runBlocking { SettingsRepository(app).update { it.copy(onboardingShown = true) } }
        manager.startDiscovery()
        discovery.found(announced(pc))
        awaitConnected()
        assertEquals(1, pc.handshakes.get())

        // Disconnecting by hand must not bring it straight back.
        manager.disconnect()
        discovery.found(announced(pc))
        val until = System.currentTimeMillis() + 600
        while (System.currentTimeMillis() < until) { settle(); Thread.sleep(20) }
        assertEquals(ConnectionState.Disconnected, manager.connectionState.value)
    }

    @Test
    fun `automatic connection waits for the first-run guide to be finished`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        manager.startDiscovery()
        discovery.found(announced(pc))
        val until = System.currentTimeMillis() + 600
        while (System.currentTimeMillis() < until) { settle(); Thread.sleep(20) }
        assertEquals(ConnectionState.Disconnected, manager.connectionState.value)
    }

    @Test
    fun `discovery runs only while the list asks for it`() {
        manager.startDiscovery()
        assertTrue(discovery.started)
        manager.stopDiscovery()
        assertTrue(!discovery.started)
        manager.refreshDiscovery()
        assertEquals(1, discovery.refreshes)
    }

    // ── Pairing by QR code ───────────────────────────────────────────

    private val token = ByteArray(16) { (0x40 + it).toByte() }

    private fun inviteFor(
        pc: NoiseTestServer,
        token: ByteArray = this.token,
        hosts: List<String> = listOf("127.0.0.1"),
        name: String? = "Test-PC",
    ) = PairingInvite(pc.publicKey, token, pc.port, hosts, name)

    @Test
    fun `scanning the code of a PC that is closed to new phones pairs with it, with nothing to compare`() {
        val pc = server(allow = { false }).let { NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it } }
        manager.pairWithInvite(inviteFor(pc))
        awaitConnected()
        await(what = "the PC to be saved") { store.all().isNotEmpty() }

        val saved = store.all().single()
        assertEquals(pc.publicKeyBase64, saved.publicKey)
        assertEquals("Test-PC", saved.name)
        assertEquals("127.0.0.1", saved.host)
        assertEquals(pc.port, saved.port)
        await(what = "the sheet to close") { manager.pairing.value == null }
        assertTrue("the token travelled inside the handshake", pc.handshakePayloads.any { it.contentEquals(token) })
    }

    @Test
    fun `after pairing by code the PC is paired for good and needs no code again`() {
        val pc = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        manager.pairWithInvite(inviteFor(pc))
        awaitConnected()
        await(what = "the PC to be saved") { store.all().isNotEmpty() }

        manager.disconnect()
        settle()
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        awaitConnected()
        assertTrue("an ordinary connection carries no token", pc.handshakePayloads.last().isEmpty())
    }

    @Test
    fun `a code that has been used pairs no second phone`() {
        val pc = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        manager.pairWithInvite(inviteFor(pc))
        awaitConnected()

        // Another phone scans the same code (a photo of the screen, say).
        build(emptyList())
        manager.pairWithInvite(inviteFor(pc))
        await(what = "the refusal") { manager.pairing.value is PairingUiState.Failed }
        assertEquals(FailureReason.NOT_PAIRED, (manager.pairing.value as PairingUiState.Failed).reason)
        assertTrue("a refused PC is not remembered", store.all().isEmpty())
        assertTrue(pc.tokenSpent)
    }

    @Test
    fun `a wrong token is refused and nothing is remembered`() {
        val pc = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        manager.pairWithInvite(inviteFor(pc, token = ByteArray(16) { 1 }))
        await(what = "the refusal") { manager.pairing.value is PairingUiState.Failed }
        assertEquals(FailureReason.NOT_PAIRED, (manager.pairing.value as PairingUiState.Failed).reason)
        assertTrue(store.all().isEmpty())
        assertEquals(0, pc.handshakes.get())
    }

    @Test
    fun `an address in the code that holds another PC is not used`() {
        val real = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        val other = server()
        // The code names the real PC, but its address now belongs to another Remosa PC.
        discovery.found(DiscoveredServer("Test-PC", "127.0.0.1", real.port, real.publicKeyBase64, lastSeenMs = 1))
        manager.pairWithInvite(PairingInvite(real.publicKey, token, other.port, listOf("127.0.0.1"), "Test-PC"))
        // The wrong PC answers with a different key, so the code's PC is looked for by its key instead.
        await(timeoutMs = 10_000, what = "a connection to the right PC") { manager.connectionState.value is ConnectionState.Connected }
        assertEquals(real.publicKeyBase64, store.all().single().publicKey)
        assertEquals("the other PC never saw the token", 0, other.handshakePayloads.size)
    }

    @Test
    fun `a stale address falls back to finding the PC by its key`() {
        val pc = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        discovery.found(DiscoveredServer("Test-PC", "127.0.0.1", pc.port, pc.publicKeyBase64, lastSeenMs = 1))
        manager.pairWithInvite(inviteFor(pc, hosts = listOf("192.168.99.99")))
        await(timeoutMs = 12_000, what = "a connection") { manager.connectionState.value is ConnectionState.Connected }
        assertEquals("127.0.0.1", store.all().single().host)
    }

    @Test
    fun `a PC that cannot be found at all is reported as unreachable and not remembered`() {
        val pc = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        pc.silent = true
        manager.pairWithInvite(inviteFor(pc))
        await(timeoutMs = 12_000, what = "the failure") { manager.pairing.value is PairingUiState.Failed }
        assertEquals(FailureReason.UNREACHABLE, (manager.pairing.value as PairingUiState.Failed).reason)
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `a PC paired before under another key is replaced by its code`() {
        val reinstalled = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        val oldKey = randomKey()
        build(listOf(PairedDevice(oldKey, "Test-PC", "127.0.0.1", reinstalled.port, pairedAtMs = 1, lastConnectedMs = 1)))

        manager.pairWithInvite(inviteFor(reinstalled))
        awaitConnected()
        await(what = "the old record to be replaced") { store.all().singleOrNull()?.publicKey == reinstalled.publicKeyBase64 }
        assertTrue("the old identity is gone", store.all().none { it.publicKey == oldKey })
    }

    @Test
    fun `scanning a code while another attempt is under way starts again cleanly`() {
        val pc = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        manager.connectToAddress("127.0.0.1", pc.port)
        await { manager.pairing.value is PairingUiState.Verify }

        manager.pairWithInvite(inviteFor(pc))
        awaitConnected()
        assertNull("the fingerprint sheet is gone", (manager.pairing.value as? PairingUiState.Verify))
    }

    // ── A link opened from outside the app ───────────────────────────
    //
    // Anyone can send a remosa://pair link (a web page, a message), so unlike a code scanned off the PC's
    // own screen it proves nothing. It must never pair a new PC, and must not even contact one.

    @Test
    fun `a link for a PC that is not paired sends the person to the scanner and contacts nothing`() {
        val pc = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        manager.handlePairingLink(inviteFor(pc))
        await(what = "the scanner prompt") { manager.pairing.value is PairingUiState.ScanInstead }

        assertEquals("the PC was never asked for its key", 0, pc.intros.get())
        assertEquals("no handshake, so the token went nowhere", 0, pc.handshakePayloads.size)
        assertTrue("nothing remembered", store.all().isEmpty())
        assertEquals(ConnectionState.Disconnected, manager.connectionState.value)
    }

    @Test
    fun `closing the scanner prompt leaves no trace`() {
        val pc = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        manager.handlePairingLink(inviteFor(pc))
        await(what = "the scanner prompt") { manager.pairing.value is PairingUiState.ScanInstead }

        manager.dismissPairing()
        settle()
        assertNull(manager.pairing.value)
        assertTrue(store.all().isEmpty())
        assertEquals(0, pc.intros.get())
    }

    @Test
    fun `a link naming a paired PC's address and name under another key replaces nothing`() {
        val pc = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }
        val oldKey = randomKey()
        build(listOf(PairedDevice(oldKey, "Test-PC", "127.0.0.1", pc.port, pairedAtMs = 1, lastConnectedMs = 1)))

        manager.handlePairingLink(inviteFor(pc))
        await(what = "the scanner prompt") { manager.pairing.value is PairingUiState.ScanInstead }

        assertEquals("the old key is still the trusted one", listOf(oldKey), store.all().map { it.publicKey })
        assertEquals(0, pc.intros.get())
    }

    @Test
    fun `a link opened while connected leaves the live connection alone`() {
        val trusted = server()
        build(listOf(pairedDevice(trusted)))
        manager.connect(entryFor(trusted, paired = true, key = trusted.publicKeyBase64))
        awaitConnected()
        val stranger = NoiseTestServer(allowClient = { false }, requiredToken = token).also { servers += it }

        manager.handlePairingLink(inviteFor(stranger))
        await(what = "the scanner prompt") { manager.pairing.value is PairingUiState.ScanInstead }
        assertTrue("still connected while the prompt is open", manager.connectionState.value is ConnectionState.Connected)
        assertEquals(trusted.publicKeyBase64, manager.activeId.value)

        manager.dismissPairing()
        settle()
        assertTrue("and after it is closed", manager.connectionState.value is ConnectionState.Connected)
        assertEquals(0, stranger.intros.get())
    }

    @Test
    fun `a link for a PC that is already paired connects without asking`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        manager.handlePairingLink(inviteFor(pc))
        awaitConnected()
        assertTrue("nothing to ask: its key was trusted already", manager.pairing.value !is PairingUiState.ScanInstead)
    }

    // ── The PC's screen ────────────────────────────────────────────────

    @Test
    fun `the screen is asked for while it is watched, and starts afresh after the connection was lost`() {
        val pc = server()
        build(listOf(pairedDevice(pc)))
        manager.connect(entryFor(pc, paired = true, key = pc.publicKeyBase64))
        await(what = "the connection") { manager.connectionState.value is ConnectionState.Connected }
        assertTrue("not before it is wanted", pc.receivedOfType(0x13).isEmpty())

        manager.screen.start(1920)
        await(what = "the question") { pc.receivedOfType(0x13).isNotEmpty() }
        val view = pc.receivedOfType(0x13).last()[4]
        pc.broadcast(byteArrayOf(0x83.toByte(), 1, 0, 96, 0, 64, 0, 32, 0, 0, 1))
        await(what = "the picture") { manager.screen.view.value.picture?.width == 96 }

        pc.silent = true
        await(20_000, "the loss") { manager.connectionState.value !is ConnectionState.Connected }
        pc.silent = false
        discovery.found(announced(pc))
        await(20_000, "the new connection") { manager.connectionState.value is ConnectionState.Connected }
        await(what = "a question for a fresh picture") { pc.receivedOfType(0x13).last()[4] != view }

        manager.screen.stop()
        await(what = "the end") { pc.receivedOfType(0x14).isNotEmpty() }
    }
}
