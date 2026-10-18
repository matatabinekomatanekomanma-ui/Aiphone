package com.example.aiphone.adb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.aiphone.AiCallService
import com.example.aiphone.PrivAutoReconnect

/** Starts the background call monitor and priv-kit recovery after boot or app replacement. */
class AdbBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        // Migrate old installs that had the former opt-in checkbox turned off.
        PrivAutoReconnect.isEnabled(context)

        // AiCallService monitors call state and owns the priv-kit bridge even when the UI is closed.
        // It starts as specialUse-only until the user opens the UI, avoiding microphone-FGS boot
        // restrictions on Android 14+; MainActivity promotes it to microphone type while visible.
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AiCallService::class.java).setAction(ACTION_BOOT_STANDBY),
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Could not start Aiphone background monitor; it may retry when the app opens", t)
        }

        // In parallel, try to re-enable Wireless debugging and reconnect the already-paired shell.
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AdbRecoveryService::class.java).setAction(AdbRecoveryService.ACTION_RECOVER),
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Could not start priv-kit boot recovery; it will retry when the app opens", t)
        }
    }

    companion object {
        private const val TAG = "AdbBootReceiver"
        private const val ACTION_BOOT_STANDBY = "com.example.aiphone.action.BOOT_STANDBY"
    }
}
