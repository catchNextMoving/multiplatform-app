package com.wcwdfu.cannect.feature.community

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal enum class CommunityReportReason(val korean: String, val english: String) {
    SPAM("스팸·광고", "Spam or advertising"),
    HARASSMENT("괴롭힘·개인 공격", "Harassment"),
    HATE("혐오·차별", "Hate or discrimination"),
    SEXUAL_CONTENT("성적 콘텐츠", "Sexual content"),
    VIOLENCE("폭력·위협", "Violence or threats"),
    ILLEGAL_CONTENT("불법 콘텐츠", "Illegal content"),
    OTHER("기타", "Other"),
}

internal data class CommunityReportTarget(val id: String, val isPost: Boolean)
internal data class CommunityBlockTarget(val id: String, val name: String, val isPostAuthor: Boolean = false)
internal data class BlockedCommunityUser(val id: String, val name: String, val createdAt: String)
internal data class CommunityBlockPage(val users: List<BlockedCommunityUser>, val page: Int, val totalPages: Int, val totalItems: Int)

internal fun reportCommunityBody(reason: CommunityReportReason, description: String): JsonObject {
    require(description.length <= 2000)
    return buildJsonObject {
        put("reason", reason.name)
        description.trim().takeIf(String::isNotEmpty)?.let { put("description", it) }
    }
}

internal fun parseCommunityBlocks(value: JsonElement): CommunityBlockPage {
    val data = requireNotNull(value.obj()) { "Invalid block list" }
    val users = data.elements("items").map { item ->
        val entry = requireNotNull(item.obj())
        val user = requireNotNull(entry["user"]?.obj())
        BlockedCommunityUser(requireNotNull(user.string("id")), user.string("name").orEmpty(), entry.string("createdAt").orEmpty())
    }
    return CommunityBlockPage(users, data.number("page").coerceAtLeast(1), data.number("totalPages"), data.number("totalItems"))
}

@Composable
internal fun CommunityReportDialog(repository: CommunityRepository, target: CommunityReportTarget, onDismiss: () -> Unit) {
    var reasonName by rememberSaveable(target) { mutableStateOf(CommunityReportReason.SPAM.name) }
    var description by rememberSaveable(target) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (completed) tr("신고가 접수되었습니다", "Report received") else tr("콘텐츠 신고", "Report content")) },
        text = {
            if (completed) Text(tr("신고 내용을 검토하겠습니다. 필요하면 작성자를 차단할 수 있습니다.", "We will review your report. You can also block the author if needed."))
            else Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("이 콘텐츠를 신고하는 이유를 선택해 주세요.", "Choose the reason for reporting this content."))
                CommunityReportReason.entries.forEach { reason ->
                    Row(Modifier.fillMaxWidth().selectable(selected = reasonName == reason.name, enabled = !saving,
                        role = Role.RadioButton, onClick = { reasonName = reason.name }).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioButton(selected = reasonName == reason.name, onClick = null, enabled = !saving)
                        Text(tr(reason.korean, reason.english))
                    }
                }
                OutlinedTextField(value = description, onValueChange = { if (it.length <= 2000) description = it }, enabled = !saving,
                    label = { Text(tr("추가 설명 (선택)", "Additional details (optional)")) }, minLines = 2, maxLines = 5,
                    supportingText = { Text("${description.length} / 2,000") })
                failure?.let { CommunityErrorPanel(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (completed) onDismiss()
                else if (!saving) scope.launch {
                    saving = true
                    failure = null
                    try {
                        repository.report(target, CommunityReportReason.valueOf(reasonName), description)
                        completed = true
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (error: Exception) { failure = error }
                    finally { saving = false }
                }
            }, enabled = !saving) { Text(if (completed) tr("확인", "Done") else if (saving) tr("접수 중…", "Sending…") else tr("신고 접수", "Send report")) }
        },
        dismissButton = { if (!completed) TextButton(onClick = onDismiss, enabled = !saving) { Text(tr("취소", "Cancel")) } })
}

@Composable
internal fun CommunityBlockDialog(repository: CommunityRepository, target: CommunityBlockTarget, onDismiss: () -> Unit, onBlocked: () -> Unit) {
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(tr("작성자를 차단할까요?", "Block this author?")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("${target.name}님의 게시글과 댓글을 숨깁니다. 차단 목록에서 언제든 해제할 수 있습니다.", "Posts and comments from ${target.name} will be hidden. You can unblock them from your blocked list."))
                failure?.let { CommunityErrorPanel(it) }
            }
        },
        confirmButton = { TextButton(onClick = {
            if (!saving) scope.launch {
                saving = true
                failure = null
                try {
                    repository.block(target.id)
                    onBlocked()
                } catch (cancel: CancellationException) { throw cancel }
                catch (error: Exception) { failure = error }
                finally { saving = false }
            }
        }, enabled = !saving) { Text(if (saving) tr("차단 중…", "Blocking…") else tr("차단", "Block")) } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text(tr("취소", "Cancel")) } })
}
