package com.wcwdfu.cannect.feature.search

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Instant

internal data class SearchMatch(
    val rank: Int,
    val symbol: String,
    val exchange: String?,
    val listingId: String,
    val timeframe: String,
    val startTime: Long,
    val endTime: Long,
    val similarity: Double,
)

internal data class SearchThread(val id: Long, val title: String, val preview: String, val messageCount: Int)

internal data class SearchMessage(
    val id: Long,
    val role: String,
    val content: String,
    val payload: JsonObject?,
    val attachmentName: String?,
) {
    val requestId: Long? get() = payload?.number("requestId")
    val status: String get() = payload?.text("status")?.uppercase().orEmpty()
    val inProgress: Boolean get() = role == "ASSISTANT" && status in setOf("PENDING", "RUNNING")
}

internal fun JsonElement?.objectValue(): JsonObject? = this as? JsonObject
internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.number(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.decimal(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
internal fun JsonObject.items(key: String): List<JsonElement> = (this[key] as? JsonArray)?.toList().orEmpty()

internal enum class PatternSource(val method: String, private val ko: String, private val en: String) {
    DATABASE("database", "DB 원본", "Original DB data"),
    DATABASE_WITH_IMAGE_TAIL("database_with_image_tail", "DB 원본 + 이미지로 끝 구간 보강", "DB data with the last segment from the image"),
    IMAGE_FALLBACK("image_fallback", "이미지에서 추출", "Extracted from the image");

    fun label(english: Boolean): String = if (english) en else ko
}

internal data class InputPatternSummary(val symbol: String?, val exchange: String?, val timeframe: String?, val source: PatternSource?) {
    val chartLabel: String get() = listOfNotNull(symbol, exchange, timeframe).joinToString(" · ")
}

internal fun parseInputPattern(payload: JsonObject): InputPatternSummary? {
    val pattern = payload["inputPattern"].objectValue() ?: return null
    val chart = pattern["sourceChart"].objectValue()
    val method = pattern.text("extractionMethod")
    return InputPatternSummary(
        symbol = pattern.text("symbol") ?: chart?.text("symbol"),
        exchange = pattern.text("exchange") ?: chart?.text("exchange"),
        timeframe = pattern.text("timeframe") ?: chart?.text("interval"),
        source = PatternSource.entries.firstOrNull { it.method == method },
    )
}

internal fun parseSearchMatches(payload: JsonObject): List<SearchMatch> {
    val resultSet = payload["resultSet"].objectValue() ?: payload["searchResults"].objectValue() ?: payload
    return resultSet.items("results").mapNotNull { raw ->
        val result = raw.objectValue() ?: return@mapNotNull null
        val candidate = result["candidateListing"].objectValue()
        val legacy = candidate == null && (result["candidateListing"] == null || result["candidateListing"].toString() == "null")
        if (candidate == null && !legacy) return@mapNotNull null
        val market = if (legacy) result["market"].objectValue() else null
        val target = result["chartTarget"].objectValue()
        val window = if (legacy) result["window"].objectValue() else null
        val listingId = target?.text("listingId") ?: market?.text("listingId") ?: if (legacy) result.text("listingId") else null
        val timeframe = target?.text("timeframe") ?: market?.text("timeframe") ?: if (legacy) result.text("interval") else null
        val start = target?.number("startTime") ?: window?.number("startTime") ?: if (legacy) result.number("startTime") else null
        val end = target?.number("endTime") ?: window?.number("endTime") ?: if (legacy) result.number("endTime") else null
        val score = result.decimal("similarityScore") ?: if (legacy) result.decimal("score") ?: result["scores"].objectValue()?.decimal("total") ?: 0.0 else null
        if (listingId == null || timeframe == null || start == null || end == null || start >= end || score == null) return@mapNotNull null
        if (!legacy && candidate?.text("listingId") != listingId) return@mapNotNull null
        val symbol = candidate?.text("symbol") ?: market?.text("symbol") ?: if (legacy) result.text("symbol") ?: listingId else null
        if (symbol == null) return@mapNotNull null
        SearchMatch((result.number("rank") ?: 0).toInt(), symbol, candidate?.text("exchange") ?: market?.text("exchange"), listingId, timeframe, start, end, score.coerceIn(0.0, 1.0))
    }
}

internal fun parseSearchMessage(value: JsonElement): SearchMessage? {
    val message = value.objectValue() ?: return null
    val id = message.number("id") ?: return null
    return SearchMessage(id, message.text("role").orEmpty(), message.text("content").orEmpty(), message["contentJson"].objectValue(), message.items("attachments").firstOrNull().objectValue()?.text("originalFilename"))
}

internal fun isValidGuestResponse(payload: JsonObject): Boolean = when (payload.text("status")) {
    "SUCCEEDED" -> parseSearchMatches(payload).isNotEmpty()
    "NOT_FOUND", "NEEDS_INPUT" -> true
    else -> false
}

internal fun searchOptions(sameSymbol: Boolean, sameTimeframe: Boolean): JsonObject = buildJsonObject {
    put("resultLimit", 20)
    put("resultOffset", 0)
    putJsonObject("searchPreferences") {
        put("assetScope", "SAME_ASSET_CLASS")
        put("instrumentTypeScope", "ANY")
        put("productFormScope", "ANY")
        put("searchProfile", "fixed_window")
        put("symbolMode", if (sameSymbol) "SAME_SYMBOL_ONLY" else "ANY_SYMBOL")
        put("timeframeMode", if (sameTimeframe) "EXACT_TIMEFRAME" else "ANY_TIMEFRAME")
    }
}

internal fun needsInputMessage(payload: JsonObject, english: Boolean = false): String {
    val warnings = payload.items("warnings").mapNotNull { it.objectValue()?.text("code") }
    if (payload.text("errorCode") == "IMAGE_REPLACEMENT_REQUIRED" || "image_replacement_required" in warnings) return if (english) "Choose another PNG or JPG chart image showing clear candles, the symbol, and the timeframe." else "차트 영역을 확인하기 어려워요. 캔들, 종목명, 시간 간격이 잘 보이는 PNG 또는 JPG 이미지를 다시 선택해 주세요."
    val fields = payload.items("missingFields").ifEmpty { payload.items("missing_fields") }.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.mapNotNull {
        when (it) {
            "symbol" -> if (english) "symbol" else "종목명"
            "timeframe", "interval" -> if (english) "timeframe" else "시간 간격"
            "assetClass", "asset_class" -> if (english) "asset class" else "자산 유형"
            "instrumentType", "instrument_type" -> if (english) "instrument type" else "상품 유형"
            "productForm", "product_form" -> if (english) "product form" else "거래 상품"
            "image", "dateRange", "date_range" -> if (english) "chart image and date range" else "차트 이미지와 날짜"
            else -> null
        }
    }.distinct()
    if (english) return if (fields.isEmpty()) "The chart details could not be read. Try an image showing the symbol and timeframe." else "More information is needed: ${fields.joinToString(", ")}. Choose an image showing these details, or include them in your search notes."
    return if (fields.isEmpty()) "차트 정보를 충분히 확인하지 못했어요. 종목명과 시간 간격이 보이는 이미지로 다시 검색해 주세요." else "${fields.joinToString(", ")} 정보가 필요해요. 해당 정보가 보이는 이미지를 올리거나 검색 설명에 추가해 주세요."
}

internal fun searchStageLabel(stage: String?, english: Boolean = false): String = when (stage?.uppercase()) {
    "ANALYZING_IMAGE" -> if (english) "Reading your chart image" else "차트 이미지를 읽고 있어요"
    "INPUT_PATTERN_READY" -> if (english) "Price pattern extracted" else "가격 흐름을 추출했어요"
    "SEARCHING" -> if (english) "Finding similar historical patterns" else "과거의 비슷한 패턴을 찾고 있어요"
    "COMPLETED" -> if (english) "Search complete" else "검색이 완료되었어요"
    else -> if (english) "Preparing your search" else "검색을 준비하고 있어요"
}

internal fun imageValidationError(mimeType: String, byteCount: Int, width: Int, height: Int, maxBytes: Long = 8_388_608, maxPixels: Long = 16_000_000): String? = when {
    mimeType !in setOf("image/png", "image/jpeg") -> "PNG 또는 JPG 이미지로 선택해 주세요."
    byteCount <= 0 || width <= 0 || height <= 0 -> "이미지를 읽지 못했어요. 다른 이미지를 선택해 주세요."
    byteCount.toLong() > maxBytes -> "이미지 용량이 너무 커요. 최대 ${maxBytes / 1_048_576} MB까지 올릴 수 있어요."
    width.toLong() * height > maxPixels -> "이미지 해상도가 너무 커요. 차트 영역을 잘라 다시 올려 주세요."
    else -> null
}

internal fun formatSearchTime(seconds: Long): String = runCatching { Instant.fromEpochSeconds(seconds).toString().take(16).replace('T', ' ') }.getOrDefault("—")
