package com.wcwdfu.cannect.feature.search

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class SearchModelsTest {
    private fun payload(value: String) = Json.parseToJsonElement(value).jsonObject

    @Test
    fun currentResultsRetainTheHistoricalRange() {
        val results = parseSearchMatches(payload("""{"resultSet":{"results":[{"rank":1,"similarityScore":0.912,"candidateListing":{"listingId":"binance:BTCUSDT","symbol":"BTCUSDT","exchange":"BINANCE"},"chartTarget":{"listingId":"binance:BTCUSDT","timeframe":"1h","startTime":1700000000,"endTime":1700003600}}]}}"""))
        assertEquals(1, results.size)
        assertEquals(1700000000L, results.single().startTime)
        assertEquals(1700003600L, results.single().endTime)
        assertEquals(0.912, results.single().similarity)
    }

    @Test
    fun conflictingListingCannotOpenTheWrongMarket() {
        val results = parseSearchMatches(payload("""{"resultSet":{"results":[{"similarityScore":0.9,"candidateListing":{"listingId":"A","symbol":"A"},"chartTarget":{"listingId":"B","timeframe":"1h","startTime":1,"endTime":2},"market":{"listingId":"A","symbol":"A"}}]}}"""))
        assertTrue(results.isEmpty())
    }

    @Test
    fun invalidCurrentContractDoesNotFallBackToLegacyFields() {
        val results = parseSearchMatches(payload("""{"results":[{"candidateListing":{},"score":0.9,"market":{"listingId":"A","symbol":"A","timeframe":"1h"},"window":{"startTime":1,"endTime":2}}]}"""))
        assertTrue(results.isEmpty())
    }

    @Test
    fun storedLegacySearchResultsStillOpenTheirRange() {
        val results = parseSearchMatches(payload("""{"searchResults":{"results":[{"score":0.8,"market":{"listingId":"A","symbol":"BTCUSDT","timeframe":"1h"},"window":{"startTime":100,"endTime":200}}]}}"""))
        assertEquals("BTCUSDT", results.single().symbol)
        assertEquals(100L, results.single().startTime)
    }

    @Test
    fun reversedRangesAndNonNumericScoresAreRejected() {
        val results = parseSearchMatches(payload("""{"results":[{"similarityScore":"NaN","candidateListing":{"listingId":"A","symbol":"A"},"chartTarget":{"listingId":"A","timeframe":"1h","startTime":2,"endTime":1}}]}"""))
        assertTrue(results.isEmpty())
    }

    @Test
    fun pixelLimitUsesLongArithmeticAndSizeBoundaryIsInclusive() {
        assertNull(imageValidationError("image/png", 8_388_608, 4000, 4000))
        assertNotNull(imageValidationError("image/png", 8_388_609, 4000, 4000))
        assertNotNull(imageValidationError("image/png", 100, 100_000, 100_000))
        assertNotNull(imageValidationError("image/webp", 100, 100, 100))
        assertNotNull(imageValidationError("image/png", 100, 0, 100))
        assertNotNull(imageValidationError("image/jpeg", 1025, 10, 10, maxBytes = 1024))
    }

    @Test
    fun onlyPendingAssistantMessagesArePolled() {
        val pending = parseSearchMessage(payload("""{"id":2,"role":"ASSISTANT","contentJson":{"requestId":7,"status":"RUNNING"}}"""))!!
        assertTrue(pending.inProgress)
        assertEquals(7L, pending.requestId)
        assertFalse(pending.copy(role = "USER").inProgress)
        assertFalse(pending.copy(payload = payload("""{"status":"NEEDS_INPUT"}""")).inProgress)
    }

    @Test
    fun imageReplacementDoesNotSuggestAnAutomaticRetry() {
        val message = needsInputMessage(payload("""{"status":"NEEDS_INPUT","errorCode":"IMAGE_REPLACEMENT_REQUIRED","missingFields":["image"]}"""))
        assertTrue(message.contains("다시 선택"))
        assertFalse(message.contains("자동"))
    }

    @Test
    fun ordinarySearchCannotOverrideTheServerEngine() {
        val preferences = searchOptions(sameSymbol = true, sameTimeframe = false)
        val options = preferences["searchPreferences"]!!.jsonObject
        assertEquals("SAME_SYMBOL_ONLY", options.text("symbolMode"))
        assertEquals("ANY_TIMEFRAME", options.text("timeframeMode"))
        assertFalse(options.containsKey("searchEngineVersion"))
    }

    @Test
    fun malformedGuestSuccessDoesNotMasqueradeAsNoMatches() {
        assertFalse(isValidGuestResponse(payload("""{"status":"SUCCEEDED","resultSet":{"results":[]}}""")))
        assertFalse(isValidGuestResponse(payload("""{"status":"UNKNOWN"}""")))
        assertTrue(isValidGuestResponse(payload("""{"status":"NOT_FOUND","resultSet":{"results":[]}}""")))
    }

    @Test
    fun completedGuestResultRetainsItsExactMarketTargetAcrossTabs() {
        val source = payload("""{"status":"SUCCEEDED","resultSet":{"results":[{"rank":1,"similarityScore":0.912,"candidateListing":{"listingId":"binance:BTCUSDT","symbol":"BTCUSDT"},"chartTarget":{"listingId":"binance:BTCUSDT","timeframe":"1h","startTime":1700000000,"endTime":1700003600}}]}}""")
        val restored = assertNotNull(restoreGuestResult(serializeGuestResult(source)))
        assertEquals(parseSearchMatches(source), parseSearchMatches(restored))
    }

    @Test
    fun guestPatternSourcesSurviveTabChangesWithoutBorrowingTheResultExchange() {
        val labels = mapOf(
            "database" to ("DB 원본" to "Original DB data"),
            "database_with_image_tail" to ("DB 원본 + 이미지로 끝 구간 보강" to "DB data with the last segment from the image"),
            "image_fallback" to ("이미지에서 추출" to "Extracted from the image"),
        )
        for ((method, label) in labels) {
            val response = payload("""{
                "status":"SUCCEEDED",
                "inputPattern":{"symbol":"MAGMAUSDT","exchange":null,"timeframe":"1d","extractionMethod":"$method",
                    "sourceChart":{"sourceType":"image","exchange":null},"points":[1,2,3]},
                "resultSet":{"results":[{"similarityScore":0.91,
                    "candidateListing":{"listingId":"A","symbol":"BTCUSDT","exchange":"BINANCE"},
                    "chartTarget":{"listingId":"A","timeframe":"1h","startTime":100,"endTime":200}}]}
            }""")
            val pattern = assertNotNull(parseInputPattern(response))
            assertEquals("MAGMAUSDT · 1d", pattern.chartLabel)
            assertNull(pattern.exchange)
            assertEquals(label.first, pattern.source?.label(false))
            assertEquals(label.second, pattern.source?.label(true))
            val saved = serializeGuestResult(response)
            assertFalse(saved.contains("points"))
            assertFalse(saved.contains("sourceChart"))
            val restored = assertNotNull(restoreGuestResult(saved))
            assertEquals(pattern, parseInputPattern(restored))
            assertEquals("BINANCE", parseSearchMatches(restored).single().exchange)
        }
    }

    @Test
    fun sourceChartFillsOnlyMissingInputFieldsAndUnknownMethodsStayUnlabelled() {
        val response = payload("""{"status":"NOT_FOUND","inputPattern":{"symbol":"MAGMAUSDT","exchange":" ",
            "extractionMethod":"future_method","sourceChart":{"symbol":"OTHER","exchange":"BINANCE","interval":"1d","sourceType":"image"}}}""")
        val pattern = assertNotNull(parseInputPattern(response))
        assertEquals("MAGMAUSDT · BINANCE · 1d", pattern.chartLabel)
        assertNull(pattern.source)
        val saved = serializeGuestResult(response)
        assertFalse(saved.contains("future_method"))
        assertEquals(pattern, parseInputPattern(assertNotNull(restoreGuestResult(saved))))
        assertNull(parseInputPattern(payload("""{"inputPattern":{"exchange":"BINANCE","dataProvider":"binance"}}"""))?.source)
        assertNull(parseInputPattern(payload("""{"status":"NOT_FOUND"}""")))
    }

    @Test
    fun savedResultExcludesLargePatternsImagesAndUnrecognizedFields() {
        val source = buildJsonObject {
            put("status", "NEEDS_INPUT")
            put("image", "private-image".repeat(100_000))
            putJsonObject("inputPattern") {
                put("symbol", "BTCUSDT")
                put("points", "private-pattern".repeat(100_000))
            }
        }
        val saved = serializeGuestResult(source)
        assertTrue(saved.length < 1024)
        assertFalse(saved.contains("private-image"))
        assertFalse(saved.contains("private-pattern"))
        assertNotNull(restoreGuestResult(saved))
    }

    @Test
    fun pendingWorkAndInvalidSavedStateAreNeverRestored() {
        assertEquals("", serializeGuestResult(payload("""{"status":"RUNNING"}""")))
        assertNull(restoreGuestResult("not-json"))
        assertNull(restoreGuestResult("x".repeat(32_769)))
        assertNull(restoreGuestResult("""{"status":"RUNNING"}"""))
    }
}
