package com.wcwdfu.cannect.feature.community

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ApiException
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.ui.*
import kotlinx.coroutines.*

@Composable
internal fun CommunityEditor(
    repository: CommunityRepository, services: AppServices, initialCategory: String, existing: CommunityPost?,
    onBack: () -> Unit, onSaved: (CommunityPost) -> Unit,
) {
    var title by rememberSaveable(existing?.id) { mutableStateOf(existing?.title.orEmpty()) }
    var body by rememberSaveable(existing?.id) { mutableStateOf(existing?.document?.let(::communityDocumentPlainText).orEmpty()) }
    var category by rememberSaveable(existing?.id) { mutableStateOf(initialCategory.takeIf { it == "suggestions" } ?: "free") }
    var attachments by remember(existing?.id) { mutableStateOf(existing?.attachments.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var uploadJob by remember { mutableStateOf<Job?>(null) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var imageProblem by remember { mutableStateOf<CommunityImageProblem?>(null) }
    var uploadCanceled by remember { mutableStateOf(false) }
    var cleanupWarning by remember { mutableStateOf(false) }
    var uncertainSubmission by remember { mutableStateOf(false) }
    var linkFailed by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ledger = remember(existing?.id) { CommunityUploadLedger() }
    val uploaderAccountId = remember(existing?.id) { services.session.user.value?.accountId }
    var disposed by remember { mutableStateOf(false) }
    val originalBody = existing?.document?.let(::communityDocumentPlainText).orEmpty()
    val originalAttachments = existing?.attachments.orEmpty().map { it.id }
    val leave = rememberLeaveNavigation()
    val locked = saving || uploading
    LeaveGuard(enabled = { !saved && (saving || uploading || title != existing?.title.orEmpty() || body != originalBody || attachments.map { it.id } != originalAttachments) })
    AppBackHandler { if (!saving) leave(onBack) }

    fun cleanTemporary(ids: List<String>) {
        ids.forEach { id ->
            services.scope.launch {
                // A new account must never inherit cleanup work from a previous editor session.
                if (uploaderAccountId == null || services.session.user.value?.accountId != uploaderAccountId) return@launch
                try { withTimeout(15_000) { repository.deleteTemporaryImage(id) } }
                catch (timeout: TimeoutCancellationException) { if (!disposed) cleanupWarning = true }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { if (!disposed) cleanupWarning = true }
            }
        }
    }
    DisposableEffect(repository, ledger) {
        onDispose {
            disposed = true
            cleanTemporary(ledger.takeSafeCleanup())
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TextButton(onClick = { leave(onBack) }, enabled = !saving) { Text(tr("뒤로", "Back")) }
        Text(if (existing == null) tr("생각을 나누세요", "Share your thoughts") else tr("게시글 수정", "Edit post"), style = MaterialTheme.typography.headlineMedium)
        if (existing == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = category == "free", onClick = { category = "free" }, enabled = !locked && !uncertainSubmission, label = { Text(tr("자유게시판", "Discussion")) })
            FilterChip(selected = category == "suggestions", onClick = { category = "suggestions" }, enabled = !locked && !uncertainSubmission, label = { Text(tr("건의사항", "Suggestions")) })
        }
        OutlinedTextField(value = title, onValueChange = { if (it.length <= 160) title = it }, modifier = Modifier.fillMaxWidth(), enabled = !saving && !uncertainSubmission,
            label = { Text(tr("제목", "Title")) }, supportingText = { Text("${title.length} / 160") }, singleLine = true)
        OutlinedTextField(value = body, onValueChange = { if (it.length <= 10_000) body = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp), enabled = !saving && !uncertainSubmission,
            label = { Text(tr("내용", "Message")) }, supportingText = { Text("${body.length} / 10,000") }, minLines = 8)
        CommunityEditorImages(attachments, services, locked || uncertainSubmission, uploading, imageProblem, uploadCanceled,
            onAdd = {
                if (!saving && !uploading && !uncertainSubmission) {
                    uploading = true
                    imageProblem = null
                    uploadCanceled = false
                    failure = null
                    uploadJob = scope.launch {
                        try {
                            val image = services.platform.pickImage() ?: return@launch
                            imageProblem = validateCommunityImage(image, attachments)
                            if (imageProblem != null) return@launch
                            val uploaded = repository.uploadImage(image)
                            ledger.uploaded(uploaded.id)
                            attachments = attachments + uploaded
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (error: Exception) { failure = error }
                        finally { uploading = false }
                    }
                }
            },
            onRemove = { attachment ->
                if (!saving && !uploading && !uncertainSubmission) {
                    attachments = attachments.filterNot { it.id == attachment.id }
                    // Existing attachments are only removed by a successful post PATCH, never by this DELETE.
                    cleanTemporary(ledger.takeSafeCleanup(listOf(attachment.id)))
                    imageProblem = null
                }
            },
            onCancelUpload = {
                uploadCanceled = true
                uploadJob?.cancel()
            })
        if (cleanupWarning) Text(tr("일부 임시 이미지의 정리를 확인하지 못했습니다. 게시글에 등록되지 않은 이미지는 서버 정리 대상입니다.", "Cleanup of some temporary images could not be confirmed. Unpublished images are eligible for server cleanup."), style = MaterialTheme.typography.bodySmall)
        Text(tr("개인정보와 거래소 API 키는 게시하지 마세요.", "Do not include personal information or exchange API keys."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(tr("법령·약관·운영 정책을 위반하거나 타인의 권리를 침해하면 서비스 이용이 제한될 수 있습니다.", "Use of the service may be restricted for violating laws, terms, operating policies, or other people's rights."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { linkFailed = !services.platform.openUrl(services.config.webBaseUrl.trimEnd('/') + "/terms") }) { Text(tr("이용약관 확인", "Read terms of service")) }
        if (linkFailed) Text(tr("약관 링크를 열지 못했습니다. 브라우저를 확인해 주세요.", "Could not open the terms. Please check your browser."), color = MaterialTheme.colorScheme.error)
        failure?.let { CommunityErrorPanel(it) }
        if (uncertainSubmission) {
            Text(tr("저장 결과를 확인하지 못했습니다. 중복 등록을 막기 위해 다시 전송하지 않습니다. 게시판에서 저장 여부를 먼저 확인해 주세요.", "The save result could not be confirmed. To prevent duplicates, this draft will not be resubmitted. Check the post list first."), color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { leave(onBack) }, modifier = Modifier.fillMaxWidth()) { Text(tr("닫고 게시글 확인", "Close and check posts")) }
        }
        Button(onClick = {
            if (!saving && !uploading && !uncertainSubmission) {
                // Validate before reserving images; after the request starts, an unknown result must protect them.
                try { communityPostBody(category, title, body, existing, attachments) }
                catch (error: Exception) {
                    failure = error
                    return@Button
                }
                saving = true
                failure = null
                val submittedAttachments = attachments.toList()
                ledger.beginSubmission(submittedAttachments.map { it.id })
                scope.launch {
                    try {
                        val post = repository.savePost(category, title, body, existing, submittedAttachments)
                        ledger.confirmSubmission(submittedAttachments.map { it.id })
                        saved = true
                        onSaved(post)
                    } catch (cancel: CancellationException) {
                        ledger.uncertainSubmission()
                        throw cancel
                    } catch (error: Exception) {
                        failure = error
                        if (error is ApiException && error.status in 400..499 && error.status != 408) ledger.rejectSubmission()
                        else {
                            ledger.uncertainSubmission()
                            uncertainSubmission = true
                        }
                    } finally { saving = false }
                }
            }
        }, enabled = !locked && !uncertainSubmission && title.isNotBlank() && (body.isNotBlank() || attachments.isNotEmpty()), modifier = Modifier.fillMaxWidth()) {
            Text(if (saving) tr("저장 중…", "Saving…") else tr("게시글 저장", "Save post"))
        }
    }
}
