package com.wcwdfu.cannect.feature.community

import kotlinx.serialization.json.*

internal enum class CommunityFeed(val path: String, val korean: String, val english: String, val category: String? = null, val comments: Boolean = false) {
    FREE("posts", "자유게시판", "Discussion", "free"),
    NOTICES("posts", "공지사항", "Notices", "notices"),
    SUGGESTIONS("posts", "건의사항", "Suggestions", "suggestions"),
    AUTHORED("me/posts", "내 글", "My posts"),
    BOOKMARKED("me/bookmarked-posts", "저장한 글", "Saved posts"),
    LIKED("me/liked-posts", "좋아요 한 글", "Liked posts"),
    COMMENTED("me/comments", "내 댓글", "My comments", comments = true),
    LIKED_COMMENTS("me/liked-comments", "좋아요 한 댓글", "Liked comments", comments = true),
}

internal data class CommunityPost(
    val id: String, val category: String, val authorId: String, val authorName: String,
    val title: String, val text: String, val document: JsonObject?, val createdAt: String,
    val views: Int, val commentCount: Int, val likes: Int, val dislikes: Int,
    val reaction: String?, val bookmarked: Boolean, val isAuthor: Boolean, val pinned: Boolean,
    val deleted: Boolean, val attachments: List<CommunityAttachment>,
    val noticeContents: JsonObject?,
) {
    fun localizedTitle(english: Boolean): String = noticeContents?.get(if (english) "en" else "ko")?.obj()?.string("title") ?: title
    fun localizedDocument(english: Boolean): JsonObject? = noticeContents?.get(if (english) "en" else "ko")?.obj()?.get("contentDocument")?.obj() ?: document
    fun localizedText(english: Boolean): String = noticeContents?.get(if (english) "en" else "ko")?.obj()?.string("contentText") ?: text
    val canEditPlainText: Boolean get() = category != "notices" && attachments.isEmpty() && isPlainCommunityDocument(document)
    val canEditNatively: Boolean get() = category != "notices" && isEditableCommunityDocument(document, attachments)
}

internal data class CommunityAttachment(val id: String, val name: String, val url: String, val sizeBytes: Long? = null, val contentType: String? = null)
internal data class CommunityComment(
    val id: String, val postId: String, val authorId: String, val authorName: String,
    val content: String, val createdAt: String, val parentId: String?, val depth: Int,
    val likes: Int, val dislikes: Int, val reaction: String?, val isAuthor: Boolean, val deleted: Boolean, val postDeleted: Boolean,
)
internal data class CommunityPage(val posts: List<CommunityPost>, val page: Int, val totalPages: Int, val totalItems: Int, val comments: List<CommunityComment> = emptyList())

internal fun JsonElement.obj(): JsonObject? = this as? JsonObject
internal fun JsonObject.string(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.number(name: String): Int = (get(name) as? JsonPrimitive)?.intOrNull ?: 0
internal fun JsonObject.flag(name: String): Boolean = (get(name) as? JsonPrimitive)?.booleanOrNull ?: false
internal fun JsonObject.elements(name: String): List<JsonElement> = (get(name) as? JsonArray)?.toList().orEmpty()

internal fun parseCommunityPost(value: JsonElement): CommunityPost {
    val o = requireNotNull(value.obj()) { "Invalid community post" }
    val author = o["author"]?.obj() ?: JsonObject(emptyMap())
    return CommunityPost(
        id = requireNotNull(o.string("id")), category = o.string("category") ?: "free",
        authorId = author.string("id").orEmpty(), authorName = author.string("name").orEmpty(),
        title = o.string("title").orEmpty(), text = o.string("contentText").orEmpty(),
        document = o["contentDocument"]?.obj(), createdAt = o.string("createdAt").orEmpty(),
        views = o.number("viewCount"), commentCount = o.number("commentCount"), likes = o.number("likeCount"),
        dislikes = o.number("dislikeCount"), reaction = o.string("myReaction"), bookmarked = o.flag("isBookmarked"),
        isAuthor = o.flag("isAuthor"), pinned = o.flag("isPinned"), deleted = o.flag("isDeleted"),
        attachments = o.elements("imageAttachments").mapNotNull { item ->
            val a = item.obj() ?: return@mapNotNull null
            val url = a.string("url") ?: return@mapNotNull null
            CommunityAttachment(a.string("id").orEmpty(), a.string("fileName") ?: "Image", url,
                (a["size"] as? JsonPrimitive)?.longOrNull, a.string("contentType"))
        }, noticeContents = o["noticeContents"]?.obj(),
    )
}

internal fun parseCommunityComment(value: JsonElement): CommunityComment {
    val o = requireNotNull(value.obj()) { "Invalid community comment" }
    val author = o["author"]?.obj() ?: JsonObject(emptyMap())
    return CommunityComment(
        id = requireNotNull(o.string("id")), postId = o.string("postId").orEmpty(),
        authorId = author.string("id").orEmpty(), authorName = author.string("name").orEmpty(),
        content = o.string("content").orEmpty(), createdAt = o.string("createdAt").orEmpty(),
        parentId = o.string("parentCommentId"), depth = o.number("depth"), likes = o.number("likeCount"),
        dislikes = o.number("dislikeCount"), reaction = o.string("myReaction"),
        isAuthor = o.flag("isAuthor"), deleted = o.flag("isDeleted"), postDeleted = o.flag("isPostDeleted"),
    )
}

internal fun parseCommunityPage(value: JsonElement, comments: Boolean = false): CommunityPage {
    val o = requireNotNull(value.obj()) { "Invalid community page" }
    return CommunityPage(
        if (comments) emptyList() else o.elements("items").map(::parseCommunityPost),
        o.number("page").coerceAtLeast(1), o.number("totalPages"), o.number("totalItems"),
        if (comments) o.elements("items").map(::parseCommunityComment) else emptyList(),
    )
}

/** Only documents that survive plain text editing without losing formatting can use the native editor. */
internal fun isPlainCommunityDocument(document: JsonObject?): Boolean {
    if (document == null || document.string("type") != "doc" || document["content"] !is JsonArray) return false
    return document.elements("content").all { item ->
        val paragraph = item.obj() ?: return@all false
        paragraph.string("type") == "paragraph" && paragraph["attrs"] == null && paragraph.elements("content").all { child ->
            val text = child.obj()
            text != null && text.string("type") == "text" && text["attrs"] == null && text.elements("marks").isEmpty()
        }
    }
}

internal fun plainCommunityDocument(text: String): JsonObject = buildJsonObject {
    put("type", "doc")
    putJsonArray("content") {
        text.split('\n').forEach { line ->
            add(buildJsonObject {
                put("type", "paragraph")
                if (line.isNotEmpty()) putJsonArray("content") {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", line)
                    })
                }
            })
        }
    }
}

internal fun communityDocumentPlainText(document: JsonObject): String = document.elements("content").filter { it.obj()?.string("type") == "paragraph" }.joinToString("\n") { paragraph ->
    paragraph.obj()?.elements("content")?.joinToString("") { it.obj()?.string("text").orEmpty() }.orEmpty()
}

internal fun communityDocumentAttachmentIds(document: JsonObject?): Set<String> {
    val ids = mutableSetOf<String>()
    fun visit(node: JsonObject, depth: Int) {
        if (depth > 20) return
        if (node.string("type") == "image") node["attrs"]?.obj()?.string("attachmentId")?.let { ids.add(it) }
        node.elements("content").forEach { it.obj()?.let { child -> visit(child, depth + 1) } }
    }
    if (document != null) visit(document, 0)
    return ids
}
