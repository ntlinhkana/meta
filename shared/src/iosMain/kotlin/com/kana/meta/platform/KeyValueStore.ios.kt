package com.kana.meta.platform

import com.kana.meta.core.util.MetaLog
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSArray
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecItemNotFound
import platform.Security.errSecMissingEntitlement
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

actual object KeyValueStoreFactory {
    private val lock = PlatformLock()
    private val cache = HashMap<String, KeyValueStore>()

    actual fun open(name: String, secure: Boolean): KeyValueStore = lock.withLock {
        val cacheKey = if (secure) "sec:$name" else "std:$name"
        cache.getOrPut(cacheKey) {
            val defaultsStore = IosUserDefaultsStore(name)
            if (secure) {
                IosSecureKeyValueStore(serviceName = "com.kana.meta.$name", fallback = defaultsStore)
            } else {
                defaultsStore
            }
        }
    }
}

private class IosUserDefaultsStore(suiteSuffix: String) : KeyValueStore {
    private val lock = PlatformLock()
    private val defaults: NSUserDefaults =
        NSUserDefaults(suiteName = "com.kana.meta.$suiteSuffix") ?: NSUserDefaults.standardUserDefaults
    private val registryKey = "__meta_tracked_keys__"
    private val typesKey = "__meta_tracked_types__"

    override fun contains(key: String): Boolean = lock.withLock {
        defaults.objectForKey(key) != null
    }

    override fun getString(key: String, default: String?): String? = lock.withLock {
        val raw = defaults.objectForKey(key) ?: return@withLock default
        raw as? String ?: raw.toString()
    }

    override fun getInt(key: String, default: Int): Int = lock.withLock {
        val raw = defaults.objectForKey(key) ?: return@withLock default
        when (raw) {
            is NSNumber -> raw.intValue
            is Number -> raw.toInt()
            is String -> raw.toIntOrNull() ?: default
            else -> default
        }
    }

    override fun getLong(key: String, default: Long): Long = lock.withLock {
        val raw = defaults.objectForKey(key) ?: return@withLock default
        when (raw) {
            is NSNumber -> raw.longLongValue
            is Number -> raw.toLong()
            is String -> raw.toLongOrNull() ?: default
            else -> default
        }
    }

    override fun getFloat(key: String, default: Float): Float = lock.withLock {
        val raw = defaults.objectForKey(key) ?: return@withLock default
        when (raw) {
            is NSNumber -> raw.floatValue
            is Number -> raw.toFloat()
            is String -> raw.toFloatOrNull() ?: default
            else -> default
        }
    }

    override fun getBoolean(key: String, default: Boolean): Boolean = lock.withLock {
        val raw = defaults.objectForKey(key) ?: return@withLock default
        when (raw) {
            is Boolean -> raw
            is NSNumber -> raw.boolValue
            is String -> raw.equals("true", ignoreCase = true)
            else -> default
        }
    }

    override fun getStringSet(key: String, default: Set<String>): Set<String> = lock.withLock {
        val raw = defaults.objectForKey(key) ?: return@withLock default
        val list = raw as? List<*> ?: return@withLock default
        list.mapNotNull { it?.toString() }.toSet()
    }

    override fun allEntries(): Map<String, Any?> = lock.withLock {
        val tracked = readTrackedKeys()
        val types = readTrackedTypes()
        val out = LinkedHashMap<String, Any?>(tracked.size)
        for (k in tracked) {
            val raw = defaults.objectForKey(k) ?: continue
            val value: Any? = when (types[k]) {
                "B" -> getBoolean(k, false)
                "I" -> getInt(k, 0)
                "L" -> getLong(k, 0L)
                "F" -> getFloat(k, 0f)
                "S" -> getString(k, "")
                "SET" -> getStringSet(k, emptySet())
                else -> when (raw) {
                    is String -> raw
                    is Boolean -> raw
                    is NSNumber -> raw.longLongValue
                    is List<*> -> raw.mapNotNull { it?.toString() }.toSet()
                    else -> raw.toString()
                }
            }
            if (value != null) {
                out[k] = value
            }
        }
        out
    }

    override fun edit(commit: Boolean, block: KeyValueEditor.() -> Unit) {
        lock.withLock {
            val tracked = readTrackedKeys().toMutableSet()
            val types = readTrackedTypes().toMutableMap()
            val editor = object : KeyValueEditor {
                override fun putString(key: String, value: String?): KeyValueEditor {
                    if (value == null) {
                        defaults.removeObjectForKey(key)
                        tracked.remove(key)
                        types.remove(key)
                    } else {
                        defaults.setObject(value, forKey = key)
                        tracked.add(key)
                        types[key] = "S"
                    }
                    return this
                }

                override fun putInt(key: String, value: Int): KeyValueEditor {
                    defaults.setInteger(value.toLong(), forKey = key)
                    tracked.add(key)
                    types[key] = "I"
                    return this
                }

                override fun putLong(key: String, value: Long): KeyValueEditor {
                    defaults.setObject(NSNumber(longLong = value), forKey = key)
                    tracked.add(key)
                    types[key] = "L"
                    return this
                }

                override fun putFloat(key: String, value: Float): KeyValueEditor {
                    defaults.setFloat(value, forKey = key)
                    tracked.add(key)
                    types[key] = "F"
                    return this
                }

                override fun putBoolean(key: String, value: Boolean): KeyValueEditor {
                    defaults.setBool(value, forKey = key)
                    tracked.add(key)
                    types[key] = "B"
                    return this
                }

                override fun putStringSet(key: String, value: Set<String>): KeyValueEditor {
                    defaults.setObject(value.toList(), forKey = key)
                    tracked.add(key)
                    types[key] = "SET"
                    return this
                }

                override fun remove(key: String): KeyValueEditor {
                    defaults.removeObjectForKey(key)
                    tracked.remove(key)
                    types.remove(key)
                    return this
                }

                override fun clear(): KeyValueEditor {
                    for (k in tracked) {
                        defaults.removeObjectForKey(k)
                    }
                    tracked.clear()
                    types.clear()
                    return this
                }
            }
            editor.block()
            defaults.setObject(tracked.toList(), forKey = registryKey)
            defaults.setObject(types, forKey = typesKey)
            if (commit) {
                defaults.synchronize()
            }
        }
    }

    private fun readTrackedKeys(): Set<String> {
        val raw = defaults.objectForKey(registryKey) as? List<*> ?: return emptySet()
        return raw.mapNotNull { it?.toString() }.toSet()
    }

    private fun readTrackedTypes(): Map<String, String> {
        val raw = defaults.objectForKey(typesKey) as? Map<*, *> ?: return emptyMap()
        val out = HashMap<String, String>(raw.size)
        for ((k, v) in raw) {
            if (k != null && v != null) {
                out[k.toString()] = v.toString()
            }
        }
        return out
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private class IosSecureKeyValueStore(
    private val serviceName: String,
    private val fallback: IosUserDefaultsStore
) : KeyValueStore {
    private val lock = PlatformLock()
    private val trackedAccountsKey = "__meta_kc_accounts__"
    private var keychainProbed: Boolean = false
    private var keychainAvailable: Boolean = false

    private fun isSecretKey(key: String): Boolean {
        return key != trackedAccountsKey && key != "__meta_tracked_keys__" && key != "__meta_tracked_types__"
    }

    private fun readTrackedAccounts(): Set<String> {
        return fallback.getStringSet(trackedAccountsKey, emptySet())
    }

    private fun writeTrackedAccounts(accounts: Set<String>, commit: Boolean) {
        fallback.edit(commit = commit) {
            if (accounts.isEmpty()) {
                remove(trackedAccountsKey)
            } else {
                putStringSet(trackedAccountsKey, accounts)
            }
        }
    }

    private fun ensureKeychainAvailability(): Boolean {
        if (!keychainProbed) {
            keychainAvailable = probeKeychainAvailability()
            keychainProbed = true
        }
        return keychainAvailable
    }

    private fun probeKeychainAvailability(): Boolean {
        val probeAccount = "__meta_kc_probe__"
        val status = keychainWrite(probeAccount, "ok")
        if (status == errSecSuccess) {
            keychainDelete(probeAccount)
            return true
        }
        if (status == errSecMissingEntitlement) {
            MetaLog.w("Keychain entitlement missing (-34018) on sideloaded IPA; using sandboxed NSUserDefaults fallback for $serviceName.")
        } else {
            MetaLog.w("Keychain probe returned OSStatus=$status for $serviceName; using sandboxed NSUserDefaults fallback.")
        }
        return false
    }

    override fun contains(key: String): Boolean = lock.withLock {
        if (isSecretKey(key) && ensureKeychainAvailability()) {
            keychainRead(key) != null || fallback.contains(key)
        } else {
            fallback.contains(key)
        }
    }

    override fun getString(key: String, default: String?): String? = lock.withLock {
        if (isSecretKey(key) && ensureKeychainAvailability()) {
            keychainRead(key) ?: fallback.getString(key, default)
        } else {
            fallback.getString(key, default)
        }
    }

    override fun getInt(key: String, default: Int): Int = fallback.getInt(key, default)
    override fun getLong(key: String, default: Long): Long = fallback.getLong(key, default)
    override fun getFloat(key: String, default: Float): Float = fallback.getFloat(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = fallback.getBoolean(key, default)
    override fun getStringSet(key: String, default: Set<String>): Set<String> = fallback.getStringSet(key, default)

    override fun allEntries(): Map<String, Any?> = lock.withLock {
        val merged = LinkedHashMap<String, Any?>(fallback.allEntries())
        merged.remove(trackedAccountsKey)
        if (ensureKeychainAvailability()) {
            for (k in readTrackedAccounts()) {
                val valStr = keychainRead(k)
                if (valStr != null) {
                    merged[k] = valStr
                }
            }
        }
        merged
    }

    override fun edit(commit: Boolean, block: KeyValueEditor.() -> Unit) {
        lock.withLock {
            val trackedAccounts = readTrackedAccounts().toMutableSet()
            val secretOps = ArrayList<Pair<String, String?>>()
            var cleared = false
            fallback.edit(commit = commit) {
                val delegating = object : KeyValueEditor {
                    override fun putString(key: String, value: String?): KeyValueEditor {
                        if (isSecretKey(key) && ensureKeychainAvailability()) {
                            secretOps.add(key to value)
                            remove(key)
                        } else {
                            this@edit.putString(key, value)
                        }
                        return this
                    }

                    override fun putInt(key: String, value: Int): KeyValueEditor {
                        this@edit.putInt(key, value)
                        return this
                    }

                    override fun putLong(key: String, value: Long): KeyValueEditor {
                        this@edit.putLong(key, value)
                        return this
                    }

                    override fun putFloat(key: String, value: Float): KeyValueEditor {
                        this@edit.putFloat(key, value)
                        return this
                    }

                    override fun putBoolean(key: String, value: Boolean): KeyValueEditor {
                        this@edit.putBoolean(key, value)
                        return this
                    }

                    override fun putStringSet(key: String, value: Set<String>): KeyValueEditor {
                        this@edit.putStringSet(key, value)
                        return this
                    }

                    override fun remove(key: String): KeyValueEditor {
                        if (isSecretKey(key)) secretOps.add(key to null)
                        this@edit.remove(key)
                        return this
                    }

                    override fun clear(): KeyValueEditor {
                        cleared = true
                        secretOps.clear()
                        this@edit.clear()
                        return this
                    }
                }
                delegating.block()
            }
            if ((cleared || secretOps.isNotEmpty()) && ensureKeychainAvailability()) {
                var accountsChanged = false
                if (cleared) {
                    val toDelete = trackedAccounts.toList() + listOf("token", "refresh_token", "secret")
                    for (k in toDelete.distinct()) keychainDelete(k)
                    if (trackedAccounts.isNotEmpty()) {
                        trackedAccounts.clear()
                        accountsChanged = true
                    }
                }
                for ((k, v) in secretOps) {
                    if (v == null) {
                        keychainDelete(k)
                        if (trackedAccounts.remove(k)) accountsChanged = true
                    } else {
                        val st = keychainWrite(k, v)
                        if (st != errSecSuccess) {
                            keychainAvailable = false
                            fallback.edit(commit = commit) { putString(k, v) }
                        } else {
                            if (trackedAccounts.add(k)) accountsChanged = true
                        }
                    }
                }
                if (accountsChanged) {
                    writeTrackedAccounts(trackedAccounts, commit)
                }
            } else if (cleared && trackedAccounts.isNotEmpty()) {
                writeTrackedAccounts(emptySet(), commit)
            }
        }
    }

    private fun keychainRead(account: String): String? = memScoped {
        val query = CFDictionaryCreateMutable(
            null,
            5,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr
        ) ?: return null
        var cfService: CFTypeRef? = null
        var cfAccount: CFTypeRef? = null
        try {
            cfService = CFBridgingRetain(serviceName) ?: return null
            cfAccount = CFBridgingRetain(account) ?: return null
            CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(query, kSecAttrService, cfService)
            CFDictionaryAddValue(query, kSecAttrAccount, cfAccount)
            CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
            val resultRef = alloc<CFTypeRefVar>()
            val status = SecItemCopyMatching(query as CFDictionaryRef, resultRef.ptr)
            if (status != errSecSuccess) return null
            val data = CFBridgingRelease(resultRef.value) as? NSData ?: return null
            NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
        } finally {
            CFRelease(query)
            if (cfService != null) CFRelease(cfService)
            if (cfAccount != null) CFRelease(cfAccount)
        }
    }

    private fun keychainWrite(account: String, value: String): Int {
        val bytes = value.encodeToByteArray()
        val nsData: NSData = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
        }
        val baseQuery = CFDictionaryCreateMutable(
            null,
            5,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr
        ) ?: return -1
        var cfService: CFTypeRef? = null
        var cfAccount: CFTypeRef? = null
        var cfData: CFTypeRef? = null
        try {
            cfService = CFBridgingRetain(serviceName) ?: return -1
            cfAccount = CFBridgingRetain(account) ?: return -1
            cfData = CFBridgingRetain(nsData) ?: return -1
            CFDictionaryAddValue(baseQuery, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(baseQuery, kSecAttrService, cfService)
            CFDictionaryAddValue(baseQuery, kSecAttrAccount, cfAccount)

            val updateAttrs = CFDictionaryCreateMutable(
                null,
                2,
                kCFTypeDictionaryKeyCallBacks.ptr,
                kCFTypeDictionaryValueCallBacks.ptr
            ) ?: return -1
            try {
                CFDictionaryAddValue(updateAttrs, kSecValueData, cfData)
                CFDictionaryAddValue(
                    updateAttrs,
                    kSecAttrAccessible,
                    kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
                )
                val updStatus = SecItemUpdate(baseQuery as CFDictionaryRef, updateAttrs as CFDictionaryRef)
                if (updStatus == errSecSuccess) return errSecSuccess
                if (updStatus != errSecItemNotFound) return updStatus
            } finally {
                CFRelease(updateAttrs)
            }

            CFDictionaryAddValue(baseQuery, kSecValueData, cfData)
            CFDictionaryAddValue(
                baseQuery,
                kSecAttrAccessible,
                kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            )
            return SecItemAdd(baseQuery as CFDictionaryRef, null)
        } finally {
            CFRelease(baseQuery)
            if (cfService != null) CFRelease(cfService)
            if (cfAccount != null) CFRelease(cfAccount)
            if (cfData != null) CFRelease(cfData)
        }
    }

    private fun keychainDelete(account: String) {
        val query = CFDictionaryCreateMutable(
            null,
            3,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr
        ) ?: return
        var cfService: CFTypeRef? = null
        var cfAccount: CFTypeRef? = null
        try {
            cfService = CFBridgingRetain(serviceName) ?: return
            cfAccount = CFBridgingRetain(account) ?: return
            CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(query, kSecAttrService, cfService)
            CFDictionaryAddValue(query, kSecAttrAccount, cfAccount)
            SecItemDelete(query as CFDictionaryRef)
        } finally {
            CFRelease(query)
            if (cfService != null) CFRelease(cfService)
            if (cfAccount != null) CFRelease(cfAccount)
        }
    }
}
