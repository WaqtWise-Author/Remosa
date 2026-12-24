package app.remosa.core.wifi

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Wakes a sleeping PC over the network ("Wake-on-LAN").
 *
 * A sleeping PC's network card stays on just enough to watch for one thing: a *magic packet*, six bytes of
 * `FF` and then the card's own hardware address sixteen times. Nothing answers it, and nothing about it is
 * secret: all it can do is switch the PC on. Whoever is then at the lock screen still needs the password.
 */
object WakeOnLan {

    /** Where the packet is sent. The card does not look at the port; these are the customary ones. */
    private val PORTS = intArrayOf(9, 7)

    private const val ADDRESS_LENGTH = 6
    private const val REPEATS = 16
    private const val EVERYONE = "255.255.255.255"

    /** The bytes of a hardware address written like `A0:B1:C2:D3:E4:F5`, or null if it is not one. */
    fun parseAddress(text: String): ByteArray? {
        val parts = text.split(':')
        if (parts.size != ADDRESS_LENGTH || parts.any { part -> part.length != 2 || part.any { it.digitToIntOrNull(16) == null } }) return null
        return ByteArray(ADDRESS_LENGTH) { parts[it].toInt(16).toByte() }
    }

    fun formatAddress(bytes: ByteArray): String =
        bytes.joinToString(":") { "%02X".format(java.util.Locale.ROOT, it.toInt() and 0xFF) }

    fun magicPacket(address: ByteArray): ByteArray {
        require(address.size == ADDRESS_LENGTH)
        val packet = ByteArray(ADDRESS_LENGTH * (1 + REPEATS)) { 0xFF.toByte() }
        repeat(REPEATS) { address.copyInto(packet, ADDRESS_LENGTH * (1 + it)) }
        return packet
    }

    /**
     * Who to send it to: everyone on each of the phone's networks, since a sleeping PC has no address of its own to
     * be found at, and the PC's last address too, for the routers that drop messages meant for everyone.
     */
    fun destinations(locals: List<LocalNetwork>, lastHost: String): List<String> =
        (listOf(EVERYONE) + locals.mapNotNull { broadcastOf(it) } + lastHost).distinct()

    /** The address that means "everyone" on a network, or null if it has none. */
    fun broadcastOf(network: LocalNetwork): String? {
        if (network.prefixLength !in 1..30) return null
        val own = NetworkHint.ipv4OrNull(network.address) ?: return null
        val everyone = own or (-1 ushr network.prefixLength)
        return (3 downTo 0).joinToString(".") { ((everyone ushr (it * 8)) and 0xFF).toString() }
    }

    /** Sends the packet for each of [addresses] once. Returns whether anything could be sent. Blocks briefly. */
    fun send(
        addresses: List<String>,
        destinations: List<String>,
        prepare: (DatagramSocket) -> Unit = {},
        ports: IntArray = PORTS,
    ): Boolean {
        val packets = addresses.mapNotNull(::parseAddress).map(::magicPacket)
        var sent = false
        try {
            DatagramSocket().use { socket ->
                prepare(socket)
                socket.broadcast = true
                for (destination in destinations) for (port in ports) for (packet in packets) {
                    // One network refusing (it is just going away, say) says nothing about the others.
                    try {
                        socket.send(DatagramPacket(packet, packet.size, InetAddress.getByName(destination), port))
                        sent = true
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
        return sent
    }
}
