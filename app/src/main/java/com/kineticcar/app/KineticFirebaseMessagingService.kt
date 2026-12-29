package com.kineticcar.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Receives Firebase Cloud Messaging messages for Kinetic Car.
 * Device tokens are kept in private app storage until the authenticated
 * backend registration flow is implemented.
 */
class KineticFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        persistToken(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title
            ?: message.data["title"]
            ?: "Kinetic Car"
        val body = message.notification?.body
            ?: message.data["body"]
            ?: return
        if (body.isBlank()) return
        showNotification(title.take(100), body.take(500), message.messageId)
    }

    private fun showNotification(title: String, body: String, messageId: String?) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Kinetic Car",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "تنبيهات الصيانة والمركبات من Kinetic Car"
                }
            )
        }

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                (messageId ?: System.currentTimeMillis().toString()).hashCode(),
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .apply { if (pendingIntent != null) setContentIntent(pendingIntent) }
            .build()
        manager.notify(
            (messageId ?: System.currentTimeMillis().toString()).hashCode(),
            notification
        )
    }

    companion object {
        private const val CHANNEL_ID = "kinetic_general_notifications"
        private const val PREFERENCES_NAME = "kinetic_fcm"
        private const val KEY_FCM_TOKEN = "fcm_token"
        private const val KEY_TOKEN_UPDATED_AT = "fcm_token_updated_at"

        fun persistToken(context: Context, token: String) {
            if (token.isBlank()) return
            context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_FCM_TOKEN, token)
                .putLong(KEY_TOKEN_UPDATED_AT, System.currentTimeMillis())
                .apply()
        }
    }
}
