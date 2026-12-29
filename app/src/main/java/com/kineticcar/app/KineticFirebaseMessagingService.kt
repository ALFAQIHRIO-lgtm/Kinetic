package com.kineticcar.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class KineticFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString(KEY_TOKEN, token)
            .putLong(KEY_UPDATED, System.currentTimeMillis())
            .remove("fcm_token_error").apply()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title ?: message.data["title"] ?: "Kinetic Car"
        val body = message.notification?.body ?: message.data["body"] ?: return
        val safeTitle = title.take(100)
        val safeBody = body.take(500)
        val route = message.data["route"]?.takeIf { it == "home" || it == "notifications" } ?: "notifications"
        val stored = KineticNotificationStore.add(applicationContext, safeTitle, safeBody, message.data["type"] ?: "general", route)
        sendBroadcast(Intent(KineticNotificationStore.ACTION).setPackage(packageName))
        showNotification(safeTitle, safeBody, stored.optString("id"), route)
    }

    private fun showNotification(title: String, body: String, notificationId: String, route: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, "Kinetic Car", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Kinetic Car remote notifications" })
        }
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            putExtra("kinetic_notification_route", route)
            putExtra("kinetic_notification_id", notificationId)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = launch?.let {
            PendingIntent.getActivity(this, notificationId.hashCode(), it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .apply { if (pending != null) setContentIntent(pending) }
            .build()
        manager.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification)
    }

    companion object {
        const val CHANNEL_ID = "kinetic_general_notifications"
        private const val PREFERENCES = "kinetic_fcm"
        private const val KEY_TOKEN = "fcm_token"
        private const val KEY_UPDATED = "fcm_token_updated_at"
    }
}
