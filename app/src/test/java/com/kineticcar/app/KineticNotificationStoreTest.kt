package com.kineticcar.app

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class KineticNotificationStoreTest {
    private val context = RuntimeEnvironment.getApplication()

    @Before
    fun clearNotificationHistory() {
        context.getSharedPreferences("kinetic_notification_history", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun addStoresBoundedSanitizedNotificationAndNormalizesRoute() {
        val item = KineticNotificationStore.add(
            context, "T".repeat(120), "B".repeat(520), "maintenance!<script>", "untrusted-route"
        )
        assertEquals(100, item.getString("title").length)
        assertEquals(500, item.getString("body").length)
        assertEquals("maintenancescript", item.getString("type"))
        assertEquals("notifications", item.getString("route"))
        assertFalse(item.getBoolean("read"))
        assertTrue(item.getString("id").matches(Regex("[a-f0-9]{32}")))
        assertTrue(item.getLong("receivedAt") > 0L)
    }

    @Test
    fun historyIsBoundedToNewestOneHundredItems() {
        repeat(105) { index ->
            KineticNotificationStore.add(context, "title-$index", "body", "general", "notifications")
        }
        val items = KineticNotificationStore.list(context)
        assertEquals(100, items.length())
        assertEquals("title-5", items.getJSONObject(0).getString("title"))
        assertEquals("title-104", items.getJSONObject(99).getString("title"))
    }

    @Test
    fun markReadUpdatesOnlyMatchingItemAndMarkAllReadUpdatesRemainingItems() {
        val first = KineticNotificationStore.add(context, "first", "body", "general", "notifications")
        val second = KineticNotificationStore.add(context, "second", "body", "general", "notifications")
        assertTrue(KineticNotificationStore.markRead(context, first.getString("id")))
        assertFalse(KineticNotificationStore.markRead(context, "missing"))

        var items = KineticNotificationStore.list(context)
        assertTrue(items.getJSONObject(0).getBoolean("read"))
        assertFalse(items.getJSONObject(1).getBoolean("read"))

        KineticNotificationStore.markAllRead(context)
        items = KineticNotificationStore.list(context)
        assertTrue(items.getJSONObject(0).getBoolean("read"))
        assertTrue(items.getJSONObject(1).getBoolean("read"))
        assertFalse(KineticNotificationStore.markRead(context, second.getString("id")))
    }

    @Test
    fun listReturnsDefensiveCopies() {
        KineticNotificationStore.add(context, "original", "body", "general", "notifications")
        val firstRead = KineticNotificationStore.list(context)
        firstRead.getJSONObject(0).put("title", "mutated")
        val secondRead = KineticNotificationStore.list(context)
        assertNotSame(firstRead, secondRead)
        assertEquals("original", secondRead.getJSONObject(0).getString("title"))
    }

    @Test
    fun malformedPersistedHistoryFailsClosedToAnEmptyList() {
        context.getSharedPreferences("kinetic_notification_history", Context.MODE_PRIVATE)
            .edit().putString("items", "{not-json").commit()
        assertEquals(0, KineticNotificationStore.list(context).length())
    }
    @Test
    fun notificationIdsDoNotCollideForKnownJavaHashCollisionAndRemainStable() {
        // "FB" and "Ea" have the same String.hashCode() on the JVM.
        assertEquals("FB".hashCode(), "Ea".hashCode())
        val first = KineticNotificationIds.idFor(context, "FB")
        val second = KineticNotificationIds.idFor(context, "Ea")

        assertNotSame(first, second)
        assertEquals(first, KineticNotificationIds.idFor(context, "FB"))
        assertEquals(second, KineticNotificationIds.idFor(context, "Ea"))
    }

}
