package com.midknightltd.hybridkit.core

import android.content.Context

/** A small store for settings that live only on this device. */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun getBoolean(key: String, default: Boolean = false): Boolean = getString(key)?.toBooleanStrictOrNull() ?: default
    fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())

    /** Removes every key ("Delete my data"). A store of the app's own must say how; there is no silent default. */
    fun clearAll(): Unit = throw UnsupportedOperationException("${this::class.simpleName} does not say how to clear itself")
}

class MemoryKeyValueStore : KeyValueStore {
    private val map = LinkedHashMap<String, String>()
    @Synchronized override fun getString(key: String): String? = map[key]
    @Synchronized override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
    @Synchronized override fun clearAll() = map.clear()
}

/** Backed by SharedPreferences in the app's private area. Kept out of backups by the app's manifest rules. */
class PrefsKeyValueStore(context: Context, name: String = "hybrid_kit") : KeyValueStore {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
    override fun clearAll() {
        prefs.edit().clear().commit()
    }
}
