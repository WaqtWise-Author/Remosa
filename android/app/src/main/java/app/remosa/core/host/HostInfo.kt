package app.remosa.core.host

import app.remosa.core.wifi.WakeOnLan

/** Operating system of the PC the phone is controlling. */
enum class HostOs {
    /** The PC has not said (only a Bluetooth connection so far, or an older server). */
    UNKNOWN,
    WINDOWS,
}

/** Optional features a server offers, so the app can hide what is not there. */
data class HostCapabilities(
    /** `NowPlaying` replies carry real data (otherwise the card would stay empty). */
    val nowPlaying: Boolean = false,
    val clipboard: Boolean = true,
    /** The PC can show what is on its screen. */
    val screen: Boolean = false,
    /** The PC lists its drives and folders, and opens files. */
    val files: Boolean = false,
    /** The PC closes the player or the window in front, and leaves the desktop alone. */
    val closeWindow: Boolean = false,
    /** The PC can be put to sleep, restarted and shut down. */
    val power: Boolean = false,
    /** It can hibernate too: Windows has that switched on. */
    val hibernate: Boolean = false,
)

/** What the server told the phone about itself. */
data class HostInfo(
    val os: HostOs = HostOs.UNKNOWN,
    val capabilities: HostCapabilities = HostCapabilities(),
    /** Server version such as `"2.1.0"`, or null if the server did not report one. */
    val version: String? = null,
    /** The PC's network cards, like `A0:B1:C2:D3:E4:F5`: what to wake it by while it sleeps. */
    val wakeAddresses: List<String> = emptyList(),
) {
    companion object {
        /** What to assume until (or unless) the server answers a host-info query. */
        val UNKNOWN = HostInfo()
    }
}

/**
 * Wire format of the host-info exchange (all inside the encrypted transport):
 *
 *  - phone to PC: `[0x12]`
 *  - PC to phone: `[0x82][os: u8][capabilities: u8][major: u8][minor: u8][patch: u8]`, then
 *    `[count: u8]{[6 bytes: a network card's address]}`, which older servers leave out
 *
 * Capability bits: `0x01` now-playing, `0x02` clipboard, `0x04` screen, `0x08` files, `0x10` close
 * window, `0x20` power, `0x40` hibernate. Trailing bytes a newer server may append are ignored, and an unrecognised OS byte decodes as
 * [HostOs.UNKNOWN], so a newer server never breaks an older app.
 */
object HostInfoCodec {
    const val MSG_HOST_INFO_QUERY: Byte = 0x12
    const val MSG_HOST_INFO: Byte = 0x82.toByte()

    private const val MIN_LENGTH = 6
    private const val CAP_NOW_PLAYING = 0x01
    private const val CAP_CLIPBOARD = 0x02
    private const val CAP_SCREEN = 0x04
    private const val CAP_FILES = 0x08
    private const val CAP_CLOSE_WINDOW = 0x10
    private const val CAP_POWER = 0x20
    private const val CAP_HIBERNATE = 0x40
    private const val CARD_LENGTH = 6
    private const val MAX_CARDS = 4

    /** Parses a decrypted server message, or null if it is not a valid host-info reply. */
    fun parse(buf: ByteArray, len: Int): HostInfo? {
        if (len < MIN_LENGTH || len > buf.size || buf[0] != MSG_HOST_INFO) return null
        val os = when (buf[1].toInt() and 0xFF) {
            1 -> HostOs.WINDOWS
            else -> HostOs.UNKNOWN
        }
        val caps = buf[2].toInt() and 0xFF
        val version = "${buf[3].toInt() and 0xFF}.${buf[4].toInt() and 0xFF}.${buf[5].toInt() and 0xFF}"
        return HostInfo(
            os = os,
            capabilities = HostCapabilities(
                nowPlaying = caps and CAP_NOW_PLAYING != 0,
                clipboard = caps and CAP_CLIPBOARD != 0,
                screen = caps and CAP_SCREEN != 0,
                files = caps and CAP_FILES != 0,
                closeWindow = caps and CAP_CLOSE_WINDOW != 0,
                power = caps and CAP_POWER != 0,
                hibernate = caps and CAP_HIBERNATE != 0,
            ),
            version = version,
            wakeAddresses = parseCards(buf, len),
        )
    }

    /** The network cards after the fixed part. A list that was cut short is read as far as it goes. */
    private fun parseCards(buf: ByteArray, len: Int): List<String> {
        if (len <= MIN_LENGTH) return emptyList()
        val start = MIN_LENGTH + 1
        val count = minOf(buf[MIN_LENGTH].toInt() and 0xFF, MAX_CARDS, (len - start) / CARD_LENGTH)
        return List(count) { i ->
            WakeOnLan.formatAddress(buf.copyOfRange(start + i * CARD_LENGTH, start + (i + 1) * CARD_LENGTH))
        }
    }
}
