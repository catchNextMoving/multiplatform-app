package com.wcwdfu.cannect.feature.community

import com.wcwdfu.cannect.core.SelectedImage
import com.wcwdfu.cannect.core.items
import com.wcwdfu.cannect.core.optionalText
import kotlinx.serialization.json.*

internal const val COMMUNITY_IMAGE_MAX_BYTES = 8L * 1024 * 1024
internal const val COMMUNITY_IMAGES_TOTAL_BYTES = 10L * 1024 * 1024
internal const val COMMUNITY_IMAGE_MAX_COUNT = 5
private val attachmentUuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
internal fun isCommunityAttachmentId(value: String): Boolean = attachmentUuid.matches(value)

internal enum class CommunityImageProblem { TYPE, SIZE, DIMENSIONS, COUNT, TOTAL_SIZE, UNKNOWN_SIZE }

internal fun validateCommunityImage(image: SelectedImage, attachments: List<CommunityAttachment>): CommunityImageProblem? {
    if (image.mimeType !in setOf("image/png", "image/jpeg")) return CommunityImageProblem.TYPE
    if (image.bytes.isEmpty() || image.bytes.size > COMMUNITY_IMAGE_MAX_BYTES) return CommunityImageProblem.SIZE
    if (image.width <= 0 || image.height <= 0 || image.width.toLong() * image.height > 16_000_000) return CommunityImageProblem.DIMENSIONS
    val signature = if (image.mimeType == "image/png") {
        image.bytes.size >= 8 && image.bytes.take(8).map { it.toInt() and 255 } == listOf(137, 80, 78, 71, 13, 10, 26, 10)
    } else image.bytes.size >= 3 && (image.bytes[0].toInt() and 255) == 255 && (image.bytes[1].toInt() and 255) == 216 && (image.bytes[2].toInt() and 255) == 255
    if (!signature) return CommunityImageProblem.TYPE
    if (attachments.size >= COMMUNITY_IMAGE_MAX_COUNT) return CommunityImageProblem.COUNT
    if (attachments.any { it.sizeBytes == null || it.sizeBytes < 0 }) return CommunityImageProblem.UNKNOWN_SIZE
    if (attachments.sumOf { it.sizeBytes ?: 0 } + image.bytes.size > COMMUNITY_IMAGES_TOTAL_BYTES) return CommunityImageProblem.TOTAL_SIZE
    return null
}

/** Editing is limited to unformatted paragraphs followed by images; interleaved or rich content stays on the web. */
internal fun isEditableCommunityDocument(document: JsonObject?, attachments: List<CommunityAttachment>): Boolean {
    if (document == null || document.optionalText("type") != "doc" || document["content"] !is JsonArray) return false
    var sawImage = false
    val referenced = mutableListOf<String>()
    for (element in document.items("content")) {
        val node = element.obj() ?: return false
        when (node.optionalText("type")) {
            "paragraph" -> {
                if (sawImage || node["attrs"]?.obj()?.isNotEmpty() == true) return false
                if (node["content"] != null && node["content"] !is JsonArray) return false
                if (node.items("content").any { child ->
                    val text = child.obj()
                    text == null || text.optionalText("type") != "text" || text.optionalText("text") == null || text.items("marks").isNotEmpty() || text["attrs"]?.obj()?.isNotEmpty() == true
                }) return false
            }
            "image" -> {
                sawImage = true
                val attrs = node["attrs"]?.obj() ?: return false
                val id = attrs.optionalText("attachmentId") ?: return false
                if (attrs.keys.any { it !in setOf("attachmentId", "alt", "title", "width", "height") } || node.items("content").isNotEmpty()) return false
                referenced.add(id)
            }
            else -> return false
        }
    }
    return referenced.distinct().size == referenced.size && referenced.toSet() == attachments.map { it.id }.toSet()
}

internal fun editableCommunityDocument(text: String, attachments: List<CommunityAttachment>, original: JsonObject?): JsonObject {
    val originalImages = original?.items("content").orEmpty().mapNotNull { it.obj() }
        .filter { it.optionalText("type") == "image" }.associateBy { it["attrs"]?.obj()?.optionalText("attachmentId") }
    return buildJsonObject {
        put("type", "doc")
        putJsonArray("content") {
            plainCommunityDocument(text).items("content").forEach { add(it) }
            attachments.forEach { attachment ->
                add(originalImages[attachment.id] ?: buildJsonObject {
                    put("type", "image")
                    putJsonObject("attrs") {
                        put("attachmentId", attachment.id)
                        put("alt", attachment.name.take(300))
                    }
                })
            }
        }
    }
}

internal fun communityPostBody(category: String, title: String, text: String, existing: CommunityPost?, attachments: List<CommunityAttachment>): JsonObject {
    require(category in setOf("free", "suggestions"))
    require(title.trim().length in 1..160 && text.length <= 10_000 && (text.isNotBlank() || attachments.isNotEmpty()))
    require(existing == null || existing.canEditNatively && category == existing.category) { "Rich documents must be edited on the website" }
    require(attachments.size <= COMMUNITY_IMAGE_MAX_COUNT && attachments.map { it.id }.distinct().size == attachments.size)
    require(attachments.all { isCommunityAttachmentId(it.id) })
    require(attachments.sumOf { it.sizeBytes ?: 0 } <= COMMUNITY_IMAGES_TOTAL_BYTES)
    return buildJsonObject {
        if (existing == null) put("category", category)
        put("title", title.trim())
        put("contentDocument", editableCommunityDocument(text, attachments, existing?.document))
        put("contentSchemaVersion", 1)
        putJsonArray("attachmentIds") { attachments.forEach { add(JsonPrimitive(it.id)) } }
    }
}

/** Only this draft's uploaded, never submitted images may be deleted by a disposal cleanup. */
internal class CommunityUploadLedger {
    private val temporary = linkedSetOf<String>()
    private val inFlight = mutableSetOf<String>()
    private val uncertain = mutableSetOf<String>()
    fun uploaded(id: String) { temporary.add(id) }
    fun beginSubmission(ids: Collection<String>) {
        check(inFlight.isEmpty())
        inFlight.addAll(ids.filter { it in temporary })
    }
    fun rejectSubmission() { inFlight.clear() }
    fun uncertainSubmission() {
        uncertain.addAll(inFlight)
        inFlight.clear()
    }
    fun confirmSubmission(ids: Collection<String>) {
        temporary.removeAll(ids.toSet())
        uncertain.removeAll(ids.toSet())
        inFlight.clear()
    }
    fun takeSafeCleanup(ids: Collection<String>? = null): List<String> {
        val requested = ids?.toSet() ?: temporary.toSet()
        val safe = temporary.filter { it in requested && it !in inFlight && it !in uncertain }
        temporary.removeAll(safe.toSet())
        return safe
    }
}
