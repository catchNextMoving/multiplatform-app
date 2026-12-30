package com.wcwdfu.cannect.feature.search

import androidx.compose.runtime.saveable.Saver
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Only small, completed result metadata is saved. Images, input patterns and pending work are excluded. */
internal val GuestPayloadSaver = Saver<JsonObject?, String>(
    save = { serializeGuestResult(it) },
    restore = { restoreGuestResult(it) },
)

internal fun serializeGuestResult(payload: JsonObject?): String {
    if (payload == null || !isValidGuestResponse(payload)) return ""
    val compact = buildJsonObject {
        put("status", payload.text("status"))
        payload.text("errorCode")?.let { put("errorCode", it.take(80)) }
        val pattern = parseInputPattern(payload)
        if (pattern != null) putJsonObject("inputPattern") {
            pattern.symbol?.let { put("symbol", it.take(128)) }
            pattern.exchange?.let { put("exchange", it.take(128)) }
            pattern.timeframe?.let { put("timeframe", it.take(32)) }
            pattern.source?.let { put("extractionMethod", it.method) }
        }
        val fields = payload.items("missingFields").ifEmpty { payload.items("missing_fields") }
        put("missingFields", JsonArray(fields.mapNotNull { (it as? JsonPrimitive)?.content?.take(64)?.let(::JsonPrimitive) }.take(10)))
        put("warnings", JsonArray(payload.items("warnings").take(16).mapNotNull { item ->
            item.objectValue()?.text("code")?.let { code -> buildJsonObject { put("code", code.take(80)) } }
        }))
        val matches = parseSearchMatches(payload).filter { it.listingId.length <= 256 && it.timeframe.length <= 32 }.take(20)
        putJsonObject("resultSet") {
            put("resultCount", matches.size)
            put("chartPreviewLimit", 4)
            put("results", JsonArray(matches.map { match -> buildJsonObject {
                put("rank", match.rank)
                put("similarityScore", match.similarity)
                putJsonObject("candidateListing") {
                    put("listingId", match.listingId)
                    put("symbol", match.symbol.take(128))
                    match.exchange?.let { put("exchange", it.take(128)) }
                }
                putJsonObject("chartTarget") {
                    put("listingId", match.listingId)
                    put("timeframe", match.timeframe)
                    put("startTime", match.startTime)
                    put("endTime", match.endTime)
                }
            } }))
        }
    }.toString()
    return compact.takeIf { it.length <= 32_768 } ?: ""
}

internal fun restoreGuestResult(saved: String): JsonObject? {
    if (saved.isBlank() || saved.length > 32_768) return null
    val payload = runCatching { Json.parseToJsonElement(saved).objectValue() }.getOrNull() ?: return null
    return payload.takeIf(::isValidGuestResponse)
}
