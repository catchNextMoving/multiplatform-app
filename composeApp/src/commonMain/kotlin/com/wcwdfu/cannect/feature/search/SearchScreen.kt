package com.wcwdfu.cannect.feature.search

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import com.wcwdfu.cannect.core.UploadPart
import com.wcwdfu.cannect.core.decodeSelectedImage
import com.wcwdfu.cannect.core.ui.LocalLanguage
import com.wcwdfu.cannect.core.ui.tr
import com.wcwdfu.cannect.core.ui.LeaveGuard
import com.wcwdfu.cannect.core.ui.rememberLeaveNavigation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

@Composable
fun SearchScreen(services: AppServices, onLogin: () -> Unit, onOpenMarket: (String, String, Long?, Long?) -> Unit) {
    val user by services.session.user.collectAsState()
    val authenticated = user != null
    val sessionIdentity = user?.let { "account:${it.accountId ?: it.email}" } ?: "guest"
    val english = LocalLanguage.current == "en"
    val scope = rememberCoroutineScope()
    var image by remember { mutableStateOf<SelectedImage?>(null) }
    var prompt by remember { mutableStateOf("") }
    var sameSymbol by rememberSaveable(sessionIdentity) { mutableStateOf(false) }
    var sameTimeframe by rememberSaveable(sessionIdentity) { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var cooldown by remember { mutableIntStateOf(0) }
    var guestPayload by rememberSaveable(sessionIdentity, stateSaver = GuestPayloadSaver) { mutableStateOf<JsonObject?>(null) }
    var guestLimits by remember { mutableStateOf<JsonObject?>(null) }
    var selectedThread by rememberSaveable(sessionIdentity) { mutableStateOf<Long?>(null) }
    var savedOwner by rememberSaveable { mutableStateOf(sessionIdentity) }
    var threads by remember { mutableStateOf<List<SearchThread>>(emptyList()) }
    var nextThreadsCursor by remember { mutableStateOf<Map<String, String>?>(null) }
    var messages by remember { mutableStateOf<List<SearchMessage>>(emptyList()) }
    var nextMessageCursor by remember { mutableStateOf<Long?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    var loadingMessages by remember { mutableStateOf(false) }
    var loadingHistory by remember { mutableStateOf(false) }
    var historyError by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var renameThread by remember { mutableStateOf<SearchThread?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteThread by remember { mutableStateOf<SearchThread?>(null) }
    var dialogBusy by remember { mutableStateOf(false) }
    var dialogError by remember { mutableStateOf<String?>(null) }
    var pollPaused by remember { mutableStateOf(false) }
    var submittedSearchPending by remember { mutableStateOf(false) }
    val activeSearch = messages.any { it.inProgress }
    val locked = busy || picking || loadingMessages || activeSearch
    val leave = rememberLeaveNavigation()
    LeaveGuard(enabled = { busy || picking || submittedSearchPending || messages.any { it.inProgress } || (image != null && guestPayload == null) || prompt.isNotBlank() },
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
            val query = mapOf("limit" to "40") + if (append) nextThreadsCursor.orEmpty() else emptyMap()
            val response = services.api.get("/api/v1/chat/threads", query).objectValue() ?: error("Invalid thread response")
            if (services.session.user.value != account) return
            val incoming = response.items("threads").mapNotNull { value ->
                val item = value.objectValue() ?: return@mapNotNull null
                val id = item.number("id") ?: return@mapNotNull null
                SearchThread(id, item.text("title") ?: "차트 검색", item.text("lastMessagePreview").orEmpty(), (item.number("messageCount") ?: 0).toInt())
            }
            threads = if (append) (threads + incoming).distinctBy { it.id } else incoming
            val lastTime = response.number("nextBeforeLastMessageAt")
            val lastId = response.number("nextBeforeThreadId")
            nextThreadsCursor = if (lastTime != null && lastId != null) mapOf("beforeLastMessageAt" to "$lastTime", "beforeThreadId" to "$lastId") else null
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
        messages = emptyList()
        threads = emptyList()
        nextThreadsCursor = null
        nextMessageCursor = null
        error = null
        image = null
        prompt = ""
        submittedSearchPending = false
        if (authenticated) loadThreads()
        else try { guestLimits = services.api.get("/api/v1/public/chart-search/session").objectValue() } catch (failure: Throwable) { presentError(failure) }
    }

    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1_000)
            cooldown--
        }
    }

    LaunchedEffect(selectedThread, refresh, user?.accountId, user?.email) {
        val threadId = selectedThread ?: return@LaunchedEffect
        if (!authenticated) return@LaunchedEffect
        loadingMessages = true
        pollPaused = false
        try {
            val page = services.api.get("/api/v1/chat/threads/$threadId/messages", mapOf("limit" to "50")).objectValue() ?: error("Invalid message response")
            messages = page.items("messages").mapNotNull(::parseSearchMessage).sortedBy { it.id }
            submittedSearchPending = false
            nextMessageCursor = page.number("nextBeforeMessageId")
            loadingMessages = false
            var polls = 0
            while (messages.any { it.inProgress } && polls < 120) {
                delay(3_000)
                for (message in messages.filter { it.inProgress }) {
                    val requestId = message.requestId ?: continue
                    val state = services.api.get("/api/v1/chart-search/requests/$requestId").objectValue() ?: continue
                    if (state.number("threadId") != threadId || state.number("requestId") != requestId) continue
                    val payload = state["assistantContentJson"].objectValue() ?: continue
                    messages = messages.map { if (it.id == state.number("assistantMessageId")) it.copy(payload = payload) else it }
                }
                polls++
            }
            pollPaused = messages.any { it.inProgress }
            if (!pollPaused) loadThreads()
        } catch (failure: Throwable) {
            presentError(failure)
            pollPaused = true
        } finally { loadingMessages = false }
    }

    LazyColumn(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("패턴 검색", "Pattern search"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(tr("차트 한 장으로 과거의 비슷한 흐름을 찾아보세요.", "Find similar historical price patterns from a chart image."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (authenticated) OutlinedButton(onClick = { showHistory = !showHistory }) { Text(tr("검색 기록 ${threads.size}", "History ${threads.size}")) }
                    if (selectedThread != null) TextButton(onClick = {
                        leave {
                            selectedThread = null
                            messages = emptyList()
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
                                if (selectedThread == thread.id) showHistory = false
                                else leave {
                                    selectedThread = thread.id
                                    messages = emptyList()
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
                                    renameThread = thread
                                    renameText = thread.title
                                    dialogError = null
                                }, enabled = !busy) { Text(tr("이름 변경", "Rename")) }
                                TextButton(onClick = {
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
                    scope.launch {
                        picking = true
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
                        } catch (failure: Throwable) { presentError(failure) } finally { picking = false }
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
                    val selected = image ?: return@Button
                    val account = services.session.user.value
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            if (!authenticated) {
                                guestPayload = null
                                val session = services.api.get("/api/v1/public/chart-search/session").objectValue() ?: error("Invalid guest session")
                                if (services.session.user.value != account) return@launch
                                guestLimits = session
                                val validation = imageValidationError(selected.mimeType, selected.bytes.size, selected.width, selected.height, session.number("maxImageBytes") ?: 8_388_608, session.number("maxPixelCount") ?: 16_000_000)
                                if (validation != null) {
                                    error = if (english) "The image exceeds this server's limits. Choose a smaller PNG or JPG image." else validation
                                    return@launch
                                }
                                val response = services.api.multipart("/api/v1/public/chart-search", files = listOf(UploadPart("image", selected.name, selected.mimeType, selected.bytes))).objectValue() ?: error("Invalid search response")
                                if (services.session.user.value != account) return@launch
                                check(isValidGuestResponse(response)) { "Invalid guest search response" }
                                guestPayload = response
                            } else {
                                val threadId = selectedThread
                                val fields = buildMap {
                                    if (prompt.isNotBlank()) put("content", prompt.trim())
                                    if (threadId == null) put("title", prompt.trim().ifBlank { selected.name }.take(100))
                                    put("contentJson", searchOptions(sameSymbol, sameTimeframe).toString())
                                }
                                val path = if (threadId == null) "/api/v1/chat/threads" else "/api/v1/chat/threads/$threadId/messages"
                                val response = services.api.multipart(path, fields, listOf(UploadPart("images", selected.name, selected.mimeType, selected.bytes)), setOf("contentJson")).objectValue() ?: error("Invalid search response")
                                if (services.session.user.value != account) return@launch
                                submittedSearchPending = true
                                selectedThread = threadId ?: response.number("id") ?: error("Missing thread id")
                                image = null
                                prompt = ""
                                refresh++
                            }
                        } catch (failure: Throwable) { presentError(failure) } finally { busy = false }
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
        if (pollPaused && selectedThread != null) item {
            OutlinedButton(onClick = {
                error = null
                refresh++
            }, modifier = Modifier.fillMaxWidth()) { Text(tr("검색 상태 다시 확인", "Check search status")) }
        }
        if (nextMessageCursor != null && selectedThread != null) item {
            OutlinedButton(onClick = {
                val id = selectedThread ?: return@OutlinedButton
                val cursor = nextMessageCursor ?: return@OutlinedButton
                scope.launch {
                    try {
                        val page = services.api.get("/api/v1/chat/threads/$id/messages", mapOf("limit" to "50", "beforeMessageId" to "$cursor")).objectValue() ?: return@launch
                        if (selectedThread == id) {
                            messages = (page.items("messages").mapNotNull(::parseSearchMessage) + messages).distinctBy { it.id }.sortedBy { it.id }
                            nextMessageCursor = page.number("nextBeforeMessageId")
                        }
                    } catch (failure: Throwable) { presentError(failure) }
                }
            }) { Text(tr("이전 검색 보기", "Load earlier searches")) }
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
        AlertDialog(onDismissRequest = { if (!dialogBusy) renameThread = null }, title = { Text(tr("검색 이름 변경", "Rename search")) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = renameText, onValueChange = { if (it.length <= 100) renameText = it }, singleLine = true)
                dialogError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    dialogBusy = true
                    try {
                        services.api.patch("/api/v1/chat/threads/${thread.id}", buildJsonObject { put("title", renameText.trim()) })
                        renameThread = null
                        loadThreads()
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
                        dialogError = searchErrorMessage(failure, english)
                    } finally { dialogBusy = false }
                }
            }, enabled = !dialogBusy && renameText.isNotBlank()) { Text(tr("저장", "Save")) }
        }, dismissButton = { TextButton(onClick = { renameThread = null }, enabled = !dialogBusy) { Text(tr("취소", "Cancel")) } })
    }
    deleteThread?.let { thread ->
        AlertDialog(onDismissRequest = { if (!dialogBusy) deleteThread = null }, title = { Text(tr("검색 기록 삭제", "Delete search history")) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("‘${thread.title}’의 검색 기록을 삭제할까요? 이 작업은 되돌릴 수 없어요.", "Delete ‘${thread.title}’ and its search history? This cannot be undone."))
                dialogError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    dialogBusy = true
                    try {
                        services.api.delete("/api/v1/chat/threads/${thread.id}")
                        if (selectedThread == thread.id) {
                            selectedThread = null
                            messages = emptyList()
                        }
                        deleteThread = null
                        loadThreads()
                    } catch (failure: Throwable) {
                        if (failure is CancellationException) throw failure
                        dialogError = searchErrorMessage(failure, english)
                    } finally { dialogBusy = false }
                }
            }, enabled = !dialogBusy) { Text(tr("삭제", "Delete"), color = MaterialTheme.colorScheme.error) }
        }, dismissButton = { TextButton(onClick = { deleteThread = null }, enabled = !dialogBusy) { Text(tr("취소", "Cancel")) } })
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

@Composable
private fun SearchPayloadCard(payload: JsonObject, onOpenMarket: (String, String, Long?, Long?) -> Unit) {
    val english = LocalLanguage.current == "en"
    val status = payload.text("status")?.uppercase().orEmpty()
    val results = remember(payload) { parseSearchMatches(payload) }
    var expanded by remember(payload) { mutableStateOf(false) }
    SectionCard {
        when (status) {
            "PENDING", "RUNNING" -> {
                Text(searchStageLabel(payload.text("stage"), english), fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(tr("검색은 서버에서 계속 진행됩니다. 기록에서 다시 확인할 수 있어요.", "Your search continues on the server. Return to history to check it."), style = MaterialTheme.typography.bodySmall)
            }
            "NEEDS_INPUT", "NEEDS_CLARIFICATION" -> {
                Text(tr("차트 정보가 조금 더 필요해요", "More chart details needed"), fontWeight = FontWeight.Bold)
                Text(needsInputMessage(payload, english))
            }
            "FAILED", "CANCELLED" -> {
                Text(tr("검색을 완료하지 못했어요", "Search did not complete"), fontWeight = FontWeight.Bold)
                Text(searchCodeMessage(payload.text("errorCode"), english), color = MaterialTheme.colorScheme.error)
            }
            else -> {
                Text(tr("유사 패턴 ${results.size}개", "${results.size} similar patterns"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val pattern = payload["inputPattern"].objectValue()
                val metadata = listOfNotNull(pattern?.text("symbol"), pattern?.text("timeframe")).joinToString(" · ")
                if (metadata.isNotBlank()) Text(tr("인식한 차트: $metadata", "Detected chart: $metadata"), style = MaterialTheme.typography.bodySmall)
                if (results.isEmpty()) Text(tr("조건에 맞는 패턴을 찾지 못했어요. 다른 이미지나 검색 조건으로 시도해 보세요.", "No matching patterns found. Try another image or different filters."))
                results.take(if (expanded) results.size else 4).forEachIndexed { index, result ->
                    if (index > 0) HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text("${result.rank.takeIf { it > 0 } ?: index + 1}. ${result.symbol}", fontWeight = FontWeight.Bold)
                            Text(listOfNotNull(result.exchange, result.timeframe).joinToString(" · "), style = MaterialTheme.typography.labelMedium)
                            Text("${formatSearchTime(result.startTime)} – ${formatSearchTime(result.endTime)} UTC", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${(result.similarity * 1000).roundToInt() / 10.0}%", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { onOpenMarket(result.listingId, result.timeframe, result.startTime, result.endTime) }, modifier = Modifier.fillMaxWidth()) { Text(tr("해당 구간 차트 보기", "View matched chart range")) }
                }
                if (results.size > 4) TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) tr("결과 접기", "Show fewer") else tr("결과 ${results.size - 4}개 더 보기", "Show ${results.size - 4} more results")) }
            }
        }
    }
}

private fun searchErrorMessage(failure: Throwable, english: Boolean = false): String {
    if (english) {
        val api = failure as? ApiException ?: return "Check your connection and try again. Signed-in searches may already be running; check history first."
        if (api.status == 401) return "Your session expired. Please sign in again."
        if (api.status == 413 || api.status == 422) return "The image could not be processed. Choose a clear PNG or JPG chart image."
        return searchCodeMessage(api.code, true)
    }
    val api = failure as? ApiException ?: return "연결을 확인하고 다시 시도해 주세요. 검색이 접수되었을 수 있으니 회원은 검색 기록을 먼저 확인해 주세요."
    if (api.status == 401) return "로그인이 만료되었어요. 다시 로그인해 주세요."
    if (api.status == 413 || api.status == 422) return "이미지를 처리하지 못했어요. PNG 또는 JPG 차트 이미지를 다시 확인해 주세요."
    if (api.status == 429 && api.code == null) return "요청 제한에 도달했어요. 잠시 후 다시 시도해 주세요."
    return searchCodeMessage(api.code)
}

private fun searchCodeMessage(code: String?, english: Boolean = false): String {
    if (english) return when (code) {
        "GUEST_SEARCH_RATE_LIMIT_EXCEEDED", "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED" -> "The search limit has been reached. Please try again later."
        "GUEST_SEARCH_ALREADY_RUNNING", "CHAT_THREAD_PROCESS_LIMIT_EXCEEDED", "ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED" -> "A search is already running. Wait for it to finish."
        "GUEST_SEARCH_SESSION_REQUIRED", "CSRF_TOKEN_UNAVAILABLE", "CSRF_UNAVAILABLE" -> "Your search session expired. Reopen this screen and try again."
        "SEARCH_ENGINE_TIMEOUT" -> "The search timed out. If signed in, check its status in history."
        "IMAGE_ANALYSIS_FAILED", "PATTERN_EXTRACTION_FAILED", "INVALID_REQUEST", "CHAT_INVALID_REQUEST" -> "The chart could not be read. Choose an image with clear candles and symbol information."
        "CHAT_THREAD_LIMIT_EXCEEDED" -> "The search history limit has been reached. Remove an old search to continue."
        else -> "Search could not complete. Check your history or try again later."
    }
    return when (code) {
        "GUEST_SEARCH_RATE_LIMIT_EXCEEDED", "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED" -> "검색 횟수 제한에 도달했어요. 잠시 후 다시 시도해 주세요."
        "GUEST_SEARCH_ALREADY_RUNNING", "CHAT_THREAD_PROCESS_LIMIT_EXCEEDED", "ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED" -> "이미 진행 중인 검색이 있어요. 완료 후 다시 시도해 주세요."
        "GUEST_SEARCH_SESSION_REQUIRED", "CSRF_TOKEN_UNAVAILABLE", "CSRF_UNAVAILABLE" -> "검색 세션이 만료되었어요. 화면을 새로 열고 다시 시도해 주세요."
        "SEARCH_CAPACITY_EXCEEDED", "GUEST_SEARCH_INVALID_RESPONSE", "GUEST_SEARCH_INVALID_CLIENT_ADDRESS" -> "검색 서버가 잠시 혼잡해요. 잠시 후 다시 시도해 주세요."
        "SEARCH_ENGINE_TIMEOUT" -> "검색 시간이 초과되었어요. 회원 검색은 기록에서 처리 상태를 확인해 주세요."
        "IMAGE_ANALYSIS_FAILED", "PATTERN_EXTRACTION_FAILED", "INVALID_REQUEST", "CHAT_INVALID_REQUEST" -> "차트 이미지를 분석하지 못했어요. 종목과 캔들이 선명한 이미지로 다시 시도해 주세요."
        "CHAT_THREAD_LIMIT_EXCEEDED" -> "저장 가능한 검색 기록 수를 초과했어요. 기존 기록을 정리한 후 다시 시도해 주세요."
        else -> "검색을 완료하지 못했어요. 잠시 후 기록을 확인하거나 다시 시도해 주세요."
    }
}
