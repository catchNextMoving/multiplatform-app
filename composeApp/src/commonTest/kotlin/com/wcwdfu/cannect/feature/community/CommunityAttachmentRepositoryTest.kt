package com.wcwdfu.cannect.feature.community

import com.wcwdfu.cannect.core.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CommunityAttachmentRepositoryTest {
    private val id = "11111111-1111-4111-8111-111111111111"

    @Test fun uploadUsesDedicatedMultipartEndpointAndRetainsUuidAndActualSize() = runTest {
        val requests = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            requests.add("${request.method.value} ${request.url.encodedPath}")
            if (request.method == HttpMethod.Get) respond("{}", headers = csrfHeaders()) else {
                assertEquals("/api/v1/community/attachments/images", request.url.encodedPath)
                assertEquals(HttpMethod.Post, request.method)
                assertTrue(request.body is MultiPartFormDataContent)
                assertEquals("test-csrf", request.headers["X-XSRF-TOKEN"])
                respond("""{"id":"$id","fileName":"chart.png","url":"/api/v1/community/attachments/images/$id/content","contentType":"image/png","size":20,"sortOrder":0}""", headers = jsonHeaders())
            }
        })
        try {
            val repository = CommunityRepository(ApiClient(testConfig(), MemoryStore(), client))
            val bytes = ByteArray(20)
            listOf(137, 80, 78, 71, 13, 10, 26, 10).forEachIndexed { index, value -> bytes[index] = value.toByte() }
            val uploaded = repository.uploadImage(SelectedImage("chart.png", "image/png", bytes, 100, 100))
            assertEquals(id, uploaded.id)
            assertEquals(20L, uploaded.sizeBytes)
            assertEquals("image/png", uploaded.contentType)
            assertEquals(listOf("GET /api/v1/public/ping", "POST /api/v1/community/attachments/images"), requests)
        } finally { client.close() }
    }

    @Test fun cleanupRespectsAttachedImageConflictAndNeverFallsBackToPostDeletion() = runTest {
        val deleted = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Get) respond("{}", headers = csrfHeaders()) else {
                assertEquals(HttpMethod.Delete, request.method)
                deleted.add(request.url.encodedPath)
                respond("""{"code":"COMMUNITY_ATTACHMENT_IN_USE","message":"Attached image"}""", HttpStatusCode.Conflict, jsonHeaders())
            }
        })
        try {
            CommunityRepository(ApiClient(testConfig(), MemoryStore(), client)).deleteTemporaryImage(id)
            assertEquals(listOf("/api/v1/community/attachments/images/$id"), deleted)
        } finally { client.close() }
    }

    @Test fun unauthorizedCleanupIsNotRetriedAndInvalidIdsNeverReachTransport() = runTest {
        var deletes = 0
        val client = HttpClient(MockEngine { request ->
            if (request.method == HttpMethod.Get) respond("{}", headers = csrfHeaders()) else {
                deletes++
                respond("""{"code":"COMMUNITY_FORBIDDEN"}""", HttpStatusCode.Forbidden, jsonHeaders())
            }
        })
        try {
            val repository = CommunityRepository(ApiClient(testConfig(), MemoryStore(), client))
            assertEquals(403, assertFailsWith<ApiException> { repository.deleteTemporaryImage(id) }.status)
            assertFailsWith<IllegalArgumentException> { repository.deleteTemporaryImage("../posts/1") }
            assertEquals(1, deletes)
        } finally { client.close() }
    }
}
