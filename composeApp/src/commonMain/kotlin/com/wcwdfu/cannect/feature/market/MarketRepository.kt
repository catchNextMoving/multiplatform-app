package com.wcwdfu.cannect.feature.market

import com.wcwdfu.cannect.core.ApiClient

/** Both the home preview and full chart use the same validated market contract. */
internal class MarketRepository(private val api: ApiClient) {
    suspend fun catalog(): MarketCatalog = parseMarketCatalog(api.get("$ROOT/catalog"))

    suspend fun latest(listingId: String, timeframe: String, limit: Int = 200, endTime: Long? = null): List<MarketCandle> {
        val query = mutableMapOf("listingId" to listingId, "timeframe" to timeframe, "limit" to "$limit")
        if (endTime != null) query["endTime"] = "$endTime"
        return parseMarketCandles(api.get("$ROOT/candles/latest", query), listingId, timeframe)
    }

    suspend fun range(listingId: String, timeframe: String, startTime: Long, endTime: Long): List<MarketCandle> {
        require(startTime < endTime) { "Invalid chart range" }
        val query = mapOf("listingId" to listingId, "timeframe" to timeframe, "startTime" to "$startTime", "endTime" to "$endTime")
        return parseMarketCandles(api.get("$ROOT/candles", query), listingId, timeframe)
    }

    private companion object { const val ROOT = "/api/v1/market" }
}
