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
    val arabic: Boolean,
    val notificationMode: String = "visual_sound"
)

/** Persists only random event IDs and one-way fingerprints; never accepts vehicle data. */
internal object LocalReminderScheduler {
    private const val PREFS = "kinetic_local_reminder_schedule"
    private const val KEY_IDS = "scheduled_fingerprints"
    private const val KEY_TRIGGER_ATS = "scheduled_trigger_at_by_fingerprint"
    private const val KEY_NOTIFICATION_MODES = "scheduled_notification_mode_by_fingerprint"
    private const val KEY_SENT = "sent_fingerprints"
    private const val KEY_SENT_ORDER = "sent_fingerprints_ordered"
    private const val WORK_PREFIX = "kinetic-local-reminder-"
    private const val WORK_TAG = "kinetic-local-reminders"
    private const val KEY_LAST_SYNC_AT = "last_sync_at"
    private const val KEY_LAST_SYNC_STATE = "last_sync_state"
    private const val KEY_LAST_SYNC_COUNT = "last_sync_count"
    private const val KEY_LAST_WORKER_AT = "last_worker_at"
    private const val KEY_LAST_WORKER_STATE = "last_worker_state"
    private const val KEY_LAST_WORKER_CATEGORY = "last_worker_category"
    private val categories = setOf("maintenance", "oil", "documents")
    private val notificationModes = setOf("visual_sound", "visual_silent", "sound_only")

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
            val notificationMode = item.optString("notificationMode", "visual_sound")
            require(notificationMode in notificationModes) { "invalid_notification_mode" }
            require(triggerAt >= now - TimeUnit.DAYS.toMillis(1) &&
                triggerAt <= now + TimeUnit.DAYS.toMillis(365 * 5L)) { "invalid_trigger" }
            unique[fingerprint] = LocalReminderSpec(
                id, fingerprint, category, triggerAt, item.optBoolean("arabic", true), notificationMode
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
        val sentFingerprints = sentFingerprints(app)
        val previousTriggerAt = runCatching {
            val json = JSONObject(prefs.getString(KEY_TRIGGER_ATS, "{}") ?: "{}")
            buildMap { json.keys().forEach { key -> put(key, json.optLong(key)) } }
        }.getOrDefault(emptyMap())
        val previousModes = runCatching {
            val json = JSONObject(prefs.getString(KEY_NOTIFICATION_MODES, "{}") ?: "{}")
            buildMap { json.keys().forEach { key -> put(key, json.optString(key)) } }
        }.getOrDefault(emptyMap())
        val manager = WorkManager.getInstance(app)

        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!permissionGranted) {
            oldFingerprints.forEach { manager.cancelUniqueWork(WORK_PREFIX + it) }
            prefs.edit().putStringSet(KEY_IDS, emptySet())
                .putLong(KEY_LAST_SYNC_AT, System.currentTimeMillis())
                .putString(KEY_LAST_SYNC_STATE, "permission_required")
                .putInt(KEY_LAST_SYNC_COUNT, 0).apply()
            return JSONObject().put("ok", false).put("status", "permission_required").put("scheduled", 0).toString()
        }

        val pending = schedules.filterNot { it.fingerprint in sentFingerprints }
        val newFingerprints = pending.map { it.fingerprint }.toSet()
        val changedTriggerAt = changedTriggerFingerprints(previousTriggerAt, pending)
        val changedModes = changedNotificationModeFingerprints(previousModes, pending)
        (oldFingerprints - newFingerprints).forEach { manager.cancelUniqueWork(WORK_PREFIX + it) }
        val enqueueOperations = pending.map { spec ->
            val delay = (spec.triggerAt - System.currentTimeMillis()).coerceAtLeast(5_000L)
            val data = Data.Builder()
                .putString("reminder_id", spec.id)
                .putString("reminder_fingerprint", spec.fingerprint)
                .putString("category", spec.category)
                .putBoolean("arabic", spec.arabic)
                .putString("notification_mode", spec.notificationMode)
                .build()
            val request = OneTimeWorkRequestBuilder<LocalReminderWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(data)
                .addTag(WORK_TAG)
                .build()
            val policy = if (spec.fingerprint in changedTriggerAt || spec.fingerprint in changedModes)
                ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
            manager.enqueueUniqueWork(WORK_PREFIX + spec.fingerprint, policy, request)
        }
        // Do not report a successful sync until WorkManager has persisted each enqueue operation.
        enqueueOperations.forEach { it.result.get(15, TimeUnit.SECONDS) }
        val triggerAtJson = JSONObject()
        val modesJson = JSONObject()
        pending.forEach {
            triggerAtJson.put(it.fingerprint, it.triggerAt)
            modesJson.put(it.fingerprint, it.notificationMode)
        }
        prefs.edit().putStringSet(KEY_IDS, newFingerprints)
            .putString(KEY_TRIGGER_ATS, triggerAtJson.toString())
            .putString(KEY_NOTIFICATION_MODES, modesJson.toString())
            .putLong(KEY_LAST_SYNC_AT, System.currentTimeMillis())
            .putString(KEY_LAST_SYNC_STATE, "scheduled")
            .putInt(KEY_LAST_SYNC_COUNT, pending.size).apply()
        return JSONObject().put("ok", true).put("status", "scheduled")
            .put("scheduled", pending.size).toString()
    }

    /** Reads the ordered send history, migrating older unordered SharedPreferences data when needed. */
    internal fun sentFingerprints(context: Context): List<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encoded = prefs.getString(KEY_SENT_ORDER, null)
        if (!encoded.isNullOrBlank()) {
            runCatching {
                val array = JSONArray(encoded)
                return (0 until array.length()).mapNotNull { index ->
                    array.optString(index).takeIf { it.matches(Regex("rf-[a-f0-9]{24}")) }
                }.distinct()
            }
        }
        return (prefs.getStringSet(KEY_SENT, emptySet())?.toList() ?: emptyList()).sorted()
    }

    @Synchronized
    fun rememberSentFingerprint(context: Context, fingerprint: String) {
        require(fingerprint.matches(Regex("rf-[a-f0-9]{24}")))
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ordered = LinkedHashSet(sentFingerprints(context))
        ordered.remove(fingerprint)
        ordered.add(fingerprint)
        while (ordered.size > 1000) ordered.remove(ordered.first())
        prefs.edit()
            .putString(KEY_SENT_ORDER, JSONArray(ordered.toList()).toString())
            .putStringSet(KEY_SENT, ordered)
            .apply()
    }

    internal fun changedTriggerFingerprints(
        previous: Map<String, Long>,
        current: List<LocalReminderSpec>
    ): Set<String> = current.asSequence()
        .filter { previous[it.fingerprint] != it.triggerAt }
        .map { it.fingerprint }
        .toSet()

    internal fun changedNotificationModeFingerprints(
        previous: Map<String, String>,
        current: List<LocalReminderSpec>
    ): Set<String> = current.asSequence()
        .filter { previous[it.fingerprint] != it.notificationMode }
        .map { it.fingerprint }
        .toSet()

    internal fun playbackSucceeded(finished: Boolean, failed: Boolean): Boolean =
        finished && !failed

    fun diagnostics(context: Context): String {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val states = JSONObject()
        val notificationManager = app.getSystemService(NotificationManager::class.java)
        val notificationsEnabled = notificationManager.areNotificationsEnabled()
        val channelImportance = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.getNotificationChannel("kinetic_local_reminders")?.importance ?: -1
        } else -1
        try {
            val infos = WorkManager.getInstance(app).getWorkInfosByTag(WORK_TAG).get(5, TimeUnit.SECONDS)
            infos.groupingBy { it.state.name }.eachCount().forEach { (state, count) ->
                states.put(state.lowercase(), count)
            }
        } catch (_: Exception) {
            states.put("query_error", true)
        }
        return JSONObject()
            .put("lastSyncAt", prefs.getLong(KEY_LAST_SYNC_AT, 0L))
            .put("lastSyncState", prefs.getString(KEY_LAST_SYNC_STATE, "never") ?: "never")
            .put("scheduledCount", prefs.getInt(KEY_LAST_SYNC_COUNT, 0))
            .put("lastWorkerAt", prefs.getLong(KEY_LAST_WORKER_AT, 0L))
            .put("lastWorkerState", prefs.getString(KEY_LAST_WORKER_STATE, "never") ?: "never")
            .put("lastWorkerCategory", prefs.getString(KEY_LAST_WORKER_CATEGORY, "") ?: "")
            .put("notificationsEnabled", notificationsEnabled)
            .put("channelImportance", channelImportance)
            .put("lastDiagnosticScheduledAt", prefs.getLong("last_diagnostic_scheduled_at", 0L))
            .put("workStates", states).toString()
    }

    fun scheduleDiagnosticTest(context: Context, arabic: Boolean = true): String {
        val app = context.applicationContext
        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!permissionGranted) return JSONObject().put("ok", false).put("status", "permission_required").toString()
        val notificationManager = app.getSystemService(NotificationManager::class.java)
        if (!notificationManager.areNotificationsEnabled()) {
            return JSONObject().put("ok", false).put("status", "notifications_disabled").toString()
        }
        val eventId = java.util.UUID.randomUUID().toString().replace("-", "")
        val fingerprint = "rf-" + eventId.take(24)
        val data = Data.Builder()
            .putString("reminder_id", "lr-$eventId")
            .putString("reminder_fingerprint", fingerprint)
            .putString("category", "maintenance")
            .putBoolean("arabic", arabic)
            .putBoolean("diagnostic_test", true)
            .build()
        val request = OneTimeWorkRequestBuilder<LocalReminderWorker>()
            .setInitialDelay(45, TimeUnit.SECONDS)
            .setInputData(data)
            .addTag(WORK_TAG)
            .build()
        return try {
            WorkManager.getInstance(app)
                .enqueueUniqueWork("kinetic-local-reminder-diagnostic-test", ExistingWorkPolicy.REPLACE, request)
                .result.get(15, TimeUnit.SECONDS)
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong("last_diagnostic_scheduled_at", System.currentTimeMillis()).apply()
            JSONObject().put("ok", true).put("status", "scheduled").put("delaySeconds", 45).toString()
        } catch (_: Exception) {
            JSONObject().put("ok", false).put("status", "enqueue_failed").toString()
        }
    }

    internal fun recordWorkerState(context: Context, state: String, category: String = "") {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_WORKER_AT, System.currentTimeMillis())
            .putString(KEY_LAST_WORKER_STATE, state)
            .putString(KEY_LAST_WORKER_CATEGORY, category.take(24)).apply()
    }
}

/** Shows generic text so Android's notification history never stores vehicle details. */
internal class LocalReminderWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val category = inputData.getString("category") ?: return Result.failure()
        LocalReminderScheduler.recordWorkerState(applicationContext, "started", category)
        val id = inputData.getString("reminder_id") ?: return Result.failure()
        val fingerprint = inputData.getString("reminder_fingerprint") ?: return Result.failure()
        if (!id.matches(Regex("lr-[a-f0-9]{32}")) ||
            !fingerprint.matches(Regex("rf-[a-f0-9]{24}"))) return Result.failure()
        val arabic = inputData.getBoolean("arabic", true)
        val notificationMode = inputData.getString("notification_mode") ?: "visual_sound"
        if (notificationMode !in setOf("visual_sound", "visual_silent", "sound_only")) return Result.failure()
        val diagnosticTest = inputData.getBoolean("diagnostic_test", false)
        if (diagnosticTest) {
            val permissionGranted = Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!permissionGranted) {
                LocalReminderScheduler.recordWorkerState(applicationContext, "diagnostic_skipped_permission", "diagnostic")
                return Result.success()
            }
            val manager = applicationContext.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(NotificationChannel(
                    CHANNEL_ID, "تنبيهات المركبة", NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "تذكيرات محلية للصيانة والزيت والوثائق" })
            }
            val notificationId = (KineticNotificationIds.idFor(applicationContext, id) and 0x7fffffff).coerceAtLeast(1)
            val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_kinetic)
                .setContentTitle("اختبار التنبيهات المحلية")
                .setContentText("نجح تشغيل مهمة Android في الخلفية.")
                .setAutoCancel(true)
                .build()
            return try {
                manager.notify(notificationId, notification)
                LocalReminderScheduler.recordWorkerState(applicationContext, "diagnostic_posted", "diagnostic")
                Result.success()
            } catch (_: SecurityException) {
                LocalReminderScheduler.recordWorkerState(applicationContext, "diagnostic_post_failed", "diagnostic")
                Result.failure()
            }
        }
        val (title, body) = when (category) {
            "maintenance" -> if (arabic) "تذكير الصيانة" to "لديك موعد صيانة قريب. افتح Kinetic Car للاطلاع على التفاصيل."
                else "Maintenance reminder" to "A maintenance item is due soon. Open Kinetic Car for details."
            "oil" -> if (arabic) "تذكير تغيير الزيت" to "اقترب موعد تغيير الزيت. افتح Kinetic Car لمراجعة بيانات الصيانة."
                else "Oil change reminder" to "An oil change is due soon. Open Kinetic Car to review maintenance."
            "documents" -> if (arabic) "تذكير الوثائق" to "يوجد موعد متعلق بوثائق المركبة. افتح Kinetic Car للمراجعة."
                else "Document reminder" to "A vehicle document date is approaching. Open Kinetic Car to review it."
            else -> return Result.failure()
        }
        if (notificationMode == "sound_only") {
            val played = playNotificationSound()
            if (played) rememberSentFingerprint(fingerprint)
            LocalReminderScheduler.recordWorkerState(
                applicationContext, if (played) "sound_played" else "sound_play_failed", category
            )
            return if (played) Result.success() else Result.retry()
        }

        val permissionGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!permissionGranted) {
            LocalReminderScheduler.recordWorkerState(applicationContext, "skipped_permission", category)
            return Result.success()
        }

        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val channelId = if (notificationMode == "visual_silent") SILENT_CHANNEL_ID else SOUND_CHANNEL_ID
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, if (arabic) "تنبيهات المركبة" else "Vehicle reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = if (arabic) "تذكيرات محلية للصيانة والزيت والوثائق" else "Local maintenance, oil, and document reminders"
                if (notificationMode == "visual_silent") setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }
        val stored = KineticNotificationStore.add(applicationContext, title, body, category, "notifications")
        applicationContext.sendBroadcast(Intent(KineticNotificationStore.ACTION).setPackage(applicationContext.packageName))
        val notificationId = (KineticNotificationIds.idFor(applicationContext, id) and 0x7fffffff).coerceAtLeast(1)
        val launch = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)?.apply {
            putExtra("kinetic_notification_route", "notifications")
            putExtra("kinetic_notification_id", stored.optString("id"))
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = launch?.let {
            PendingIntent.getActivity(applicationContext, notificationId, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(R.drawable.ic_stat_kinetic)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .apply { if (pending != null) setContentIntent(pending) }
            .build()
        manager.notify(notificationId, notification)
        rememberSentFingerprint(fingerprint)
        LocalReminderScheduler.recordWorkerState(applicationContext, "posted", category)
        return Result.success()
    }

    private fun playNotificationSound(): Boolean {
        val uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
            ?: return false
        val completed = java.util.concurrent.CountDownLatch(1)
        val playbackFailed = java.util.concurrent.atomic.AtomicBoolean(false)
        var player: android.media.MediaPlayer? = null
        return try {
            player = android.media.MediaPlayer().apply {
                setAudioAttributes(android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
                setDataSource(applicationContext, uri)
                setOnCompletionListener { completed.countDown() }
                setOnErrorListener { _, _, _ ->
                    playbackFailed.set(true)
                    completed.countDown()
                    true
                }
                prepare()
                start()
            }
            val finished = completed.await(12, TimeUnit.SECONDS)
            LocalReminderScheduler.playbackSucceeded(finished, playbackFailed.get())
        } catch (_: Exception) {
            false
        } finally {
            try { player?.stop() } catch (_: Exception) { }
            try { player?.release() } catch (_: Exception) { }
        }
    }

    private fun rememberSentFingerprint(fingerprint: String) {
        LocalReminderScheduler.rememberSentFingerprint(applicationContext, fingerprint)
    }

    companion object {
        private const val CHANNEL_ID = "kinetic_local_reminders"
        private const val SOUND_CHANNEL_ID = "kinetic_local_reminders_sound"
        private const val SILENT_CHANNEL_ID = "kinetic_local_reminders_silent"
    }
}
