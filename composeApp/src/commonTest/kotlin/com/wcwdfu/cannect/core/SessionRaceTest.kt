@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.wcwdfu.cannect.core

import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlin.test.*

class SessionRaceTest {
    @Test
    fun guestStartupUnauthorizedCannotBreakPublicMarketReads() = runTest {
        for (path in listOf("/api/v1/market/catalog", "/api/v1/market/candles", "/api/v1/market/candles/latest")) {
            val platform = RacePlatform()
            val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
            val profileStarted = CompletableDeferred<Unit>()
            val releaseProfile = CompletableDeferred<Unit>()
            val marketStarted = CompletableDeferred<Unit>()
            val releaseMarket = CompletableDeferred<Unit>()
            var reads = 0
            val client = mockClient { request ->
                if (request.url.encodedPath == "/api/v1/auth/me") {
                    profileStarted.complete(Unit)
                    releaseProfile.await()
                    respond("{}", HttpStatusCode.Unauthorized)
                } else {
                    assertEquals(path, request.url.encodedPath)
                    assertEquals("BTCUSDT", request.url.parameters["listingId"])
                    reads++
                    if (reads == 1) {
                        marketStarted.complete(Unit)
                        releaseMarket.await()
                        respond("{\"stale\":true}", headers = headersOf(HttpHeaders.SetCookie, "WEASEL_SESSION=stale; Path=/; Secure"))
                    } else {
                        assertFalse(request.headers[HttpHeaders.Cookie].orEmpty().contains("stale"))
                        respond("{\"fresh\":true}")
                    }
                }
            }
            val api = ApiClient(testConfig(), platform.store, client)
            try {
                val session = SessionManager(api, platform, testConfig(), scope)
                runCurrent()
                val startup = async { session.refresh() }
                profileStarted.await()
                val market = async { api.get(path, mapOf("listingId" to "BTCUSDT")) }
                marketStarted.await()
                releaseProfile.complete(Unit)
                assertNull(startup.await())
                runCurrent()
                assertEquals(1L, api.sessionGeneration)
                releaseMarket.complete(Unit)
                assertEquals("{\"fresh\":true}", market.await().toString())
                assertEquals(2, reads)
                assertTrue(StoredCookies(platform.store, Url(testConfig().baseUrl)).get(Url(testConfig().baseUrl)).isEmpty())
            } finally { scope.cancel(); api.close(); client.close() }
        }
    }

    @Test
    fun publicMarketReadRetriesAtMostOnceAcrossSessionChanges() = runTest {
        var reads = 0
        lateinit var api: ApiClient
        val client = mockClient {
            reads++
            api.clearSession()
            respond("{}")
        }
        api = ApiClient(testConfig(), MemoryStore(), client)
        try {
            val failure = assertFailsWith<ApiException> { api.get("/api/v1/market/catalog") }
            assertEquals("SESSION_CHANGED", failure.code)
            assertEquals(2, reads)
        } finally { api.close(); client.close() }
    }

    @Test
    fun transmittedMutationIsNeverRepeatedAfterSessionChanges() = runTest {
        var writes = 0
        lateinit var api: ApiClient
        val client = mockClient { request ->
            if (request.method == HttpMethod.Get) respond("{}", headers = csrfHeaders()) else {
                writes++
                api.clearSession()
                respond("{}")
            }
        }
        api = ApiClient(testConfig(), MemoryStore(), client)
        try {
            val failure = assertFailsWith<ApiException> { api.post("/api/v1/market/catalog") }
            assertEquals("SESSION_CHANGED", failure.code)
            assertEquals(1, writes)
        } finally { api.close(); client.close() }
    }

    @Test
    fun responseFromBeforeLogoutCannotRestoreItsSessionCookie() = runTest {
        val store = MemoryStore()
        val started = CompletableDeferred<Unit>()
        val complete = CompletableDeferred<Unit>()
        val client = mockClient {
            started.complete(Unit)
            complete.await()
            respond("{}", headers = headersOf(HttpHeaders.SetCookie, "WEASEL_SESSION=old-private-session; Path=/; Secure"))
        }
        try {
            val api = ApiClient(testConfig(), store, client)
            val pending = async { runCatching { api.get("/api/v1/auth/me") } }
            started.await()
            api.clearSession()
            complete.complete(Unit)
            assertEquals("SESSION_CHANGED", (pending.await().exceptionOrNull() as? ApiException)?.code)
            assertTrue(StoredCookies(store, Url(testConfig().baseUrl)).get(Url(testConfig().baseUrl)).isEmpty())
        } finally { client.close() }
    }

    @Test
    fun lateUnauthorizedResponseCannotExpireOrOverwriteANewerLogin() = runTest {
        val store = MemoryStore()
        val oldRequestStarted = CompletableDeferred<Unit>()
        val releaseOldRequest = CompletableDeferred<Unit>()
        val expired = mutableListOf<Long>()
        val client = mockClient { request ->
            when (request.url.encodedPath) {
                "/api/v1/old-request" -> {
                    oldRequestStarted.complete(Unit)
                    releaseOldRequest.await()
                    respond("{}", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.SetCookie, "WEASEL_SESSION=; Max-Age=0; Path=/; Secure"))
                }
                "/api/v1/public/ping" -> respond("{}", headers = csrfHeaders())
                "/api/v1/auth/mobile/exchange" -> respond("{}", headers = headersOf(HttpHeaders.SetCookie, "WEASEL_SESSION=new-private-session; Path=/; Secure"))
                else -> {
                    assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains("WEASEL_SESSION=new-private-session"))
                    respond("{}")
                }
            }
        }
        try {
            val api = ApiClient(testConfig(), store, client)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { api.sessionExpired.collect { expired += it } }
            val old = async { runCatching { api.get("/api/v1/old-request") } }
            oldRequestStarted.await()
            api.clearSession()
            api.post("/api/v1/auth/mobile/exchange")
            releaseOldRequest.complete(Unit)
            assertEquals("SESSION_CHANGED", (old.await().exceptionOrNull() as? ApiException)?.code)
            api.get("/api/v1/auth/me")
            assertTrue(expired.isEmpty())
        } finally { client.close() }
    }

    @Test
    fun pendingCsrfBootstrapCannotSubmitAMutationAfterLogout() = runTest {
        val started = CompletableDeferred<Unit>()
        val complete = CompletableDeferred<Unit>()
        var posts = 0
        val client = mockClient { request ->
            if (request.method == HttpMethod.Get) {
                started.complete(Unit)
                complete.await()
                respond("{}", headers = csrfHeaders())
            } else { posts++; respond("{}") }
        }
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            val pending = async { runCatching { api.post("/api/v1/community/posts") } }
            started.await()
            api.clearSession()
            complete.complete(Unit)
            assertEquals("SESSION_CHANGED", (pending.await().exceptionOrNull() as? ApiException)?.code)
            assertEquals(0, posts)
        } finally { client.close() }
    }

    @Test
    fun parallelMutationsShareOneCsrfBootstrap() = runTest {
        var bootstraps = 0
        var posts = 0
        val started = CompletableDeferred<Unit>()
        val complete = CompletableDeferred<Unit>()
        val client = mockClient { request ->
            if (request.method == HttpMethod.Get) {
                bootstraps++
                started.complete(Unit)
                complete.await()
                respond("{}", headers = csrfHeaders())
            } else { posts++; respond("{}") }
        }
        try {
            val api = ApiClient(testConfig(), MemoryStore(), client)
            val first = async { api.post("/api/v1/first") }
            started.await()
            val second = async { api.post("/api/v1/second") }
            runCurrent()
            complete.complete(Unit)
            first.await()
            second.await()
            assertEquals(1, bootstraps)
            assertEquals(2, posts)
        } finally { client.close() }
    }

    @Test
    fun startupRefreshAndOAuthCallbackCannotEraseTheNewSession() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = RacePlatform()
        val initialProfileStarted = CompletableDeferred<Unit>()
        val releaseInitialProfile = CompletableDeferred<Unit>()
        var profiles = 0
        var exchanges = 0
        val client = mockClient { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/me" -> {
                    profiles++
                    if (profiles == 1) {
                        initialProfileStarted.complete(Unit)
                        releaseInitialProfile.await()
                        respond("{}", HttpStatusCode.Unauthorized)
                    } else respond("""{"userId":99,"email":"new@example.test","nickname":"New user"}""", headers = jsonHeaders())
                }
                "/api/v1/public/ping" -> respond("{}", headers = csrfHeaders())
                "/api/v1/auth/mobile/exchange" -> {
                    exchanges++
                    respond("{}", headers = headersOf(HttpHeaders.SetCookie, "WEASEL_SESSION=new-session; Path=/; Secure"))
                }
                else -> error("Unexpected endpoint")
            }
        }
        try {
            val api = ApiClient(testConfig(), platform.store, client)
            val session = SessionManager(api, platform, testConfig(), backgroundScope)
            runCurrent()
            val startup = async { session.refresh() }
            initialProfileStarted.await()
            session.beginLogin()
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=new-code&state=race-state"
            runCurrent()
            assertEquals(0, exchanges, "The startup profile request must finish before exchanging the new login")
            releaseInitialProfile.complete(Unit)
            startup.await()
            withTimeout(10_000) { session.user.first { it?.accountId == "99" } }
            runCurrent()
            assertEquals("99", session.user.value?.accountId)
            assertEquals(1, exchanges)
            assertTrue(StoredCookies(platform.store, Url(testConfig().baseUrl)).get(Url(testConfig().baseUrl)).any { it.name == "WEASEL_SESSION" && it.value == "new-session" })
        } finally { client.close(); Dispatchers.resetMain() }
    }

    @Test
    fun stalledStartupRefreshCannotHoldOAuthCodePastIts60SecondLifetime() = runTest {
        val platform = RacePlatform()
        val initialStarted = CompletableDeferred<Unit>()
        var profiles = 0
        var exchangeAt = -1L
        val client = mockClient { request -> when (request.url.encodedPath) {
            "/api/v1/auth/me" -> {
                profiles++
                if (profiles == 1) {
                    initialStarted.complete(Unit)
                    delay(120_000)
                    respond("{}")
                } else respond("""{"userId":99,"email":"new@example.test"}""", headers = jsonHeaders())
            }
            "/api/v1/public/ping" -> respond("{}", headers = csrfHeaders())
            "/api/v1/auth/mobile/exchange" -> { exchangeAt = testScheduler.currentTime; respond("{}") }
            else -> error("Unexpected request")
        } }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            val startup = async { runCatching { session.refresh() } }
            initialStarted.await()
            session.beginLogin()
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=new-code&state=race-state"
            withTimeout(60_000) { session.user.first { it?.accountId == "99" } }
            assertTrue(startup.await().isFailure)
            assertTrue(exchangeAt in 0..10_000, "Exchange must proceed after the short startup deadline, not the 320-second chart deadline")
        } finally { client.close() }
    }
}

private class RacePlatform : PlatformServices {
    override val store = MemoryStore()
    override val authCallbacks = MutableStateFlow<String?>(null)
    override suspend fun pickImage(): SelectedImage? = null
    override fun openUrl(url: String): Boolean = true
    override fun copyText(text: String) {}
    override fun shareText(text: String) {}
    override fun createLoginProof(): LoginProof = LoginProof("race-verifier", "race-challenge", "race-state")
    override fun consumeAuthCallback() { authCallbacks.value = null }
}
