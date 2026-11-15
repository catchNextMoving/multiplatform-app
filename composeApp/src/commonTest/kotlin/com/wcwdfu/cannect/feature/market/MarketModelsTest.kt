package com.wcwdfu.cannect.feature.market

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MarketModelsTest {
    @Test
    fun catalogUsesServerTimeframesAndRejectsUnusableListings() {
        val catalog = parseMarketCatalog(Json.parseToJsonElement("""{"defaultListingId":"A","symbols":[{"id":"A","symbol":"BTCUSDT","displayName":"Bitcoin","exchange":"BINANCE","supportedTimeframes":["1h","1d","1h"]},{"id":"B","symbol":"BAD","displayName":"Bad","exchange":"X","supportedTimeframes":[]}]}"""))
        assertEquals("A", catalog.defaultListingId)
        assertEquals(1, catalog.listings.size)
        assertEquals(listOf("1h", "1d"), catalog.listings.single().timeframes)
    }

    @Test
    fun candlesRejectResponsesForAnotherInstrument() {
        assertFailsWith<IllegalArgumentException> { parseMarketCandles(Json.parseToJsonElement("""{"listingId":"B","timeframe":"1h","candles":[]}"""), "A", "1h") }
    }

    @Test
    fun candlesAreSortedAndLatestDuplicateWins() {
        val candles = parseMarketCandles(Json.parseToJsonElement("""{"listingId":"A","timeframe":"1h","candles":[{"time":200,"open":10,"high":13,"low":9,"close":11,"volume":1},{"time":100,"open":10,"high":13,"low":9,"close":12,"volume":2},{"time":200,"open":10,"high":14,"low":9,"close":13,"volume":3}]}"""), "A", "1h")
        assertEquals(listOf(100L, 200L), candles.map { it.time })
        assertEquals(13.0, candles.last().close)
    }

    @Test
    fun invalidPricesCannotDistortTheChartScale() {
        val candles = parseMarketCandles(Json.parseToJsonElement("""{"listingId":"A","timeframe":"1h","candles":[{"time":100,"open":10,"high":9,"low":13,"close":11,"volume":1},{"time":200,"open":10,"high":12,"low":9,"close":15,"volume":1},{"time":300,"open":10,"high":12,"low":9,"close":11,"volume":-1},{"time":400,"open":"NaN","high":12,"low":9,"close":11,"volume":1}]}"""), "A", "1h")
        assertTrue(candles.isEmpty())
    }

    @Test
    fun mergePreservesOverlappingUpdatesWithoutDuplicateBars() {
        val old = MarketCandle(100, 10.0, 12.0, 9.0, 11.0, 1.0)
        val updated = old.copy(close = 12.0)
        val merged = mergeMarketCandles(listOf(old), listOf(updated, old.copy(time = 50)))
        assertEquals(listOf(50L, 100L), merged.map { it.time })
        assertEquals(12.0, merged.last().close)
    }

    @Test
    fun zoomAndPanStayWithinAvailableDataIncludingTinySeries() {
        assertEquals(CandleWindow(0, 0), clampCandleWindow(0, 10, 60))
        assertEquals(CandleWindow(0, 3), clampCandleWindow(3, -10, 60))
        assertEquals(CandleWindow(90, 10), clampCandleWindow(100, 200, 1))
        assertEquals(CandleWindow(0, 100), clampCandleWindow(100, -10, 1000))
    }

    @Test
    fun timestampsAreEpochSecondsAndPricesRetainSmallFractions() {
        assertEquals("2023-11-14 22:13", formatMarketTime(1_700_000_000))
        assertEquals("0.00123456", formatMarketNumber(0.00123456))
        assertEquals("—", formatMarketNumber(Double.NaN))
    }
}
