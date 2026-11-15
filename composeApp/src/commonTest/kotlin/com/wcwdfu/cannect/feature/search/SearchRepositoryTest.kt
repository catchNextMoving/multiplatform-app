package com.wcwdfu.cannect.feature.search

import com.wcwdfu.cannect.core.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class SearchRepositoryTest {
    private val image = SelectedImage("chart.png", "image/png", byteArrayOf(1, 2, 3), 10, 10)

    @Test fun guestAndMemberUploadsKeepDistinctFileFieldsAndJsonContentType() = runTest {
        val uploads = mutableListOf<Pair<String, String>>()
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath == "/api/v1/public/ping") respond("{}", headers = csrfHeaders()) else {
                uploads += request.url.encodedPath to request.body.toByteArray().decodeToString()
                respond("{}", headers = jsonHeaders())
            }
        })
        try {
            val repository = SearchRepository(ApiClient(testConfig(), MemoryStore(), client))
            repository.searchGuest(image)
            repository.searchMember(null, image, "  My pattern  ", true, false)
            repository.searchMember(42, image, "", false, true)
            assertEquals(listOf("/api/v1/public/chart-search", "/api/v1/chat/threads", "/api/v1/chat/threads/42/messages"), uploads.map { it.first })
            assertTrue(uploads[0].second.contains("name=image;") || uploads[0].second.contains("name=\"image\";"))
            assertFalse(uploads[0].second.contains("contentJson"))
            val create = uploads[1].second
            assertTrue(create.contains("name=images;") || create.contains("name=\"images\";"))
            assertTrue(create.contains("application/json"))
            assertTrue(create.contains(searchOptions(true, false).toString()))
            assertTrue(create.contains("My pattern"))
            assertFalse(uploads[2].second.contains("name=title") || uploads[2].second.contains("name=\"title\""))
        } finally { client.close() }
    }

    @Test fun threadPaginationRequiresBothCursorPartsAndPreservesServerIds() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine { request ->
            calls++
            assertEquals("40", request.url.parameters["limit"])
            if (calls == 1) respond("""{"threads":[{"id":9,"title":"Saved","messageCount":4}],"nextBeforeLastMessageAt":100,"nextBeforeThreadId":9}""", headers = jsonHeaders()) else {
                assertEquals("100", request.url.parameters["beforeLastMessageAt"])
                assertEquals("9", request.url.parameters["beforeThreadId"])
                respond("""{"threads":[],"nextBeforeLastMessageAt":90}""", headers = jsonHeaders())
            }
        })
        try {
            val repository = SearchRepository(ApiClient(testConfig(), MemoryStore(), client))
            val first = repository.threads()
            assertEquals(9L, first.threads.single().id)
            assertEquals(4, first.threads.single().messageCount)
            assertNull(repository.threads(first.nextCursor).nextCursor)
        } finally { client.close() }
    }

    @Test fun messagePagesUseMessageCursorAndChronologicalOrder() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals("/api/v1/chat/threads/7/messages", request.url.encodedPath)
            assertEquals("50", request.url.parameters["limit"])
            assertEquals("20", request.url.parameters["beforeMessageId"])
            respond("""{"messages":[{"id":19,"role":"USER","content":"new"},{"id":18,"role":"USER","content":"old"}],"nextBeforeMessageId":18}""", headers = jsonHeaders())
        })
        try {
            val page = SearchRepository(ApiClient(testConfig(), MemoryStore(), client)).messages(7, 20)
            assertEquals(listOf(18L, 19L), page.messages.map { it.id })
            assertEquals(18L, page.nextCursor)
        } finally { client.close() }
    }

    @Test fun failedUploadIsNotAutomaticallySubmittedAgain() = runTest {
        var posts = 0
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Get) respond("{}", headers = csrfHeaders()) else {
                posts++
                respond("{}", HttpStatusCode.ServiceUnavailable, jsonHeaders())
            }
        })
        try {
            val repository = SearchRepository(ApiClient(testConfig(), MemoryStore(), client))
            assertFailsWith<ApiException> { repository.searchGuest(image) }
            assertEquals(1, posts)
        } finally { client.close() }
    }

    @Test fun cancellationPropagatesOutOfRepository() = runTest {
        val client = HttpClient(MockEngine { throw CancellationException("Left search") })
        try { assertFailsWith<CancellationException> { SearchRepository(ApiClient(testConfig(), MemoryStore(), client)).messages(7) } } finally { client.close() }
    }

    @Test fun pollingNeverAppliesAnotherThreadOrRequestAndOnlyUpdatesMatchingMessage() {
        val pending = SearchMessage(10, "ASSISTANT", "", Json.parseToJsonElement("""{"requestId":3,"status":"RUNNING"}""").jsonObject, null)
        val other = pending.copy(id = 11)
        val current = listOf(pending, other)
        val complete = Json.parseToJsonElement("""{"threadId":7,"requestId":3,"assistantMessageId":10,"assistantContentJson":{"status":"COMPLETED"}}""").jsonObject
        assertEquals(current, applySearchRequestStatus(current, 8, 3, complete))
        assertEquals(current, applySearchRequestStatus(current, 7, 4, complete))
        val updated = applySearchRequestStatus(current, 7, 3, complete)
        assertFalse(updated.first().inProgress)
        assertEquals(other, updated.last())
    }

    @Test fun earlierMessageMergeKeepsOneChronologicalEntryPerId() {
        val first = SearchMessage(1, "USER", "first", null, null)
        val second = first.copy(id = 2)
        assertEquals(listOf(first, second), prependSearchMessages(listOf(second, first), listOf(second)))
    }
}
