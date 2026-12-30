package com.wcwdfu.cannect.feature.community

import com.wcwdfu.cannect.core.ApiClient
import com.wcwdfu.cannect.core.MemoryStore
import com.wcwdfu.cannect.core.jsonHeaders
import com.wcwdfu.cannect.core.testConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommunityDetailRepositoryTest {
    @Test fun detailPublishesPostAndCommentsTogether() = runTest {
        val releaseComments = CompletableDeferred<Unit>()
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/comments")) {
                releaseComments.await()
                respond("""[{"id":"2","postId":"1","content":"Comment"}]""", headers = jsonHeaders())
            } else respond("""{"id":"1","title":"Post"}""", headers = jsonHeaders())
        })
        try {
            val repository = CommunityRepository(ApiClient(testConfig(), MemoryStore(), client))
            val pending = async { repository.detail("1") }
            yield()
            assertFalse(pending.isCompleted)
            releaseComments.complete(Unit)
            val detail = pending.await()
            assertEquals("Post", detail.post.title)
            assertEquals("Comment", detail.comments.single().content)
        } finally { client.close() }
    }

    @Test fun failedCommentRefreshCancelsTheSiblingRequestWithoutPublishing() = runTest {
        val postStarted = CompletableDeferred<Unit>()
        var postCanceled = false
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/comments")) {
                postStarted.await()
                respond("{}", HttpStatusCode.ServiceUnavailable, jsonHeaders())
            } else {
                postStarted.complete(Unit)
                try { awaitCancellation() }
                finally { postCanceled = true }
            }
        })
        try {
            val repository = CommunityRepository(ApiClient(testConfig(), MemoryStore(), client))
            var published: CommunityDetailSnapshot? = null
            var failure: Throwable? = null
            try { published = repository.detail("1") }
            catch (error: Exception) { failure = error }
            assertNull(published)
            assertNotNull(failure)
            assertTrue(postCanceled)
        } finally { client.close() }
    }
}
