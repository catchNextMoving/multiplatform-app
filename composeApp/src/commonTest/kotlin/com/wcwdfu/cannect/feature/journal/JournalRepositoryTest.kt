package com.wcwdfu.cannect.feature.journal

import com.wcwdfu.cannect.core.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class JournalRepositoryTest {
    private val running = JournalParser.sync(Json.parseToJsonElement("""{"syncId":"running","status":"RUNNING"}"""))

    @Test fun connectionIsAvailableWithoutWaitingForItsActiveSync() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine {
            calls++
            respond("""{"status":"ACTIVE","apiKeyFingerprint":"new-key","activeSyncId":"running"}""", headers = jsonHeaders())
        })
        try {
            val connection = JournalRepository(ApiClient(testConfig(), MemoryStore(), client)).connectionOrNull()
            assertEquals("new-key", connection?.fingerprint)
            assertEquals("running", connection?.activeSyncId)
            assertEquals(1, calls)
        } finally { client.close() }
    }

    @Test fun failedStatusRefreshPreservesTheKnownRunningJob() = runTest {
        val client = HttpClient(MockEngine { respond("{}", HttpStatusCode.ServiceUnavailable, jsonHeaders()) })
        try {
            val repository = JournalRepository(ApiClient(testConfig(), MemoryStore(), client))
            val connection = JournalParser.connection(Json.parseToJsonElement("""{"activeSyncId":"running"}"""))
            assertSame(running, repository.latestSync(connection, running))
            assertEquals("running", connection.activeSyncId)
        } finally { client.close() }
    }

    @Test fun failedLookupDoesNotRestoreAnUnrelatedPreviousJob() = runTest {
        val client = HttpClient(MockEngine { respond("{}", HttpStatusCode.NotFound, jsonHeaders()) })
        try {
            val repository = JournalRepository(ApiClient(testConfig(), MemoryStore(), client))
            val connection = JournalParser.connection(Json.parseToJsonElement("""{"activeSyncId":"new-job"}"""))
            assertNull(repository.latestSync(connection, running))
        } finally { client.close() }
    }

    @Test fun connectionWithNoJobClearsThePreviousSyncWithoutLookup() = runTest {
        val client = HttpClient(MockEngine { error("No status request expected") })
        try {
            val repository = JournalRepository(ApiClient(testConfig(), MemoryStore(), client))
            val connection = JournalParser.connection(Json.parseToJsonElement("""{"status":"ACTIVE"}"""))
            assertNull(repository.latestSync(connection, running))
        } finally { client.close() }
    }

    @Test fun cancellingJobLookupDoesNotReturnThePreviousJobAsSuccess() = runTest {
        val client = HttpClient(MockEngine { throw CancellationException("Left journal") })
        try {
            val repository = JournalRepository(ApiClient(testConfig(), MemoryStore(), client))
            val connection = JournalParser.connection(Json.parseToJsonElement("""{"activeSyncId":"running"}"""))
            assertFailsWith<CancellationException> { repository.latestSync(connection, running) }
        } finally { client.close() }
    }

    @Test fun connectionFailureIsNotReportedAsAnUnlinkedAccount() = runTest {
        val client = HttpClient(MockEngine { respond("{}", HttpStatusCode.ServiceUnavailable, jsonHeaders()) })
        try { assertFailsWith<ApiException> { JournalRepository(ApiClient(testConfig(), MemoryStore(), client)).connectionOrNull() } }
        finally { client.close() }
    }
}
