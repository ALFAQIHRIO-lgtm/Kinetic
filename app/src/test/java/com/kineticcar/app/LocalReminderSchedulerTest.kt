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
    fun acceptsOnlyOpaqueIdsAndSupportedCategories() {
        val payload = JSONArray().put(JSONObject()
            .put("key", "lrk-0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
            .put("category", "oil")
            .put("at", 2_000_000_000_000L)
            .put("arabic", true)).toString()
        val parsed = LocalReminderScheduler.parseSchedules(payload, 1_900_000_000_000L)
        assertEquals(1, parsed.size)
        assertEquals("oil", parsed.single().category)
        assertEquals("lrk-0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", parsed.single().key)
    }

    @Test
    fun rejectsVehicleIdentifiersAndUnknownCategories() {
        val raw = JSONArray().put(JSONObject()
            .put("key", "vehicle-123")
            .put("category", "maintenance")
            .put("at", 2_000_000_000_000L)).toString()
        assertThrows(IllegalArgumentException::class.java) {
            LocalReminderScheduler.parseSchedules(raw, 1_900_000_000_000L)
        }
        val unknown = JSONArray().put(JSONObject()
            .put("key", "lrk-0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
            .put("category", "account")
            .put("at", 2_000_000_000_000L)).toString()
        assertThrows(IllegalArgumentException::class.java) {
            LocalReminderScheduler.parseSchedules(unknown, 1_900_000_000_000L)
        }
    }

    @Test
    fun rejectsOversizedScheduleSets() {
        val items = JSONArray()
        repeat(501) { index ->
            items.put(JSONObject().put("key", "lrk-" + index.toString(16).padStart(64, '0'))
                .put("category", "oil").put("at", 2_000_000_000_000L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalReminderScheduler.parseSchedules(items.toString(), 1_900_000_000_000L)
        }
    }
}
