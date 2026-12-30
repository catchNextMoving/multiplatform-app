package com.wcwdfu.cannect.feature.search

import com.wcwdfu.cannect.core.ApiClient
import com.wcwdfu.cannect.core.SelectedImage
import com.wcwdfu.cannect.core.UploadPart
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class SearchThreadPage(val threads: List<SearchThread>, val nextCursor: Map<String, String>?)
internal data class SearchMessagePage(val messages: List<SearchMessage>, val nextCursor: Long?)

/** Transport and contract parsing only; conversation state owns polling and the screen owns its lifetime. */
internal class SearchRepository(private val api: ApiClient) {
    suspend fun guestSession(): JsonObject = api.get("$GUEST/session").objectValue() ?: error("Invalid guest session")

    suspend fun searchGuest(image: SelectedImage): JsonObject = api.multipart(GUEST, files = listOf(image.part("image"))).objectValue() ?: error("Invalid search response")

    suspend fun searchMember(threadId: Long?, image: SelectedImage, prompt: String, sameSymbol: Boolean, sameTimeframe: Boolean): JsonObject {
        val fields = buildMap {
            if (prompt.isNotBlank()) put("content", prompt.trim())
            if (threadId == null) put("title", prompt.trim().ifBlank { image.name }.take(100))
            put("contentJson", searchOptions(sameSymbol, sameTimeframe).toString())
        }
        val path = if (threadId == null) THREADS else "$THREADS/$threadId/messages"
        return api.multipart(path, fields, listOf(image.part("images")), setOf("contentJson")).objectValue() ?: error("Invalid search response")
    }

    suspend fun threads(cursor: Map<String, String>? = null): SearchThreadPage {
        val response = api.get(THREADS, mapOf("limit" to "40") + cursor.orEmpty()).objectValue() ?: error("Invalid thread response")
        val threads = response.items("threads").mapNotNull { value ->
            val item = value.objectValue() ?: return@mapNotNull null
            val id = item.number("id") ?: return@mapNotNull null
            SearchThread(id, item.text("title") ?: "차트 검색", item.text("lastMessagePreview").orEmpty(), (item.number("messageCount") ?: 0).toInt())
        }
        val lastTime = response.number("nextBeforeLastMessageAt")
        val lastId = response.number("nextBeforeThreadId")
        val next = if (lastTime != null && lastId != null) mapOf("beforeLastMessageAt" to "$lastTime", "beforeThreadId" to "$lastId") else null
        return SearchThreadPage(threads, next)
    }

    suspend fun messages(threadId: Long, beforeMessageId: Long? = null): SearchMessagePage {
        val query = mutableMapOf("limit" to "50")
        if (beforeMessageId != null) query["beforeMessageId"] = "$beforeMessageId"
        val response = api.get("$THREADS/$threadId/messages", query).objectValue() ?: error("Invalid message response")
        return SearchMessagePage(response.items("messages").mapNotNull(::parseSearchMessage).sortedBy { it.id }, response.number("nextBeforeMessageId"))
    }

    suspend fun requestStatus(requestId: Long): JsonObject? = api.get("/api/v1/chart-search/requests/$requestId").objectValue()
    suspend fun renameThread(threadId: Long, title: String) { api.patch("$THREADS/$threadId", buildJsonObject { put("title", title.trim()) }) }
    suspend fun deleteThread(threadId: Long) { api.delete("$THREADS/$threadId") }

    private fun SelectedImage.part(fieldName: String): UploadPart = UploadPart(fieldName, name, mimeType, bytes)
    private companion object {
        const val THREADS = "/api/v1/chat/threads"
        const val GUEST = "/api/v1/public/chart-search"
    }
}

internal fun applySearchRequestStatus(messages: List<SearchMessage>, threadId: Long, requestId: Long, state: JsonObject): List<SearchMessage> {
    if (state.number("threadId") != threadId || state.number("requestId") != requestId) return messages
    val payload = state["assistantContentJson"].objectValue() ?: return messages
    return messages.map { if (it.id == state.number("assistantMessageId")) it.copy(payload = payload) else it }
}

internal fun prependSearchMessages(earlier: List<SearchMessage>, current: List<SearchMessage>): List<SearchMessage> = (earlier + current).associateBy { it.id }.values.sortedBy { it.id }
