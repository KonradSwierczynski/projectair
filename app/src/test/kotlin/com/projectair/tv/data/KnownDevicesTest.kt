package com.projectair.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownDevicesTest {

    private val phone = KnownDevice("AA:BB", "Anna's iPhone", "iPhone15,2", lastSeenMs = 100)

    @Test
    fun `a new device is added undecided`() {
        val list = DeviceRules.seen(emptyList(), "AA:BB", "Anna's iPhone", "iPhone15,2", 100)
        assertEquals(listOf(phone), list)
    }

    @Test
    fun `seeing a device again refreshes it and keeps the decision`() {
        val trusted = phone.copy(trust = Trust.TRUSTED, pairedKey = "key")
        val list = DeviceRules.seen(listOf(trusted), "AA:BB", "Anna's new iPhone", "", 200)
        assertEquals(listOf(trusted.copy(name = "Anna's new iPhone", lastSeenMs = 200)), list)
    }

    @Test
    fun `a device without an ID is not recorded`() {
        assertTrue(DeviceRules.seen(emptyList(), "", "x", "y", 1).isEmpty())
    }

    @Test
    fun `pairing trusts the device and remembers its key`() {
        val list = DeviceRules.paired(listOf(phone), "AA:BB", "key", "Anna's iPhone", 300)
        assertEquals(Trust.TRUSTED, list.single().trust)
        assertEquals("key", list.single().pairedKey)
        assertTrue(DeviceRules.isPaired(list, "key"))
        assertFalse(DeviceRules.isPaired(list, "other"))
        assertFalse(DeviceRules.isPaired(list, ""))
    }

    @Test
    fun `pairing does not lift a block`() {
        val list = DeviceRules.paired(listOf(phone.copy(trust = Trust.BLOCKED)), "AA:BB", "key", "", 300)
        assertEquals(Trust.BLOCKED, list.single().trust)
        // still counts as paired, so it is refused without showing a PIN first
        assertTrue(DeviceRules.isPaired(list, "key"))
    }

    @Test
    fun `a proven key must belong to the device ID claimed`() {
        val blocked = phone.copy(trust = Trust.BLOCKED, pairedKey = "blocked-key")
        val tv = KnownDevice("CC:DD", "Living room iPad", "iPad13,1", trust = Trust.TRUSTED, pairedKey = "ipad-key")
        val list = listOf(blocked, tv)
        assertTrue(DeviceRules.keyMatches(list, "CC:DD", "ipad-key"))
        // the blocked phone claiming the iPad's ID
        assertFalse(DeviceRules.keyMatches(list, "CC:DD", "blocked-key"))
        assertFalse(DeviceRules.keyMatches(list, "EE:FF", "unknown-key"))
        // no PIN required: no key to check
        assertTrue(DeviceRules.keyMatches(list, "EE:FF", null))
    }

    @Test
    fun `a key moves to the device that paired with it last`() {
        val other = KnownDevice("CC:DD", "Mac", "Mac14,2", pairedKey = "key")
        val list = DeviceRules.paired(listOf(other), "AA:BB", "key", "iPhone", 300)
        assertNull(list.first { it.deviceId == "CC:DD" }.pairedKey)
        assertEquals("key", list.first { it.deviceId == "AA:BB" }.pairedKey)
    }

    @Test
    fun `forgetting removes the device and its pairing`() {
        val list = DeviceRules.forget(listOf(phone.copy(pairedKey = "key")), "AA:BB")
        assertTrue(list.isEmpty())
        assertFalse(DeviceRules.isPaired(list, "key"))
    }

    @Test
    fun `trust can be changed`() {
        val list = DeviceRules.setTrust(listOf(phone), "AA:BB", Trust.BLOCKED)
        assertEquals(Trust.BLOCKED, list.single().trust)
        assertEquals(Trust.NONE, DeviceRules.setTrust(list, "AA:BB", Trust.NONE).single().trust)
    }

    @Test
    fun `only the oldest undecided devices are dropped`() {
        val undecided = (1..DeviceRules.MAX_UNDECIDED + 5).map { KnownDevice("u$it", "", "", lastSeenMs = it.toLong()) }
        val blocked = KnownDevice("b", "", "", trust = Trust.BLOCKED, lastSeenMs = 0)
        val pruned = DeviceRules.prune(undecided + blocked)
        assertEquals(DeviceRules.MAX_UNDECIDED + 1, pruned.size)
        assertTrue(blocked in pruned)
        assertTrue(pruned.none { it.deviceId in setOf("u1", "u2", "u3", "u4", "u5") })
    }

    @Test
    fun `the list is sorted newest first`() {
        val old = phone.copy(deviceId = "old", lastSeenMs = 1)
        assertEquals(listOf(phone, old), DeviceRules.sorted(listOf(old, phone)))
    }

    @Test
    fun `the file format keeps every field, including awkward characters`() {
        val devices = listOf(
            phone.copy(trust = Trust.TRUSTED, pairedKey = "abc+/="),
            KnownDevice("CC:DD", "Tab\there, 100% new\nline", "Mac14,2", Trust.BLOCKED, null, 42),
        )
        assertEquals(devices, DeviceRules.decode(DeviceRules.encode(devices)))
    }

    @Test
    fun `an unknown file or a broken line does not lose the rest`() {
        assertTrue(DeviceRules.decode("something else\nAA\tb\tc\tNONE\t\t1").isEmpty())
        val text = DeviceRules.encode(listOf(phone)) + "broken line\n"
        assertEquals(listOf(phone), DeviceRules.decode(text))
    }

    @Test
    fun `an unknown trust value reads as undecided`() {
        val text = DeviceRules.encode(listOf(phone)).replace("\tNONE\t", "\tMAYBE\t")
        assertEquals(Trust.NONE, DeviceRules.decode(text).single().trust)
    }

    // ---- who is let in ----

    private fun admission(trust: Trust?, ask: Boolean) =
        DeviceRules.admission(trust?.let { phone.copy(trust = it) }, ask)

    @Test
    fun `without asking everyone but a blocked device is let in`() {
        assertEquals(Admission.ADMIT, admission(null, ask = false))
        assertEquals(Admission.ADMIT, admission(Trust.NONE, ask = false))
        assertEquals(Admission.ADMIT, admission(Trust.TRUSTED, ask = false))
        assertEquals(Admission.REFUSE, admission(Trust.BLOCKED, ask = false))
    }

    @Test
    fun `when asking, only an untrusted device is asked about`() {
        assertEquals(Admission.ASK, admission(null, ask = true))
        assertEquals(Admission.ASK, admission(Trust.NONE, ask = true))
        assertEquals(Admission.ADMIT, admission(Trust.TRUSTED, ask = true))
        assertEquals(Admission.REFUSE, admission(Trust.BLOCKED, ask = true))
    }

    @Test
    fun `entering the PIN replaces the question, but not a block`() {
        // UxPlay reports the pairing (paired) before it asks whether the device may connect
        val newDevice = DeviceRules.paired(emptyList(), "AA:BB", "key", "Anna's iPhone", 100).single()
        assertEquals(Admission.ADMIT, DeviceRules.admission(newDevice, askBeforeConnecting = true))
        val blocked = phone.copy(trust = Trust.BLOCKED)
        val blockedPaired = DeviceRules.paired(listOf(blocked), "AA:BB", "key", "Anna's iPhone", 100).single()
        assertEquals(Admission.REFUSE, DeviceRules.admission(blockedPaired, askBeforeConnecting = true))
    }
}
