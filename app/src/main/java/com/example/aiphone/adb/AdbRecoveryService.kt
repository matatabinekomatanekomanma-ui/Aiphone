package com.example.aiphone.adb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import com.example.aiphone.PrivAutoReconnect
import com.example.aiphone.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Visible, short-lived foreground service for automatic boot restoration. */
class AdbRecoveryService : Service() {
    companion object {
        const val ACTION_RECOVER = "com.example.aiphone.adb.RECOVER_AFTER_BOOT"
        private const val TAG = "AdbRecoveryService"
        private const val CHANNEL_ID = "privkit_boot_recovery"
        private const val NOTIFICATION_ID = 304
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recoveryJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("ワイヤレスデバッグ接続を復帰中…", ongoing = true), type)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!PrivAutoReconnect.isEnabled(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (recoveryJob?.isActive == true) return START_NOT_STICKY
        recoveryJob = scope.launch(Dispatchers.IO) {
            val restored = try {
                PrivAutoReconnect.restoreAfterBoot(this@AdbRecoveryService)
            } catch (t: Throwable) {
                Log.e(TAG, "Unexpected boot recovery error", t)
                false
            }
            Log.i(TAG, "boot recovery result=$restored")
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(
                NOTIFICATION_ID,
                notification(
                    if (restored) "priv-kit の自動復帰が完了しました" else "自動復帰できませんでした。アプリを開いて接続を確認してください",
                    ongoing = false,
                ),
            )
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "priv-kit 自動復帰", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "再起動後のワイヤレスデバッグ再接続の状態"
                },
            )
        }
    }

    private fun notification(text: String, ongoing: Boolean): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("AIdenwa / priv-kit")
            .setContentText(text)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .build()
}
