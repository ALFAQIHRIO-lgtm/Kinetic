package com.kineticcar.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Stable, collision-free Android integer IDs for string-keyed notifications. */
object KineticNotificationIds {
    private const val PREFS = "kinetic_notification_ids"
    private const val NEXT_ID = "next_id"
    private const val ID_PREFIX = "id:"
    private val lock = Any()

    fun idFor(context: Context, key: String): Int = synchronized(lock) {
        require(key.isNotBlank() && key.length <= 128)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storageKey = ID_PREFIX + key
        prefs.getInt(storageKey, 0).takeIf { it > 0 } ?: run {
            val used = prefs.all
                .filterKeys { it.startsWith(ID_PREFIX) }
                .values.mapNotNull { it as? Int }.toHashSet()
            var candidate = prefs.getInt(NEXT_ID, 1).coerceAtLeast(1)
            val start = candidate
            while (candidate in used) {
                candidate = if (candidate == Int.MAX_VALUE) 1 else candidate + 1
                check(candidate != start) { "notification_id_space_exhausted" }
            }
            val next = if (candidate == Int.MAX_VALUE) 1 else candidate + 1
            prefs.edit().putInt(storageKey, candidate).putInt(NEXT_ID, next).apply()
            candidate
        }
    }
}

/** Private, bounded on-device history for received push notifications. */
object KineticNotificationStore {
    const val ACTION = "com.kineticcar.app.ACTION_NOTIFICATIONS_CHANGED"
    private const val PREFS = "kinetic_notification_history"
    private const val KEY_ITEMS = "items"
    private const val MAX_ITEMS = 100
    private val lock = Any()

    fun add(context: Context, title: String, body: String, type: String, route: String): JSONObject =
        synchronized(lock) {
            val item = JSONObject()
                .put("id", UUID.randomUUID().toString().replace("-", ""))
                .put("title", title.take(100))
                .put("body", body.take(500))
                .put("type", type.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(40))
                .put("route", if (route == "home") "home" else "notifications")
                .put("receivedAt", System.currentTimeMillis())
                .put("read", false)
            val items = readItems(context)
            items.put(item)
            val trimmed = JSONArray()
            val start = (items.length() - MAX_ITEMS).coerceAtLeast(0)
            for (i in start until items.length()) trimmed.put(items.getJSONObject(i))
            save(context, trimmed)
            JSONObject(item.toString())
        }

    fun list(context: Context): JSONArray = synchronized(lock) {
        val source = readItems(context)
        val copy = JSONArray()
        for (i in 0 until source.length()) copy.put(JSONObject(source.getJSONObject(i).toString()))
        copy
    }

    fun markRead(context: Context, id: String): Boolean = synchronized(lock) {
        val items = readItems(context)
        var changed = false
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (item.optString("id") == id && !item.optBoolean("read")) {
                item.put("read", true)
                changed = true
                break
            }
        }
        if (changed) save(context, items)
        changed
    }

    fun markAllRead(context: Context) = synchronized(lock) {
        val items = readItems(context)
        for (i in 0 until items.length()) items.optJSONObject(i)?.put("read", true)
        save(context, items)
    }

    fun delete(context: Context, id: String): Boolean = synchronized(lock) {
        val items = readItems(context)
        val kept = JSONArray()
        var removed = false
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (item.optString("id") == id) removed = true else kept.put(item)
        }
        if (removed) save(context, kept)
        removed
    }

    fun clear(context: Context) = synchronized(lock) {
        save(context, JSONArray())
    }

    private fun readItems(context: Context): JSONArray = try {
        JSONArray(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }

    private fun save(context: Context, items: JSONArray) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ITEMS, items.toString()).apply()
    }
}
