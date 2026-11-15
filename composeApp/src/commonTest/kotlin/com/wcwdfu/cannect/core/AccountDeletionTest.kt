@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.wcwdfu.cannect.core

import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

class AccountDeletionTest {
    @Test
    fun deletionRequiresExplicitConfirmationAndUsesSeparateOAuthPurpose() = runTest {
        val platform = DeletionPlatform()
        val client = mockClient { respond(profile, headers = profileCookies()) }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            assertFalse(session.beginAccountDeletion("DELETE"))
            assertTrue(platform.opened.isEmpty())
            assertTrue(session.beginAccountDeletion("DELETE_MY_ACCOUNT"))
            val url = Url(platform.opened.single())
            assertEquals("account_deletion", url.parameters["purpose"])
            assertEquals("S256", url.parameters["code_challenge_method"])
            assertFalse(url.toString().contains("private-verifier"))
            assertEquals("11", platform.store.getString("login.accountId"))
            assertEquals("account_deletion", session.pendingAuthorization.value)
        } finally { client.close() }
    }

    @Test
    fun acceptedDeletionRetainsReceiptClearsCredentialsAndOnlyLaterReportsCompletion() = runTest {
        val platform = DeletionPlatform()
        var deletes = 0
        var exchanges = 0
        val client = mockClient { request ->
            when {
                request.method == HttpMethod.Delete -> {
                    deletes++
                    assertEquals("/api/v1/auth/me", request.url.encodedPath)
                    assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains("WEASEL_SESSION=private-session"))
                    assertEquals("test-csrf", request.headers["X-XSRF-TOKEN"])
                    val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    assertEquals("DELETE_MY_ACCOUNT", body["confirmation"]?.jsonPrimitive?.content)
                    assertEquals("deletion-code", body["code"]?.jsonPrimitive?.content)
                    assertEquals(platform.store.getString("login.verifier"), body["codeVerifier"]?.jsonPrimitive?.content)
                    assertEquals(platform.store.getString("login.state"), body["state"]?.jsonPrimitive?.content)
                    assertEquals(SessionManager.CALLBACK, body["redirectUri"]?.jsonPrimitive?.content)
                    respond("""{"status":"PENDING","receipt":"$receipt"}""", HttpStatusCode.Accepted, jsonHeaders())
                }
                request.url.encodedPath.endsWith("/account-deletion/status") -> {
                    assertEquals(receipt, request.headers["X-Account-Deletion-Receipt"])
                    assertTrue(request.url.parameters.isEmpty())
                    assertFalse(request.headers[HttpHeaders.Cookie].orEmpty().contains("WEASEL_SESSION"))
                    respond("""{"status":"COMPLETED"}""", headers = jsonHeaders())
                }
                request.url.encodedPath.endsWith("/exchange") -> { exchanges++; respond("{}") }
                request.url.encodedPath.endsWith("/ping") -> respond("{}", headers = csrfHeaders())
                else -> respond(profile, headers = profileCookies())
            }
        }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            session.beginAccountDeletion("DELETE_MY_ACCOUNT")
            platform.deliverCallback()
            withTimeout(10_000) { session.accountDeletion.first { it != null } }
            runCurrent()
            assertEquals(AccountDeletionPhase.PENDING, session.accountDeletion.value?.phase)
            assertNull(session.user.value)
            assertEquals(receipt, platform.store.getString(SessionManager.DELETION_RECEIPT_KEY))
            assertNull(platform.store.getString("login.verifier"))
            assertNull(platform.store.getString("login.accountId"))
            assertNull(platform.store.getString("login.purpose"))
            assertEquals(listOf("guest-search"), StoredCookies(platform.store, Url(testConfig().baseUrl)).get(Url(testConfig().baseUrl)).map { it.name })
            assertEquals(1, deletes)
            assertEquals(0, exchanges)
            session.refreshAccountDeletionStatus()
            assertEquals(AccountDeletionPhase.COMPLETED, session.accountDeletion.value?.phase)
        } finally { client.close() }
    }

    @Test
    fun policyAndAdminRejectionsPreserveAccountAndReturnActionableCodes() = runTest {
        listOf(HttpStatusCode.Conflict to "ACCOUNT_DELETION_PAID_CREDIT_REMAINING", HttpStatusCode.Forbidden to "ACCOUNT_DELETION_ADMIN_FORBIDDEN").forEach { (status, code) ->
            val platform = DeletionPlatform()
            val client = mockClient { request -> when {
                request.method == HttpMethod.Delete -> respond("""{"code":"$code"}""", status, jsonHeaders())
                request.url.encodedPath.endsWith("/ping") -> respond("{}", headers = csrfHeaders())
                else -> respond(profile, headers = profileCookies())
            } }
            try {
                val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
                runCurrent()
                session.refresh()
                session.beginAccountDeletion("DELETE_MY_ACCOUNT")
                platform.deliverCallback()
                withTimeout(10_000) { session.deletionError.first { it != null } }
                runCurrent()
                assertEquals(status.value, session.deletionError.value?.status)
                assertEquals(code, session.deletionError.value?.code)
                session.dismissDeletionError()
                assertNull(session.deletionError.value)
                assertEquals("11", session.user.value?.accountId)
                assertNull(session.accountDeletion.value)
                assertNull(platform.store.getString(SessionManager.DELETION_RECEIPT_KEY))
                assertNull(platform.store.getString("login.verifier"))
            } finally { client.close() }
        }
    }

    @Test
    fun receiptRestoresAcrossRestartWithoutRestoringPrivateSession() = runTest {
        val platform = DeletionPlatform()
        platform.store.putString(SessionManager.DELETION_RECEIPT_KEY, receipt)
        StoredCookies(platform.store, Url(testConfig().baseUrl)).addCookie(Url(testConfig().baseUrl), Cookie("WEASEL_SESSION", "old-secret", path = "/"))
        var profileRequests = 0
        val client = mockClient { request ->
            if (request.url.encodedPath != "/api/v1/auth/account-deletion/status") profileRequests++
            assertEquals(receipt, request.headers["X-Account-Deletion-Receipt"])
            assertFalse(request.url.toString().contains(receipt))
            assertFalse(request.headers[HttpHeaders.Cookie].orEmpty().contains("old-secret"))
            respond("""{"status":"COMPLETED"}""", headers = jsonHeaders())
        }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            withTimeout(10_000) { session.accountDeletion.first { it?.phase == AccountDeletionPhase.COMPLETED } }
            assertNull(session.refresh())
            session.beginLogin()
            assertTrue(platform.opened.isEmpty())
            session.dismissMessage()
            assertNull(session.message.value)
            assertEquals(AccountDeletionPhase.COMPLETED, session.accountDeletion.value?.phase)
            assertEquals(receipt, platform.store.getString(SessionManager.DELETION_RECEIPT_KEY))
            session.forgetAccountDeletionReceipt()
            assertNull(platform.store.getString(SessionManager.DELETION_RECEIPT_KEY))
            session.beginLogin()
            assertEquals(1, platform.opened.size)
            assertEquals(0, profileRequests)
        } finally { client.close() }
    }

    @Test
    fun missingReceiptOnServerNeverMeansDeletionCompleted() = runTest {
        val platform = DeletionPlatform()
        platform.store.putString(SessionManager.DELETION_RECEIPT_KEY, receipt)
        val client = mockClient { respond("""{"code":"ACCOUNT_DELETION_RECEIPT_NOT_FOUND"}""", HttpStatusCode.NotFound, jsonHeaders()) }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            withTimeout(10_000) { session.accountDeletion.first { it?.errorCode != null } }
            assertEquals(AccountDeletionPhase.PENDING, session.accountDeletion.value?.phase)
            assertEquals("ACCOUNT_DELETION_RECEIPT_NOT_FOUND", session.accountDeletion.value?.errorCode)
            assertEquals(receipt, platform.store.getString(SessionManager.DELETION_RECEIPT_KEY))
        } finally { client.close() }
    }

    @Test
    fun lateStatusResponseCannotRestoreAReceiptTheUserRemoved() = runTest {
        val platform = DeletionPlatform()
        platform.store.putString(SessionManager.DELETION_RECEIPT_KEY, receipt)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val client = mockClient { started.complete(Unit); release.await(); respond("""{"status":"COMPLETED"}""", headers = jsonHeaders()) }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            started.await()
            session.forgetAccountDeletionReceipt()
            release.complete(Unit)
            withTimeout(10_000) { session.checkingDeletion.first { !it } }
            assertNull(session.accountDeletion.value)
            assertNull(platform.store.getString(SessionManager.DELETION_RECEIPT_KEY))
        } finally { client.close() }
    }

    @Test
    fun changingCurrentAccountWhileBrowserIsOpenPreventsDeletion() = runTest {
        val platform = DeletionPlatform()
        var profiles = 0
        var deletes = 0
        val client = mockClient { request ->
            if (request.method == HttpMethod.Delete) { deletes++; respond("{}") } else {
                profiles++
                respond(if (profiles == 1) profile else profile.replace("11", "22"), headers = profileCookies())
            }
        }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            session.beginAccountDeletion("DELETE_MY_ACCOUNT")
            session.refresh()
            platform.deliverCallback()
            withTimeout(10_000) { session.deletionError.first { it != null } }
            assertEquals("ACCOUNT_SESSION_CHANGED", session.deletionError.value?.code)
            assertEquals("22", session.user.value?.accountId)
            assertEquals(0, deletes)
        } finally { client.close() }
    }

    @Test
    fun newerLoginProofInvalidatesTheEarlierDeletionCallback() = runTest {
        val platform = DeletionPlatform()
        var mutations = 0
        val client = mockClient { request -> if (request.method != HttpMethod.Get) mutations++; respond(profile, headers = profileCookies()) }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            session.beginAccountDeletion("DELETE_MY_ACCOUNT")
            val deletionState = platform.store.getString("login.state")
            session.beginLogin()
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=old-deletion-code&state=$deletionState"
            withTimeout(10_000) { session.message.first { it != null } }
            assertEquals(0, mutations)
            assertEquals("11", session.user.value?.accountId)
            assertEquals("login", session.pendingAuthorization.value)
        } finally { client.close() }
    }

    @Test
    fun logoutCancelsPendingDeletionAuthorization() = runTest {
        val platform = DeletionPlatform()
        var deletes = 0
        val client = mockClient { request -> when {
            request.method == HttpMethod.Delete -> { deletes++; respond("{}") }
            request.url.encodedPath.endsWith("/logout") -> respond("", HttpStatusCode.NoContent)
            request.url.encodedPath.endsWith("/ping") -> respond("{}", headers = csrfHeaders())
            else -> respond(profile, headers = profileCookies())
        } }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            session.beginAccountDeletion("DELETE_MY_ACCOUNT")
            val state = platform.store.getString("login.state")
            session.logout()
            platform.authCallbacks.value = SessionManager.CALLBACK + "?code=deletion-code&state=$state"
            runCurrent()
            assertEquals(0, deletes)
            assertNull(session.user.value)
            assertNull(session.pendingAuthorization.value)
        } finally { client.close() }
    }

    @Test
    fun malformedAcceptedResponseIsNotMisreportedAsCompleted() = runTest {
        val platform = DeletionPlatform()
        val client = mockClient { request -> when {
            request.method == HttpMethod.Delete -> respond("{}", HttpStatusCode.Accepted, jsonHeaders())
            request.url.encodedPath.endsWith("/ping") -> respond("{}", headers = csrfHeaders())
            else -> respond(profile, headers = profileCookies())
        } }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            session.beginAccountDeletion("DELETE_MY_ACCOUNT")
            platform.deliverCallback()
            withTimeout(10_000) { session.accountDeletion.first { it != null } }
            runCurrent()
            assertEquals(AccountDeletionPhase.UNCONFIRMED, session.accountDeletion.value?.phase)
            assertNull(session.user.value)
            assertNull(platform.store.getString(SessionManager.DELETION_RECEIPT_KEY))
        } finally { client.close() }
    }

    @Test
    fun deletionTimeoutShowsUnconfirmedOutcomeAndDoesNotAutomaticallyRetry() = runTest {
        val platform = DeletionPlatform()
        var deletes = 0
        val client = mockClient { request -> when {
            request.method == HttpMethod.Delete -> {
                deletes++
                delay(60_000)
                respond("""{"status":"PENDING","receipt":"$receipt"}""", HttpStatusCode.Accepted)
            }
            request.url.encodedPath.endsWith("/ping") -> respond("{}", headers = csrfHeaders())
            else -> respond(profile, headers = profileCookies())
        } }
        try {
            val session = SessionManager(ApiClient(testConfig(), platform.store, client), platform, testConfig(), backgroundScope)
            runCurrent()
            session.refresh()
            session.beginAccountDeletion("DELETE_MY_ACCOUNT")
            platform.deliverCallback()
            withTimeout(45_000) { session.accountDeletion.first { it?.phase == AccountDeletionPhase.UNCONFIRMED } }
            runCurrent()
            assertEquals(1, deletes)
            assertNull(session.user.value)
            assertEquals("ACCOUNT_DELETION_OUTCOME_UNKNOWN", session.accountDeletion.value?.errorCode)
            assertNull(platform.store.getString(SessionManager.DELETION_RECEIPT_KEY))
        } finally { client.close() }
    }

    private companion object {
        val receipt = "r".repeat(43)
        const val profile = """{"userId":11,"nickname":"Member","email":"member@example.test","role":"member"}"""
        fun profileCookies(): Headers = headersOf(HttpHeaders.SetCookie to listOf("WEASEL_SESSION=private-session; Path=/; Secure; HttpOnly", "guest-search=guest-id; Path=/; Secure"))
    }
}

private class DeletionPlatform : PlatformServices {
    override val store = MemoryStore()
    override val authCallbacks = MutableStateFlow<String?>(null)
    val opened = mutableListOf<String>()
    private var proofCount = 0
    override suspend fun pickImage(): SelectedImage? = null
    override fun openUrl(url: String): Boolean { opened += url; return true }
    override fun copyText(text: String) {}
    override fun shareText(text: String) {}
    override fun createLoginProof(): LoginProof {
        proofCount++
        return LoginProof("private-verifier-$proofCount", "challenge-$proofCount", "state-$proofCount")
    }
    override fun consumeAuthCallback() { authCallbacks.value = null }
    fun deliverCallback() { authCallbacks.value = SessionManager.CALLBACK + "?code=deletion-code&state=" + store.getString("login.state") }
}
