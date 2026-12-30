package com.wcwdfu.cannect.feature.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** One thread owns its messages, polling and pagination for the lifetime of its screen selection. */
internal class SearchConversationState(private val repository: SearchRepository, private val threadId: Long?) {
    var messages by mutableStateOf<List<SearchMessage>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loadingEarlier by mutableStateOf(false)
        private set
    var pollPaused by mutableStateOf(false)
        private set
    private var nextCursor by mutableStateOf<Long?>(null)
    private var generation = 0
    val hasEarlierMessages: Boolean get() = nextCursor != null

    suspend fun refresh(onLoaded: () -> Unit = {}) {
        val id = threadId ?: return
        val request = ++generation
        loading = true
        loadingEarlier = false
        pollPaused = false
        try {
            val page = repository.messages(id)
            if (request != generation) return
            messages = page.messages
            nextCursor = page.nextCursor
            loading = false
            onLoaded()
            var polls = 0
            while (messages.any { it.inProgress } && polls < 120) {
                delay(3_000)
                if (request != generation) return
                for (message in messages.filter { it.inProgress }) {
                    val requestId = message.requestId ?: continue
                    val state = repository.requestStatus(requestId) ?: continue
                    if (request != generation) return
                    messages = applySearchRequestStatus(messages, id, requestId, state)
                }
                polls++
            }
            pollPaused = messages.any { it.inProgress }
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            if (request != generation) return
            pollPaused = true
            throw failure
        } finally { if (request == generation) loading = false }
    }

    suspend fun loadEarlier() {
        val id = threadId ?: return
        val cursor = nextCursor ?: return
        if (loading || loadingEarlier) return
        val request = generation
        loadingEarlier = true
        try {
            val page = repository.messages(id, cursor)
            if (request != generation) return
            messages = prependSearchMessages(page.messages, messages)
            nextCursor = page.nextCursor
        } catch (failure: Throwable) {
            if (failure is CancellationException || request == generation) throw failure
        } finally { if (request == generation) loadingEarlier = false }
    }
}
