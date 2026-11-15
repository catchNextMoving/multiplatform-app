package com.wcwdfu.cannect.feature.home

import com.wcwdfu.cannect.core.*
import com.wcwdfu.cannect.feature.market.MarketRepository
import com.wcwdfu.cannect.feature.market.MarketListing
import com.wcwdfu.cannect.feature.market.parseMarketCandles
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class HomeMarketSnapshotTest {
    private val catalog = """{"defaultListingId":"A","symbols":[{"id":"A","symbol":"BTCUSDT","displayName":"Bitcoin","exchange":"Binance","supportedTimeframes":["1d","1h"]}]}"""

    @Test fun homeUsesValidatedSortedCandlesAndNeverInventsZeroForMissingClose() = runTest {
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("catalog")) respond(catalog, headers = jsonHeaders()) else {
                assertEquals("A", request.url.parameters["listingId"])
                assertEquals("1h", request.url.parameters["timeframe"])
                assertEquals("48", request.url.parameters["limit"])
                respond("""{"listingId":"A","timeframe":"1h","candles":[{"time":20,"open":10,"high":12,"low":9,"close":12,"volume":1},{"time":10,"open":10,"high":12,"low":9,"close":11,"volume":1},{"time":30,"open":10,"high":12,"low":9,"volume":1}]}""", headers = jsonHeaders())
            }
        })
        try {
            val snapshot = MarketRepository(ApiClient(testConfig(), MemoryStore(), client)).homeSnapshot()
            assertNotNull(snapshot)
            assertEquals(listOf(11.0, 12.0), snapshot.values)
            assertEquals("12", snapshot.close)
        } finally { client.close() }
    }

    @Test fun homeRejectsCandlesFromAnotherInstrument() = runTest {
        val client = HttpClient(MockEngine { request ->
            respond(if (request.url.encodedPath.endsWith("catalog")) catalog else """{"listingId":"B","timeframe":"1h","candles":[]}""", headers = jsonHeaders())
        })
        try { assertFailsWith<IllegalArgumentException> { MarketRepository(ApiClient(testConfig(), MemoryStore(), client)).homeSnapshot() } } finally { client.close() }
    }

    @Test fun priceLabelRetainsServerPrecisionWhileChartCoordinatesUseDoubles() {
        val listing = MarketListing("A", "BTCUSDT", "Bitcoin", "Binance", null, "ACTIVE", listOf("1h"))
        val candles = parseMarketCandles(Json.parseToJsonElement("""{"listingId":"A","timeframe":"1h","candles":[{"time":20,"open":"0.123456789012345678","high":1,"low":0,"close":"0.12345678901234567800","volume":1}]}"""), "A", "1h")
        assertEquals("0.123456789012345678", homeMarketSnapshot(listing, "1h", candles)?.close)
    }

    @Test fun earlierCandlesKeepLatestEndpointAndExplicitEndBoundary() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals("/api/v1/market/candles/latest", request.url.encodedPath)
            assertEquals("200", request.url.parameters["limit"])
            assertEquals("99", request.url.parameters["endTime"])
            assertNull(request.url.parameters["startTime"])
            respond("""{"listingId":"A","timeframe":"1h","candles":[]}""", headers = jsonHeaders())
        })
        try { assertTrue(MarketRepository(ApiClient(testConfig(), MemoryStore(), client)).latest("A", "1h", endTime = 99).isEmpty()) } finally { client.close() }
    }

    @Test fun missingDefaultDoesNotFetchAnUnrelatedMarket() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine {
            calls++
            respond(catalog.replace("\"defaultListingId\":\"A\"", "\"defaultListingId\":\"missing\""), headers = jsonHeaders())
        })
        try {
            assertNull(MarketRepository(ApiClient(testConfig(), MemoryStore(), client)).homeSnapshot())
            assertEquals(1, calls)
        } finally { client.close() }
    }

    @Test fun failedReadCanBeExplicitlyRetriedAndEmptyCandlesStayEmpty() = runTest {
        var candles = 0
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("catalog")) respond(catalog, headers = jsonHeaders()) else {
                candles++
                if (candles == 1) respond("{}", HttpStatusCode.ServiceUnavailable, jsonHeaders())
                else respond("""{"listingId":"A","timeframe":"1h","candles":[]}""", headers = jsonHeaders())
            }
        })
        try {
            val repository = MarketRepository(ApiClient(testConfig(), MemoryStore(), client))
            assertFailsWith<ApiException> { repository.homeSnapshot() }
            assertEquals(1, candles)
            assertNull(repository.homeSnapshot())
            assertEquals(2, candles)
        } finally { client.close() }
    }

    @Test fun rangeRequestsUseSecondsAndRejectReversedIntervalsBeforeTransport() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine { request ->
            calls++
            assertEquals("/api/v1/market/candles", request.url.encodedPath)
            assertEquals("100", request.url.parameters["startTime"])
            assertEquals("200", request.url.parameters["endTime"])
            assertNull(request.url.parameters["limit"])
            respond("""{"listingId":"A","timeframe":"1h","candles":[]}""", headers = jsonHeaders())
        })
        try {
            val repository = MarketRepository(ApiClient(testConfig(), MemoryStore(), client))
            assertFailsWith<IllegalArgumentException> { repository.range("A", "1h", 200, 100) }
            assertEquals(0, calls)
            assertTrue(repository.range("A", "1h", 100, 200).isEmpty())
            assertEquals(1, calls)
        } finally { client.close() }
    }
}
