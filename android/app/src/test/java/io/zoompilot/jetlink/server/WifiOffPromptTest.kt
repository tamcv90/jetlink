package io.zoompilot.jetlink.server

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** After Call Comma to Hotspot: when the prompt to turn Wi-Fi off shows, and when it goes. */
@OptIn(ExperimentalCoroutinesApi::class)
class WifiOffPromptTest {
    private class Phone(var hotspotAt: Long? = null, var wifiOffAt: Long? = null) {
        val shown = mutableListOf<Long>()
        val hidden = mutableListOf<Long>()
    }

    private suspend fun kotlinx.coroutines.test.TestScope.run(phone: Phone) = WifiOffPrompt.run(
        hotspotOn = { phone.hotspotAt?.let { currentTime >= it } ?: false },
        wifiOn = { phone.wifiOffAt?.let { currentTime < it } ?: true },
        show = { phone.shown += currentTime },
        hide = { phone.hidden += currentTime },
    )

    @Test
    fun promptsFiveSecondsAfterTheHotspotComesOn() = runTest {
        val phone = Phone(hotspotAt = 12_000)
        assertEquals(WifiOffPrompt.Outcome.Prompted, run(phone))
        assertEquals(listOf(12_000L + WifiOffPrompt.DELAY_MS), phone.shown)
        assertEquals(emptyList<Long>(), phone.hidden)
    }

    @Test
    fun goesAwayOnceWifiIsOff() = runTest {
        val phone = Phone(hotspotAt = 3_000, wifiOffAt = 20_000)
        assertEquals(WifiOffPrompt.Outcome.WifiTurnedOff, run(phone))
        assertEquals(listOf(8_000L), phone.shown)
        assertEquals(listOf(20_000L), phone.hidden)
    }

    @Test
    fun noPromptWhenWifiIsAlreadyOff() = runTest {
        val phone = Phone(hotspotAt = 0, wifiOffAt = 2_000)
        assertEquals(WifiOffPrompt.Outcome.WifiAlreadyOff, run(phone))
        assertEquals(emptyList<Long>(), phone.shown)
    }

    @Test
    fun givesUpWhenTheHotspotNeverComesOn() = runTest {
        val phone = Phone(hotspotAt = null)
        assertEquals(WifiOffPrompt.Outcome.NoHotspot, run(phone))
        assertEquals(emptyList<Long>(), phone.shown)
        assertEquals(WifiOffPrompt.WAIT_HOTSPOT_MS, currentTime)
    }
}
