package io.zoompilot.jetlink.server

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings as AndroidSettings
import android.util.Log
import android.widget.Toast
import io.zoompilot.jetlink.AppGraph
import io.zoompilot.jetlink.settings.LocalAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Call Comma to Hotspot: a comma on the same Wi-Fi as the phone (a car's
 * router) is asked to switch to the phone's hotspot at once, rather than
 * find it on its own, which NetworkManager does slowly while it is on another
 * network. A few UDP broadcasts on [PORT] to each Wi-Fi network the phone is
 * on, read by the comma's jetlink_hotspot.py, which then scans for that one
 * name every few seconds for two minutes and joins it when it shows. The
 * comma joins only a network it has saved.
 *
 * Android lets no ordinary app turn the hotspot on, so the user does that
 * first ([openHotspotSettings], or the system's Hotspot tile); the button is
 * offered only then, and the call says so ("up"): the comma switches at once.
 * Then [WifiOffPrompt] offers to turn the phone's Wi-Fi off, which no app may
 * do either.
 */
object HotspotCall {
    const val PORT = 5597
    private const val REPEATS = 5
    private const val GAP_MS = 800L
    private const val TAG = "jetlink"

    /**
     * The call. [up]: the hotspot is on already, so the comma switches at
     * once (a few tries in 20 s) rather than waiting for it to show.
     */
    fun payload(phoneId: String, ssid: String, up: Boolean = true): ByteArray = buildJsonObject {
        put("jetlink", "hotspot")
        put("v", 1)
        put("id", phoneId)
        put("ssid", ssid.take(32))
        put("up", up)
    }.toString().toByteArray(Charsets.UTF_8)

    /** Where the call goes: the broadcast address of each Wi-Fi network the phone joined. */
    fun targets(addresses: List<LocalAddress>): List<String> =
        addresses.filter { it.kind == LocalAddress.Kind.WiFi }
            .mapNotNull { it.broadcast }.filter { it != "0.0.0.0" }.distinct()

    /**
     * Sends the call [REPEATS] times in the background (UDP can drop one) and
     * returns at once with how many networks it goes to: 0 means the phone is
     * on no Wi-Fi the comma could hear it on.
     */
    fun send(scope: CoroutineScope, phoneId: String, ssid: String, up: Boolean = true): Int {
        val now = targets(LocalAddress.current())
        if (now.isEmpty()) return 0
        val data = payload(phoneId, ssid, up)
        scope.launch(Dispatchers.IO) {
            runCatching {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    repeat(REPEATS) { i ->
                        // read again: turning the hotspot on may take the phone off the router
                        val targets = if (i == 0) now else targets(LocalAddress.current())
                        for (target in targets) {
                            runCatching { socket.send(DatagramPacket(data, data.size, InetAddress.getByName(target), PORT)) }
                                .onFailure { Log.w(TAG, "hotspot call to $target failed: ${it.message}") }
                        }
                        delay(GAP_MS)
                    }
                }
            }.onFailure { Log.w(TAG, "hotspot call failed: ${it.message}") }
        }
        Log.i(TAG, "called the comma to hotspot '${ssid}' on $now")
        return now.size
    }

    /**
     * The button, offered only with the hotspot on: calls the comma over the
     * Wi-Fi network both are on (the car's), so it switches to the hotspot at
     * once, says where the call went, and then offers to turn the phone's own
     * Wi-Fi off. Nothing calls the comma on its own.
     */
    fun call(context: Context, graph: AppGraph) {
        if (!WifiOffPrompt.hotspotOn(context)) {
            Toast.makeText(context, "Turn the hotspot on first", Toast.LENGTH_LONG).show()
            return
        }
        val ssid = graph.settings.values.value.hotspotSsid.trim()
        val networks = send(graph.scope, graph.settings.phoneId, ssid, up = true)
        val name = ssid.ifEmpty { "the comma's saved hotspot" }
        val message = if (networks == 0) {
            "Not on the comma's Wi-Fi: nothing to call over. The comma will find the hotspot on its own (slower)"
        } else {
            "Comma asked to switch to $name now"
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        if (networks > 0) WifiOffPrompt.start(context, graph.scope)
    }

    /** The screens that turn the hotspot on, most direct first; names differ by phone. */
    private fun hotspotScreens(): List<Intent> = listOf(
        Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$WifiTetherSettingsActivity")),
        Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings")),
        Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$TetherSettingsActivity")),
        Intent(AndroidSettings.ACTION_WIRELESS_SETTINGS),
    )

    /** Opens the phone's hotspot settings, or the nearest screen it has. */
    fun openHotspotSettings(context: Context): Boolean = hotspotScreens().any { intent ->
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}
