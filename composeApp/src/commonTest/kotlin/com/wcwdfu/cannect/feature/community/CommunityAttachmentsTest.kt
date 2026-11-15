package com.wcwdfu.cannect.feature.community

import com.wcwdfu.cannect.core.items
import com.wcwdfu.cannect.core.SelectedImage
import kotlinx.serialization.json.*
import kotlin.test.*

class CommunityAttachmentsTest {
    private val first = "11111111-1111-4111-8111-111111111111"
    private val second = "22222222-2222-4222-8222-222222222222"

    @Test fun imageLimitsUseIntersectionOfPickerAndCommunityLimits() {
        val image = png(8 * 1024 * 1024)
        assertNull(validateCommunityImage(image, listOf(attachment(first, 2L * 1024 * 1024))))
        assertEquals(CommunityImageProblem.TOTAL_SIZE, validateCommunityImage(image, listOf(attachment(first, 2L * 1024 * 1024 + 1))))
        assertEquals(CommunityImageProblem.SIZE, validateCommunityImage(png(8 * 1024 * 1024 + 1), emptyList()))
        assertEquals(CommunityImageProblem.TYPE, validateCommunityImage(image.copy(mimeType = "image/webp"), emptyList()))
        assertEquals(CommunityImageProblem.DIMENSIONS, validateCommunityImage(image.copy(width = 4001, height = 4000), emptyList()))
        assertEquals(CommunityImageProblem.COUNT, validateCommunityImage(png(), List(5) { attachment("$it", 100) }))
    }

    @Test fun missingSizeAndMismatchedSignatureCannotBypassPreflight() {
        assertEquals(CommunityImageProblem.UNKNOWN_SIZE, validateCommunityImage(png(), listOf(CommunityAttachment(first, "old.png", "/image"))))
        assertEquals(CommunityImageProblem.TYPE, validateCommunityImage(png().copy(mimeType = "image/jpeg"), emptyList()))
        assertEquals(CommunityImageProblem.TYPE, validateCommunityImage(png().copy(bytes = ByteArray(20)), emptyList()))
    }

    @Test fun nativeEditPreservesImageAttributesAndSendsOnlyRetainedReferences() {
        val original = Json.parseToJsonElement("""{"type":"doc","content":[
          {"type":"paragraph","content":[{"type":"text","text":"original"}]},
          {"type":"image","attrs":{"attachmentId":"$first","alt":"Chart","title":"Title","width":800,"height":600}},
          {"type":"image","attrs":{"attachmentId":"$second","alt":"Remove me"}}
        ]}""").jsonObject
        val post = post(original, listOf(attachment(first, 100), attachment(second, 100)))
        assertTrue(post.canEditNatively)
        val payload = communityPostBody("free", "Edited title", "edited text", post, listOf(attachment(first, 100)))
        assertEquals(listOf(first), payload["attachmentIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        val document = payload["contentDocument"]!!.jsonObject
        assertEquals(setOf(first), communityDocumentAttachmentIds(document))
        assertEquals(original.items("content")[1], document.items("content").last())
        assertEquals("edited text", communityDocumentPlainText(document))
    }

    @Test fun formattedAndInterleavedDocumentsStillRequireWebEditing() {
        val interleaved = Json.parseToJsonElement("""{"type":"doc","content":[
          {"type":"paragraph","content":[{"type":"text","text":"Before"}]},
          {"type":"image","attrs":{"attachmentId":"$first"}},
          {"type":"paragraph","content":[{"type":"text","text":"After"}]}
        ]}""").jsonObject
        assertFalse(isEditableCommunityDocument(interleaved, listOf(attachment(first, 100))))
        val bold = Json.parseToJsonElement("""{"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"Bold","marks":[{"type":"bold"}]}]}]}""").jsonObject
        assertFalse(isEditableCommunityDocument(bold, emptyList()))
        assertFailsWith<IllegalArgumentException> { communityPostBody("free", "Title", "Flattened", post(interleaved, listOf(attachment(first, 100))), emptyList()) }
    }

    @Test fun imageOnlyPostHasMatchingDocumentReferencesAndAttachmentIds() {
        val payload = communityPostBody("suggestions", "Photo", "", null, listOf(attachment(first, 100)))
        assertEquals(setOf(first), communityDocumentAttachmentIds(payload["contentDocument"]!!.jsonObject))
        assertEquals(first, payload["attachmentIds"]!!.jsonArray.single().jsonPrimitive.content)
        assertFailsWith<IllegalArgumentException> { communityPostBody("free", "Title", "", null, emptyList()) }
    }

    @Test fun cleanupOnlyIncludesNewUnsubmittedUploadsAndRunsOnce() {
        val ledger = CommunityUploadLedger()
        ledger.uploaded(first)
        assertEquals(emptyList(), ledger.takeSafeCleanup(listOf(second)))
        assertEquals(listOf(first), ledger.takeSafeCleanup())
        assertEquals(emptyList(), ledger.takeSafeCleanup())
    }

    @Test fun inFlightAndAmbiguousSubmissionsNeverDeletePotentiallyPublishedImages() {
        val ledger = CommunityUploadLedger()
        ledger.uploaded(first)
        ledger.uploaded(second)
        ledger.beginSubmission(listOf(first))
        assertEquals(listOf(second), ledger.takeSafeCleanup())
        ledger.uncertainSubmission()
        assertEquals(emptyList(), ledger.takeSafeCleanup(listOf(first)))
        ledger.beginSubmission(listOf(first))
        ledger.rejectSubmission()
        assertEquals(emptyList(), ledger.takeSafeCleanup())
    }

    @Test fun confirmedFailureAllowsCleanupAndSuccessProtectsPublishedUploads() {
        val rejected = CommunityUploadLedger()
        rejected.uploaded(first)
        rejected.beginSubmission(listOf(first))
        rejected.rejectSubmission()
        assertEquals(listOf(first), rejected.takeSafeCleanup())
        val saved = CommunityUploadLedger()
        saved.uploaded(first)
        saved.uploaded(second)
        saved.beginSubmission(listOf(first))
        saved.confirmSubmission(listOf(first))
        assertEquals(listOf(second), saved.takeSafeCleanup())
    }

    private fun png(size: Int = 20): SelectedImage {
        val bytes = ByteArray(size)
        listOf(137, 80, 78, 71, 13, 10, 26, 10).forEachIndexed { index, byte -> bytes[index] = byte.toByte() }
        return SelectedImage("chart.png", "image/png", bytes, 100, 100)
    }

    private fun attachment(id: String, size: Long): CommunityAttachment = CommunityAttachment(id, "chart.png", "/api/v1/community/attachments/images/$id/content", size, "image/png")

    private fun post(document: JsonObject, attachments: List<CommunityAttachment>): CommunityPost = CommunityPost(
        "1", "free", "2", "Trader", "Title", "original", document, "2026-11-15T00:00:00Z",
        0, 0, 0, 0, null, false, true, false, false, attachments, null,
    )
}
