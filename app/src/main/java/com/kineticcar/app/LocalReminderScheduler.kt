package com.kineticcar.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class LocalReminderSpec(
    val id: String,
    val fingerprint: String,
    val category: String,
    val triggerAt: Long,
    val arabic: Boolean
)

/** Persists only random event IDs and one-way fingerprints; never accepts vehicle data. */
internal object LocalReminderScheduler {
    private const val PREFS = "kinetic_local_reminder_schedule"
    private const val KEY_IDS = "scheduled_fingerprints"
    private const val KEY_SENT = "sent_fingerprints"
    private const val WORK_PREFIX = "kinetic-local-reminder-"
    private val categories = setOf("maintenance", "oil", "documents")

    fun parseSchedules(payload: String, now: Long = System.currentTimeMillis()): List<LocalReminderSpec> {
        require(payload.length <= 256 * 1024) { "payload_too_large" }
        val array = JSONArray(payload)
        require(array.length() <= 500) { "too_many_schedules" }
        val unique = LinkedHashMap<String, LocalReminderSpec>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: throw IllegalArgumentException("invalid_schedule")
            val id = item.optString("id")
            val fingerprint = item.optString("fingerprint")
            val category = item.optString("category")
            val triggerAt = item.optLong("at", 0L)
            require(id.matches(Regex("lr-[a-f0-9]{32}"))) { "invalid_id" }
            require(fingerprint.matches(Regex("rf-[a-f0-9]{24}"))) { "invalid_fingerprint" }
            require(category in categories) { "invalid_category" }
            require(triggerAt >= now - TimeUnit.DAYS.toMillis(1) &&
                triggerAt <= now + TimeUnit.DAYS.toMillis(365 * 5L)) { "invalid_trigger" }
            unique[fingerprint] = LocalReminderSpec(
                id, fingerprint, category, triggerAt, item.optBoolean("arabic", true)
            )
        }
        return unique.values.toList()
    }

    @Synchronized
    fun sync(context: Context, payload: String): String {
        val app = context.applicationContext
        val schedules = parseSchedules(payload)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val oldFingerprints = prefs.getStringSet(KEY_IDS, emptySet())?.toSet() ?: emptySet()
        val sentFingerprints = prefs.getStringSet(KEY_SENT, emptySet())?.toSet() ?: emptySet()
        val manager = WorkManager.getInstance(app)

        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!permissionGranted) {
            oldFingerprints.forEach { manager.cancelUniqueWork(WORK_PREFIX + it) }
            prefs.edit().putStringSet(KEY_IDS, emptySet()).apply()
            return JSONObject().put("ok", false).put("status", "permission_required").put("scheduled", 0).toString()
        }

        val pending = schedules.filterNot { it.fingerprint in sentFingerprints }
        val newFingerprints = pending.map { it.fingerprint }.toSet()
        (oldFingerprints - newFingerprints).forEach { manager.cancelUniqueWork(WORK_PREFIX + it) }
        val enqueueOperations = pending.map { spec ->
            val delay = (spec.triggerAt - System.currentTimeMillis()).coerceAtLeast(5_000L)
            val data = Data.Builder()
                .putString("reminder_id", spec.id)
                .putString("reminder_fingerprint", spec.fingerprint)
                .putString("category", spec.category)
                .putBoolean("arabic", spec.arabic)
                .build()
            val request = OneTimeWorkRequestBuilder<LocalReminderWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(data)
                .addTag("kinetic-local-reminders")
                .build()
            manager.enqueueUniqueWork(WORK_PREFIX + spec.fingerprint, ExistingWorkPolicy.KEEP, request)
        }
        // Do not report a successful sync until WorkManager has persisted each enqueue operation.
        enqueueOperations.forEach { it.result.get(15, TimeUnit.SECONDS) }
        prefs.edit().putStringSet(KEY_IDS, newFingerprints).apply()
        return JSONObject().put("ok", true).put("status", "scheduled")
            .put("scheduled", pending.size).toString()
    }
}

/** Shows generic text so Android's notification history never stores vehicle details. */
internal class LocalReminderWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val id = inputData.getString("reminder_id") ?: return Result.failure()
        val fingerprint = inputData.getString("reminder_fingerprint") ?: return Result.failure()
        if (!id.matches(Regex("lr-[a-f0-9]{32}")) ||
            !fingerprint.matches(Regex("rf-[a-f0-9]{24}"))) return Result.failure()
        val category = inputData.getString("category") ?: return Result.failure()
        val arabic = inputData.getBoolean("arabic", true)
        val (title, body) = when (category) {
            "maintenance" -> if (arabic) "تذكير الصيانة" to "لديك موعد صيانة قريب. افتح Kinetic Car للاطلاع على التفاصيل."
                else "Maintenance reminder" to "A maintenance item is due soon. Open Kinetic Car for details."
            "oil" -> if (arabic) "تذكير تغيير الزيت" to "اقترب موعد تغيير الزيت. افتح Kinetic Car لمراجعة بيانات الصيانة."
                else "Oil change reminder" to "An oil change is due soon. Open Kinetic Car to review maintenance."
            "documents" -> if (arabic) "تذكير الوثائق" to "يوجد موعد متعلق بوثائق المركبة. افتح Kinetic Car للمراجعة."
                else "Document reminder" to "A vehicle document date is approaching. Open Kinetic Car to review it."
            else -> return Result.failure()
        }
        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!permissionGranted) return Result.success()

        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, if (arabic) "تنبيهات المركبة" else "Vehicle reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = if (arabic) "تذكيرات محلية للصيانة والزيت والوثائق" else "Local maintenance, oil, and document reminders" })
        }
        val stored = KineticNotificationStore.add(applicationContext, title, body, category, "notifications")
        applicationContext.sendBroadcast(Intent(KineticNotificationStore.ACTION).setPackage(applicationContext.packageName))
        val notificationId = (id.hashCode() and 0x7fffffff).coerceAtLeast(1)
        val launch = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)?.apply {
            putExtra("kinetic_notification_route", "notifications")
            putExtra("kinetic_notification_id", stored.optString("id"))
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = launch?.let {
            PendingIntent.getActivity(applicationContext, notificationId, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .apply { if (pending != null) setContentIntent(pending) }
            .build()
        manager.notify(notificationId, notification)
        rememberSentFingerprint(fingerprint)
        return Result.success()
    }

    private fun rememberSentFingerprint(fingerprint: String) {
        synchronized(LocalReminderWorker::class.java) {
            val prefs = applicationContext.getSharedPreferences(
                "kinetic_local_reminder_schedule", Context.MODE_PRIVATE
            )
            val sent = prefs.getStringSet("sent_fingerprints", emptySet())?.toMutableSet() ?: mutableSetOf()
            sent.add(fingerprint)
            while (sent.size > 1000) sent.remove(sent.first())
            prefs.edit().putStringSet("sent_fingerprints", sent).apply()
        }
    }

    companion object {
        private const val CHANNEL_ID = "kinetic_local_reminders"
    }
}
