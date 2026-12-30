package app.remosa

import android.os.Looper
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import app.remosa.connection.ConnectionManager
import app.remosa.core.connection.LivenessMonitor
import app.remosa.core.input.ConnectionState
import app.remosa.core.trust.PairedDevice
import app.remosa.core.wifi.LanNetworks
import app.remosa.core.wifi.WifiInputDispatcher
import app.remosa.settings.SettingsRepository
import app.remosa.testing.FakeDiscovery
import app.remosa.testing.InMemoryTrustStore
import app.remosa.testing.NoiseTestServer
import app.remosa.ui.screens.PlainApplication
import app.remosa.ui.screens.string
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The whole app with a stand-in PC: what the person sees when they open it, and when the screen was off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PlainApplication::class)
class ReturningTest {

    @get:Rule val compose = createEmptyComposeRule()

    private val pc = NoiseTestServer()
    private lateinit var manager: ConnectionManager

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        runBlocking { SettingsRepository(app).update { it.copy(onboardingShown = true, autoConnect = true) } }
        val paired = PairedDevice(pc.publicKeyBase64, "Test-PC", "127.0.0.1", pc.port, pairedAtMs = 1, lastConnectedMs = 1)
        manager = ConnectionManager(
            app, InMemoryTrustStore(listOf(paired)), FakeDiscovery(), LanNetworks(app),
            WifiInputDispatcher.Timing(tickMs = 20, reconnectAttemptMs = 400, hearWithinMs = 300),
            newMonitor = { LivenessMonitor(pingIntervalMs = 200, degradedAfterMs = 800, lostAfterMs = 1_500) },
        )
        shared(manager)
    }

    @After
    fun tearDown() {
        manager.shutdown()
        shared(null)
        pc.close()
    }

    /** The activity and its view models use the one manager of the process. */
    private fun shared(manager: ConnectionManager?) =
        ConnectionManager::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }.set(null, manager)

    private fun tab(label: Int) = compose.onNode(hasText(string(label)) and isSelectable())

    private fun until(what: (ConnectionState) -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle() // Nothing else runs it while the app is not on screen.
        what(manager.connectionState.value)
    }

    @Test
    fun `opening the app leads to the Remote, and it is still there and connected after the screen was off`() {
        ActivityScenario.launch(MainActivity::class.java).use { app ->
            until { it is ConnectionState.Connected }
            compose.waitUntil(10_000) { runCatching { tab(R.string.nav_remote).assertIsSelected() }.isSuccess }

            app.moveToState(Lifecycle.State.CREATED)
            pc.silent = true
            until { it is ConnectionState.Failed }
            pc.silent = false
            app.moveToState(Lifecycle.State.RESUMED)
            until { it is ConnectionState.Connected }
            tab(R.string.nav_remote).assertIsSelected()
        }
    }

    @Test
    fun `coming back to another page stays on that page`() {
        ActivityScenario.launch(MainActivity::class.java).use { app ->
            compose.waitUntil(10_000) { runCatching { tab(R.string.nav_remote).assertIsSelected() }.isSuccess }
            tab(R.string.nav_devices).performClick()
            app.moveToState(Lifecycle.State.CREATED)
            pc.silent = true
            until { it is ConnectionState.Failed }
            pc.silent = false
            app.moveToState(Lifecycle.State.RESUMED)
            until { it is ConnectionState.Connected }
            compose.waitForIdle()
            tab(R.string.nav_devices).assertIsSelected()
        }
    }
}
