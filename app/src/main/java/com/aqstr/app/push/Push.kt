package com.aqstr.app.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.aqstr.app.MainActivity
import com.aqstr.app.R
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * New-task push notifications. The server (app/server/push.server.ts) sends them to the devices of
 * users who can complete the task, with channel "default" and data { taskId, screen, url }.
 */
object Push {
    private const val LEGACY_TOPIC = "all"
    private const val PREF_ENABLED = "push_enabled"
    // Must match android.notification.channelId sent by the server
    const val CHANNEL_ID = "default"
    private const val TAG = "AqstrPush"

    /** True when the app was built with google-services.json (Firebase auto-initialized) */
    fun isAvailable(context: Context) = FirebaseApp.getApps(context).isNotEmpty()

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.push_channel_name), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.push_channel_description)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun prefs(context: Context) = context.getSharedPreferences("aqstr", Context.MODE_PRIVATE)

    /** The user's on/off switch (Settings > Notifications in the web app). On by default. */
    fun isEnabled(context: Context) = prefs(context).getBoolean(PREF_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean(PREF_ENABLED, enabled).apply()

    /** What the web app needs to show the switch and register this device (see app/lib/push.client.ts) */
    suspend fun status(context: Context): JSONObject = JSONObject()
        .put("supported", isAvailable(context))
        .put("enabled", isEnabled(context))
        .put("allowed", isAllowed(context))
        .put("token", token(context) ?: JSONObject.NULL)

    /** This device's FCM token, or null without Firebase, Play services or a connection */
    private suspend fun token(context: Context): String? {
        if (!isAvailable(context)) return null
        return withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { cont ->
                FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                    if (!task.isSuccessful) Log.w(TAG, "No FCM token", task.exception)
                    if (cont.isActive) cont.resume(if (task.isSuccessful) task.result else null)
                }
            }
        }
    }

    /** Older versions got every new task through a topic; alerts now go to eligible users' devices only */
    fun leaveLegacyTopic(context: Context) {
        if (!isAvailable(context)) return
        FirebaseMessaging.getInstance().unsubscribeFromTopic(LEGACY_TOPIC).addOnCompleteListener { task ->
            if (!task.isSuccessful) Log.w(TAG, "Leaving the old topic failed", task.exception)
        }
    }

    /** False when notifications, or just the "New tasks" channel, are blocked in system settings */
    private fun isAllowed(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL_ID)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun openSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun hasPermission(context: Context) =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /**
     * Shows a notification while the app is in the foreground (in the background FCM displays the
     * notification payload itself and passes the data as extras on the launch intent).
     */
    fun show(context: Context, id: Int, title: String?, body: String?, data: Map<String, String>) {
        if (!hasPermission(context)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data.forEach { (k, v) -> putExtra(k, v) }
        }
        val pending = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand))
            .setContentTitle(title ?: context.getString(R.string.app_name))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission revoked", e)
        }
    }
}
