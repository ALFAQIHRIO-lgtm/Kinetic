package com.kineticcar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.json.JSONArray
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
class LocalReminderSchedulerTest {

    @Test
    fun replacesOnlySchedulesWhoseTriggerTimeChanged() {
        val unchanged = LocalReminderSpec(
            "lr-0123456789abcdef0123456789abcdef",
            "rf-0123456789abcdef01234567", "oil", 2_000_000_000_000L, true
        )
        val moved = LocalReminderSpec(
            "lr-1123456789abcdef0123456789abcdef",
            "rf-1123456789abcdef01234567", "documents", 2_100_000_000_000L, true
        )
        val previous = mapOf(
            unchanged.fingerprint to unchanged.triggerAt,
            moved.fingerprint to 2_050_000_000_000L
        )

        assertEquals(
            setOf(moved.fingerprint),
            LocalReminderScheduler.changedTriggerFingerprints(previous, listOf(unchanged, moved))
        )
    }

    @Test
    fun treatsNewSchedulesAsNeedingEnqueueReplacement() {
        val fresh = LocalReminderSpec(
            "lr-2123456789abcdef0123456789abcdef",
            "rf-2123456789abcdef01234567", "maintenance", 2_200_000_000_000L, true
        )
        assertEquals(
            setOf(fresh.fingerprint),
            LocalReminderScheduler.changedTriggerFingerprints(emptyMap(), listOf(fresh))
        )
    }

    @Test
    fun replacesPendingWorkWhenDeliveryModeChangesWithoutChangingFingerprint() {
        val pending = LocalReminderSpec(
            "lr-3123456789abcdef0123456789abcdef",
            "rf-3123456789abcdef01234567", "oil", 2_000_000_000_000L, true, "visual_silent"
        )
        assertEquals(
            setOf(pending.fingerprint),
            LocalReminderScheduler.changedNotificationModeFingerprints(
                mapOf(pending.fingerprint to "visual_sound"), listOf(pending)
            )
        )
        assertEquals(
            emptySet<String>(),
            LocalReminderScheduler.changedNotificationModeFingerprints(
                mapOf(pending.fingerprint to "visual_silent"), listOf(pending)
            )
        )
    }

    @Test
    fun acceptsOnlyOpaqueIdsAndSupportedCategories() {
        val payload = JSONArray().put(JSONObject()
            .put("id", "lr-0123456789abcdef0123456789abcdef")
            .put("fingerprint", "rf-0123456789abcdef01234567")
            .put("category", "oil")
            .put("at", 2_000_000_000_000L)
            .put("arabic", true)).toString()
        val parsed = LocalReminderScheduler.parseSchedules(payload, 1_900_000_000_000L)
        assertEquals(1, parsed.size)
        assertEquals("oil", parsed.single().category)
        assertEquals("lr-0123456789abcdef0123456789abcdef", parsed.single().id)
        assertEquals("rf-0123456789abcdef01234567", parsed.single().fingerprint)
    }

    @Test
    fun parsesAllSupportedNotificationDeliveryModes() {
        val modes = listOf("visual_sound", "visual_silent", "sound_only")
        modes.forEachIndexed { index, mode ->
            val payload = JSONArray().put(JSONObject()
                .put("id", "lr-" + index.toString(16).padStart(32, '0'))
                .put("fingerprint", "rf-" + index.toString(16).padStart(24, '0'))
                .put("category", "maintenance")
                .put("at", 2_000_000_000_000L)
                .put("notificationMode", mode)).toString()
            assertEquals(mode, LocalReminderScheduler.parseSchedules(payload, 1_900_000_000_000L).single().notificationMode)
        }
    }

    @Test
    fun soundPlaybackSucceedsOnlyAfterCompletionWithoutErrors() {
        assertEquals(true, LocalReminderScheduler.playbackSucceeded(finished = true, failed = false))
        assertEquals(false, LocalReminderScheduler.playbackSucceeded(finished = true, failed = true))
        assertEquals(false, LocalReminderScheduler.playbackSucceeded(finished = false, failed = false))
    }

    @Test
    fun rejectsUnknownNotificationDeliveryMode() {
        val payload = JSONArray().put(JSONObject()
            .put("id", "lr-0123456789abcdef0123456789abcdef")
            .put("fingerprint", "rf-0123456789abcdef01234567")
            .put("category", "maintenance")
            .put("at", 2_000_000_000_000L)
            .put("notificationMode", "hidden_notification")).toString()
        assertThrows(IllegalArgumentException::class.java) {
            LocalReminderScheduler.parseSchedules(payload, 1_900_000_000_000L)
        }
    }

    @Test
    fun rejectsVehicleIdentifiersAndUnknownCategories() {
        val raw = JSONArray().put(JSONObject()
            .put("id", "vehicle-123")
            .put("fingerprint", "rf-0123456789abcdef01234567")
            .put("category", "maintenance")
            .put("at", 2_000_000_000_000L)).toString()
        assertThrows(IllegalArgumentException::class.java) {
            LocalReminderScheduler.parseSchedules(raw, 1_900_000_000_000L)
        }
        val unknown = JSONArray().put(JSONObject()
            .put("id", "lr-0123456789abcdef0123456789abcdef")
            .put("fingerprint", "rf-0123456789abcdef01234567")
            .put("category", "account")
            .put("at", 2_000_000_000_000L)).toString()
        assertThrows(IllegalArgumentException::class.java) {
            LocalReminderScheduler.parseSchedules(unknown, 1_900_000_000_000L)
        }
    }

    @Test
    fun rejectsInvalidFingerprintAndOversizedScheduleSets() {
        val invalid = JSONArray().put(JSONObject()
            .put("id", "lr-0123456789abcdef0123456789abcdef")
            .put("fingerprint", "vehicle-id")
            .put("category", "oil")
            .put("at", 2_000_000_000_000L)).toString()
        assertThrows(IllegalArgumentException::class.java) {
            LocalReminderScheduler.parseSchedules(invalid, 1_900_000_000_000L)
        }

        val items = JSONArray()
        repeat(501) { index ->
            items.put(JSONObject()
                .put("id", "lr-" + index.toString(16).padStart(32, '0'))
                .put("fingerprint", "rf-" + index.toString(16).padStart(24, '0'))
                .put("category", "oil")
                .put("at", 2_000_000_000_000L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalReminderScheduler.parseSchedules(items.toString(), 1_900_000_000_000L)
        }
    }
    @Test
    fun sentFingerprintHistoryKeepsNewestEntriesInChronologicalOrder() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences("kinetic_local_reminder_schedule", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        val first = "rf-" + 1.toString(16).padStart(24, '0')
        val second = "rf-" + 2.toString(16).padStart(24, '0')
        LocalReminderScheduler.rememberSentFingerprint(context, first)
        LocalReminderScheduler.rememberSentFingerprint(context, second)
        LocalReminderScheduler.rememberSentFingerprint(context, first)

        assertEquals(listOf(second, first), LocalReminderScheduler.sentFingerprints(context))

        repeat(1001) { index ->
            val fingerprint = "rf-" + (index + 10).toString(16).padStart(24, '0')
            LocalReminderScheduler.rememberSentFingerprint(context, fingerprint)
        }
        val retained = LocalReminderScheduler.sentFingerprints(context)
        assertEquals(1000, retained.size)
        assertEquals("rf-" + (11).toString(16).padStart(24, '0'), retained.first())
        assertEquals("rf-" + (1010).toString(16).padStart(24, '0'), retained.last())
    }

}
