package com.wcwdfu.cannect.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class ApiClientTest {
    @Test
    fun publicGetDoesNotBootstrapCsrfAndEncodesQueryValues() = runTest {
        val requests = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            requests += request.url.encodedPath
            assertEquals("BTC/USDT + spot", request.url.parameters["symbol"])
            assertEquals("mobile", request.headers["X-Cannect-Client"])
            assertEquals("application/json", request.headers[HttpHeaders.Accept])
            assertNull(request.headers["X-XSRF-TOKEN"])
            respond("""{"symbols":[]}""", headers = jsonHeaders())
        })
        try {
            val response = ApiClient(testConfig(), MemoryStore(), client).get("/api/v1/market/catalog", mapOf("symbol" to "BTC/USDT + spot"))
            assertTrue(response.jsonObject["symbols"] is JsonArray)
            assertEquals(listOf("/api/v1/market/catalog"), requests)
        } finally { client.close() }
    }

    @Test
    fun mutationBootstrapsOnceAndUsesDecodedCsrfHeaderAndSessionCookie() = runTest {
        var bootstrap = 0
        var writes = 0
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Get) {
                bootstrap++
                respond("{}", headers = headersOf(HttpHeaders.SetCookie to listOf("XSRF-TOKEN=csrf%2Bvalue; Path=/; Secure", "WEASEL_SESSION=session-value; Path=/; Secure; HttpOnly")))
            } else {
                writes++
                assertEquals("csrf+value", request.headers["X-XSRF-TOKEN"])
                assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains("WEASEL_SESSION=session-value"))
                assertEquals(ContentType.Application.Json, request.body.contentType?.withoutParameters())
                respond("{}", headers = jsonHeaders())
            }
        })
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            api.post("/api/v1/community/posts", buildJsonObject { put("title", "First") })
            api.patch("/api/v1/auth/me", buildJsonObject { put("nickname", "Second") })
            assertEquals(1, bootstrap)
            assertEquals(2, writes)
        } finally { client.close() }
    }

    @Test
    fun failedPostIsNeverAutomaticallyRepeated() = runTest {
        var posts = 0
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Get) respond("{}", headers = csrfHeaders()) else {
                posts++
                respond("""{"code":"TEMPORARY_FAILURE","message":"Try later"}""", HttpStatusCode.ServiceUnavailable, jsonHeaders())
            }
        })
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            val error = assertFailsWith<ApiException> { api.post("/api/v1/trading-journal/sync") }
            assertEquals(503, error.status)
            assertEquals(1, posts)
        } finally { client.close() }
    }

    @Test
    fun forbiddenMutationIsNotReplayedAfterRefreshingCsrf() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine { request ->
            calls++
            if (request.method == HttpMethod.Get) respond("{}", headers = csrfHeaders()) else respond("{}", HttpStatusCode.Forbidden)
        })
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            assertEquals(403, assertFailsWith<ApiException> { api.delete("/api/v1/community/posts/7") }.status)
            assertEquals(2, calls)
        } finally { client.close() }
    }

    @Test
    fun unauthorizedResponseEmitsSessionExpirationAndPreservesCode() = runTest {
        val client = HttpClient(MockEngine { respond("""{"code":"AUTH_REQUIRED","message":"Sign in"}""", HttpStatusCode.Unauthorized, jsonHeaders()) })
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            val expiration = async(start = CoroutineStart.UNDISPATCHED) { api.sessionExpired.first() }
            val error = assertFailsWith<ApiException> { api.get("/api/v1/auth/me") }
            assertEquals(401, error.status)
            assertEquals("AUTH_REQUIRED", error.code)
            expiration.await()
        } finally { client.close() }
    }

    @Test
    fun rateLimitKeepsStructuredDetailsAndBoundsRetryAfter() = runTest {
        val client = HttpClient(MockEngine {
            respond("""{"code":"RATE_LIMIT","message":"Wait","details":{"remaining":0}}""", HttpStatusCode.TooManyRequests,
                headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.RetryAfter to listOf("99999999")))
        })
        try {
            val error = assertFailsWith<ApiException> { ApiClient(testConfig(), MemoryStore(), client).get("/api/v1/public/chart-search/7") }
            assertEquals(429, error.status)
            assertEquals(86400L, error.details?.jsonObject?.get("retryAfterSeconds")?.jsonPrimitive?.long)
            assertEquals(0, error.details?.jsonObject?.get("remaining")?.jsonPrimitive?.int)
        } finally { client.close() }
    }

    @Test
    fun malformedSuccessIsRejectedButEmptyNoContentIsAccepted() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine {
            calls++
            if (calls == 1) respond("<html>unexpected proxy page</html>") else respond("", HttpStatusCode.NoContent)
        })
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            assertEquals("INVALID_RESPONSE", assertFailsWith<ApiException> { api.get("/api/v1/market/catalog") }.code)
            assertEquals(JsonNull, api.get("/api/v1/public/ping"))
        } finally { client.close() }
    }

    @Test
    fun missingCsrfCookiePreventsSendingMutation() = runTest {
        val methods = mutableListOf<HttpMethod>()
        val client = HttpClient(MockEngine { request -> methods += request.method; respond("{}") })
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            assertEquals("CSRF_UNAVAILABLE", assertFailsWith<ApiException> { api.post("/api/v1/community/posts") }.code)
            assertEquals(listOf(HttpMethod.Get), methods)
        } finally { client.close() }
    }

    @Test
    fun externalAndTraversalPathsAreRejectedBeforeAnyNetworkRequest() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine { calls++; respond("{}") })
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            listOf("https://attacker.example/steal", "//attacker.example/api/steal", "/api/../secret", "/api/v1/test#fragment").forEach { path ->
                assertFailsWith<ApiException> { api.get(path) }
            }
            assertEquals(0, calls)
        } finally { client.close() }
    }

    @Test
    fun redirectIsNotFollowedToAnotherOrigin() = runTest {
        val hosts = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            hosts += request.url.host
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://attacker.example/collect"))
        })
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            assertEquals(302, assertFailsWith<ApiException> { api.get("/api/v1/auth/me") }.status)
            assertEquals(listOf("api.cannect.test"), hosts)
        } finally { client.close() }
    }

    @Test
    fun cancellationIsNotReportedAsNetworkFailure() = runTest {
        val client = HttpClient(MockEngine { throw CancellationException("User left the screen") })
        try { assertFailsWith<CancellationException> { ApiClient(testConfig(), MemoryStore(), client).get("/api/v1/market/catalog") } } finally { client.close() }
    }

    @Test
    fun emulatorHttpOriginBootstrapsNonSecureCsrfThenSendsMultipart() = runTest {
        val methods = mutableListOf<HttpMethod>()
        val client = mockClient { request ->
            methods += request.method
            assertEquals("10.0.2.2", request.url.host)
            assertEquals(18080, request.url.port)
            if (request.method == HttpMethod.Get) {
                respond("{}", headers = headersOf(HttpHeaders.SetCookie, "XSRF-TOKEN=fixture-csrf; Path=/; SameSite=Lax"))
            } else {
                assertEquals("fixture-csrf", request.headers["X-XSRF-TOKEN"])
                assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains("XSRF-TOKEN=fixture-csrf"))
                assertTrue(request.body is MultiPartFormDataContent)
                respond("""{"status":"completed"}""", headers = jsonHeaders())
            }
        }
        try {
            val api = ApiClient(ApiConfig("http://10.0.2.2:18080", isDebug = true), MemoryStore(), client)
            val result = api.multipart("/api/v1/public/chart-search", mapOf("options" to "{}"),
                listOf(UploadPart("image", "chart.png", "image/png", byteArrayOf(1, 2, 3))), jsonFields = setOf("options"))
            assertEquals("completed", result.jsonObject["status"]?.jsonPrimitive?.content)
            assertEquals(listOf(HttpMethod.Get, HttpMethod.Post), methods)
        } finally { client.close() }
    }

    @Test
    fun authDeadlinesDoNotInheritLongChartSearchTimeout() = runTest {
        val timeouts = mutableMapOf<String, Long?>()
        val client = mockClient { request ->
            timeouts["${request.method.value} ${request.url.encodedPath}"] = request.getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis
            respond("{}", headers = csrfHeaders())
        }
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            api.get("/api/v1/auth/me")
            api.refreshCsrf()
            api.post("/api/v1/auth/mobile/exchange")
            api.delete("/api/v1/auth/me", buildJsonObject { put("confirmation", "DELETE_MY_ACCOUNT") })
            api.multipart("/api/v1/public/chart-search", files = listOf(UploadPart("image", "chart.png", "image/png", byteArrayOf(1))))
            assertEquals(10_000L, timeouts["GET /api/v1/auth/me"])
            assertEquals(10_000L, timeouts["GET /api/v1/public/ping"])
            assertEquals(20_000L, timeouts["POST /api/v1/auth/mobile/exchange"])
            assertEquals(30_000L, timeouts["DELETE /api/v1/auth/me"])
            assertEquals(320_000L, timeouts["POST /api/v1/public/chart-search"])
        } finally { client.close() }
    }
}

internal fun testConfig(): ApiConfig = ApiConfig("https://api.cannect.test")
internal fun jsonHeaders(): Headers = headersOf(HttpHeaders.ContentType, "application/json")
internal fun csrfHeaders(): Headers = headersOf(HttpHeaders.SetCookie, "XSRF-TOKEN=test-csrf; Path=/; Secure")
