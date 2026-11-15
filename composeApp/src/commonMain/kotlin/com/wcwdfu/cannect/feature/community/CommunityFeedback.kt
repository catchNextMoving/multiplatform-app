package com.wcwdfu.cannect.feature.community

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ApiException
import com.wcwdfu.cannect.core.ui.tr

@Composable
internal fun CommunityErrorPanel(error: Throwable, retry: (() -> Unit)? = null) {
    val apiError = error as? ApiException
    val message = when (apiError?.code) {
        "COMMUNITY_SELF_BLOCK_NOT_ALLOWED" -> tr("자신의 계정은 차단할 수 없습니다.", "You cannot block your own account.")
        "COMMUNITY_USER_NOT_FOUND" -> tr("사용자를 찾을 수 없습니다. 탈퇴한 계정일 수 있습니다.", "This user could not be found. Their account may have been deleted.")
        "COMMUNITY_INVALID_REQUEST" -> tr("입력 내용을 확인해 주세요.", "Please check the information you entered.")
        "COMMUNITY_ATTACHMENT_COUNT_EXCEEDED" -> tr("사진은 최대 5장까지 첨부할 수 있습니다.", "You can attach up to 5 photos.")
        "COMMUNITY_IMAGE_TOO_LARGE", "COMMUNITY_ATTACHMENT_TOTAL_SIZE_EXCEEDED" -> tr("사진 용량이 서버 제한을 초과했습니다. 사진을 줄이거나 작은 파일을 선택해 주세요.", "The images exceed the server's size limit. Remove a photo or choose a smaller file.")
        "COMMUNITY_IMAGE_TYPE_UNSUPPORTED" -> tr("지원하지 않는 이미지입니다. 올바른 PNG 또는 JPG 파일을 선택해 주세요.", "This image is not supported. Select a valid PNG or JPG file.")
        "COMMUNITY_ATTACHMENT_NOT_FOUND", "COMMUNITY_IMAGE_NOT_FOUND" -> tr("첨부 이미지를 찾을 수 없습니다. 게시글을 다시 열거나 사진을 다시 추가해 주세요.", "An attached image could not be found. Reopen the post or add the photo again.")
        "COMMUNITY_ATTACHMENT_IN_USE" -> tr("이미 게시글에 연결된 사진입니다. 게시글의 저장 여부를 먼저 확인해 주세요.", "This photo is already attached to a post. Check whether the post was saved first.")
        else -> when (apiError?.status) {
            401 -> tr("로그인이 만료되었습니다. 다시 로그인해 주세요.", "Your session expired. Please sign in again.")
            403 -> tr("이 작업을 할 권한이 없습니다.", "You do not have permission for this action.")
            404 -> tr("게시글을 찾을 수 없습니다. 삭제되었을 수 있습니다.", "This post could not be found. It may have been removed.")
            429 -> tr("요청이 많습니다. 잠시 후 다시 시도해 주세요.", "Too many requests. Please try again shortly.")
            else -> tr("요청을 완료하지 못했습니다. 연결을 확인하고 다시 시도해 주세요.", "Could not complete the request. Check your connection and try again.")
        }
    }
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(message, color = MaterialTheme.colorScheme.onErrorContainer)
            if (retry != null) TextButton(onClick = retry) { Text(tr("다시 시도", "Try again")) }
        }
    }
}
