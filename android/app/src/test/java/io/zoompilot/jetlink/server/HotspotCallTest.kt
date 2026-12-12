package io.zoompilot.jetlink.server

import io.zoompilot.jetlink.settings.LocalAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** The call vf9-comma-tools' jetlink_hotspot.py parses. */
class HotspotCallTest {
    @Test
    fun theCallCarriesTheHotspotsName() {
        val msg = Json.parseToJsonElement(String(HotspotCall.payload("a1b2c3d4", "Bang's Xiaomi"))).jsonObject
        assertEquals("hotspot", msg["jetlink"]!!.jsonPrimitive.content)
        assertEquals(1, msg["v"]!!.jsonPrimitive.int)
        assertEquals("a1b2c3d4", msg["id"]!!.jsonPrimitive.content)
        assertEquals("Bang's Xiaomi", msg["ssid"]!!.jsonPrimitive.content)
        // the button is offered only with the hotspot on: the comma switches at once
        assertEquals(true, msg["up"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun anOlderStyleCallSaysTheHotspotMayNotBeOnYet() {
        val msg = Json.parseToJsonElement(String(HotspotCall.payload("a1b2c3d4", "Bang's Xiaomi", up = false))).jsonObject
        assertEquals(false, msg["up"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun aLongNameIsCutToAnSsids32() {
        val msg = Json.parseToJsonElement(String(HotspotCall.payload("a1b2c3d4", "x".repeat(50)))).jsonObject
        assertEquals(32, msg["ssid"]!!.jsonPrimitive.content.length)
    }

    @Test
    fun theCallGoesOnlyToWiFiNetworksTheCommaCouldBeOn() {
        val addresses = listOf(
            LocalAddress(LocalAddress.Kind.Hotspot, "swlan0", "192.168.43.1", "192.168.43.255"),
            LocalAddress(LocalAddress.Kind.WiFi, "wlan0", "192.168.1.50", "192.168.1.255"),
            LocalAddress(LocalAddress.Kind.WiFi, "wlan0", "192.168.1.51", "192.168.1.255"),
            LocalAddress(LocalAddress.Kind.Ethernet, "eth0", "10.0.0.2", "10.0.0.255"),
        )
        assertEquals(listOf("192.168.1.255"), HotspotCall.targets(addresses))
    }
}
