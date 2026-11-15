package com.wcwdfu.cannect.feature.community

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonObject

@Composable
internal fun CommunityDocument(document: JsonObject?, fallback: String, openUrl: (String) -> Unit, renderImage: @Composable (JsonObject) -> Unit) {
    // Web editor colors are authored on white; retain that canvas for legible explicit colors.
    val rich = document != null && !isPlainCommunityDocument(document)
    Surface(color = if (rich) Color.White else Color.Transparent,
        contentColor = if (rich) Color(0xFF17202E) else MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.medium) {
        SelectionContainer {
            Column(Modifier.fillMaxWidth().padding(if (rich) 14.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (document == null) Text(fallback, style = MaterialTheme.typography.bodyLarge)
                else document.elements("content").forEach { it.obj()?.let { node -> DocumentNode(node, openUrl, renderImage, 0) } }
            }
        }
    }
}

@Composable
private fun DocumentNode(node: JsonObject, openUrl: (String) -> Unit, renderImage: @Composable (JsonObject) -> Unit, depth: Int) {
    if (depth > 20) return
    val children = node.elements("content").mapNotNull { it.obj() }
    when (node.string("type")) {
        "paragraph", "heading" -> {
            val textStyle = if (node.string("type") == "heading") when (node["attrs"]?.obj()?.number("level")) {
                1 -> MaterialTheme.typography.headlineMedium
                2 -> MaterialTheme.typography.headlineSmall
                else -> MaterialTheme.typography.titleLarge
            } else MaterialTheme.typography.bodyLarge
            val alignment = when (node["attrs"]?.obj()?.string("textAlign")) {
                "center" -> TextAlign.Center
                "right" -> TextAlign.End
                "justify" -> TextAlign.Justify
                else -> TextAlign.Start
            }
            Text(buildAnnotatedString { appendDocumentText(node, openUrl) }, modifier = Modifier.fillMaxWidth(), style = textStyle, textAlign = alignment)
        }
        "bulletList", "orderedList" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            children.forEachIndexed { index, child ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (node.string("type") == "orderedList") "${index + 1}." else "•")
                    Column(Modifier.weight(1f)) { DocumentNode(child, openUrl, renderImage, depth + 1) }
                }
            }
        }
        "blockquote" -> Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { children.forEach { DocumentNode(it, openUrl, renderImage, depth + 1) } }
        }
        "horizontalRule" -> HorizontalDivider()
        "table" -> Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            children.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    row.elements("content").mapNotNull { it.obj() }.forEach { cell ->
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                            Column(Modifier.width(160.dp).padding(10.dp)) { DocumentNode(cell, openUrl, renderImage, depth + 1) }
                        }
                    }
                }
            }
        }
        "image" -> node["attrs"]?.obj()?.let { renderImage(it) }
        else -> children.forEach { DocumentNode(it, openUrl, renderImage, depth + 1) }
    }
}

private fun AnnotatedString.Builder.appendDocumentText(node: JsonObject, openUrl: (String) -> Unit) {
    if (node.string("type") == "text") {
        val marks = node.elements("marks").mapNotNull { it.obj() }
        val types = marks.mapNotNull { it.string("type") }
        val decorations = buildList {
            if ("underline" in types) add(TextDecoration.Underline)
            if ("strike" in types) add(TextDecoration.LineThrough)
        }
        val style = SpanStyle(
            fontWeight = if ("bold" in types) FontWeight.Bold else null,
            fontStyle = if ("italic" in types) FontStyle.Italic else null,
            textDecoration = if (decorations.isEmpty()) null else TextDecoration.combine(decorations),
            color = markColor(marks.firstOrNull { it.string("type") == "textColor" }),
            background = markColor(marks.firstOrNull { it.string("type") == "backgroundColor" }),
            fontSize = marks.firstOrNull { it.string("type") == "fontSize" }?.get("attrs")?.obj()?.string("size")?.removeSuffix("px")?.toIntOrNull()?.coerceIn(12, 32)?.sp ?: androidx.compose.ui.unit.TextUnit.Unspecified,
        )
        val url = marks.firstOrNull { it.string("type") == "link" }?.get("attrs")?.obj()?.string("href")
        withStyle(style) {
            if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
                withLink(LinkAnnotation.Clickable(url, linkInteractionListener = { openUrl(url) })) { append(node.string("text").orEmpty()) }
            } else append(node.string("text").orEmpty())
        }
    } else node.elements("content").forEach { it.obj()?.let { child -> appendDocumentText(child, openUrl) } }
}

private fun markColor(mark: JsonObject?): Color {
    val hex = mark?.get("attrs")?.obj()?.string("color")?.removePrefix("#") ?: return Color.Unspecified
    if (hex.length != 6) return Color.Unspecified
    return hex.toLongOrNull(16)?.let { Color(0xFF000000L or it) } ?: Color.Unspecified
}
