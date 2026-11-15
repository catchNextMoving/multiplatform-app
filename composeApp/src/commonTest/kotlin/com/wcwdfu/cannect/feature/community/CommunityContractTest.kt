package com.wcwdfu.cannect.feature.community

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.wcwdfu.cannect.core.ui.isAllowedRemoteImageUrl
import kotlin.test.*

class CommunityContractTest {
    @Test fun plainTextRoundTripPreservesParagraphsAndUnicode() {
        val text = "오늘의 BTC 흐름 👋\n\nSecond paragraph\n"
        val document = plainCommunityDocument(text)
        assertTrue(isPlainCommunityDocument(document))
        assertEquals(text, communityDocumentPlainText(document))
    }

    @Test fun formattedAndImageDocumentsCannotBeSilentlyFlattenedByEditor() {
        val documents = listOf(
            """{"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"bold","marks":[{"type":"bold"}]}]}]}""",
            """{"type":"doc","content":[{"type":"paragraph","attrs":{"textAlign":"center"},"content":[]}]}""",
            """{"type":"doc","content":[{"type":"image","attrs":{"attachmentId":"12"}}]}""",
            """{"type":"doc","content":[{"type":"table","content":[]}]}""",
            """{"type":"doc"}""",
        )
        documents.forEach { assertFalse(isPlainCommunityDocument(Json.parseToJsonElement(it).jsonObject)) }
        assertFalse(isPlainCommunityDocument(null))
    }

    @Test fun noticeLocalesAndNumericIdentifiersUseActualContract() {
        val post = parseCommunityPost(Json.parseToJsonElement("""{
          "id":42,"category":"notices","author":{"id":7,"name":"운영자"},
          "title":null,"noticeContents":{"ko":{"title":"공지","contentText":"본문"},"en":{"title":"Notice","contentText":"Body"}},
          "myReaction":null,"isPinned":true,"likeCount":3
        }"""))
        assertEquals("42", post.id)
        assertEquals("7", post.authorId)
        assertEquals("공지", post.localizedTitle(false))
        assertEquals("Notice", post.localizedTitle(true))
        assertEquals("Body", post.localizedText(true))
        assertTrue(post.pinned)
        assertNull(post.reaction)
        assertFalse(post.canEditPlainText)
    }

    @Test fun deletedParentRetainsIdentifierForReplyThread() {
        val comment = parseCommunityComment(Json.parseToJsonElement("""{
          "id":"91","postId":"8","parentCommentId":null,"depth":0,"author":{"id":"1","name":"User"},
          "content":null,"isDeleted":true,"myReaction":null
        }"""))
        assertEquals("91", comment.id)
        assertTrue(comment.deleted)
        assertEquals("", comment.content)
        assertNull(comment.parentId)
    }

    @Test fun paginationUsesOneBasedServerMetadata() {
        val page = parseCommunityPage(Json.parseToJsonElement("""{"items":[],"page":2,"pageSize":15,"totalItems":16,"totalPages":2}"""))
        assertEquals(2, page.page)
        assertEquals(2, page.totalPages)
        assertEquals(16, page.totalItems)
    }

    @Test fun blockListUsesUserNameAndTotalItemsFromServer() {
        val page = parseCommunityBlocks(Json.parseToJsonElement("""{
          "items":[{"user":{"id":"9","name":"Trader","role":"member"},"createdAt":"2026-11-15T09:30:00Z"}],
          "page":2,"pageSize":20,"totalItems":21,"totalPages":2
        }"""))
        assertEquals("9", page.users.single().id)
        assertEquals("Trader", page.users.single().name)
        assertEquals(21, page.totalItems)
        assertEquals(2, page.page)
    }

    @Test fun reportsUseServerEnumAndEnforceDescriptionLimit() {
        val body = reportCommunityBody(CommunityReportReason.HARASSMENT, "  explanation  ")
        assertEquals("HARASSMENT", body["reason"]?.jsonPrimitive?.content)
        assertEquals("explanation", body["description"]?.jsonPrimitive?.content)
        assertFalse(reportCommunityBody(CommunityReportReason.OTHER, "  ").containsKey("description"))
        assertFailsWith<IllegalArgumentException> { reportCommunityBody(CommunityReportReason.SPAM, "x".repeat(2001)) }
    }

    @Test fun inlineImagesResolveAttachmentIdsInsteadOfUntrustedSourceAttributes() {
        val document = Json.parseToJsonElement("""{"type":"doc","content":[
          {"type":"blockquote","content":[{"type":"image","attrs":{"attachmentId":"23","src":"https://untrusted.invalid/pixel"}}]},
          {"type":"image","attrs":{"attachmentId":"23"}}, {"type":"image","attrs":{"attachmentId":"24"}}
        ]}""").jsonObject
        assertEquals(setOf("23", "24"), communityDocumentAttachmentIds(document))
    }

    @Test fun remoteImagesOnlyUseExplicitTrustedOriginsWithoutCredentials() {
        val origins = setOf("https://catchnexttrading.com")
        assertTrue(isAllowedRemoteImageUrl("https://catchnexttrading.com/api/v1/image/1", origins))
        assertFalse(isAllowedRemoteImageUrl("https://catchnexttrading.com.evil.invalid/pixel", origins))
        assertFalse(isAllowedRemoteImageUrl("https://user:password@catchnexttrading.com/image", origins))
        assertFalse(isAllowedRemoteImageUrl("http://catchnexttrading.com/image", origins))
        assertFalse(isAllowedRemoteImageUrl("file:///private/image", origins))
        assertFalse(isAllowedRemoteImageUrl("data:image/png;base64,abc", origins))
    }
}
