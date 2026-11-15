package com.wcwdfu.cannect.feature.market

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs
import kotlin.math.round
import kotlin.time.Instant

data class MarketTarget(val listingId: String, val timeframe: String, val startTime: Long?, val endTime: Long?)

internal data class MarketListing(val id: String, val symbol: String, val displayName: String, val exchange: String, val currency: String?, val status: String, val timeframes: List<String>)
internal data class MarketCatalog(val defaultListingId: String?, val listings: List<MarketListing>)
internal data class MarketCandle(val time: Long, val open: Double, val high: Double, val low: Double, val close: Double, val volume: Double, val sourceClose: String? = null)
internal data class CandleWindow(val start: Int, val count: Int)

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonObject.decimal(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }

internal fun parseMarketCatalog(value: JsonElement): MarketCatalog {
    val catalog = value as? JsonObject ?: error("Invalid market catalog")
    val raw = catalog["symbols"] as? JsonArray ?: error("Missing market catalog symbols")
    val listings = raw.mapNotNull {
        val listing = it as? JsonObject ?: return@mapNotNull null
        val id = listing.string("id") ?: return@mapNotNull null
        val symbol = listing.string("symbol") ?: return@mapNotNull null
        val displayName = listing.string("displayName") ?: return@mapNotNull null
        val exchange = listing.string("exchange") ?: return@mapNotNull null
        val timeframes = (listing["supportedTimeframes"] as? JsonArray).orEmpty().mapNotNull { frame -> (frame as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }.distinct()
        if (timeframes.isEmpty()) return@mapNotNull null
        MarketListing(id, symbol, displayName, exchange, listing.string("currency"), listing.string("status") ?: "UNKNOWN", timeframes)
    }.distinctBy { it.id }
    return MarketCatalog(catalog.string("defaultListingId"), listings)
}

internal fun parseMarketCandles(value: JsonElement, listingId: String, timeframe: String): List<MarketCandle> {
    val response = value as? JsonObject ?: error("Invalid candle response")
    require(response.string("listingId") == listingId && response.string("timeframe") == timeframe) { "Mismatched candle response" }
    val raw = response["candles"] as? JsonArray ?: error("Missing candles")
    val candles = raw.mapNotNull {
        val candle = it as? JsonObject ?: return@mapNotNull null
        val time = (candle["time"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
        val open = candle.decimal("open") ?: return@mapNotNull null
        val high = candle.decimal("high") ?: return@mapNotNull null
        val low = candle.decimal("low") ?: return@mapNotNull null
        val close = candle.decimal("close") ?: return@mapNotNull null
        val volume = candle.decimal("volume") ?: return@mapNotNull null
        if (high < low || open !in low..high || close !in low..high || volume < 0) return@mapNotNull null
        MarketCandle(time, open, high, low, close, volume, sourceClose = candle.string("close"))
    }
    return mergeMarketCandles(emptyList(), candles)
}

internal fun mergeMarketCandles(existing: List<MarketCandle>, incoming: List<MarketCandle>): List<MarketCandle> = (existing + incoming).associateBy { it.time }.values.sortedBy { it.time }

internal fun clampCandleWindow(total: Int, start: Int, count: Int): CandleWindow {
    if (total <= 0) return CandleWindow(0, 0)
    val boundedCount = count.coerceIn(minOf(10, total), total)
    return CandleWindow(start.coerceIn(0, total - boundedCount), boundedCount)
}

internal fun formatMarketNumber(value: Double): String {
    if (!value.isFinite()) return "—"
    val magnitude = abs(value)
    if (magnitude > 0 && magnitude < 0.00000001) return value.toString()
    val digits = when {
        magnitude >= 1000 -> 2
        magnitude >= 1 -> 4
        magnitude >= 0.01 -> 6
        else -> 8
    }
    var factor = 1.0
    repeat(digits) { factor *= 10 }
    return (round(value * factor) / factor).toString().removeSuffix(".0")
}

internal fun formatMarketTime(seconds: Long): String = runCatching { Instant.fromEpochSeconds(seconds).toString().take(16).replace('T', ' ') }.getOrDefault("—")
