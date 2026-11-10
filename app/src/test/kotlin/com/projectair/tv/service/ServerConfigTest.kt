package com.projectair.tv.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ServerConfigTest {

    @Test
    fun `a 1080p panel is announced as it is`() {
        assertEquals(1920 to 1080, ServerConfig.autoSize(1920, 1080))
    }

    @Test
    fun `a portrait panel is turned to landscape`() {
        assertEquals(1280 to 720, ServerConfig.autoSize(720, 1280))
    }

    @Test
    fun `a 4K panel is capped at 1080p`() {
        assertEquals(1920 to 1080, ServerConfig.autoSize(3840, 2160))
    }

    @Test
    fun `an unknown panel falls back to 1080p`() {
        assertEquals(1920 to 1080, ServerConfig.autoSize(0, 0))
    }

    @Test
    fun `the defaults are v1's announcement`() {
        val config = ServerConfig("ProjectAIR")
        assertEquals(1920, config.width)
        assertEquals(1080, config.height)
        assertEquals(30, config.maxFps)
        assertEquals(false, config.requirePin)
    }

    @Test
    fun `configs differ when any value differs`() {
        val base = ServerConfig("A")
        assertEquals(base, ServerConfig("A", 1920, 1080, 30))
        assertNotEquals(base, base.copy(name = "B"))
        assertNotEquals(base, base.copy(width = 1280, height = 720))
        assertNotEquals(base, base.copy(maxFps = 60))
        assertNotEquals(base, base.copy(requirePin = true))
    }
}
