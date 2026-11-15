package com.wcwdfu.cannect.feature.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ApiException
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.AuthUser
import com.wcwdfu.cannect.core.ui.AppBackHandler
import com.wcwdfu.cannect.core.ui.tr
import com.wcwdfu.cannect.core.ui.LeaveGuard
import com.wcwdfu.cannect.core.ui.rememberLeaveNavigation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AccountScreen(services: AppServices, onBack: () -> Unit) {
    val user by services.session.user.collectAsState()
    val sessionBusy by services.session.busy.collectAsState()
    val sessionMessage by services.session.message.collectAsState()
    val deletion by services.session.accountDeletion.collectAsState()
    val dark by services.darkTheme.collectAsState()
    val language by services.language.collectAsState()
    val scope = rememberCoroutineScope()
    var showProfile by remember { mutableStateOf(false) }
    var showLogout by remember { mutableStateOf(false) }
    var showEmail by remember(user?.accountId) { mutableStateOf(false) }
    var localBusy by remember { mutableStateOf(false) }
    var logoutFailed by remember { mutableStateOf(false) }
    var linkFailed by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val busy = localBusy || sessionBusy

    AppBackHandler(enabled = !(showProfile && user != null) && !showLogout) { onBack() }

    fun open(url: String) { linkFailed = !services.platform.openUrl(url) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            TextButton(onClick = onBack) { Text(tr("← 돌아가기", "← Back")) }
            Text(tr("내 계정", "Your account"), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text(tr("나의 프로필과 앱 환경을 관리하세요.", "Manage your profile and app preferences."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        sessionMessage?.let { message -> item {
            AccountCard {
                Text(if (language == "ko") message else tr("계정 작업을 완료하지 못했습니다. 다시 시도해 주세요.", "The account action could not be completed. Please try again."), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { services.session.dismissMessage() }) { Text(tr("닫기", "Dismiss")) }
            }
        } }
        if (logoutFailed) item {
            AccountCard {
                Text(tr("기기의 로그인 정보는 지웠지만 서버 로그아웃을 확인하지 못했습니다. 네트워크 연결 후 다시 로그인할 수 있습니다.", "Sign-in data was removed from this device, but server sign-out could not be confirmed. You can sign in again when online."))
                TextButton(onClick = { logoutFailed = false }) { Text(tr("확인", "OK")) }
            }
        }
        if (deletion != null) item { AccountDeletionSection(services, enabled = !busy) }
        item {
            val current = user
            AccountCard {
                if (current == null) {
                    Text(tr("캐넥트와 다음 기회를 발견하세요", "Find your next opportunity with Cannect"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(tr("로그인하면 거래 기록을 관리하고 커뮤니티에 참여할 수 있습니다.", "Sign in to manage your trading journal and join the community."))
                    Button(onClick = { services.session.dismissMessage(); services.session.beginLogin() }, enabled = !busy && deletion == null, modifier = Modifier.fillMaxWidth()) { Text(tr("Google로 계속하기", "Continue with Google")) }
                    Text(tr("Google 로그인은 기기의 브라우저에서 안전하게 진행됩니다.", "Google sign-in opens in your device's browser."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(current.nickname?.takeIf(String::isNotBlank) ?: current.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(if (current.accountTier.equals("PAID", true)) tr("유료 멤버", "Paid member") else tr("캐넥트 멤버", "Cannect member"), color = MaterialTheme.colorScheme.primary)
                    Text(if (showEmail) current.email else maskedEmail(current.email), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { showEmail = !showEmail }) { Text(if (showEmail) tr("이메일 가리기", "Hide email") else tr("이메일 확인", "Show email")) }
                    OutlinedButton(onClick = { showProfile = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(tr("프로필 수정", "Edit profile")) }
                }
            }
        }
        item {
            AccountCard {
                Text(tr("앱 환경", "Preferences"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("다크 모드", "Dark mode"), fontWeight = FontWeight.Medium)
                        Text(tr("어두운 화면으로 편안하게", "A darker canvas for your charts"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val themeLabel = tr("다크 모드", "Dark mode")
                    Switch(checked = dark, onCheckedChange = services::setDarkTheme, modifier = Modifier.semantics { contentDescription = themeLabel })
                }
                HorizontalDivider()
                Text(tr("언어", "Language"), fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(selected = language == "ko", onClick = { services.setLanguage("ko") }, label = { Text("한국어") })
                    FilterChip(selected = language == "en", onClick = { services.setLanguage("en") }, label = { Text("English") })
                }
            }
        }
        item {
            AccountCard {
                Text(tr("개인정보와 보안", "Privacy and security"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(tr("Binance API 키와 Secret은 기기에 저장하지 않습니다. 매매일지는 읽기 전용 키로만 연결하며 주문·출금·이체를 실행하지 않습니다.", "Binance API keys and secrets are not stored on your device. The journal accepts read-only keys and does not place orders, withdraw or transfer funds."))
                TextButton(onClick = { open(services.config.webBaseUrl.trimEnd('/') + "/privacy") }) { Text(tr("개인정보처리방침 ↗", "Privacy policy ↗")) }
                TextButton(onClick = { open(services.config.webBaseUrl.trimEnd('/') + "/terms") }) { Text(tr("이용약관 ↗", "Terms of service ↗")) }
            }
        }
        item {
            AccountCard {
                Text(tr("도움이 필요하신가요?", "Need a hand?"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("support@catchnexttrading.com", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { open("mailto:support@catchnexttrading.com") }) { Text(tr("고객지원 메일 보내기", "Email support")) }
                TextButton(onClick = { services.platform.copyText("support@catchnexttrading.com"); copied = true }) { Text(if (copied) tr("이메일 주소 복사됨", "Email address copied") else tr("이메일 주소 복사", "Copy email address")) }
            }
        }
        if (linkFailed) item {
            AccountCard {
                Text(tr("링크를 열지 못했습니다. 브라우저 또는 이메일 앱을 확인해 주세요. 고객지원 이메일 주소를 복사해서 사용할 수도 있습니다.", "The link could not be opened. Check your browser or email app, or copy the support email address."), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { linkFailed = false }) { Text(tr("닫기", "Dismiss")) }
            }
        }
        if (deletion == null) item { AccountDeletionSection(services, enabled = !busy) }
        if (user != null) item { OutlinedButton(onClick = { showLogout = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(tr("로그아웃", "Sign out")) } }
        item { Text("CANNECT · Catch Next Trading", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
    }

    if (showProfile && user != null) ProfileDialog(services, user!!, onDismiss = { showProfile = false })
    if (showLogout) AlertDialog(
        onDismissRequest = { showLogout = false }, title = { Text(tr("로그아웃할까요?", "Sign out?")) },
        text = { Text(tr("이 기기의 로그인 정보가 지워집니다. 거래 기록과 계정은 유지됩니다.", "Sign-in data will be removed from this device. Your account and trading history remain.")) },
        confirmButton = { TextButton(onClick = {
            showLogout = false
            scope.launch {
                localBusy = true
                try { services.session.logout() } catch (error: CancellationException) { throw error } catch (_: Exception) { logoutFailed = true } finally { localBusy = false }
            }
        }) { Text(tr("로그아웃", "Sign out")) } },
        dismissButton = { TextButton(onClick = { showLogout = false }) { Text(tr("취소", "Cancel")) } },
    )
}

@Composable
private fun ProfileDialog(services: AppServices, user: AuthUser, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var nickname by remember(user.accountId) { mutableStateOf(user.nickname.orEmpty()) }
    var phone by remember(user.accountId) { mutableStateOf(user.phoneNumber.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var saved by remember { mutableStateOf(false) }
    val changed = nickname != user.nickname.orEmpty() || phone != user.phoneNumber.orEmpty()
    val nicknameCount = unicodeLength(nickname.trim())
    val validNickname = nickname.trim().isNotEmpty() && nicknameCount <= 15
    val deletingPhone = !user.phoneNumber.isNullOrBlank() && phone.isBlank()

    val leave = rememberLeaveNavigation()
    LeaveGuard(enabled = { !saved && (busy || nickname != user.nickname.orEmpty() || phone != user.phoneNumber.orEmpty()) },
        message = tr("저장하지 않은 프로필 변경 내용이 사라집니다. 이동할까요?", "Leaving will discard your unsaved profile changes. Continue?"))
    fun dismiss() { if (!busy) leave(onDismiss) }

    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() }, title = { Text(tr("프로필 수정", "Edit profile")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedTextField(value = nickname, onValueChange = { nickname = it.take(60); error = null }, enabled = !busy,
                    label = { Text(tr("닉네임", "Nickname")) }, singleLine = true, isError = !validNickname,
                    supportingText = { Text("$nicknameCount / 15 · " + tr("변경 후 7일간 다시 변경할 수 없습니다.", "Changes are limited to once every 7 days.")) })
                user.nicknameChangeAvailableAt?.let { Text(tr("다음 변경 가능 시간", "Next change available") + " · " + it.replace('T', ' ').take(16) + " UTC", style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(value = phone, onValueChange = { phone = it.take(40); error = null }, enabled = !busy,
                    label = { Text(tr("전화번호 · 선택", "Phone number · optional")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), isError = deletingPhone,
                    supportingText = { Text(if (deletingPhone) tr("등록된 전화번호 삭제는 고객지원에 요청해 주세요.", "Contact support to remove an existing phone number.") else tr("국가번호 포함 · 예: +82 10 1234 5678", "Include your country code, e.g. +82 10 1234 5678")) })
                error?.let { Text(profileError(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = changed && validNickname && !deletingPhone && !busy, onClick = {
            scope.launch {
                busy = true
                error = null
                try {
                    services.session.updateProfile(nickname.trim(), phone.trim().takeIf(String::isNotBlank))
                    saved = true
                    onDismiss()
                } catch (failure: CancellationException) { throw failure } catch (failure: Exception) { error = failure } finally { busy = false }
            }
        }) { Text(tr("저장", "Save")) } },
        dismissButton = { TextButton(onClick = { dismiss() }, enabled = !busy) { Text(tr("취소", "Cancel")) } },
    )
}

@Composable
private fun profileError(error: Throwable): String = when ((error as? ApiException)?.code) {
    "NICKNAME_ALREADY_EXISTS" -> tr("이미 사용 중인 닉네임입니다.", "This nickname is already in use.")
    "NICKNAME_CHANGE_COOLDOWN" -> tr("닉네임은 7일에 한 번 변경할 수 있습니다.", "You can change your nickname once every 7 days.")
    "INVALID_PROFILE_REQUEST" -> tr("닉네임과 전화번호 형식을 확인해 주세요.", "Check your nickname and phone number format.")
    else -> tr("저장하지 못했습니다. 연결 상태를 확인하고 다시 시도해 주세요.", "Your changes could not be saved. Check your connection and try again.")
}

@Composable
internal fun AccountCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
}

internal fun maskedEmail(value: String): String {
    val split = value.lastIndexOf('@')
    if (split < 1) return "••••"
    return value.take(1) + "•••" + value.substring(split)
}

internal fun unicodeLength(value: String): Int {
    var count = 0
    var index = 0
    while (index < value.length) {
        if (value[index].isHighSurrogate() && index + 1 < value.length && value[index + 1].isLowSurrogate()) index++
        count++
        index++
    }
    return count
}
