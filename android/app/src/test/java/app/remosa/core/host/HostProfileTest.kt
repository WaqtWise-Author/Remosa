package app.remosa.core.host

import app.remosa.core.input.HidKeyCodes
import app.remosa.core.input.HidModifierMask
import app.remosa.core.input.InputEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostProfileTest {

    @Test
    fun `modifier keys are named the way Windows names them`() {
        assertEquals("Win", HostProfile.meta.symbol)
        assertEquals("Windows", HostProfile.meta.spokenName)
        assertEquals("Ctrl", HostProfile.ctrl.symbol)
        assertEquals("Control", HostProfile.ctrl.spokenName)
        assertEquals("Alt", HostProfile.alt.symbol)
    }

    @Test
    fun `the common shortcuts are the ones Windows uses`() {
        assertEquals(Chord(HidKeyCodes.C, HidModifierMask.LEFT_CTRL), HostProfile.chord(ShortcutId.COPY))
        assertEquals(Chord(HidKeyCodes.V, HidModifierMask.LEFT_CTRL), HostProfile.chord(ShortcutId.PASTE))
        assertEquals(Chord(HidKeyCodes.Y, HidModifierMask.LEFT_CTRL), HostProfile.chord(ShortcutId.REDO))
        assertEquals(Chord(HidKeyCodes.TAB, HidModifierMask.LEFT_ALT), HostProfile.chord(ShortcutId.SWITCH_APP))
        assertEquals(Chord(HidKeyCodes.F5, 0), HostProfile.chord(ShortcutId.REFRESH))
    }

    @Test
    fun `every shortcut maps to a real key`() {
        for (id in ShortcutId.values()) assertTrue("$id has no key", HostProfile.chord(id).keyCode != 0)
    }

    @Test
    fun `chords render the way users read them`() {
        assertEquals("Ctrl+C", HostProfile.describe(HostProfile.chord(ShortcutId.COPY)))
        assertEquals("Alt+Tab", HostProfile.describe(HostProfile.chord(ShortcutId.SWITCH_APP)))
        assertEquals("F5", HostProfile.describe(HostProfile.chord(ShortcutId.REFRESH)))
        assertEquals("Win+Shift+S", HostProfile.describe(HostProfile.systemChord(InputEvent.SystemAction.SCREENSHOT)!!))
    }

    @Test
    fun `key names cover letters digits function keys and common keys`() {
        assertEquals("A", HostProfile.keyName(HidKeyCodes.A))
        assertEquals("Z", HostProfile.keyName(HidKeyCodes.Z))
        assertEquals("1", HostProfile.keyName(HidKeyCodes.NUM_1))
        assertEquals("0", HostProfile.keyName(HidKeyCodes.NUM_0))
        assertEquals("F1", HostProfile.keyName(HidKeyCodes.F1))
        assertEquals("F12", HostProfile.keyName(HidKeyCodes.F12))
        assertEquals("Tab", HostProfile.keyName(HidKeyCodes.TAB))
        assertEquals("Esc", HostProfile.keyName(HidKeyCodes.ESC))
    }

    // ── host info wire codec ────────────────────────────────────────────

    private fun reply(os: Int, caps: Int, v: Triple<Int, Int, Int> = Triple(2, 1, 7)) = byteArrayOf(
        HostInfoCodec.MSG_HOST_INFO, os.toByte(), caps.toByte(),
        v.first.toByte(), v.second.toByte(), v.third.toByte()
    )

    @Test
    fun `each ability is its own bit`() {
        fun caps(bits: Int) = HostInfoCodec.parse(reply(os = 1, caps = bits), 6)!!.capabilities
        assertEquals(HostCapabilities(clipboard = false), caps(0))
        assertEquals(HostCapabilities(clipboard = false, screen = true), caps(0x04))
        assertEquals(HostCapabilities(clipboard = false, files = true), caps(0x08))
        assertEquals(HostCapabilities(clipboard = false, closeWindow = true), caps(0x10))
        assertEquals(HostCapabilities(clipboard = false, power = true), caps(0x20))
        assertEquals(HostCapabilities(clipboard = false, power = true, hibernate = true), caps(0x60))
    }

    @Test
    fun `host info replies decode`() {
        val info = HostInfoCodec.parse(reply(os = 1, caps = 0x02), 6)!!
        assertEquals(HostOs.WINDOWS, info.os)
        assertTrue(info.capabilities.clipboard)
        assertTrue(!info.capabilities.nowPlaying)
        assertEquals("2.1.7", info.version)
    }

    @Test
    fun `every os byte decodes and unknown ones degrade gracefully`() {
        assertEquals(HostOs.WINDOWS, HostInfoCodec.parse(reply(1, 0), 6)!!.os)
        // 2 and 3 were macOS and Linux in the original project; this app is for Windows PCs.
        assertEquals(HostOs.UNKNOWN, HostInfoCodec.parse(reply(2, 0), 6)!!.os)
        assertEquals(HostOs.UNKNOWN, HostInfoCodec.parse(reply(3, 0), 6)!!.os)
        assertEquals(HostOs.UNKNOWN, HostInfoCodec.parse(reply(0, 0), 6)!!.os)
        assertEquals(HostOs.UNKNOWN, HostInfoCodec.parse(reply(250, 0), 6)!!.os)
    }

    @Test
    fun `capability bits are independent`() {
        assertTrue(HostInfoCodec.parse(reply(1, 0x01), 6)!!.capabilities.nowPlaying)
        assertTrue(!HostInfoCodec.parse(reply(1, 0x01), 6)!!.capabilities.clipboard)
        val both = HostInfoCodec.parse(reply(1, 0x03), 6)!!.capabilities
        assertTrue(both.nowPlaying && both.clipboard)
        val none = HostInfoCodec.parse(reply(1, 0x00), 6)!!.capabilities
        assertTrue(!none.nowPlaying && !none.clipboard)
    }

    @Test
    fun `the network cards to wake the PC by are read as far as they go`() {
        fun cards(vararg tail: Int) = (reply(1, 0) + ByteArray(tail.size) { tail[it].toByte() }).let { HostInfoCodec.parse(it, it.size)!!.wakeAddresses }
        assertEquals(emptyList<String>(), cards())
        assertEquals(emptyList<String>(), cards(0))
        assertEquals(listOf("A0:01:02:03:04:F5"), cards(1, 0xA0, 1, 2, 3, 4, 0xF5))
        assertEquals("cut short", listOf("01:02:03:04:05:06"), cards(2, 1, 2, 3, 4, 5, 6, 7, 8))
        assertEquals("what follows is not a card", listOf("01:02:03:04:05:06"), cards(1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12))
        assertEquals("no more than four", 4, cards(200, *IntArray(60) { 7 }).size)
    }

    @Test
    fun `trailing fields from a newer server are ignored`() {
        val longer = reply(1, 0x03) + byteArrayOf(0, 9, 9)
        val info = HostInfoCodec.parse(longer, longer.size)!!
        assertEquals(HostOs.WINDOWS, info.os)
        assertEquals("2.1.7", info.version)
    }

    @Test
    fun `malformed or unrelated messages are rejected`() {
        assertNull(HostInfoCodec.parse(reply(1, 0), 5))                      // truncated
        assertNull(HostInfoCodec.parse(ByteArray(0), 0))
        assertNull(HostInfoCodec.parse(byteArrayOf(0x80.toByte(), 1, 2, 3, 4, 5), 6)) // clipboard data
        assertNull(HostInfoCodec.parse(reply(1, 0), 99))                     // length lies about the buffer
        assertNotEquals(HostInfoCodec.MSG_HOST_INFO, HostInfoCodec.MSG_HOST_INFO_QUERY)
    }

    @Test
    fun `version bytes above 127 are not read as negative numbers`() {
        val info = HostInfoCodec.parse(reply(1, 0, Triple(200, 255, 128)), 6)!!
        assertEquals("200.255.128", info.version)
    }

    // ── System chords (needed when only key presses can be sent) ─────────

    @Test
    fun `the screen is locked with Win and L`() {
        assertEquals(Chord(HidKeyCodes.L, HidModifierMask.LEFT_META), HostProfile.lockChord)
    }

    @Test
    fun `there is a shortcut for every action that Windows has one for`() {
        val onlyThePcItself = setOf("BROWSER", "CLOSE_WINDOW", "SLEEP", "HIBERNATE", "RESTART", "SHUT_DOWN")
        for (action in InputEvent.SystemAction.values()) {
            val chord = HostProfile.systemChord(action)
            if (action.name in onlyThePcItself) assertNull("$action", chord) else assertTrue("$action", chord != null)
        }
        assertEquals(Chord(HidKeyCodes.D, HidModifierMask.LEFT_META), HostProfile.systemChord(InputEvent.SystemAction.SHOW_DESKTOP))
        assertEquals(
            Chord(HidKeyCodes.ESC, HidModifierMask.LEFT_CTRL or HidModifierMask.LEFT_SHIFT),
            HostProfile.systemChord(InputEvent.SystemAction.TASK_MANAGER),
        )
    }
}
