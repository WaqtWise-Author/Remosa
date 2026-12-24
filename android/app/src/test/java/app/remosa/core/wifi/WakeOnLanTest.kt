package app.remosa.core.wifi

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class WakeOnLanTest {

    private val card = "A0:B1:C2:D3:E4:F5"
    private val bytes = byteArrayOf(0xA0.toByte(), 0xB1.toByte(), 0xC2.toByte(), 0xD3.toByte(), 0xE4.toByte(), 0xF5.toByte())

    @Test
    fun `an address is read and written the same way`() {
        assertArrayEquals(bytes, WakeOnLan.parseAddress(card))
        assertEquals(card, WakeOnLan.formatAddress(bytes))
    }

    @Test
    fun `what is not an address is refused`() {
        for (bad in listOf("", "A0:B1:C2:D3:E4", "A0:B1:C2:D3:E4:F5:00", "A0:B1:C2:D3:E4:G5", "A0B1C2D3E4F5", "A0:B1:C2:D3:E4:-1", "A0:B1:C2:D3:E4:5")) {
            assertNull(bad, WakeOnLan.parseAddress(bad))
        }
    }

    @Test
    fun `the magic packet is six FFs and the address sixteen times`() {
        val packet = WakeOnLan.magicPacket(bytes)
        assertEquals(102, packet.size)
        assertTrue(packet.take(6).all { it == 0xFF.toByte() })
        for (i in 1..16) assertArrayEquals("copy $i", bytes, packet.copyOfRange(i * 6, i * 6 + 6))
    }

    @Test
    fun `everyone on a network has an address`() {
        assertEquals("192.168.1.255", WakeOnLan.broadcastOf(LocalNetwork("192.168.1.42", 24)))
        assertEquals("10.0.3.255", WakeOnLan.broadcastOf(LocalNetwork("10.0.1.9", 22)))
        assertEquals("172.31.255.255", WakeOnLan.broadcastOf(LocalNetwork("172.16.5.9", 12)))
        assertNull(WakeOnLan.broadcastOf(LocalNetwork("10.0.0.1", 32)))
        assertNull(WakeOnLan.broadcastOf(LocalNetwork("10.0.0.1", 31)))
        assertNull(WakeOnLan.broadcastOf(LocalNetwork("10.0.0.1", 0)))
        assertNull(WakeOnLan.broadcastOf(LocalNetwork("fe80::1", 24)))
    }

    @Test
    fun `it goes to everyone and to where the PC was last`() {
        assertEquals(
            listOf("255.255.255.255", "192.168.1.255", "192.168.1.20"),
            WakeOnLan.destinations(listOf(LocalNetwork("192.168.1.42", 24)), "192.168.1.20"),
        )
        assertEquals(listOf("255.255.255.255", "192.168.1.20"), WakeOnLan.destinations(emptyList(), "192.168.1.20"))
    }

    @Test
    fun `the packet arrives, and one bad destination does not stop the others`() {
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { sleeping ->
            sleeping.soTimeout = 2_000
            assertTrue(WakeOnLan.send(listOf("nonsense", card), listOf("not a host.invalid", "127.0.0.1"), ports = intArrayOf(sleeping.localPort)))
            val packet = DatagramPacket(ByteArray(200), 200)
            sleeping.receive(packet)
            assertArrayEquals(WakeOnLan.magicPacket(bytes), packet.data.copyOf(packet.length))
        }
    }

    @Test
    fun `with no usable address nothing is sent`() {
        assertFalse(WakeOnLan.send(listOf("nonsense"), listOf("127.0.0.1")))
        assertFalse(WakeOnLan.send(emptyList(), listOf("127.0.0.1")))
    }
}
