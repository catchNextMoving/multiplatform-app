package com.wcwdfu.cannect.feature.community

import com.wcwdfu.cannect.core.items
import com.wcwdfu.cannect.core.optionalText
import kotlinx.serialization.json.*

/** Only documents that survive plain text editing without losing formatting can use the native editor. */
internal fun isPlainCommunityDocument(document: JsonObject?): Boolean {
    if (document == null || document.optionalText("type") != "doc" || document["content"] !is JsonArray) return false
    return document.items("content").all { item ->
        val paragraph = item.obj() ?: return@all false
        paragraph.optionalText("type") == "paragraph" && paragraph["attrs"] == null && paragraph.items("content").all { child ->
            val text = child.obj()
            text != null && text.optionalText("type") == "text" && text["attrs"] == null && text.items("marks").isEmpty()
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

internal fun communityDocumentPlainText(document: JsonObject): String = document.items("content").filter { it.obj()?.optionalText("type") == "paragraph" }.joinToString("\n") { paragraph ->
    paragraph.obj()?.items("content")?.joinToString("") { it.obj()?.optionalText("text").orEmpty() }.orEmpty()
}

internal fun communityDocumentAttachmentIds(document: JsonObject?): Set<String> {
    val ids = mutableSetOf<String>()
    fun visit(node: JsonObject, depth: Int) {
        if (depth > 20) return
        if (node.optionalText("type") == "image") node["attrs"]?.obj()?.optionalText("attachmentId")?.let { ids.add(it) }
        node.items("content").forEach { it.obj()?.let { child -> visit(child, depth + 1) } }
    }
    if (document != null) visit(document, 0)
    return ids
}
