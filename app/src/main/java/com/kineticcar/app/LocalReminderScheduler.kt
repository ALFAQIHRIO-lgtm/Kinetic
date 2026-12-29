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
import java.util.UUID

internal data class LocalReminderSpec(
    val key: String,
    val category: String,
    val triggerAt: Long,
    val arabic: Boolean,
    val workId: String? = null
)

/** Persists only opaque schedule metadata; no vehicle or vault fields are accepted. */
internal object LocalReminderScheduler {
    private const val PREFS = "kinetic_local_reminder_schedule"
    private const val KEY_IDS = "scheduled_ids"
    private const val KEY_MAP = "schedule_key_map"
    private const val KEY_DELIVERED = "delivered_keys"
    private const val WORK_PREFIX = "kinetic-local-reminder-"
    private val categories = setOf("maintenance", "oil", "documents")

    fun parseSchedules(payload: String, now: Long = System.currentTimeMillis()): List<LocalReminderSpec> {
        require(payload.length <= 256 * 1024) { "payload_too_large" }
        val array = JSONArray(payload)
        require(array.length() <= 500) { "too_many_schedules" }
        val unique = LinkedHashMap<String, LocalReminderSpec>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: throw IllegalArgumentException("invalid_schedule")
            val key = item.optString("key")
            val category = item.optString("category")
            val triggerAt = item.optLong("at", 0L)
            require(key.matches(Regex("lrk-[a-f0-9]{64}"))) { "invalid_key" }
            require(category in categories) { "invalid_category" }
            require(triggerAt >= now - TimeUnit.DAYS.toMillis(1) &&
                triggerAt <= now + TimeUnit.DAYS.toMillis(365 * 5L)) { "invalid_trigger" }
            unique[key] = LocalReminderSpec(key, category, triggerAt, item.optBoolean("arabic", true))
        }
        return unique.values.toList()
    }

    @Synchronized
    fun sync(context: Context, payload: String): String {
        val app = context.applicationContext
        val schedules = parseSchedules(payload)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val oldIds = prefs.getStringSet(KEY_IDS, emptySet())?.toSet() ?: emptySet()
        val oldMap = try { JSONObject(prefs.getString(KEY_MAP, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val manager = WorkManager.getInstance(app)

        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!permissionGranted) {
            oldIds.forEach { manager.cancelUniqueWork(WORK_PREFIX + it) }
            prefs.edit().putStringSet(KEY_IDS, emptySet()).apply()
            return JSONObject().put("ok", false).put("status", "permission_required").put("scheduled", 0).toString()
        }

        val deliveredKeys = prefs.getStringSet(KEY_DELIVERED, emptySet())?.toSet() ?: emptySet()
        val activeKeys = schedules.map { it.key }.toSet()
        val retainedDelivered = deliveredKeys.intersect(activeKeys)
        val pendingSchedules = schedules.filterNot { it.key in retainedDelivered }
        val activeMap = JSONObject()
        val resolved = pendingSchedules.map { spec ->
            val previous = oldMap.optString(spec.key)
            val id = if (previous.matches(Regex("lr-[a-f0-9]{32}"))) previous
                else "lr-" + UUID.randomUUID().toString().replace("-", "")
            activeMap.put(spec.key, id)
            spec.copy(workId = id)
        }
        val newIds = resolved.mapNotNull { it.workId }.toSet()
        (oldIds - newIds).forEach { manager.cancelUniqueWork(WORK_PREFIX + it) }
        resolved.forEach { spec ->
            val id = spec.workId ?: return@forEach
            val delay = (spec.triggerAt - System.currentTimeMillis()).coerceAtLeast(5_000L)
            val data = Data.Builder()
                .putString("reminder_id", id)
                .putString("schedule_key", spec.key)
                .putString("category", spec.category)
                .putBoolean("arabic", spec.arabic)
                .build()
            val request = OneTimeWorkRequestBuilder<LocalReminderWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(data)
                .addTag("kinetic-local-reminders")
                .build()
            manager.enqueueUniqueWork(WORK_PREFIX + id, ExistingWorkPolicy.KEEP, request)
        }
        prefs.edit()
            .putStringSet(KEY_IDS, newIds)
            .putString(KEY_MAP, activeMap.toString())
            .putStringSet(KEY_DELIVERED, retainedDelivered)
            .apply()
        return JSONObject().put("ok", true).put("status", "scheduled")
            .put("scheduled", schedules.size).toString()
    }

    fun markDelivered(context: Context, key: String) {
        if (!key.matches(Regex("lrk-[a-f0-9]{64}"))) return
        synchronized(this) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val delivered = prefs.getStringSet(KEY_DELIVERED, emptySet())?.toMutableSet() ?: mutableSetOf()
            delivered.add(key)
            prefs.edit().putStringSet(KEY_DELIVERED, delivered).apply()
        }
    }

}

/** Shows generic text so Android's notification history never stores vehicle details. */
internal class LocalReminderWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val id = inputData.getString("reminder_id") ?: return Result.failure()
        if (!id.matches(Regex("lr-[a-f0-9]{32}"))) return Result.failure()
        val scheduleKey = inputData.getString("schedule_key") ?: return Result.failure()
        if (!scheduleKey.matches(Regex("lrk-[a-f0-9]{64}"))) return Result.failure()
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
        LocalReminderScheduler.markDelivered(applicationContext, scheduleKey)
        return Result.success()
    }

    companion object {
        private const val CHANNEL_ID = "kinetic_local_reminders"
    }
}
