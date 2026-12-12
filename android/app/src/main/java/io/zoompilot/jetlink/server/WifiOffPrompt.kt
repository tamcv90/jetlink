package io.zoompilot.jetlink.server

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings as AndroidSettings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.zoompilot.jetlink.R
import io.zoompilot.jetlink.settings.LocalAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * After Call Comma to Hotspot: once the phone's hotspot is on, and 5 s more,
 * a notification asks to turn the phone's Wi-Fi off if it is still on the
 * car's router. On one radio, a hotspot and a Wi-Fi connection on another
 * channel share its time, and the link to the comma stutters. Android lets no
 * ordinary app turn Wi-Fi off (setWifiEnabled does nothing since Android 10),
 * nor open a screen from the background, so the notification opens the
 * system's Wi-Fi panel for one tap. It goes away by itself once Wi-Fi is off.
 */
object WifiOffPrompt {
    const val CHANNEL = "wifi_off"
    const val NOTIFICATION_ID = 2
    /** From the hotspot coming on to the prompt: the comma's switch settles first. */
    const val DELAY_MS = 5_000L
    /** How long after the call the hotspot may take to come on. */
    const val WAIT_HOTSPOT_MS = 120_000L
    /** How long the prompt watches for Wi-Fi going off, to take itself away. */
    const val WATCH_MS = 120_000L
    const val POLL_MS = 1_000L
    private const val TAG = "jetlink"
    private const val WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    private const val WIFI_AP_STATE_ENABLED = 13

    private var job: Job? = null

    /** What the prompt did, for the log and the tests. */
    enum class Outcome { NoHotspot, WifiAlreadyOff, Prompted, WifiTurnedOff }

    /** Starts watching after a call, replacing a watch still running from an earlier one. */
    fun start(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        job?.cancel()
        job = scope.launch {
            val outcome = run(
                hotspotOn = { hotspotOn(app) },
                wifiOn = { wifiClientOn(app) },
                show = { show(app) },
                hide = { hide(app) },
            )
            Log.i(TAG, "Wi-Fi off prompt: $outcome")
        }
    }

    /**
     * The sequence, on what it is given: waits for the hotspot, then
     * [DELAY_MS], then shows the prompt if Wi-Fi is still on and hides it
     * once Wi-Fi goes off, or after [WATCH_MS].
     */
    suspend fun run(
        hotspotOn: () -> Boolean,
        wifiOn: () -> Boolean,
        show: () -> Unit,
        hide: () -> Unit,
    ): Outcome {
        var waited = 0L
        while (!hotspotOn()) {
            if (waited >= WAIT_HOTSPOT_MS) return Outcome.NoHotspot
            delay(POLL_MS)
            waited += POLL_MS
        }
        delay(DELAY_MS)
        if (!wifiOn()) return Outcome.WifiAlreadyOff
        show()
        var watched = 0L
        while (watched < WATCH_MS) {
            delay(POLL_MS)
            watched += POLL_MS
            if (!wifiOn()) {
                hide()
                return Outcome.WifiTurnedOff
            }
        }
        return Outcome.Prompted
    }

    /**
     * Is the hotspot on: the system's sticky hotspot broadcast, else an
     * interface that looks like one (LocalAddress).
     */
    fun hotspotOn(context: Context): Boolean {
        val sticky = runCatching {
            ContextCompat.registerReceiver(context, null, IntentFilter(WIFI_AP_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        }.getOrNull()
        if (sticky != null) return sticky.getIntExtra("wifi_state", -1) == WIFI_AP_STATE_ENABLED
        return LocalAddress.current().any { it.kind == LocalAddress.Kind.Hotspot }
    }

    /** Is the phone joined to a Wi-Fi network (the car's router)? Its own hotspot is no network here. */
    fun wifiClientOn(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    private fun show(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            Log.w(TAG, "Wi-Fi off prompt: notifications are off")
            return
        }
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Turn off Wi-Fi", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "After Call Comma to Hotspot, while the phone is still on another Wi-Fi"
            },
        )
        val panel = PendingIntent.getActivity(
            context, 3, Intent(AndroidSettings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Turn off Wi-Fi")
            .setContentText("The hotspot is on. Tap to turn the phone's Wi-Fi off, so its radio serves the comma alone.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "The hotspot is on and the phone is still on another Wi-Fi: both share one radio, " +
                    "and the link to the comma stutters. Tap, then switch Wi-Fi off.",
            ))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setContentIntent(panel)
            .addAction(0, "Wi-Fi", panel)
            .setAutoCancel(true)
            .setTimeoutAfter(WATCH_MS)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
            .onFailure { Log.w(TAG, "Wi-Fi off prompt: ${it.message}") }
    }

    private fun hide(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }
}
