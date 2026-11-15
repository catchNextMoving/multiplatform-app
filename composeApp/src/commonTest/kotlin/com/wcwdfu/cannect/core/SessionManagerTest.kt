@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.wcwdfu.cannect.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

class SessionManagerTest {
    @Test
    fun authorizationUsesPkceChallengeAndNeverPutsVerifierInUrl() = sessionTest {
        val platform = FakePlatform()
        val client = mockClient { error("Login must begin in the browser") }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            session.beginLogin()
            val url = Url(platform.opened.single())
            assertEquals("/api/v1/auth/mobile/authorize", url.encodedPath)
            assertEquals("S256", url.parameters["code_challenge_method"])
            assertEquals("test-challenge", url.parameters["code_challenge"])
            assertEquals("test-state", url.parameters["state"])
            assertEquals(SessionManager.CALLBACK, url.parameters["redirect_uri"])
            assertFalse(url.toString().contains("private-verifier"))
            assertEquals("private-verifier", platform.store.getString("login.verifier"))
            assertNotNull(platform.store.getString("login.startedAt"))
        } finally { client.close() }
    }

    @Test
    fun browserFailureClearsPendingProof() = sessionTest {
        val platform = FakePlatform().apply { canOpen = false }
        val client = mockClient { error("No HTTP expected") }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            session.beginLogin()
            assertNull(platform.store.getString("login.verifier"))
            assertNull(platform.store.getString("login.state"))
            assertNotNull(session.message.value)
        } finally { client.close() }
    }

    @Test
    fun mismatchedStateDoesNotExchangeCodeOrAuthenticate() = sessionTest {
        var calls = 0
        val platform = FakePlatform()
        val client = mockClient { calls++; respond("{}") }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.beginLogin()
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=stolen-code&state=wrong-state"
            session.message.first { it != null }
            session.dismissMessage()
            assertNull(session.message.value)
            assertEquals("login", session.pendingAuthorization.value)
            assertEquals("private-verifier", platform.store.getString("login.verifier"))
            assertEquals("test-state", platform.store.getString("login.state"))
            assertEquals(0, calls)
            assertNull(session.user.value)
            assertFalse(session.busy.value)
        } finally { client.close() }
    }

    @Test
    fun expiredLoginClearsProofWithoutMakingExchangeRequest() = sessionTest {
        var calls = 0
        val platform = FakePlatform()
        val client = mockClient { calls++; respond("{}") }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.beginLogin()
            platform.store.putString("login.startedAt", (nowMillis() - 601_000).toString())
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=old-code&state=test-state"
            session.message.first { it != null }
            assertEquals(0, calls)
            assertNull(platform.store.getString("login.verifier"))
            assertNull(platform.store.getString("login.startedAt"))
            assertNull(session.user.value)
        } finally { client.close() }
    }

    @Test
    fun wrongSchemeHostPathAndMissingProofNeverReachExchange() = sessionTest {
        var calls = 0
        val platform = FakePlatform()
        val client = mockClient { calls++; respond("{}") }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.beginLogin()
            listOf("https://auth/callback", "com.wcwdfu.cannect://attacker/callback", "com.wcwdfu.cannect://auth/other", "not a valid callback").forEach { prefix ->
                platform.authCallbacks.value = "$prefix?code=code&state=test-state"
                runCurrent()
                assertNull(platform.authCallbacks.value)
            }
            platform.store.putString("login.verifier", null)
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=code&state=test-state"
            runCurrent()
            assertEquals(0, calls)
            assertNull(session.user.value)
        } finally { client.close() }
    }

    @Test
    fun oauthCancellationClearsProofAndDoesNotExchange() = sessionTest {
        val platform = FakePlatform()
        val client = mockClient { error("Canceled consent must not exchange") }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.beginLogin()
            platform.authCallbacks.value = SessionManager.CALLBACK + "?error=access_denied&state=test-state"
            session.message.first { it != null }
            assertNull(platform.store.getString("login.verifier"))
            assertNull(platform.store.getString("login.state"))
            assertNull(session.user.value)
        } finally { client.close() }
    }

    @Test
    fun successfulCallbackSendsBoundProofRefreshesCsrfAndLoadsProfile() = sessionTest {
        val platform = FakePlatform()
        val paths = mutableListOf<String>()
        var exchange: JsonObject? = null
        val client = mockClient { request ->
            paths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/api/v1/public/ping" -> respond("{}", headers = csrfHeaders())
                "/api/v1/auth/mobile/exchange" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("test-csrf", request.headers["X-XSRF-TOKEN"])
                    exchange = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    respond("{}", headers = headersOf(HttpHeaders.SetCookie, "WEASEL_SESSION=new-session; Path=/; Secure; HttpOnly"))
                }
                "/api/v1/auth/me" -> {
                    assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains("WEASEL_SESSION=new-session"))
                    respond(profileJson, headers = jsonHeaders())
                }
                else -> error("Unexpected endpoint: ${request.url.encodedPath}")
            }
        }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.beginLogin()
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=one-time-code&state=test-state"
            val user = withTimeout(10_000) { session.user.first { it != null } }
            runCurrent()
            assertEquals("12", user?.accountId)
            assertEquals("Trader", user?.nickname)
            assertEquals("one-time-code", exchange?.get("code")?.jsonPrimitive?.content)
            assertEquals("private-verifier", exchange?.get("codeVerifier")?.jsonPrimitive?.content)
            assertEquals("test-state", exchange?.get("state")?.jsonPrimitive?.content)
            assertEquals(SessionManager.CALLBACK, exchange?.get("redirectUri")?.jsonPrimitive?.content)
            assertEquals(listOf("/api/v1/public/ping", "/api/v1/auth/mobile/exchange", "/api/v1/public/ping", "/api/v1/auth/me"), paths)
            assertNull(platform.store.getString("login.verifier"))
            assertNull(platform.store.getString("login.state"))
            assertFalse(session.busy.value)
            assertNull(session.message.value)
        } finally { client.close() }
    }

    @Test
    fun exchangeFailureClearsProofAndNeverFetchesAuthenticatedProfile() = sessionTest {
        val platform = FakePlatform()
        var profiles = 0
        val client = mockClient { request ->
            when (request.url.encodedPath) {
                "/api/v1/public/ping" -> respond("{}", headers = csrfHeaders())
                "/api/v1/auth/mobile/exchange" -> respond("""{"code":"INVALID_CODE","message":"Expired code"}""", HttpStatusCode.BadRequest, jsonHeaders())
                else -> { profiles++; respond(profileJson, headers = jsonHeaders()) }
            }
        }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.beginLogin()
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=used-code&state=test-state"
            withTimeout(10_000) { session.message.first { it != null } }
            runCurrent()
            assertEquals(0, profiles)
            assertNull(platform.store.getString("login.verifier"))
            assertNull(session.user.value)
            assertFalse(session.busy.value)
        } finally { client.close() }
    }

    @Test
    fun logoutClearsUserProofAndSessionCookiesEvenWhenServerFails() = sessionTest {
        val platform = FakePlatform()
        val client = mockClient { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/me" -> respond(profileJson, headers = headersOf(HttpHeaders.SetCookie to listOf(
                    "WEASEL_SESSION=private-session; Path=/; Secure; HttpOnly", "XSRF-TOKEN=private-csrf; Path=/; Secure", "guest-search=guest-id; Path=/; Secure")))
                "/api/v1/auth/logout" -> respond("{}", HttpStatusCode.ServiceUnavailable)
                else -> error("Unexpected request")
            }
        }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            assertNotNull(session.user.value)
            session.beginLogin()
            assertFailsWith<ApiException> { session.logout() }
            assertNull(session.user.value)
            assertNull(platform.store.getString("login.verifier"))
            assertNull(platform.store.getString("login.state"))
            val cookies = StoredCookies(platform.store, Url(testConfig().baseUrl)).get(Url(testConfig().baseUrl))
            assertEquals(listOf("guest-search"), cookies.map { it.name })
            assertEquals("guest-id", cookies.single().value)
        } finally { client.close() }
    }

    @Test
    fun unauthorizedApiResponseClearsAnExistingProfile() = sessionTest {
        var calls = 0
        val platform = FakePlatform()
        val client = mockClient {
            calls++
            if (calls == 1) respond(profileJson, headers = jsonHeaders()) else respond("{}", HttpStatusCode.Unauthorized)
        }
        try {
            val api = ApiClient(testConfig(), platform.store, client)
            val session = SessionManager(api, platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            assertNotNull(session.user.value)
            assertFailsWith<ApiException> { api.get("/api/v1/trading-journal/connection") }
            withTimeout(10_000) { session.user.first { it == null } }
            assertNotNull(session.message.value)
        } finally { client.close() }
    }

    @Test
    fun canceledLogoutStillCompletesLocalCredentialCleanup() = sessionTest {
        val platform = FakePlatform()
        val logoutStarted = CompletableDeferred<Unit>()
        val client = mockClient { request ->
            when (request.url.encodedPath) {
                "/api/v1/auth/me" -> respond(profileJson, headers = headersOf(HttpHeaders.SetCookie to listOf(
                    "WEASEL_SESSION=private-session; Path=/; Secure", "XSRF-TOKEN=private-csrf; Path=/; Secure", "guest-search=guest-id; Path=/; Secure")))
                "/api/v1/auth/logout" -> { logoutStarted.complete(Unit); awaitCancellation() }
                else -> error("Unexpected request")
            }
        }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            session.beginLogin()
            val logout = launch { session.logout() }
            logoutStarted.await()
            logout.cancelAndJoin()
            assertNull(session.user.value)
            assertNull(platform.store.getString("login.verifier"))
            val cookies = StoredCookies(platform.store, Url(testConfig().baseUrl)).get(Url(testConfig().baseUrl))
            assertEquals(listOf("guest-search"), cookies.map { it.name })
        } finally { client.close() }
    }

    private companion object {
        const val profileJson = """{"userId":12,"nickname":"Trader","name":"Private Name","email":"person@example.test","role":"member","accountTier":"FREE","phoneNumber":null}"""
    }
}

private fun sessionTest(block: suspend TestScope.() -> Unit) = runTest {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    try { block() } finally { Dispatchers.resetMain() }
}

internal fun TestScope.mockClient(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): HttpClient = HttpClient(
    MockEngine(MockEngineConfig().apply {
        dispatcher = StandardTestDispatcher(testScheduler)
        addHandler(handler)
    }),
)

private class FakePlatform : PlatformServices {
    override val store = MemoryStore()
    override val authCallbacks = MutableStateFlow<String?>(null)
    val opened = mutableListOf<String>()
    var canOpen = true
    override suspend fun pickImage(): SelectedImage? = null
    override fun openUrl(url: String): Boolean { opened += url; return canOpen }
    override fun copyText(text: String) {}
    override fun shareText(text: String) {}
    override fun createLoginProof(): LoginProof = LoginProof("private-verifier", "test-challenge", "test-state")
    override fun consumeAuthCallback() { authCallbacks.value = null }
}
