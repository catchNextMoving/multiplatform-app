package com.wcwdfu.cannect.feature.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.AccountDeletionError
import com.wcwdfu.cannect.core.AccountDeletionPhase
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.ui.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun AccountDeletionSection(services: AppServices, enabled: Boolean) {
    val user by services.session.user.collectAsState()
    val deletion by services.session.accountDeletion.collectAsState()
    val failure by services.session.deletionError.collectAsState()
    val checking by services.session.checkingDeletion.collectAsState()
    val pending by services.session.pendingAuthorization.collectAsState()
    val scope = rememberCoroutineScope()
    var confirm by remember(user?.accountId ?: user?.email) { mutableStateOf(false) }
    var forget by remember { mutableStateOf(false) }
    var supportFailed by remember { mutableStateOf(false) }

    LaunchedEffect(deletion?.phase, deletion?.errorCode) {
        if (deletion?.phase != AccountDeletionPhase.PENDING || deletion?.errorCode != null) return@LaunchedEffect
        while (true) { delay(10_000); services.session.refreshAccountDeletionStatus() }
    }

    if (deletion != null || pending == "account_deletion" || failure != null) AccountCard {
        val status = deletion
        if (status != null) {
            Text(when (status.phase) {
                AccountDeletionPhase.PENDING -> tr("계정 삭제가 접수되었습니다", "Account deletion requested")
                AccountDeletionPhase.COMPLETED -> tr("계정 삭제가 완료되었습니다", "Account deletion completed")
                AccountDeletionPhase.UNCONFIRMED -> tr("삭제 접수 여부를 확인하지 못했습니다", "Deletion request could not be confirmed")
            }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(when (status.phase) {
                AccountDeletionPhase.PENDING -> tr("계정 접근은 중단되었으며 데이터 삭제 처리가 진행 중입니다. 접수는 삭제 완료와 다릅니다. 접수증을 이 기기에 보관하여 처리 상태를 확인합니다.", "Account access has stopped while data deletion is processed. Acceptance is not completion. A receipt stored on this device lets you check progress.")
                AccountDeletionPhase.COMPLETED -> tr("서버에서 삭제 완료 상태를 확인했습니다. 이 기기에 남은 처리 접수증은 아래에서 지울 수 있습니다.", "The server confirmed completion. You can remove the receipt stored on this device below.")
                AccountDeletionPhase.UNCONFIRMED -> tr("기기 로그인 정보는 정리했지만 서버의 삭제 접수 여부를 확인하지 못했습니다. 중복 요청 대신 고객지원에 처리 상태를 문의해 주세요.", "Device sign-in data was cleared, but deletion acceptance could not be confirmed. Contact support to confirm the outcome before requesting again.")
            })
            if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
            status.errorCode?.let { code -> Text(when (code) {
                "ACCOUNT_DELETION_RECEIPT_NOT_FOUND" -> tr("이 접수증으로 상태를 조회할 수 없습니다. 삭제 완료를 의미하지는 않습니다. 고객지원에 문의해 주세요.", "This receipt could not be found. That does not confirm deletion. Contact support.")
                "ACCOUNT_DELETION_RECEIPT_STORAGE_FAILED" -> tr("접수증을 기기에 저장하지 못했습니다. 앱을 닫기 전에 고객지원에 문의해 주세요.", "The receipt could not be saved on this device. Contact support before closing the app.")
                else -> tr("최신 처리 상태를 확인하지 못했습니다. 네트워크를 확인한 뒤 다시 조회해 주세요.", "The latest status could not be checked. Check your connection and retry.")
            }, color = MaterialTheme.colorScheme.error) }
            if (status.phase != AccountDeletionPhase.UNCONFIRMED) TextButton(enabled = !checking, onClick = { scope.launch { services.session.refreshAccountDeletionStatus() } }) { Text(tr("처리 상태 다시 확인", "Check status again")) }
            TextButton(onClick = { forget = true }, enabled = !checking) { Text(tr("이 기기의 접수증 지우기", "Remove this device's receipt")) }
        } else if (pending == "account_deletion") {
            Text(tr("Google 계정 재확인 대기", "Waiting for Google account confirmation"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(tr("브라우저에서 현재 캐넥트 계정에 연결된 Google 계정을 선택해 주세요. 확인 후 앱으로 돌아오면 삭제 요청을 보냅니다.", "Select the Google account linked to your current Cannect account in the browser. The deletion request is sent after returning to the app."))
            TextButton(onClick = services.session::cancelPendingAuthorization, enabled = enabled) { Text(tr("재확인 요청 취소", "Cancel confirmation")) }
        }
        failure?.let { error ->
            Text(deletionErrorText(error), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { services.session.dismissDeletionError() }) { Text(tr("안내 닫기", "Dismiss")) }
        }
        TextButton(onClick = { supportFailed = !services.platform.openUrl("mailto:support@catchnexttrading.com?subject=Account%20deletion%20support") }) { Text(tr("삭제 관련 고객지원", "Contact deletion support")) }
        if (supportFailed) Text("support@catchnexttrading.com", style = MaterialTheme.typography.bodySmall)
    }

    if (user != null && deletion == null && pending != "account_deletion") AccountCard {
        Text(tr("계정 삭제", "Delete account"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(tr("Google 계정을 다시 확인한 뒤 계정 및 연결 데이터의 삭제를 요청할 수 있습니다. 별도 정책 확인이 필요한 계정은 고객지원 안내가 표시됩니다.", "Reconfirm your Google account to request deletion of your account and associated data. Accounts requiring a policy review will be directed to support."), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { confirm = true }, enabled = enabled) { Text(tr("계정 삭제 요청", "Request account deletion")) }
    }

    if (confirm) DeleteAccountConfirmation(
        onDismiss = { confirm = false },
        onConfirm = { confirm = false; services.session.beginAccountDeletion("DELETE_MY_ACCOUNT") },
        onPrivacy = { services.platform.openUrl(services.config.webBaseUrl.trimEnd('/') + "/privacy") },
    )
    if (forget) AlertDialog(
        onDismissRequest = { forget = false }, title = { Text(tr("기기의 접수증을 지울까요?", "Remove the local receipt?")) },
        text = { Text(tr("기기에서 처리 상태를 다시 조회할 수 없게 됩니다. 서버의 계정 삭제 요청을 취소하거나 되돌리는 동작은 아닙니다.", "You will no longer be able to check this request from this device. Removing the receipt does not cancel or reverse deletion on the server.")) },
        confirmButton = { TextButton(onClick = { forget = false; scope.launch { services.session.forgetAccountDeletionReceipt() } }) { Text(tr("접수증 지우기", "Remove receipt")) } },
        dismissButton = { TextButton(onClick = { forget = false }) { Text(tr("계속 보관", "Keep receipt")) } },
    )
}

@Composable
private fun DeleteAccountConfirmation(onDismiss: () -> Unit, onConfirm: () -> Unit, onPrivacy: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(tr("계정 삭제를 요청할까요?", "Request account deletion?")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Google 계정 재확인이 완료되면 삭제 요청을 전송합니다. 접수 즉시 계정 접근이 중단되며 데이터 삭제는 별도로 처리됩니다. 완료 여부는 접수증으로 확인합니다.", "After Google account confirmation, a deletion request is sent. Access stops when accepted; data deletion is processed separately. Use the receipt to confirm completion."))
                Text(tr("Google에서 계정을 다시 선택하고 동의하는 절차입니다. 비밀번호를 반드시 다시 입력하는 절차는 아닙니다.", "Google will ask you to select your account and grant consent. This does not necessarily require re-entering your password."), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onPrivacy) { Text(tr("개인정보처리방침 확인 ↗", "Read the privacy policy ↗")) }
                OutlinedTextField(value = text, onValueChange = { text = it.take(32) }, label = { Text("DELETE_MY_ACCOUNT") }, supportingText = { Text(tr("위 문구를 정확히 입력해 주세요.", "Type the exact phrase above.")) }, singleLine = true)
                Row {
                    val confirmationLabel = tr("현재 로그인한 계정의 삭제 요청 확인", "Confirm deletion of the currently signed-in account")
                    Checkbox(checked = checked, onCheckedChange = { checked = it }, modifier = Modifier.semantics { contentDescription = confirmationLabel })
                    Text(tr("현재 로그인한 계정의 삭제 요청임을 확인했습니다.", "I confirm this request is for my currently signed-in account."), modifier = Modifier.padding(top = 10.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = checked && text == "DELETE_MY_ACCOUNT") { Text(tr("Google 재확인 후 삭제 요청", "Reconfirm with Google")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("취소", "Cancel")) } },
    )
}

@Composable
private fun deletionErrorText(error: AccountDeletionError): String = when (error.code) {
    "ACCOUNT_DELETION_ADMIN_FORBIDDEN" -> tr("관리자 계정은 앱에서 삭제할 수 없습니다. 고객지원에 문의해 주세요.", "Administrator accounts cannot be deleted here. Contact support.")
    "ACCOUNT_DELETION_IDENTITY_POLICY_REQUIRED" -> tr("본인확인 정보의 처리 정책 확인이 필요합니다. 고객지원에 문의해 주세요.", "Your verified identity information requires a policy review. Contact support.")
    "ACCOUNT_DELETION_SUBSCRIPTION_UNSETTLED", "ACCOUNT_DELETION_PAYMENT_UNSETTLED", "ACCOUNT_DELETION_REFUND_PENDING", "ACCOUNT_DELETION_PAID_CREDIT_REMAINING", "ACCOUNT_DELETION_BILLING_KEY_ACTIVE" -> tr("구독·결제·환불 또는 유료 이용 권리의 정리가 필요합니다. 고객지원에서 확인해 주세요.", "Your subscription, payment, refund or paid entitlements require review. Contact support.")
    "ACCOUNT_DELETION_INVALID_PROOF", "ACCOUNT_SESSION_CHANGED", "ACCOUNT_SESSION_INVALID" -> tr("현재 계정을 확인하지 못했습니다. 올바른 계정으로 로그인한 뒤 다시 요청해 주세요.", "The current account could not be verified. Sign in to the intended account and try again.")
    "ACCOUNT_DELETION_DISABLED" -> tr("현재 앱에서 계정 삭제 요청을 접수할 수 없습니다. 고객지원에 문의해 주세요.", "In-app deletion requests are currently unavailable. Contact support.")
    else -> tr("삭제 요청의 접수를 확인하지 못했습니다. 네트워크를 확인하거나 고객지원에 문의해 주세요.", "Deletion acceptance could not be confirmed. Check your connection or contact support.")
}
