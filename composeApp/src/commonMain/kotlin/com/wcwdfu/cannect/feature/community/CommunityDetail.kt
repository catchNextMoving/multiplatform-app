package com.wcwdfu.cannect.feature.community

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.ApiException
import com.wcwdfu.cannect.core.ui.tr
import com.wcwdfu.cannect.core.ui.LocalLanguage
import com.wcwdfu.cannect.core.ui.AppBackHandler
import com.wcwdfu.cannect.core.ui.RemoteImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun CommunityDetail(repository: CommunityRepository, services: AppServices, id: String, onLogin: () -> Unit, onBack: () -> Unit) {
    val user by services.session.user.collectAsState()
    var post by remember { mutableStateOf<CommunityPost?>(null) }
    var comments by remember { mutableStateOf(emptyList<CommunityComment>()) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var mutationFailure by remember { mutableStateOf<Throwable?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var commentDialog by remember { mutableStateOf<CommentDraft?>(null) }
    var deleteTarget by remember { mutableStateOf<DeleteTarget?>(null) }
    var reportTarget by remember { mutableStateOf<CommunityReportTarget?>(null) }
    var blockTarget by remember { mutableStateOf<CommunityBlockTarget?>(null) }
    var blockedNotice by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val english = LocalLanguage.current == "en"
    LaunchedEffect(id, attempt) {
        loading = true
        failure = null
        try {
            coroutineScope {
                val loadedPost = async { repository.post(id) }
                val loadedComments = async { repository.comments(id) }
                post = loadedPost.await()
                comments = loadedComments.await()
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) {
            failure = error
            if (error is ApiException && error.status in setOf(403, 404)) {
                post = null
                comments = emptyList()
            }
        }
        finally { loading = false }
    }
    fun mutate(action: suspend () -> Unit, after: () -> Unit = {}) {
        if (busy || loading) return
        if (user == null) {
            onLogin()
            return
        }
        scope.launch {
            busy = true
            mutationFailure = null
            try {
                action()
                after()
                loading = true
                attempt++
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { mutationFailure = error }
            finally { busy = false }
        }
    }
    fun openUrl(raw: String) {
        val origin = if (raw.startsWith("/api/")) services.config.baseUrl else services.config.webBaseUrl
        val url = if (raw.startsWith('/')) origin.trimEnd('/') + raw else raw
        if (url.startsWith("https://") || url.startsWith("http://")) services.platform.openUrl(url)
    }
    val current = post
    AppBackHandler(enabled = !editing) {
        if (!busy && commentDialog == null && deleteTarget == null && reportTarget == null && blockTarget == null) onBack()
    }
    if (editing && current != null) {
        CommunityEditor(repository, services, current.category, current, onBack = {
            editing = false
            attempt++
        }) {
            post = it
            editing = false
            attempt++
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onBack, enabled = !busy) { Text(tr("목록으로", "Back to posts")) }
                TextButton(onClick = { attempt++ }, enabled = !busy && !loading) { Text(tr("새로고침", "Refresh")) }
            }
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        failure?.let { error -> item { CommunityErrorPanel(error) { attempt++ } } }
        if (current != null) {
            item {
                Text(current.localizedTitle(english), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("${current.authorName} · ${communityDate(current.createdAt)}", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("조회 ${current.views}", "${current.views} views"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                CommunityDocument(current.localizedDocument(english), current.localizedText(english), ::openUrl) { attributes ->
                    val attachment = current.attachments.firstOrNull { it.id == attributes.string("attachmentId") }
                    if (attachment != null) CommunityAttachmentImage(attachment, services, attributes.string("alt"), ::openUrl)
                    else Text(tr("첨부 이미지를 찾을 수 없습니다.", "This attached image is unavailable."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val inlineAttachments = communityDocumentAttachmentIds(current.localizedDocument(english))
            val remainingAttachments = current.attachments.filter { it.id !in inlineAttachments }
            if (remainingAttachments.isNotEmpty()) item {
                Text(tr("첨부 이미지", "Attached images"), style = MaterialTheme.typography.titleSmall)
                remainingAttachments.forEach { attachment -> CommunityAttachmentImage(attachment, services, null, ::openUrl) }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = current.reaction == "like", onClick = { mutate({ repository.reactPost(current, "like") }) }, enabled = !busy && !loading, label = { Text(tr("좋아요 ${current.likes}", "Like ${current.likes}")) })
                    FilterChip(selected = current.reaction == "dislike", onClick = { mutate({ repository.reactPost(current, "dislike") }) }, enabled = !busy && !loading, label = { Text(tr("아쉬워요 ${current.dislikes}", "Dislike ${current.dislikes}")) })
                    FilterChip(selected = current.bookmarked, onClick = { mutate({ repository.bookmark(current) }) }, enabled = !busy && !loading, label = { Text(if (current.bookmarked) tr("저장됨", "Saved") else tr("저장", "Save")) })
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { services.platform.shareText("${current.localizedTitle(english)}\n${services.config.webBaseUrl.trimEnd('/')}/community/${current.category}/${current.id}") }) { Text(tr("공유", "Share")) }
                    if (current.isAuthor || user?.accountId == current.authorId) {
                        TextButton(onClick = {
                            if (current.canEditNatively) editing = true
                            else openUrl("${services.config.webBaseUrl.trimEnd('/')}/community/${current.category}/${current.id}/edit")
                        }, enabled = !busy && !loading) { Text(if (current.canEditNatively) tr("수정", "Edit") else tr("웹에서 서식 편집", "Edit formatting on web")) }
                        TextButton(onClick = { deleteTarget = DeleteTarget(current.id, true) }, enabled = !busy && !loading) { Text(tr("삭제", "Delete"), color = MaterialTheme.colorScheme.error) }
                    } else {
                        TextButton(onClick = { if (user == null) onLogin() else reportTarget = CommunityReportTarget(current.id, true) }, enabled = !busy && !loading) { Text(tr("신고", "Report")) }
                        TextButton(onClick = { if (user == null) onLogin() else blockTarget = CommunityBlockTarget(current.authorId, current.authorName, true) }, enabled = !busy && !loading && current.authorId.isNotBlank()) { Text(tr("작성자 차단", "Block author")) }
                    }
                }
            }
            mutationFailure?.let { error -> item { CommunityErrorPanel(error) } }
            if (blockedNotice) item { Text(tr("작성자를 차단했습니다. 차단 관리에서 해제할 수 있습니다.", "Author blocked. You can unblock them from Blocked users."), color = MaterialTheme.colorScheme.primary) }
            item {
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(tr("댓글 ${comments.count { !it.deleted }}", "Comments ${comments.count { !it.deleted }}"), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { if (user == null) onLogin() else commentDialog = CommentDraft() }, enabled = !busy && !loading) { Text(tr("댓글 쓰기", "Add comment")) }
                }
            }
            if (comments.isEmpty() && !loading) item { Text(tr("첫 댓글을 남겨보세요.", "Start the conversation."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(comments, key = { it.id }) { comment ->
                CommunityCommentCard(comment, isOwner = comment.isAuthor || user?.accountId == comment.authorId, enabled = !busy && !loading,
                    onReply = { if (user == null) onLogin() else commentDialog = CommentDraft(parentId = comment.id, replyTo = comment.authorName) },
                    onEdit = { commentDialog = CommentDraft(existing = comment, content = comment.content) },
                    onDelete = { deleteTarget = DeleteTarget(comment.id, false) },
                    onReport = { if (user == null) onLogin() else reportTarget = CommunityReportTarget(comment.id, false) },
                    onBlock = { if (user == null) onLogin() else blockTarget = CommunityBlockTarget(comment.authorId, comment.authorName) },
                    onReact = { reaction -> mutate({ repository.reactComment(comment, reaction) }) })
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    commentDialog?.let { draft ->
        CommunityCommentDialog(draft, busy, mutationFailure, onDismiss = { if (!busy) commentDialog = null }) { content ->
            mutate({ repository.saveComment(id, content, draft.parentId, draft.existing) }, after = { commentDialog = null })
        }
    }
    deleteTarget?.let { target ->
        AlertDialog(onDismissRequest = { if (!busy) deleteTarget = null }, title = { Text(tr("삭제할까요?", "Delete this item?")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("삭제한 내용은 되돌릴 수 없습니다.", "This action cannot be undone."))
                    mutationFailure?.let { CommunityErrorPanel(it) }
                }
            },
            confirmButton = { TextButton(onClick = {
                mutate({ if (target.post) repository.deletePost(target.id) else repository.deleteComment(target.id) }, after = {
                    deleteTarget = null
                    if (target.post) onBack()
                })
            }, enabled = !busy) { Text(tr("삭제", "Delete")) } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }, enabled = !busy) { Text(tr("취소", "Cancel")) } })
    }
    reportTarget?.let { target -> CommunityReportDialog(repository, target, onDismiss = { reportTarget = null }) }
    blockTarget?.let { target ->
        CommunityBlockDialog(repository, target, onDismiss = { blockTarget = null }, onBlocked = {
            blockTarget = null
            if (target.isPostAuthor) onBack()
            else {
                blockedNotice = true
                attempt++
            }
        })
    }
}

private data class DeleteTarget(val id: String, val post: Boolean)

@Composable
private fun CommunityAttachmentImage(attachment: CommunityAttachment, services: AppServices, alt: String?, openUrl: (String) -> Unit) {
    val url = if (attachment.url.startsWith('/')) services.config.baseUrl.trimEnd('/') + attachment.url else attachment.url
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        RemoteImage(url, alt?.takeIf(String::isNotBlank) ?: attachment.name,
            permittedOrigins = setOf(services.config.baseUrl, services.config.webBaseUrl))
        TextButton(onClick = { openUrl(attachment.url) }) { Text(tr("원본 이미지 열기", "Open original image")) }
    }
}
