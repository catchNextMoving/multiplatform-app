package com.wcwdfu.cannect.feature.community

import kotlinx.serialization.json.*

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
