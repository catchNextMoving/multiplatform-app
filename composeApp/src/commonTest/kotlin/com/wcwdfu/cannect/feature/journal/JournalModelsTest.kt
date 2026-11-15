package com.wcwdfu.cannect.feature.journal

import kotlinx.serialization.json.Json
import kotlin.test.*

class JournalModelsTest {
    @Test
    fun financialNumbersRetainExactServerPrecision() {
        val episode = JournalParser.episode(Json.parseToJsonElement("""{"id":42,"netPnl":12345678901234567890.123456789,"commission":0.000000000000000001,"averageEntryPrice":null,"commissionByAsset":{"BNB":"0.000123456789123456789"}}"""))
        assertEquals("12345678901234567890.123456789", episode.netPnl)
        assertEquals("0.000000000000000001", episode.commission)
        assertEquals("—", episode.entryPrice)
        assertEquals("0.000123456789123456789", episode.commissionByAsset["BNB"])
    }

    @Test
    fun oldServerOmitsStorageCountsAndPerformanceWithoutInventingZeros() {
        val connection = JournalParser.connection(Json.parseToJsonElement("""{"status":"ACTIVE","limits":{"historyYears":3,"maxFills":50000,"maxLedgerEvents":100000}}"""))
        assertNull(connection.storedFills)
        assertEquals(50000L, connection.maxFills)
        val summary = JournalParser.summary(Json.parseToJsonElement("""{"realizedPnl":0,"commission":0,"fundingFee":0,"netChange":0}"""))
        assertNull(summary.total)
    }

    @Test
    fun zeroTradesHasNoWinRateAndFinancialCorrectionsArePreserved() {
        val summary = JournalParser.summary(Json.parseToJsonElement("""{"tradeStatistics":{"total":{"tradeCount":0,"winningTradeCount":0,"losingTradeCount":0,"winRate":null,"incompleteFinancialTradeCount":0},"longTrades":{"tradeCount":2,"winRate":50.00,"incompleteFinancialTradeCount":1}}}"""))
        assertEquals(0L, summary.total?.count)
        assertNull(summary.total?.winRate)
        assertEquals("50.00", summary.long?.winRate)
        assertEquals(1L, summary.long?.incomplete)
    }

    @Test
    fun pageQueriesDoNotAccidentallyMixCursorPaginationOrRequireDates() {
        val query = JournalFilters(symbol = " btcusdt ", side = "LONG", important = true, visibility = "HIDDEN").query(2)
        assertEquals("2", query["page"])
        assertEquals("BTCUSDT", query["symbol"])
        assertEquals("true", query["important"])
        assertEquals("HIDDEN", query["visibility"])
        assertFalse(query.containsKey("cursor"))
        assertFalse(query.containsKey("limit"))
        assertFalse(query.containsKey("from"))
        assertEquals("1", JournalFilters().query(0)["page"])
    }

    @Test
    fun paginationUsesServerFlagsInsteadOfAssumingFullPageMeansMore() {
        val page = JournalParser.page(Json.parseToJsonElement("""{"items":[{"id":5}],"page":3,"totalItems":31,"totalPages":3,"hasPrevious":true,"hasNext":false}"""))
        assertTrue(page.hasPrevious)
        assertFalse(page.hasNext)
        assertEquals(3, page.page)
        assertEquals(5L, page.items.single().id)
    }

    @Test
    fun exchangeQuotaWaitsAreNotPolledLikeRunningJobs() {
        val waiting = JournalParser.sync(Json.parseToJsonElement("""{"syncId":"job-id","status":"WAITING_QUOTA","retryAt":"2026-12-01T00:00:00Z"}"""))
        assertFalse(waiting.running)
        assertEquals("2026-12-01T00:00:00Z", waiting.retryAt)
        assertTrue(waiting.copy(status = "RUNNING").running)
        assertTrue(waiting.copy(status = "WAITING_RATE_LIMIT").running)
    }
}
