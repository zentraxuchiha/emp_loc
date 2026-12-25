// Kotlin — android/admin-app/src/main/java/com/workforceguardian/admin/sms/SmsRelayService.kt — Android API 24+ (KarmDrishti Admin)
package com.workforceguardian.admin.sms

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.workforceguardian.admin.MainActivity
import com.workforceguardian.core.network.SmsQueueAckRequest
import com.workforceguardian.core.network.TokenStore
import com.workforceguardian.core.network.WorkforceApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SmsRelayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sentCount = prefs.getInt(KEY_SENT_COUNT, 0)
        val notif = buildNotification(sentCount)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notif,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                }
            )
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }

        if (pollJob?.isActive != true) {
            pollJob = serviceScope.launch {
                val tokenStore = TokenStore(this@SmsRelayService)
                val api = WorkforceApi.create(tokenStore)
                while (isActive) {
                    val enabled = prefs.getBoolean(KEY_ENABLED, true)
                    val hasPerm = ContextCompat.checkSelfPermission(
                        this@SmsRelayService,
                        Manifest.permission.SEND_SMS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!enabled || !hasPerm || !tokenStore.isLoggedIn) {
                        stopSelf()
                        break
                    }
                    runCatching { api.claimSmsQueue() }.onSuccess { items ->
                        for (item in items) {
                            val ok = dispatchSms(item.phone, item.message)
                            runCatching {
                                api.ackSmsQueueItem(item.id, SmsQueueAckRequest(success = ok))
                            }
                            if (ok) {
                                val next = prefs.getInt(KEY_SENT_COUNT, 0) + 1
                                prefs.edit().putInt(KEY_SENT_COUNT, next).apply()
                                updateNotification(next)
                            }
                        }
                    }
                    delay(POLL_INTERVAL_MS)
                }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        pollJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun dispatchSms(phone: String, message: String): Boolean {
        return runCatching {
            val manager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            } ?: return@runCatching false
            val parts = manager.divideMessage(message)
            if (parts.size > 1) {
                manager.sendMultipartTextMessage(phone, null, parts, null, null)
            } else {
                manager.sendTextMessage(phone, null, message, null, null)
            }
            true
        }.getOrDefault(false)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "SIM SMS OTP Relay",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Sends queued employee OTP codes using this phone's SIM."
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(sentCount: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentIntent = PendingIntent.getActivity(this, 0, openIntent, pendingFlags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("KarmDrishti SMS Relay Active")
            .setContentText("Checking OTP queue every 2.5s · $sentCount sent")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)
            .build()
    }

    private fun updateNotification(sentCount: Int) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(sentCount))
    }

    companion object {
        const val PREFS_NAME = "karmdrishti_admin_sms"
        const val KEY_ENABLED = "enabled"
        const val KEY_SENT_COUNT = "sent_count"
        const val ACTION_START = "com.workforceguardian.admin.sms.START"
        const val ACTION_STOP = "com.workforceguardian.admin.sms.STOP"
        private const val CHANNEL_ID = "karmdrishti_sms_relay"
        private const val NOTIFICATION_ID = 4107
        private const val POLL_INTERVAL_MS = 2_500L

        fun start(context: Context) {
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.SEND_SMS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPerm) return
            val intent = Intent(context, SmsRelayService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SmsRelayService::class.java))
        }
    }
}
