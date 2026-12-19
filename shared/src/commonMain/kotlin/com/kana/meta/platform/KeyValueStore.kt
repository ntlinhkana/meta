package com.kana.meta.platform

interface KeyValueEditor {
    fun putString(key: String, value: String?): KeyValueEditor
    fun putInt(key: String, value: Int): KeyValueEditor
    fun putLong(key: String, value: Long): KeyValueEditor
    fun putFloat(key: String, value: Float): KeyValueEditor
    fun putBoolean(key: String, value: Boolean): KeyValueEditor
    fun putStringSet(key: String, value: Set<String>): KeyValueEditor
    fun remove(key: String): KeyValueEditor
    fun clear(): KeyValueEditor
}

interface KeyValueStore {
    fun contains(key: String): Boolean
    fun getString(key: String, default: String? = null): String?
    fun getInt(key: String, default: Int = 0): Int
    fun getLong(key: String, default: Long = 0L): Long
    fun getFloat(key: String, default: Float = 0f): Float
    fun getBoolean(key: String, default: Boolean = false): Boolean
    fun getStringSet(key: String, default: Set<String> = emptySet()): Set<String>
    fun allEntries(): Map<String, Any?>
    fun edit(commit: Boolean = false, block: KeyValueEditor.() -> Unit)
}

expect object KeyValueStoreFactory {
    fun open(name: String, secure: Boolean = false): KeyValueStore
}

class InMemoryKeyValueStore : KeyValueStore {
    private val lock = PlatformLock()
    private val map = LinkedHashMap<String, Any>()

    override fun contains(key: String): Boolean = lock.withLock { map.containsKey(key) }

    override fun getString(key: String, default: String?): String? = lock.withLock {
        val raw = map[key] ?: return@withLock default
        raw as? String ?: raw.toString()
    }

    override fun getInt(key: String, default: Int): Int = lock.withLock {
        when (val raw = map[key]) {
            is Int -> raw
            is Long -> raw.toInt()
            is Float -> raw.toInt()
            is Double -> raw.toInt()
            is String -> raw.toIntOrNull() ?: default
            else -> default
        }
    }

    override fun getLong(key: String, default: Long): Long = lock.withLock {
        when (val raw = map[key]) {
            is Long -> raw
            is Int -> raw.toLong()
            is String -> raw.toLongOrNull() ?: default
            else -> default
        }
    }

    override fun getFloat(key: String, default: Float): Float = lock.withLock {
        when (val raw = map[key]) {
            is Float -> raw
            is Double -> raw.toFloat()
            is Int -> raw.toFloat()
            is String -> raw.toFloatOrNull() ?: default
            else -> default
        }
    }

    override fun getBoolean(key: String, default: Boolean): Boolean = lock.withLock {
        when (val raw = map[key]) {
            is Boolean -> raw
            is Int -> raw != 0
            is String -> raw.equals("true", ignoreCase = true)
            else -> default
        }
    }

    override fun getStringSet(key: String, default: Set<String>): Set<String> = lock.withLock {
        val raw = map[key] as? Set<*> ?: return@withLock default
        raw.mapNotNull { it?.toString() }.toSet()
    }

    override fun allEntries(): Map<String, Any?> = lock.withLock {
        LinkedHashMap(map)
    }

    override fun edit(commit: Boolean, block: KeyValueEditor.() -> Unit) {
        lock.withLock {
            val editor = object : KeyValueEditor {
                override fun putString(key: String, value: String?): KeyValueEditor {
                    if (value == null) map.remove(key) else map[key] = value
                    return this
                }

                override fun putInt(key: String, value: Int): KeyValueEditor {
                    map[key] = value
                    return this
                }

                override fun putLong(key: String, value: Long): KeyValueEditor {
                    map[key] = value
                    return this
                }

                override fun putFloat(key: String, value: Float): KeyValueEditor {
                    map[key] = value
                    return this
                }

                override fun putBoolean(key: String, value: Boolean): KeyValueEditor {
                    map[key] = value
                    return this
                }

                override fun putStringSet(key: String, value: Set<String>): KeyValueEditor {
                    map[key] = value.toSet()
                    return this
                }

                override fun remove(key: String): KeyValueEditor {
                    map.remove(key)
                    return this
                }

                override fun clear(): KeyValueEditor {
                    map.clear()
                    return this
                }
            }
            editor.block()
        }
    }
}
