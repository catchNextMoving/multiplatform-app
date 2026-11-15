package com.wcwdfu.cannect.feature.home

import com.wcwdfu.cannect.feature.market.MarketCatalog
import com.wcwdfu.cannect.feature.market.MarketCandle
import com.wcwdfu.cannect.feature.market.MarketListing
import com.wcwdfu.cannect.feature.market.MarketRepository

internal data class HomeMarketSnapshot(val symbol: String, val close: String, val values: List<Double>, val timeframe: String)

internal fun homeMarketListing(catalog: MarketCatalog): MarketListing? = catalog.listings.firstOrNull { it.id == catalog.defaultListingId }

internal fun homeMarketSnapshot(listing: MarketListing, timeframe: String, candles: List<MarketCandle>): HomeMarketSnapshot? {
    val last = candles.lastOrNull() ?: return null
    // Keep the server's price precision for the label; chart coordinates use doubles.
    return HomeMarketSnapshot(listing.symbol, compactPrice(last.sourceClose ?: last.close.toString()), candles.map { it.close }, timeframe)
}

internal suspend fun MarketRepository.homeSnapshot(): HomeMarketSnapshot? {
    val listing = homeMarketListing(catalog()) ?: return null
    val timeframe = if ("1h" in listing.timeframes) "1h" else listing.timeframes.first()
    return homeMarketSnapshot(listing, timeframe, latest(listing.id, timeframe, limit = 48))
}

internal fun compactPrice(value: String): String = if ('.' in value && !value.contains('e', ignoreCase = true)) value.trimEnd('0').trimEnd('.') else value
