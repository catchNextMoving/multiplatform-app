package com.wcwdfu.cannect.core

import kotlinx.serialization.json.*

val AppJson = Json { ignoreUnknownKeys = true }
fun JsonElement.objectOrEmpty(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
fun JsonObject.text(key: String, default: String = ""): String = (get(key) as? JsonPrimitive)?.contentOrNull ?: default
fun JsonObject.optionalText(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
fun JsonObject.number(key: String, default: Double = 0.0): Double = (get(key) as? JsonPrimitive)?.doubleOrNull ?: default
fun JsonObject.long(key: String, default: Long = 0): Long = (get(key) as? JsonPrimitive)?.longOrNull ?: default
fun JsonObject.int(key: String, default: Int = 0): Int = (get(key) as? JsonPrimitive)?.intOrNull ?: default
fun JsonObject.flag(key: String, default: Boolean = false): Boolean = (get(key) as? JsonPrimitive)?.booleanOrNull ?: default
fun JsonObject.items(key: String): List<JsonElement> = get(key) as? JsonArray ?: emptyList()
fun JsonObject.record(key: String): JsonObject = get(key) as? JsonObject ?: JsonObject(emptyMap())
