package com.kana.meta.core.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

object MetaJson {
    val instance: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
    }

    fun parseObjectOrNull(raw: String?): JsonObject? {
        val trimmed = raw?.trim().orEmpty()
        if (!trimmed.startsWith("{")) return null
        return runCatching { instance.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
    }

    fun parseArrayOrNull(raw: String?): JsonArray? {
        val trimmed = raw?.trim().orEmpty()
        if (!trimmed.startsWith("[")) return null
        return runCatching { instance.parseToJsonElement(trimmed) as? JsonArray }.getOrNull()
    }

    fun parseElementOrNull(raw: String?): JsonElement? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return runCatching { instance.parseToJsonElement(trimmed) }.getOrNull()
    }
}

fun JsonObject.hasKey(key: String): Boolean = containsKey(key)

fun JsonObject.optString(key: String, default: String = ""): String {
    val el = this[key] ?: return default
    if (el is JsonNull) return default
    val prim = el as? JsonPrimitive ?: return default
    return prim.content
}

fun JsonObject.optInt(key: String, default: Int = 0): Int {
    val el = this[key] ?: return default
    if (el is JsonNull) return default
    val prim = el as? JsonPrimitive ?: return default
    return prim.intOrNull ?: prim.longOrNull?.toInt() ?: prim.doubleOrNull?.toInt() ?: default
}

fun JsonObject.optLong(key: String, default: Long = 0L): Long {
    val el = this[key] ?: return default
    if (el is JsonNull) return default
    val prim = el as? JsonPrimitive ?: return default
    return prim.longOrNull ?: prim.doubleOrNull?.toLong() ?: default
}

fun JsonObject.optDouble(key: String, default: Double = 0.0): Double {
    val el = this[key] ?: return default
    if (el is JsonNull) return default
    val prim = el as? JsonPrimitive ?: return default
    return prim.doubleOrNull ?: default
}

fun JsonObject.optBoolean(key: String, default: Boolean = false): Boolean {
    val el = this[key] ?: return default
    if (el is JsonNull) return default
    val prim = el as? JsonPrimitive ?: return default
    return prim.booleanOrNull ?: when (prim.content.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> default
    }
}

fun JsonObject.optObject(key: String): JsonObject? = this[key] as? JsonObject

fun JsonObject.optArray(key: String): JsonArray? = this[key] as? JsonArray

fun JsonArray.optObject(index: Int): JsonObject? = getOrNull(index) as? JsonObject

fun JsonArray.optString(index: Int, default: String = ""): String {
    val el = getOrNull(index) ?: return default
    if (el is JsonNull) return default
    val prim = el as? JsonPrimitive ?: return default
    return prim.content
}

fun JsonArray.optInt(index: Int, default: Int = 0): Int {
    val el = getOrNull(index) ?: return default
    if (el is JsonNull) return default
    val prim = el as? JsonPrimitive ?: return default
    return prim.intOrNull ?: prim.longOrNull?.toInt() ?: default
}
