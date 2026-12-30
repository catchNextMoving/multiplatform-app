@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.wcwdfu.cannect.core

import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import kotlin.test.*

class AppServicesLifecycleTest {
    @Test
    fun preferencesPublishOnlyPersistedValuesAndNormalizeUnsupportedLanguage() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = FailingPreferenceStore()
        store.putString("language", "unsupported")
        val client = mockClient { respond("{}") }
        val services = AppServices(testConfig(), LifecyclePlatform(store), client)
        try {
            assertEquals("ko", services.language.value)
            services.setLanguage("en")
            services.setDarkTheme(false)
            assertEquals("en", services.language.value)
            assertEquals("en", store.getString("language"))
            assertFalse(services.darkTheme.value)
            assertEquals("light", store.getString("theme"))
            store.failWrites = true
            assertFailsWith<IllegalStateException> { services.setLanguage("ko") }
            assertFailsWith<IllegalStateException> { services.setDarkTheme(true) }
            assertEquals("en", services.language.value)
            assertFalse(services.darkTheme.value)
        } finally {
            services.close()
            client.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun disposedOwnerStopsCallbackCollectorsAndRejectsFurtherRequests() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var calls = 0
        val platform = LifecyclePlatform()
        val client = mockClient { calls++; respond("{}") }
        val services = AppServices(testConfig(), platform, client)
        try {
            runCurrent()
            services.session.beginLogin()
            services.close()
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=code&state=lifecycle-state"
            runCurrent()
            assertFalse(services.scope.isActive)
            assertEquals(0, calls)
            assertEquals("CLIENT_CLOSED", assertFailsWith<ApiException> { services.api.get("/api/v1/auth/me") }.code)
            services.close()
        } finally { services.close(); client.close(); Dispatchers.resetMain() }
    }

    @Test
    fun oldClientCannotWriteCookiesAfterItsActivityOwnerWasDisposed() = runTest {
        val store = MemoryStore()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val client = mockClient {
            started.complete(Unit)
            release.await()
            respond("{}", headers = headersOf(HttpHeaders.SetCookie, "WEASEL_SESSION=stale-owner; Path=/; Secure"))
        }
        val api = ApiClient(testConfig(), store, client)
        try {
            val pending = async { runCatching { api.get("/api/v1/auth/me") } }
            started.await()
            api.close()
            release.complete(Unit)
            assertTrue(pending.await().isFailure)
            assertTrue(StoredCookies(store, Url(testConfig().baseUrl)).get(Url(testConfig().baseUrl)).isEmpty())
        } finally { api.close(); client.close() }
    }

    @Test
    fun closingAnActivityPreservesExistingCredentialsForItsNextOwner() = runTest {
        val store = MemoryStore()
        StoredCookies(store, Url(testConfig().baseUrl)).addCookie(Url(testConfig().baseUrl), Cookie("WEASEL_SESSION", "valid-session", path = "/", secure = true))
        val client = mockClient { respond("{}") }
        try {
            ApiClient(testConfig(), store, client).close()
            assertEquals("valid-session", StoredCookies(store, Url(testConfig().baseUrl)).get(Url(testConfig().baseUrl)).single().value)
        } finally { client.close() }
    }
}

private class LifecyclePlatform(override val store: KeyValueStore = MemoryStore()) : PlatformServices {
    override val authCallbacks = MutableStateFlow<String?>(null)
    override suspend fun pickImage(): SelectedImage? = null
    override fun openUrl(url: String): Boolean = true
    override fun copyText(text: String) {}
    override fun shareText(text: String) {}
    override fun createLoginProof(): LoginProof = LoginProof("lifecycle-verifier", "lifecycle-challenge", "lifecycle-state")
    override fun consumeAuthCallback() { authCallbacks.value = null }
}

private class FailingPreferenceStore : KeyValueStore {
    private val values = MemoryStore()
    var failWrites = false
    override fun getString(key: String): String? = values.getString(key)
    override fun putString(key: String, value: String?) {
        check(!failWrites) { "Storage unavailable" }
        values.putString(key, value)
    }
}
