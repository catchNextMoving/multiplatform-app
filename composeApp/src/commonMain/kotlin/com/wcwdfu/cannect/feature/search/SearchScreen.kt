package com.wcwdfu.cannect.feature.search

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ApiException
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.SelectedImage
import com.wcwdfu.cannect.core.decodeSelectedImage
import com.wcwdfu.cannect.core.ui.LocalLanguage
import com.wcwdfu.cannect.core.ui.MutationState
import com.wcwdfu.cannect.core.ui.tr
import com.wcwdfu.cannect.core.ui.LeaveGuard
import com.wcwdfu.cannect.core.ui.rememberLeaveNavigation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

@Composable
fun SearchScreen(services: AppServices, onLogin: () -> Unit, onOpenMarket: (String, String, Long?, Long?) -> Unit) {
    val repository = remember(services.api) { SearchRepository(services.api) }
    val user by services.session.user.collectAsState()
    val authenticated = user != null
    val sessionIdentity = user?.let { "account:${it.accountId ?: it.email}" } ?: "guest"
    val english = LocalLanguage.current == "en"
    val scope = rememberCoroutineScope()
    var image by remember { mutableStateOf<SelectedImage?>(null) }
    var prompt by remember { mutableStateOf("") }
    var sameSymbol by rememberSaveable(sessionIdentity) { mutableStateOf(false) }
    var sameTimeframe by rememberSaveable(sessionIdentity) { mutableStateOf(true) }
    val searchAction = remember { MutationState() }
    val imageAction = remember { MutationState() }
    val busy = searchAction.running
    val picking = imageAction.running
    var error by remember { mutableStateOf<String?>(null) }
    var cooldown by remember { mutableIntStateOf(0) }
    var guestPayload by rememberSaveable(sessionIdentity, stateSaver = GuestPayloadSaver) { mutableStateOf<JsonObject?>(null) }
    var guestLimits by remember { mutableStateOf<JsonObject?>(null) }
    var selectedThread by rememberSaveable(sessionIdentity) { mutableStateOf<Long?>(null) }
    var savedOwner by rememberSaveable { mutableStateOf(sessionIdentity) }
    var threads by remember { mutableStateOf<List<SearchThread>>(emptyList()) }
    var nextThreadsCursor by remember { mutableStateOf<Map<String, String>?>(null) }
    val conversation = remember(repository, selectedThread, sessionIdentity) { SearchConversationState(repository, selectedThread) }
    val conversationScope = key(conversation) { rememberCoroutineScope() }
    val messages = conversation.messages
    var showHistory by remember { mutableStateOf(false) }
    val loadingMessages = conversation.loading
    var loadingHistory by remember { mutableStateOf(false) }
    var historyError by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var renameThread by remember { mutableStateOf<SearchThread?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteThread by remember { mutableStateOf<SearchThread?>(null) }
    val dialogAction = remember { MutationState() }
    val dialogBusy = dialogAction.running
    var dialogError by remember { mutableStateOf<String?>(null) }
    var submittedSearchPending by remember { mutableStateOf(false) }
    val activeSearch = messages.any { it.inProgress }
    val locked = busy || picking || loadingMessages || activeSearch
    val leave = rememberLeaveNavigation()
    LeaveGuard(enabled = { searchAction.running || imageAction.running || submittedSearchPending || messages.any { it.inProgress } || (image != null && guestPayload == null) || prompt.isNotBlank() },
        title = tr("검색 화면에서 나갈까요?", "Leave this search?"),
        message = if (busy || activeSearch || submittedSearchPending) {
            if (authenticated) tr("결과 확인이 중단됩니다. 이미 접수된 검색은 계속될 수 있으며 검색 기록에서 확인할 수 있습니다.", "You will stop waiting for results. A submitted search may continue and can be checked in your history.")
            else tr("비회원 검색 결과는 기록에 저장되지 않습니다. 이동하면 진행 중인 결과를 받지 못할 수 있습니다.", "Guest results are not saved. Leaving may prevent you from receiving the result of this search.")
        } else tr("선택한 이미지와 작성 중인 검색 설명이 사라집니다. 이동할까요?", "Your selected image and unsaved search notes will be lost. Continue?"))

    fun presentError(failure: Throwable) {
        if (failure is CancellationException) throw failure
        if (services.config.isDebug) println("Cannect search failure: ${failure::class.simpleName}; code=${(failure as? ApiException)?.code}")
        error = searchErrorMessage(failure, english)
        val seconds = (failure as? ApiException)?.details.objectValue()?.number("retryAfterSeconds")
        if (seconds != null && seconds > 0) cooldown = seconds.coerceAtMost(86_400).toInt()
    }

    suspend fun loadThreads(append: Boolean = false) {
        val account = services.session.user.value ?: return
        loadingHistory = true
        historyError = null
        try {
            val page = repository.threads(if (append) nextThreadsCursor else null)
            if (services.session.user.value != account) return
            threads = if (append) (threads + page.threads).distinctBy { it.id } else page.threads
            nextThreadsCursor = page.nextCursor
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            historyError = searchErrorMessage(failure, english)
        } finally { loadingHistory = false }
    }

    LaunchedEffect(sessionIdentity) {
        if (savedOwner != sessionIdentity) {
            selectedThread = null
            guestPayload = null
            savedOwner = sessionIdentity
        }
        threads = emptyList()
        nextThreadsCursor = null
        error = null
        image = null
        prompt = ""
        submittedSearchPending = false
        if (authenticated) loadThreads()
        else try { guestLimits = repository.guestSession() } catch (failure: Throwable) { presentError(failure) }
    }

    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1_000)
            cooldown--
        }
    }

    LaunchedEffect(conversation, refresh) {
        if (!authenticated || selectedThread == null) return@LaunchedEffect
        try {
            conversation.refresh { submittedSearchPending = false }
            if (!conversation.pollPaused) loadThreads()
        } catch (failure: Throwable) { presentError(failure) }
    }

    LazyColumn(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("패턴 검색", "Pattern search"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(tr("차트 한 장으로 과거의 비슷한 흐름을 찾아보세요.", "Find similar historical price patterns from a chart image."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (authenticated) OutlinedButton(onClick = { showHistory = !showHistory }) { Text(tr("검색 기록 ${threads.size}", "History ${threads.size}")) }
                    if (selectedThread != null) TextButton(onClick = {
                        if (searchAction.running) return@TextButton
                        leave {
                            selectedThread = null
                            image = null
                            prompt = ""
                            error = null
                            submittedSearchPending = false
                        }
                    }, enabled = !busy) { Text(tr("새 검색", "New search")) }
                }
            }
        }
        if (showHistory && authenticated) {
            item {
                SectionCard {
                    Text(tr("검색 기록", "Search history"), fontWeight = FontWeight.Bold)
                    if (loadingHistory) LinearProgressIndicator(Modifier.fillMaxWidth())
                    historyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (threads.isEmpty() && !loadingHistory) Text(tr("아직 검색 기록이 없어요.", "Your searches will appear here."))
                    for (thread in threads) {
                        Column {
                            TextButton(onClick = {
                                if (searchAction.running) return@TextButton
                                if (selectedThread == thread.id) showHistory = false
                                else leave {
                                    selectedThread = thread.id
                                    showHistory = false
                                    image = null
                                    prompt = ""
                                    error = null
                                    submittedSearchPending = false
                                    refresh++
                                }
                            }, enabled = !busy) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(thread.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                    if (thread.preview.isNotBlank()) Text(thread.preview, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Row {
                                TextButton(onClick = {
                                    if (searchAction.running || dialogAction.running || renameThread != null || deleteThread != null) return@TextButton
                                    renameThread = thread
                                    renameText = thread.title
                                    dialogError = null
                                }, enabled = !busy) { Text(tr("이름 변경", "Rename")) }
                                TextButton(onClick = {
                                    if (searchAction.running || dialogAction.running || renameThread != null || deleteThread != null) return@TextButton
                                    deleteThread = thread
                                    dialogError = null
                                }, enabled = !busy && !(thread.id == selectedThread && activeSearch)) { Text(tr("삭제", "Delete"), color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                    OutlinedButton(onClick = { scope.launch { loadThreads(nextThreadsCursor != null) } }, enabled = !loadingHistory) { Text(if (nextThreadsCursor != null) tr("더 보기", "Load more") else tr("새로고침", "Refresh")) }
                }
            }
        }
        item {
            SectionCard {
                Text(if (selectedThread != null) threads.find { it.id == selectedThread }?.title ?: tr("이어서 검색", "Continue search") else tr("어떤 차트를 비교할까요?", "Which chart would you like to compare?"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(tr("종목명 · 캔들 · 시간 간격이 보이는 이미지가 좋아요.", "Include the symbol, candles, and timeframe in your image."), style = MaterialTheme.typography.bodySmall)
                image?.let {
                    val bitmap = remember(it) { decodeSelectedImage(it.bytes) }
                    if (bitmap != null) Image(bitmap, contentDescription = tr("선택한 차트 미리보기", "Selected chart preview"), modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp), contentScale = ContentScale.Fit)
                    Text(it.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${it.width} × ${it.height} · ${it.bytes.size / 1024} KB", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(onClick = {
                    if (searchAction.running || conversation.loading || conversation.messages.any { it.inProgress }) return@OutlinedButton
                    imageAction.launch(scope) {
                        try {
                            val selected = services.platform.pickImage()
                            if (selected != null) {
                                val validation = imageValidationError(selected.mimeType, selected.bytes.size, selected.width, selected.height)
                                if (validation != null) error = if (english) "Choose a valid PNG or JPG image up to 8 MB and 16 million pixels." else validation
                                else {
                                    image = selected
                                    error = null
                                    guestPayload = null
                                }
                            }
                        } catch (failure: Throwable) { presentError(failure) }
                    }
                }, modifier = Modifier.fillMaxWidth(), enabled = !locked) { Text(if (image == null) tr("차트 이미지 선택", "Choose chart image") else tr("다른 이미지 선택", "Change image")) }
                Text(tr("PNG, JPG · 최대 8 MB", "PNG, JPG · Up to 8 MB"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (authenticated) {
                    OutlinedTextField(value = prompt, onValueChange = { if (it.length <= 2_000) prompt = it }, label = { Text(tr("검색 설명 (선택)", "Search notes (optional)")) }, placeholder = { Text(tr("예: BTCUSDT, 1시간 차트", "Example: BTCUSDT, 1-hour chart")) }, modifier = Modifier.fillMaxWidth(), enabled = !locked, maxLines = 4)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = sameSymbol, onClick = { sameSymbol = !sameSymbol }, label = { Text(tr("같은 종목", "Same symbol")) }, enabled = !locked)
                        FilterChip(selected = sameTimeframe, onClick = { sameTimeframe = !sameTimeframe }, label = { Text(tr("같은 시간 간격", "Same timeframe")) }, enabled = !locked)
                    }
                } else {
                    Text(tr("비회원 검색은 이미지로만 진행되며 기록이 저장되지 않아요.", "Guest searches use images only and are not saved."), style = MaterialTheme.typography.bodySmall)
                    guestLimits?.let { limits -> Text(tr("비회원 제한: ${limits.number("cookieMaxRequests") ?: "—"}회 / ${(limits.number("windowSeconds") ?: 3600) / 60}분 · IP 제한도 적용", "Guest limit: ${limits.number("cookieMaxRequests") ?: "—"} searches / ${(limits.number("windowSeconds") ?: 3600) / 60} min · IP limits also apply"), style = MaterialTheme.typography.labelSmall) }
                    TextButton(onClick = onLogin) { Text(tr("로그인하고 검색 기록 저장", "Sign in to save your searches")) }
                }
                val threadFull = selectedThread?.let { id -> ((threads.find { it.id == id }?.messageCount ?: messages.size) + 1) / 2 >= 40 } == true
                if (threadFull) Text(tr("대화당 40회까지 검색할 수 있어요. 새 검색을 시작해 주세요.", "This thread has reached 40 searches. Start a new search."), color = MaterialTheme.colorScheme.error)
                Button(onClick = {
                    if (imageAction.running || conversation.loading || conversation.messages.any { it.inProgress } || cooldown > 0 || threadFull) return@Button
                    val selected = image ?: return@Button
                    val account = services.session.user.value
                    searchAction.launch(scope) {
                        error = null
                        try {
                            if (!authenticated) {
                                guestPayload = null
                                val session = repository.guestSession()
                                if (services.session.user.value != account) return@launch
                                guestLimits = session
                                val validation = imageValidationError(selected.mimeType, selected.bytes.size, selected.width, selected.height, session.number("maxImageBytes") ?: 8_388_608, session.number("maxPixelCount") ?: 16_000_000)
                                if (validation != null) {
                                    error = if (english) "The image exceeds this server's limits. Choose a smaller PNG or JPG image." else validation
                                    return@launch
                                }
                                val response = repository.searchGuest(selected)
                                if (services.session.user.value != account) return@launch
                                check(isValidGuestResponse(response)) { "Invalid guest search response" }
                                guestPayload = response
                            } else {
                                val threadId = selectedThread
                                val response = repository.searchMember(threadId, selected, prompt, sameSymbol, sameTimeframe)
                                if (services.session.user.value != account) return@launch
                                submittedSearchPending = true
                                selectedThread = threadId ?: response.number("id") ?: error("Missing thread id")
                                image = null
                                prompt = ""
                                refresh++
                            }
                        } catch (failure: Throwable) { presentError(failure) }
                    }
                }, modifier = Modifier.fillMaxWidth(), enabled = image != null && !locked && cooldown == 0 && !threadFull) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(if (cooldown > 0) tr("${cooldown}초 후 다시 검색", "Try again in ${cooldown}s") else if (busy) tr(" 차트 분석 중", " Analyzing chart") else tr("비슷한 패턴 찾기", "Find similar patterns"))
                }
                if (busy && !authenticated) Text(tr("분석에는 최대 몇 분이 걸릴 수 있어요. 화면을 나가면 응답 수신이 취소됩니다.", "Analysis may take a few minutes. Leaving this screen stops waiting for the result."), style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        if (loadingMessages) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (conversation.pollPaused && selectedThread != null) item {
            OutlinedButton(onClick = {
                error = null
                refresh++
            }, modifier = Modifier.fillMaxWidth()) { Text(tr("검색 상태 다시 확인", "Check search status")) }
        }
        if (conversation.hasEarlierMessages) item {
            OutlinedButton(onClick = {
                conversationScope.launch {
                    try { conversation.loadEarlier() } catch (failure: Throwable) { presentError(failure) }
                }
            }, enabled = !conversation.loading && !conversation.loadingEarlier) { Text(tr("이전 검색 보기", "Load earlier searches")) }
        }
        guestPayload?.let { payload -> item { SearchPayloadCard(payload, onOpenMarket) } }
        items(messages.reversed(), key = { it.id }) { message ->
            if (message.role == "ASSISTANT" && message.payload != null) SearchPayloadCard(message.payload, onOpenMarket)
            else if (message.role == "USER") SectionCard {
                Text(tr("내 검색", "Your search"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                if (message.content.isNotBlank()) Text(message.content)
                message.attachmentName?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        item { Text(tr("유사도는 과거 가격 형태의 비교 값이며 수익 확률이나 투자 추천이 아닙니다.", "Similarity compares historical price shapes. It is not a profit probability or investment recommendation."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 20.dp)) }
    }

    renameThread?.let { thread ->
        AlertDialog(onDismissRequest = { if (!dialogAction.running) renameThread = null }, title = { Text(tr("검색 이름 변경", "Rename search")) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = renameText, onValueChange = { if (!dialogAction.running && it.length <= 100) renameText = it }, singleLine = true, enabled = !dialogBusy)
                dialogError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = {
                if (renameThread?.id != thread.id || renameText.isBlank()) return@TextButton
                dialogAction.launch(scope) {
                    dialogError = null
                    try {
                        repository.renameThread(thread.id, renameText)
                        renameThread = null
                        loadThreads()
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
                        dialogError = searchErrorMessage(failure, english)
                    }
                }
            }, enabled = !dialogBusy && renameText.isNotBlank()) { Text(tr("저장", "Save")) }
        }, dismissButton = { TextButton(onClick = { if (!dialogAction.running) renameThread = null }, enabled = !dialogBusy) { Text(tr("취소", "Cancel")) } })
    }
    deleteThread?.let { thread ->
        AlertDialog(onDismissRequest = { if (!dialogAction.running) deleteThread = null }, title = { Text(tr("검색 기록 삭제", "Delete search history")) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("‘${thread.title}’의 검색 기록을 삭제할까요? 이 작업은 되돌릴 수 없어요.", "Delete ‘${thread.title}’ and its search history? This cannot be undone."))
                dialogError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = {
                if (deleteThread?.id != thread.id) return@TextButton
                dialogAction.launch(scope) {
                    dialogError = null
                    try {
                        repository.deleteThread(thread.id)
                        if (selectedThread == thread.id) selectedThread = null
                        deleteThread = null
                        loadThreads()
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
                        dialogError = searchErrorMessage(failure, english)
                    }
                }
            }, enabled = !dialogBusy) { Text(tr("삭제", "Delete"), color = MaterialTheme.colorScheme.error) }
        }, dismissButton = { TextButton(onClick = { if (!dialogAction.running) deleteThread = null }, enabled = !dialogBusy) { Text(tr("취소", "Cancel")) } })
    }
}
