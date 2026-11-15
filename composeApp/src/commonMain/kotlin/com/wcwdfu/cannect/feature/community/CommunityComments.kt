package com.wcwdfu.cannect.feature.community

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ui.tr
import com.wcwdfu.cannect.core.ui.LeaveGuard
import com.wcwdfu.cannect.core.ui.rememberLeaveNavigation

internal data class CommentDraft(val parentId: String? = null, val replyTo: String? = null, val existing: CommunityComment? = null, val content: String = "")

@Composable
internal fun CommunityCommentCard(
    comment: CommunityComment, isOwner: Boolean, enabled: Boolean, onReply: () -> Unit,
    onEdit: () -> Unit, onDelete: () -> Unit, onReact: (String) -> Unit, onReport: () -> Unit, onBlock: () -> Unit,
) {
    Surface(Modifier.fillMaxWidth().padding(start = if (comment.depth > 0) 20.dp else 0.dp), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (comment.deleted) Text(tr("삭제된 댓글입니다.", "This comment was deleted."), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else {
                Text(comment.authorName, style = MaterialTheme.typography.labelLarge)
                Text(comment.content, style = MaterialTheme.typography.bodyMedium)
                Text(communityDate(comment.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(selected = comment.reaction == "like", onClick = { onReact("like") }, enabled = enabled, label = { Text(tr("좋아요 ${comment.likes}", "Like ${comment.likes}")) })
                    FilterChip(selected = comment.reaction == "dislike", onClick = { onReact("dislike") }, enabled = enabled, label = { Text(tr("아쉬워요 ${comment.dislikes}", "Dislike ${comment.dislikes}")) })
                    if (comment.depth == 0) TextButton(onClick = onReply, enabled = enabled) { Text(tr("답글", "Reply")) }
                    if (isOwner) {
                        TextButton(onClick = onEdit, enabled = enabled) { Text(tr("수정", "Edit")) }
                        TextButton(onClick = onDelete, enabled = enabled) { Text(tr("삭제", "Delete")) }
                    } else {
                        TextButton(onClick = onReport, enabled = enabled) { Text(tr("신고", "Report")) }
                        TextButton(onClick = onBlock, enabled = enabled && comment.authorId.isNotBlank()) { Text(tr("차단", "Block")) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CommunityCommentDialog(draft: CommentDraft, saving: Boolean, failure: Throwable?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable(draft) { mutableStateOf(draft.content) }
    val leave = rememberLeaveNavigation()
    LeaveGuard(enabled = { saving || text != draft.content }, message = tr("이동하면 저장하지 않은 댓글이 사라집니다. 이동할까요?", "Leaving will discard your unsaved comment. Continue?"))
    AlertDialog(onDismissRequest = { if (!saving) leave(onDismiss) },
        title = { Text(if (draft.existing != null) tr("댓글 수정", "Edit comment") else if (draft.parentId != null) tr("답글 쓰기", "Reply") else tr("댓글 쓰기", "Add comment")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                draft.replyTo?.let { Text(tr("${it}님에게 답글", "Replying to $it"), style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(value = text, onValueChange = { if (it.length <= 2000) text = it }, enabled = !saving,
                    minLines = 3, maxLines = 8, label = { Text(tr("내용", "Message")) }, supportingText = { Text("${text.length} / 2,000") })
                failure?.let { CommunityErrorPanel(it) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank() && !saving) { Text(if (saving) tr("저장 중…", "Saving…") else tr("저장", "Save")) } },
        dismissButton = { TextButton(onClick = { leave(onDismiss) }, enabled = !saving) { Text(tr("취소", "Cancel")) } })
}
