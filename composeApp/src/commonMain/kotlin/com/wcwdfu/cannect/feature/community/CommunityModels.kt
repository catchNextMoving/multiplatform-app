package com.wcwdfu.cannect.feature.community

import com.wcwdfu.cannect.core.flag
import com.wcwdfu.cannect.core.int
import com.wcwdfu.cannect.core.items
import com.wcwdfu.cannect.core.optionalText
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
    fun localizedTitle(english: Boolean): String = noticeContents?.get(if (english) "en" else "ko")?.obj()?.optionalText("title") ?: title
    fun localizedDocument(english: Boolean): JsonObject? = noticeContents?.get(if (english) "en" else "ko")?.obj()?.get("contentDocument")?.obj() ?: document
    fun localizedText(english: Boolean): String = noticeContents?.get(if (english) "en" else "ko")?.obj()?.optionalText("contentText") ?: text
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

internal fun parseCommunityPost(value: JsonElement): CommunityPost {
    val o = requireNotNull(value.obj()) { "Invalid community post" }
    val author = o["author"]?.obj() ?: JsonObject(emptyMap())
    return CommunityPost(
        id = requireNotNull(o.optionalText("id")), category = o.optionalText("category") ?: "free",
        authorId = author.optionalText("id").orEmpty(), authorName = author.optionalText("name").orEmpty(),
        title = o.optionalText("title").orEmpty(), text = o.optionalText("contentText").orEmpty(),
        document = o["contentDocument"]?.obj(), createdAt = o.optionalText("createdAt").orEmpty(),
        views = o.int("viewCount"), commentCount = o.int("commentCount"), likes = o.int("likeCount"),
        dislikes = o.int("dislikeCount"), reaction = o.optionalText("myReaction"), bookmarked = o.flag("isBookmarked"),
        isAuthor = o.flag("isAuthor"), pinned = o.flag("isPinned"), deleted = o.flag("isDeleted"),
        attachments = o.items("imageAttachments").mapNotNull { item ->
            val a = item.obj() ?: return@mapNotNull null
            val url = a.optionalText("url") ?: return@mapNotNull null
            CommunityAttachment(a.optionalText("id").orEmpty(), a.optionalText("fileName") ?: "Image", url,
                (a["size"] as? JsonPrimitive)?.longOrNull, a.optionalText("contentType"))
        }, noticeContents = o["noticeContents"]?.obj(),
    )
}

internal fun parseCommunityComment(value: JsonElement): CommunityComment {
    val o = requireNotNull(value.obj()) { "Invalid community comment" }
    val author = o["author"]?.obj() ?: JsonObject(emptyMap())
    return CommunityComment(
        id = requireNotNull(o.optionalText("id")), postId = o.optionalText("postId").orEmpty(),
        authorId = author.optionalText("id").orEmpty(), authorName = author.optionalText("name").orEmpty(),
        content = o.optionalText("content").orEmpty(), createdAt = o.optionalText("createdAt").orEmpty(),
        parentId = o.optionalText("parentCommentId"), depth = o.int("depth"), likes = o.int("likeCount"),
        dislikes = o.int("dislikeCount"), reaction = o.optionalText("myReaction"),
        isAuthor = o.flag("isAuthor"), deleted = o.flag("isDeleted"), postDeleted = o.flag("isPostDeleted"),
    )
}

internal fun parseCommunityPage(value: JsonElement, comments: Boolean = false): CommunityPage {
    val o = requireNotNull(value.obj()) { "Invalid community page" }
    return CommunityPage(
        if (comments) emptyList() else o.items("items").map(::parseCommunityPost),
        o.int("page").coerceAtLeast(1), o.int("totalPages"), o.int("totalItems"),
        if (comments) o.items("items").map(::parseCommunityComment) else emptyList(),
    )
}
