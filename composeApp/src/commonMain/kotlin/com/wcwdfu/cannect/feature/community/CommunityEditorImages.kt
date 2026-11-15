package com.wcwdfu.cannect.feature.community

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.ui.RemoteImage
import com.wcwdfu.cannect.core.ui.tr

@Composable
internal fun CommunityEditorImages(
    attachments: List<CommunityAttachment>, services: AppServices, locked: Boolean, uploading: Boolean,
    problem: CommunityImageProblem?, canceled: Boolean, onAdd: () -> Unit,
    onRemove: (CommunityAttachment) -> Unit, onCancelUpload: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("사진 ${attachments.size} / 5", "Photos ${attachments.size} / 5"), style = MaterialTheme.typography.titleMedium)
        Text(tr("PNG·JPG · 1장 최대 8 MB · 전체 10 MB · 본문 뒤에 사진이 표시됩니다.", "PNG/JPG · Up to 8 MB per image and 10 MB total · Photos appear after the text."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        attachments.forEach { attachment ->
            val url = if (attachment.url.startsWith('/')) services.config.baseUrl.trimEnd('/') + attachment.url else attachment.url
            RemoteImage(url, attachment.name, permittedOrigins = setOf(services.config.baseUrl, services.config.webBaseUrl))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(attachment.name, Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { onRemove(attachment) }, enabled = !locked) { Text(tr("사진 제거", "Remove photo")) }
            }
        }
        OutlinedButton(onClick = onAdd, enabled = !locked && attachments.size < COMMUNITY_IMAGE_MAX_COUNT, modifier = Modifier.fillMaxWidth()) { Text(tr("사진 추가", "Add photo")) }
        if (uploading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(tr("사진을 준비하고 업로드하고 있습니다.", "Preparing and uploading your photo."), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onCancelUpload) { Text(tr("업로드 대기 취소", "Stop waiting for upload")) }
        }
        if (canceled) Text(tr("업로드 대기를 중단했습니다. 사진을 다시 선택할 수 있습니다.", "Stopped waiting for the upload. You can select a photo again."), style = MaterialTheme.typography.bodySmall)
        problem?.let { Text(communityImageProblemMessage(it), color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun communityImageProblemMessage(problem: CommunityImageProblem): String = when (problem) {
    CommunityImageProblem.TYPE -> tr("올바른 PNG 또는 JPG 이미지를 선택해 주세요.", "Select a valid PNG or JPG image.")
    CommunityImageProblem.SIZE -> tr("이미지는 1장에 최대 8 MB까지 올릴 수 있습니다.", "Each image must be no larger than 8 MB.")
    CommunityImageProblem.DIMENSIONS -> tr("이미지는 최대 1,600만 픽셀까지 지원합니다.", "Images must be no larger than 16 million pixels.")
    CommunityImageProblem.COUNT -> tr("사진은 최대 5장까지 첨부할 수 있습니다.", "You can attach up to 5 photos.")
    CommunityImageProblem.TOTAL_SIZE -> tr("첨부한 사진의 전체 용량은 10 MB 이하여야 합니다.", "The combined size of attached photos must not exceed 10 MB.")
    CommunityImageProblem.UNKNOWN_SIZE -> tr("기존 사진의 용량을 확인할 수 없습니다. 게시글을 다시 열어 주세요.", "An existing photo's size could not be checked. Please reopen the post.")
}
