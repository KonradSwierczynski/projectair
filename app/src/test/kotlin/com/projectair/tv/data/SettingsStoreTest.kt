package com.projectair.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStoreTest {

    @Test
    fun `a normal name is kept`() {
        assertEquals("Living Room", SettingsStore.sanitizeDeviceName("Living Room"))
    }

    @Test
    fun `surrounding whitespace is removed`() {
        assertEquals("Projector", SettingsStore.sanitizeDeviceName("  Projector \n"))
    }

    @Test
    fun `an empty or blank name falls back to the default`() {
        assertEquals(SettingsStore.DEFAULT_DEVICE_NAME, SettingsStore.sanitizeDeviceName(""))
        assertEquals(SettingsStore.DEFAULT_DEVICE_NAME, SettingsStore.sanitizeDeviceName("   "))
    }

    @Test
    fun `a long name is cut to the advertised byte limit`() {
        val result = SettingsStore.sanitizeDeviceName("x".repeat(200))
        assertEquals(SettingsStore.MAX_DEVICE_NAME_BYTES, result.toByteArray(Charsets.UTF_8).size)
    }

    @Test
    fun `multi-byte characters count by their encoded size`() {
        // "é" is two bytes in UTF-8, so only 25 of them fit in 50 bytes
        val result = SettingsStore.sanitizeDeviceName("é".repeat(40))
        assertEquals("é".repeat(25), result)
    }

    @Test
    fun `an emoji is never cut in half`() {
        // each emoji is a surrogate pair and four bytes in UTF-8
        val result = SettingsStore.sanitizeDeviceName("🎬".repeat(20))
        assertEquals("🎬".repeat(12), result)
        assertTrue(result.none { it.isHighSurrogate() } || result.length % 2 == 0)
    }

    @Test
    fun `a name cut at a space does not end with it`() {
        val result = SettingsStore.sanitizeDeviceName("a".repeat(49) + " " + "b".repeat(20))
        assertEquals("a".repeat(49), result)
    }
}
