package com.wcwdfu.cannect.feature.search

import com.wcwdfu.cannect.core.ApiClient
import com.wcwdfu.cannect.core.MemoryStore
import com.wcwdfu.cannect.core.jsonHeaders
import com.wcwdfu.cannect.core.testConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchConversationStateTest {
    @Test fun olderPageCannotReplaceTheLatestPolledMessage() {
        val old = SearchMessage(10, "ASSISTANT", "", Json.parseToJsonElement("""{"requestId":3,"status":"RUNNING"}""").jsonObject, null)
        val current = old.copy(payload = Json.parseToJsonElement("""{"requestId":3,"status":"SUCCEEDED"}""").jsonObject)
        assertEquals(listOf(current), prependSearchMessages(listOf(old), listOf(current)))
    }

    @Test fun duplicateEarlierLoadsShareOneInFlightPage() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var earlierRequests = 0
        val client = HttpClient(MockEngine { request ->
            if (request.url.parameters["beforeMessageId"] == null) respond(currentPage, headers = jsonHeaders()) else {
                earlierRequests++
                entered.complete(Unit)
                release.await()
                respond(earlierPage, headers = jsonHeaders())
            }
        })
        try {
            val state = conversation(client)
            state.refresh()
            val first = launch { state.loadEarlier() }
            entered.await()
            state.loadEarlier()
            assertTrue(state.loadingEarlier)
            assertEquals(1, earlierRequests)
            release.complete(Unit)
            first.join()
            assertFalse(state.loadingEarlier)
            assertFalse(state.hasEarlierMessages)
            assertEquals(listOf(1L, 2L), state.messages.map { it.id })
        } finally { client.close() }
    }

    @Test fun refreshDiscardsAnEarlierPageThatFinishesLate() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var latestRequests = 0
        val client = HttpClient(MockEngine { request ->
            if (request.url.parameters["beforeMessageId"] == null) {
                latestRequests++
                respond(if (latestRequests == 1) currentPage else """{"messages":[{"id":3,"role":"USER","content":"refreshed"}]}""", headers = jsonHeaders())
            } else {
                entered.complete(Unit)
                release.await()
                respond(earlierPage, headers = jsonHeaders())
            }
        })
        try {
            val state = conversation(client)
            state.refresh()
            val earlier = launch { state.loadEarlier() }
            entered.await()
            state.refresh()
            release.complete(Unit)
            earlier.join()
            assertEquals(listOf(3L), state.messages.map { it.id })
            assertFalse(state.hasEarlierMessages)
            assertFalse(state.loadingEarlier)
        } finally { client.close() }
    }

    @Test fun refreshPollsUntilCompletionAndKeepsTheThreadContract() = runTest {
        var polls = 0
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/messages")) respond("""{"messages":[{"id":10,"role":"ASSISTANT","contentJson":{"requestId":3,"status":"RUNNING"}}]}""", headers = jsonHeaders()) else {
                polls++
                assertEquals("/api/v1/chart-search/requests/3", request.url.encodedPath)
                respond("""{"threadId":7,"requestId":3,"assistantMessageId":10,"assistantContentJson":{"status":"SUCCEEDED"}}""", headers = jsonHeaders())
            }
        })
        try {
            val state = conversation(client)
            val loaded = CompletableDeferred<Unit>()
            val refresh = async { state.refresh { loaded.complete(Unit) } }
            loaded.await()
            assertFalse(state.loading)
            assertTrue(state.messages.single().inProgress)
            refresh.await()
            assertEquals(1, polls)
            assertFalse(state.messages.single().inProgress)
            assertFalse(state.pollPaused)
        } finally { client.close() }
    }

    @Test fun cancellationLeavesLoadingStateWithoutPresentingAnError() = runTest {
        val client = HttpClient(MockEngine { throw CancellationException("Screen left") })
        try {
            val state = conversation(client)
            assertFailsWith<CancellationException> { state.refresh() }
            assertFalse(state.loading)
            assertFalse(state.pollPaused)
        } finally { client.close() }
    }

    private fun conversation(client: HttpClient): SearchConversationState = SearchConversationState(SearchRepository(ApiClient(testConfig(), MemoryStore(), client)), 7)

    private companion object {
        const val currentPage = """{"messages":[{"id":2,"role":"USER","content":"current"}],"nextBeforeMessageId":2}"""
        const val earlierPage = """{"messages":[{"id":1,"role":"USER","content":"earlier"}]}"""
    }
}
