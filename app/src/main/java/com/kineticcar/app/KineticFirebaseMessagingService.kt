package com.kineticcar.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

internal object NotificationDeliveryPolicy {
    const val VISUAL_SOUND = "visual_sound"
    const val VISUAL_SILENT = "visual_silent"
    const val SOUND_ONLY = "sound_only"

    fun normalize(value: String?): String =
        value?.takeIf { it == VISUAL_SOUND || it == VISUAL_SILENT || it == SOUND_ONLY } ?: VISUAL_SOUND

    fun showVisual(mode: String): Boolean = mode != SOUND_ONLY
    fun playSoundOnly(mode: String): Boolean = mode == SOUND_ONLY
}

object KineticSoundOnlyPlayer {
    private val lock = Any()
    @Volatile private var player: MediaPlayer? = null

    fun play(context: Context) {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
        val next = MediaPlayer()
        try {
            next.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            next.setDataSource(context.applicationContext, uri)
            next.setOnCompletionListener { completed ->
                synchronized(lock) {
                    if (player === completed) player = null
                }
                completed.release()
            }
            next.setOnErrorListener { failed, _, _ ->
                synchronized(lock) {
                    if (player === failed) player = null
                }
                failed.release()
                true
            }
            next.prepare()
            synchronized(lock) {
                player?.let { previous ->
                    try { previous.stop() } catch (_: Exception) { }
                    previous.release()
                }
                player = next
                next.start()
            }
        } catch (_: Exception) {
            synchronized(lock) {
                if (player === next) player = null
            }
            try { next.release() } catch (_: Exception) { }
        }
    }
}

class KineticFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString(KEY_TOKEN, token)
            .putLong(KEY_UPDATED, System.currentTimeMillis())
            .remove("fcm_token_error").apply()
        // Notify the trusted WebView so it can re-register the rotated token
        // with the signed-in account. Startup also performs a reconciliation
        // in case this broadcast happened before the WebView was ready.
        sendBroadcast(Intent(ACTION_FCM_TOKEN_CHANGED).setPackage(packageName))
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title ?: message.data["title"] ?: "Kinetic Car"
        val body = message.notification?.body ?: message.data["body"] ?: return
        val safeTitle = title.take(100)
        val safeBody = body.take(500)
        val route = message.data["route"]?.takeIf { it == "home" || it == "notifications" } ?: "notifications"
        val prefs = getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val mode = NotificationDeliveryPolicy.normalize(prefs.getString(KEY_DELIVERY_MODE, NotificationDeliveryPolicy.VISUAL_SOUND))
        val stored = KineticNotificationStore.add(applicationContext, safeTitle, safeBody, message.data["type"] ?: "general", route)
        sendBroadcast(Intent(KineticNotificationStore.ACTION).setPackage(packageName))

        when (mode) {
            NotificationDeliveryPolicy.SOUND_ONLY -> KineticSoundOnlyPlayer.play(applicationContext)
            NotificationDeliveryPolicy.VISUAL_SILENT -> showNotification(safeTitle, safeBody, stored.optString("id"), route, silent = true)
            else -> showNotification(safeTitle, safeBody, stored.optString("id"), route, silent = false)
        }
    }

    private fun showNotification(title: String, body: String, notificationId: String, route: String, silent: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        val channelId = if (silent) SILENT_CHANNEL_ID else SOUND_CHANNEL_ID
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, if (silent) "Kinetic Car — صامت" else "Kinetic Car",
                if (silent) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Kinetic Car remote notifications"
                if (silent) setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            putExtra("kinetic_notification_route", route)
            putExtra("kinetic_notification_id", notificationId)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = launch?.let {
            PendingIntent.getActivity(this, KineticNotificationIds.idFor(this, notificationId), it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_stat_kinetic)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .apply { if (pending != null) setContentIntent(pending) }
            .build()
        manager.notify(KineticNotificationIds.idFor(this, notificationId), notification)
    }

    companion object {
        const val CHANNEL_ID = "kinetic_general_notifications"
        private const val SOUND_CHANNEL_ID = "kinetic_fcm_sound"
        private const val SILENT_CHANNEL_ID = "kinetic_fcm_silent_v2"
        private const val PREFERENCES = "kinetic_fcm"
        private const val KEY_TOKEN = "fcm_token"
        private const val KEY_UPDATED = "fcm_token_updated_at"
        private const val KEY_DELIVERY_MODE = "notification_delivery_mode"
        const val ACTION_FCM_TOKEN_CHANGED = "com.kineticcar.app.ACTION_FCM_TOKEN_CHANGED"
    }
}
