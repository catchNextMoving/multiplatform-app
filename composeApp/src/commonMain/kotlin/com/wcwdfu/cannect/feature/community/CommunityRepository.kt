package com.wcwdfu.cannect.feature.community

import com.wcwdfu.cannect.core.ApiClient
import com.wcwdfu.cannect.core.ApiException
import com.wcwdfu.cannect.core.SelectedImage
import com.wcwdfu.cannect.core.UploadPart
import com.wcwdfu.cannect.core.optionalText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

internal class CommunityRepository(private val api: ApiClient) {
    private val base = "/api/v1/community"

    suspend fun posts(feed: CommunityFeed, page: Int): CommunityPage {
        val query = mutableMapOf("page" to page.toString(), "size" to "15")
        feed.category?.let { query["category"] = it }
        return parseCommunityPage(api.get("$base/${feed.path}", query), comments = feed.comments)
    }

    suspend fun detail(id: String): CommunityDetailSnapshot = coroutineScope {
        val post = async { post(id) }
        val comments = async { comments(id) }
        CommunityDetailSnapshot(post.await(), comments.await())
    }

    suspend fun post(id: String): CommunityPost = parseCommunityPost(api.get("$base/posts/${safeId(id)}"))
    suspend fun comments(id: String): List<CommunityComment> = (api.get("$base/posts/${safeId(id)}/comments") as JsonArray).map(::parseCommunityComment)
    suspend fun deletePost(id: String) { api.delete("$base/posts/${safeId(id)}") }

    suspend fun savePost(category: String, title: String, text: String, existing: CommunityPost?, attachments: List<CommunityAttachment> = existing?.attachments.orEmpty()): CommunityPost {
        val body = communityPostBody(category, title, text, existing, attachments)
        return parseCommunityPost(if (existing == null) api.post("$base/posts", body) else api.patch("$base/posts/${safeId(existing.id)}", body))
    }

    suspend fun uploadImage(image: SelectedImage): CommunityAttachment {
        require(validateCommunityImage(image, emptyList()) == null)
        val response = api.multipart("$base/attachments/images", files = listOf(UploadPart("file", image.name, image.mimeType, image.bytes)))
        val value = requireNotNull(response.obj())
        val id = requireNotNull(value.optionalText("id"))
        require(isCommunityAttachmentId(id))
        return CommunityAttachment(id, value.optionalText("fileName") ?: image.name, requireNotNull(value.optionalText("url")),
            (value["size"] as? JsonPrimitive)?.longOrNull ?: image.bytes.size.toLong(), value.optionalText("contentType") ?: image.mimeType)
    }

    suspend fun deleteTemporaryImage(id: String) {
        require(isCommunityAttachmentId(id))
        try { api.delete("$base/attachments/images/$id") }
        catch (error: ApiException) { if (error.status !in setOf(404, 409)) throw error }
    }

    suspend fun bookmark(post: CommunityPost) {
        val path = "$base/posts/${safeId(post.id)}/bookmark"
        if (post.bookmarked) api.delete(path) else api.put(path)
    }

    suspend fun reactPost(post: CommunityPost, reaction: String) { react("posts", post.id, post.reaction, reaction) }
    suspend fun reactComment(comment: CommunityComment, reaction: String) { react("comments", comment.id, comment.reaction, reaction) }
    private suspend fun react(kind: String, id: String, current: String?, reaction: String) {
        require(reaction in setOf("like", "dislike"))
        val path = "$base/$kind/${safeId(id)}/reaction"
        if (current == reaction) api.delete(path) else api.put(path, buildJsonObject { put("reaction", reaction) })
    }

    suspend fun saveComment(postId: String, content: String, parentId: String? = null, existing: CommunityComment? = null) {
        require(content.trim().length in 1..2000)
        val body = buildJsonObject {
            put("content", content.trim())
            if (existing == null) put("parentCommentId", parentId?.let(::JsonPrimitive) ?: JsonNull)
        }
        if (existing == null) api.post("$base/posts/${safeId(postId)}/comments", body)
        else api.patch("$base/comments/${safeId(existing.id)}", body)
    }

    suspend fun deleteComment(id: String) { api.delete("$base/comments/${safeId(id)}") }

    suspend fun report(target: CommunityReportTarget, reason: CommunityReportReason, description: String) {
        val kind = if (target.isPost) "posts" else "comments"
        api.post("$base/$kind/${safeId(target.id)}/reports", reportCommunityBody(reason, description))
    }

    suspend fun blocks(page: Int): CommunityBlockPage = parseCommunityBlocks(api.get("$base/me/blocks", mapOf("page" to page.toString(), "size" to "20")))
    suspend fun block(userId: String) { api.put("$base/blocks/${safeId(userId)}") }
    suspend fun unblock(userId: String) { api.delete("$base/blocks/${safeId(userId)}") }
    private fun safeId(id: String): String {
        require(id.isNotEmpty() && id.all(Char::isDigit)) { "Invalid community identifier" }
        return id
    }
}

internal data class CommunityDetailSnapshot(val post: CommunityPost, val comments: List<CommunityComment>)
