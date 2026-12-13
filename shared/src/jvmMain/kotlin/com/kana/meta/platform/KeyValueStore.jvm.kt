package com.kana.meta.platform

actual object KeyValueStoreFactory {
    private val lock = PlatformLock()
    private val stores = HashMap<String, InMemoryKeyValueStore>()

    actual fun open(name: String, secure: Boolean): KeyValueStore = lock.withLock {
        stores.getOrPut(name) { InMemoryKeyValueStore() }
    }
}
