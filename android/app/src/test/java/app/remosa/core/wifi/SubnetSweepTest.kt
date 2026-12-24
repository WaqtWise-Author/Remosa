package app.remosa.core.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubnetSweepTest {

    @Test
    fun `asks every other address of the network`() {
        val all = SubnetSweep.addresses("192.168.1.7", 24, skip = emptySet())
        assertEquals(253, all.size)
        assertEquals("192.168.1.1", all.first())
        assertEquals("192.168.1.254", all.last())
        assertFalse("itself", "192.168.1.7" in all)
    }

    @Test
    fun `a PC that may be asleep is not asked`() {
        val all = SubnetSweep.addresses("192.168.1.7", 24, skip = setOf("192.168.1.20", "10.0.0.1"))
        assertEquals(252, all.size)
        assertFalse("192.168.1.20" in all)
    }

    @Test
    fun `a large network is asked only around the phone, a tiny one whole`() {
        assertEquals("10.4.9.1", SubnetSweep.addresses("10.4.9.200", 16, emptySet()).first())
        assertEquals(listOf("10.0.0.6"), SubnetSweep.addresses("10.0.0.5", 30, emptySet()))
        assertTrue(SubnetSweep.addresses("10.0.0.5", 32, emptySet()).isEmpty())
    }
}
