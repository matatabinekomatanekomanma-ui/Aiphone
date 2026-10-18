package com.example.aiphone

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import priv.kit.core.Privilege
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reconnects to a previously paired Wireless debugging endpoint.
 * Boot restoration is always enabled by Aiphone's product policy. It requires the
 * shell-granted WRITE_SECURE_SETTINGS permission and can re-enable Wireless debugging
 * after reboot, so the UI explains this behavior and its network-security implications.
 */
object PrivAutoReconnect {
    const val PREF_AUTO_RECONNECT = "auto_priv_reconnect_after_boot"
    private const val TAG = "PrivAutoReconnect"
    private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"
    private val startInProgress = AtomicBoolean(false)

    /** Always on. Migrate older installations that had stored this preference as false. */
    fun isEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(AiCallService.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(PREF_AUTO_RECONNECT, true)) {
            prefs.edit().putBoolean(PREF_AUTO_RECONNECT, true).apply()
        }
        return true
    }

    fun isReconnectInProgress(): Boolean = startInProgress.get()

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun isWirelessDebuggingEnabled(context: Context): Boolean = try {
        Settings.Global.getInt(context.contentResolver, ADB_WIFI_ENABLED, 0) == 1
    } catch (t: Throwable) {
        Log.w(TAG, "Cannot read Wireless debugging state", t)
        false
    }

    private fun wifiConnected(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.allNetworks.any { network ->
                cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Cannot read network state", t)
            false
        }
    }

    private fun enableWirelessDebugging(context: Context): Boolean {
        if (!hasWriteSecureSettings(context)) {
            Log.w(TAG, "WRITE_SECURE_SETTINGS not granted; cannot restore Wireless debugging")
            return isWirelessDebuggingEnabled(context)
        }
        return try {
            val wrote = Settings.Global.putInt(context.contentResolver, ADB_WIFI_ENABLED, 1)
            val enabled = isWirelessDebuggingEnabled(context)
            Log.i(TAG, "enable Wireless debugging wrote=$wrote enabled=$enabled")
            enabled
        } catch (t: Throwable) {
            Log.e(TAG, "Could not enable Wireless debugging", t)
            false
        }
    }

    /**
     * Called when the user opens/returns to the app.
     * It retries an already-enabled Wireless debugging connection and re-enables it when needed,
     * because automatic recovery is always on in Aiphone.
     */
    fun ensureForForeground(context: Context, onFinished: (() -> Unit)? = null) {
        val app = context.applicationContext
        if (Privilege.serverState.value != null) return
        if (!wifiConnected(app)) return
        if (!isWirelessDebuggingEnabled(app)) {
            if (!isEnabled(app) || !enableWirelessDebugging(app)) return
        }
        if (!isWirelessDebuggingEnabled(app)) return
        if (!startInProgress.compareAndSet(false, true)) return

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                repeat(3) { attempt ->
                    if (Privilege.serverState.value != null) return@launch
                    try {
                        Log.i(TAG, "foreground reconnect attempt=${attempt + 1}")
                        Privilege.startAdb()
                    } catch (t: Throwable) {
                        Log.w(TAG, "foreground reconnect attempt=${attempt + 1} failed", t)
                    }
                    repeat(8) {
                        if (Privilege.serverState.value != null) {
                            Log.i(TAG, "foreground reconnect succeeded")
                            return@launch
                        }
                        delay(750)
                    }
                    delay(1_500)
                }
                Log.w(TAG, "foreground reconnect exhausted; user may need to pair again")
            } finally {
                startInProgress.set(false)
                if (onFinished != null) {
                    withContext(Dispatchers.Main) { runCatching { onFinished.invoke() } }
                }
            }
        }
    }

    /**
     * Called from the boot-recovery service.
     * Returns true when priv-kit reports a live server after reconnecting.
     */
    suspend fun restoreAfterBoot(context: Context): Boolean {
        val app = context.applicationContext
        if (!isEnabled(app)) return false

        // Android's Wireless debugging setting rejects enabling while no Wi-Fi network is connected,
        // so wait for Wi-Fi first (including Wi-Fi when mobile data is the default route).
        var waited = 0L
        while (waited < 300_000L && !wifiConnected(app)) {
            delay(3_000L)
            waited += 3_000L
            if (!isEnabled(app)) return false
        }
        if (!wifiConnected(app)) {
            Log.w(TAG, "Wi-Fi not connected after boot wait")
            return false
        }

        // Toggle Wireless debugging using WRITE_SECURE_SETTINGS, as the referenced Shizuku forks do.
        // If permission was revoked, do not attempt to bypass it: reconnect only if it is already ON.
        if (!isWirelessDebuggingEnabled(app) && !enableWirelessDebugging(app)) {
            Log.e(TAG, "Wireless debugging could not be enabled; WRITE_SECURE_SETTINGS may be missing")
            return false
        }
        if (!isWirelessDebuggingEnabled(app)) {
            Log.w(TAG, "Wireless debugging remains OFF after attempted enable")
            return false
        }

        repeat(5) { attempt ->
            if (!isEnabled(app)) return false
            try {
                Log.i(TAG, "boot reconnect attempt=${attempt + 1}")
                Privilege.startAdb()
            } catch (t: Throwable) {
                Log.w(TAG, "boot reconnect attempt=${attempt + 1} failed", t)
            }
            repeat(10) {
                if (Privilege.serverState.value != null) {
                    Log.i(TAG, "boot reconnect succeeded")
                    return true
                }
                delay(1_000L)
            }
            delay(3_000L)
        }
        Log.e(TAG, "boot reconnect exhausted")
        return Privilege.serverState.value != null
    }
}
