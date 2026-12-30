package com.wcwdfu.cannect.feature.journal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ApiException
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.ui.tr
import com.wcwdfu.cannect.core.ui.MutationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.time.Clock

@Composable
fun JournalScreen(services: AppServices, onLogin: () -> Unit) {
    val user by services.session.user.collectAsState()
    if (user == null) {
        JournalGuest(onLogin)
        return
    }
    key(user?.accountId ?: user?.email) { JournalContent(services) }
}

@Composable
private fun JournalGuest(onLogin: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Text(tr("트레이딩 저널", "Trading journal"), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text(tr("기록은 쌓고, 매매는 선명하게.", "Know your trades. Build your edge."), style = MaterialTheme.typography.headlineSmall)
        JournalCard {
            Text(tr("내 거래의 흐름을 한곳에서", "Your trading story, in one place"), style = MaterialTheme.typography.titleLarge)
            Text(tr("Binance USD-M 선물의 체결 내역을 불러와 포지션별 손익과 수수료를 확인하고, 다음 거래를 위한 메모를 남겨 보세요.", "Import Binance USD-M futures fills, review position performance and fees, and keep notes for your next trade."))
            Button(onClick = onLogin, modifier = Modifier.fillMaxWidth()) { Text(tr("로그인하고 시작하기", "Sign in to start")) }
        }
        JournalCard {
            Text(tr("읽기 전용으로 안전하게", "Read-only by design"), fontWeight = FontWeight.Bold)
            Text(tr("매매일지는 주문을 실행하지 않습니다. 거래·출금·이체 권한을 끈 API 키만 연결할 수 있습니다.", "The journal does not place orders. Connect an API key with trading, withdrawal and transfer permissions disabled."))
        }
        Text(tr("실제 계정이 연결되면 거래 내역이 표시됩니다.", "Your real trading history appears after connecting an account."), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun JournalContent(services: AppServices) {
    val repository = remember(services.api) { JournalRepository(services.api) }
    val scope = rememberCoroutineScope()
    var connection by remember { mutableStateOf<JournalConnection?>(null) }
    var connectionLoaded by remember { mutableStateOf(false) }
    var connectionRevision by remember { mutableLongStateOf(0L) }
    var connectionError by remember { mutableStateOf<Throwable?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val mutation = remember(repository) { MutationState() }
    val busy = mutation.running
    var pollingError by remember(repository) { mutableStateOf<Throwable?>(null) }
    var showConnect by remember { mutableStateOf(false) }
    var showDisconnect by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var sync by remember { mutableStateOf<JournalSync?>(null) }
    var filters by remember { mutableStateOf(JournalFilters()) }
    var symbolInput by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(1) }
    var episodes by remember { mutableStateOf<JournalPage?>(null) }
    var listLoading by remember { mutableStateOf(false) }
    var listError by remember { mutableStateOf<Throwable?>(null) }
    var days by remember { mutableIntStateOf(30) }
    var summary by remember { mutableStateOf<JournalSummary?>(null) }
    var summaryError by remember { mutableStateOf<Throwable?>(null) }
    var summaryLoading by remember { mutableStateOf(false) }

    fun changeFilters(value: JournalFilters) {
        filters = value
        page = 1
    }
    fun perform(action: suspend () -> Unit) {
        if (mutation.running) return
        connectionRevision++
        pollingError = null
        mutation.launch(scope, action)
    }

    LaunchedEffect(repository, refresh) {
        connectionError = null
        val revision = connectionRevision
        try {
            val loaded = repository.connectionOrNull()
            if (revision != connectionRevision) return@LaunchedEffect
            connection = loaded
            connectionLoaded = true
            sync = sync?.takeIf { it.id == loaded?.latestSyncId }
            if (loaded != null) {
                val updated = repository.latestSync(loaded, sync)
                if (revision == connectionRevision) sync = updated
            }
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            if (revision == connectionRevision) connectionError = error
        } finally { connectionLoaded = true }
    }

    LaunchedEffect(connection?.fingerprint, refresh, page, filters) {
        if (connection == null) return@LaunchedEffect
        listLoading = true
        listError = null
        try { episodes = repository.episodes(filters, page) } catch (error: CancellationException) { throw error } catch (error: Exception) { listError = error } finally { listLoading = false }
    }

    LaunchedEffect(connection?.fingerprint, refresh, days) {
        if (connection == null) return@LaunchedEffect
        summaryLoading = true
        summaryError = null
        try {
            val to = Clock.System.now().toEpochMilliseconds()
            summary = repository.summary(to - days.toLong() * 86_400_000L, to)
        } catch (error: CancellationException) { throw error } catch (error: Exception) { summaryError = error } finally { summaryLoading = false }
    }

    LaunchedEffect(sync?.id, sync?.status, selectedId, connectionRevision, busy) {
        val current = sync ?: return@LaunchedEffect
        if (!current.running || selectedId != null || busy) return@LaunchedEffect
        val revision = connectionRevision
        while (true) {
            delay(if (current.status == "WAITING_RATE_LIMIT") 30_000 else 5_000)
            try {
                val updated = repository.syncStatus(current.id)
                if (revision != connectionRevision) return@LaunchedEffect
                sync = updated
                if (!updated.running) {
                    refresh++
                    break
                }
            } catch (error: CancellationException) { throw error } catch (error: Exception) {
                if (revision == connectionRevision) pollingError = error
                break
            }
        }
    }

    if (selectedId != null) {
        JournalDetailScreen(repository, selectedId!!, onBack = { selectedId = null; refresh++ })
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(tr("트레이딩 저널", "Trading journal"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                TextButton(onClick = { refresh++ }, enabled = !busy) { Text(tr("새로고침", "Refresh")) }
            }
            Text(tr("거래를 복기하고, 나만의 기준을 세우세요.", "Review your trades. Refine your process."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (busy) item {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { mutation.cancel(); refresh++ }) { Text(tr("요청 대기 취소", "Stop waiting")) }
            Text(tr("대기를 취소해도 서버에서 시작된 동기화는 계속될 수 있습니다.", "A sync already started on the server may continue."), style = MaterialTheme.typography.bodySmall)
        }
        if (!connectionLoaded) item { LoadingIndicator() }
        connectionError?.let { error -> item { JournalError(error) { refresh++ } } }
        (mutation.failure ?: pollingError)?.let { error -> item { JournalError(error) { mutation.clearFailure(); pollingError = null; refresh++ } } }
        if (connectionLoaded && connectionError == null && connection == null) item {
            JournalCard {
                Text(tr("첫 거래 기록을 연결하세요", "Connect your trading history"), style = MaterialTheme.typography.titleLarge)
                Text(tr("Binance USD-M 선물 계정의 읽기 전용 API 키로 체결 내역을 가져옵니다. API 키는 기기에 저장하지 않습니다.", "Import fills using a read-only Binance USD-M futures API key. Your API key is not saved on this device."))
                Button(onClick = { showConnect = true }, modifier = Modifier.fillMaxWidth(), enabled = !busy) { Text(tr("Binance 연결", "Connect Binance")) }
            }
        }
        connection?.let { connected ->
            item {
                JournalCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("BINANCE · USD-M", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(if (connected.status == "ACTIVE") tr("연결됨", "Connected") else tr("연결 비활성", "Inactive"), color = MaterialTheme.colorScheme.primary)
                    }
                    Text(tr("최근 동기화", "Last synced") + "  " + displayTime(connected.lastSyncedAt), style = MaterialTheme.typography.bodySmall)
                    Text("${connected.tier} · ${connected.historyYears}" + tr("년 보관", " years of history"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (connected.storedFills != null) Text(tr("체결", "Fills") + " ${connected.storedFills} / ${connected.maxFills} · " + tr("금융 이벤트", "Financial events") + " ${connected.storedFinancialEvents ?: 0} / ${connected.maxFinancialEvents}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { perform { sync = repository.sync() } }, enabled = !busy && connected.activeSyncId == null && sync?.running != true && connected.status == "ACTIVE") { Text(tr("동기화", "Sync now")) }
                        OutlinedButton(onClick = { showConnect = true }, enabled = !busy) { Text(tr("키 변경", "Change key")) }
                    }
                    TextButton(onClick = { showDisconnect = true }, enabled = !busy && connected.status == "ACTIVE") { Text(tr("연결 해제", "Disconnect")) }
                }
            }
            sync?.let { job -> item {
                JournalCard {
                    Text(tr("동기화 상태", "Sync status") + " · " + syncLabel(job.status), fontWeight = FontWeight.Bold)
                    if (job.running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (job.totalWindows > 0) Text("${job.completedWindows} / ${job.totalWindows} " + tr("구간 완료", "windows complete"))
                    Text(tr("가져온 체결", "Imported fills") + " ${job.importedFills} · " + tr("금융 이벤트", "Financial events") + " ${job.importedFinancialEvents}")
                    job.errorCode?.let { Text(syncErrorLabel(it), color = MaterialTheme.colorScheme.error) }
                    job.retryAt?.let { Text(tr("재시도 가능 시간", "Retry available") + " · " + displayTime(it)) }
                    if (job.status == "WAITING_QUOTA" || job.status == "PARTIALLY_COMPLETED" || connected.historyStatus != null) Text(tr("과거 내역은 거래소 제한에 따라 나누어 가져올 수 있습니다.", "Historical imports may pause when exchange limits are reached."), style = MaterialTheme.typography.bodySmall)
                    if (connected.historyStatus in setOf("WAITING_QUOTA", "PARTIALLY_COMPLETED", "FAILED")) TextButton(onClick = { perform { sync = repository.sync(history = true) } }, enabled = !busy && connected.activeSyncId == null && !job.running) { Text(tr("과거 내역 다시 가져오기", "Retry historical import")) }
                }
            } }
            item {
                Text(tr("기간별 성과", "Performance"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30, 90, 365).forEach { period -> FilterChip(selected = days == period, onClick = { days = period }, label = { Text("$period" + tr("일", " days")) }) }
                }
                if (summaryLoading) LoadingIndicator()
                else if (summaryError != null) JournalError(summaryError!!) { refresh++ }
                else summary?.let { SummaryCard(it) }
            }
            item {
                Text(tr("거래 내역", "Trades"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = symbolInput, onValueChange = { symbolInput = it.take(40) }, label = { Text(tr("종목 · BTCUSDT", "Symbol · BTCUSDT")) }, singleLine = true, modifier = Modifier.weight(1f))
                    TextButton(onClick = { changeFilters(filters.copy(symbol = symbolInput)) }, enabled = !listLoading) { Text(tr("적용", "Apply")) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("" to tr("전체 방향", "All sides"), "LONG" to "Long", "SHORT" to "Short").forEach { (value, label) -> FilterChip(filters.side == value, { changeFilters(filters.copy(side = value)) }, label = { Text(label) }) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("" to tr("전체 손익", "All outcomes"), "PROFIT" to tr("수익", "Profit"), "LOSS" to tr("손실", "Loss"), "BREAKEVEN" to tr("본전", "Breakeven")).forEach { (value, label) -> FilterChip(filters.outcome == value, { changeFilters(filters.copy(outcome = value)) }, label = { Text(label) }) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filters.important, { changeFilters(filters.copy(important = !filters.important)) }, label = { Text(tr("중요 거래", "Important")) })
                    FilterChip(filters.visibility == "HIDDEN", { changeFilters(filters.copy(visibility = if (filters.visibility == "HIDDEN") "VISIBLE" else "HIDDEN")) }, label = { Text(tr("숨긴 거래", "Hidden")) })
                    TextButton(onClick = { symbolInput = ""; changeFilters(JournalFilters()) }) { Text(tr("초기화", "Reset")) }
                }
            }
            if (listLoading) item { LoadingIndicator() }
            else if (listError != null) item { JournalError(listError!!) { refresh++ } }
            else {
                val data = episodes
                if (data != null && data.items.isEmpty()) item {
                    JournalCard {
                        Text(tr("표시할 거래가 없습니다", "No trades to show"), style = MaterialTheme.typography.titleMedium)
                        Text(tr("조건을 바꾸거나 동기화해 주세요. 아직 가져오지 않은 과거 내역은 동기화 상태에서 확인할 수 있습니다.", "Adjust your filters or sync your account. Check the sync status for pending historical imports."))
                    }
                }
                items(data?.items.orEmpty(), key = { it.id }) { episode -> EpisodeCard(episode) { selectedId = episode.id } }
                if (data != null && data.totalItems > 0) item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { page = (page - 1).coerceAtLeast(1) }, enabled = data.hasPrevious) { Text(tr("이전", "Previous")) }
                        Text("${data.page} / ${data.totalPages}\n${data.totalItems}" + tr("건", " trades"), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { page++ }, enabled = data.hasNext) { Text(tr("다음", "Next")) }
                    }
                }
            }
        }
    }

    if (showConnect) ConnectDialog(onDismiss = { showConnect = false }, onConnect = { key, secret ->
        showConnect = false
        perform {
            connection = repository.connect(key, secret)
            sync = null
            refresh++
        }
    })
    if (showDisconnect) AlertDialog(
        onDismissRequest = { showDisconnect = false }, title = { Text(tr("Binance 연결을 해제할까요?", "Disconnect Binance?")) },
        text = { Text(tr("새 동기화가 중단됩니다. 기존 거래 기록을 삭제하는 기능은 아닙니다. 다시 가져오려면 API 키를 연결해 주세요.", "This stops new syncs. It does not delete existing trading records. Reconnect an API key to import again.")) },
        confirmButton = { TextButton(onClick = { showDisconnect = false; perform { repository.disconnect(); sync = null; refresh++ } }) { Text(tr("연결 해제", "Disconnect")) } },
        dismissButton = { TextButton(onClick = { showDisconnect = false }) { Text(tr("취소", "Cancel")) } },
    )
}

@Composable
private fun ConnectDialog(onDismiss: () -> Unit, onConnect: (String, String) -> Unit) {
    var key by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { key = ""; secret = ""; onDismiss() },
        title = { Text(tr("읽기 전용 API 연결", "Connect a read-only API key")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Binance에서 API 키를 만들고 읽기만 허용해 주세요. 거래·선물 주문·출금·이체 권한은 꺼야 합니다. 키는 인증된 연결을 통해 서버로 보내며 기기에 저장하지 않습니다.", "Create a Binance API key with read access only. Disable trading, futures orders, withdrawals and transfers. Keys are sent through your authenticated connection and are not stored on this device."))
                OutlinedTextField(value = key, onValueChange = { key = it.trim().take(512) }, label = { Text("API key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                OutlinedTextField(value = secret, onValueChange = { secret = it.trim().take(512) }, label = { Text("API secret") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val permissionLabel = tr("읽기 전용 권한 확인", "Verify read-only permissions")
                    Checkbox(checked = confirmed, onCheckedChange = { confirmed = it }, modifier = Modifier.semantics { contentDescription = permissionLabel })
                    Text(tr("읽기 전용 권한을 확인했습니다.", "I have verified read-only permissions."), modifier = Modifier.clickable { confirmed = !confirmed })
                }
            }
        },
        confirmButton = { TextButton(enabled = key.isNotBlank() && secret.isNotBlank() && confirmed, onClick = {
            val submittedKey = key
            val submittedSecret = secret
            key = ""
            secret = ""
            onConnect(submittedKey, submittedSecret)
        }) { Text(tr("연결", "Connect")) } },
        dismissButton = { TextButton(onClick = { key = ""; secret = ""; onDismiss() }) { Text(tr("취소", "Cancel")) } },
    )
}

@Composable
private fun EpisodeCard(episode: JournalEpisode, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text((if (episode.important) "★ " else "") + episode.symbol, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(episode.direction, color = MaterialTheme.colorScheme.primary)
            }
            Text(episode.netPnl + " " + episode.asset, style = MaterialTheme.typography.headlineSmall, color = if (episode.netPnl.startsWith("-")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            Text((if (episode.status == "CLOSED") tr("종료", "Closed") else tr("진행 중", "Open")) + " · " + displayTime(episode.closedAt ?: episode.openedAt), style = MaterialTheme.typography.bodySmall)
            if (!episode.financialsComplete) Text(tr("수수료·펀딩 정산 확인 중", "Fee / funding reconciliation pending"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (episode.memo.isNotBlank()) Text(episode.memo, maxLines = 2, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SummaryCard(summary: JournalSummary) {
    JournalCard {
        Metric(tr("실현 손익", "Realized P&L"), summary.realizedPnl)
        Metric(tr("거래 수수료", "Trading fees"), summary.commission)
        Metric(tr("펀딩 수익·비용", "Funding income / cost"), summary.fundingFee)
        HorizontalDivider()
        Metric(tr("입금", "Deposits"), summary.deposits)
        Metric(tr("출금", "Withdrawals"), summary.withdrawals)
        Metric(tr("순자산 변동 · 입출금 포함", "Net change · includes transfers"), summary.netChange)
        summary.total?.let { stats ->
            HorizontalDivider()
            Text(tr("종료된 거래 기준", "Closed trades only"), fontWeight = FontWeight.Bold)
            PerformanceRow(tr("전체", "All"), stats)
            summary.long?.let { PerformanceRow("Long", it) }
            summary.short?.let { PerformanceRow("Short", it) }
            if (stats.incomplete > 0) Text("${stats.incomplete}" + tr("건의 정산이 아직 완료되지 않았습니다.", " trades still have incomplete financials."), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PerformanceRow(label: String, stats: JournalPerformance) {
    Metric(label + " · ${stats.count}" + tr("건", " trades"), tr("승률 ", "Win rate ") + (stats.winRate?.plus("%") ?: "—"))
}

@Composable
internal fun JournalCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
}

@Composable
internal fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun LoadingIndicator() { Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }

internal fun displayTime(value: String?): String = value?.replace('T', ' ')?.take(16)?.plus(" UTC") ?: "—"

@Composable
internal fun JournalError(error: Throwable, onRetry: () -> Unit) {
    JournalCard {
        Text(journalErrorLabel(error), color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onRetry) { Text(tr("다시 확인", "Try again")) }
    }
}

@Composable
private fun journalErrorLabel(error: Throwable): String {
    val api = error as? ApiException
    return when {
        api?.status == 401 -> tr("로그인이 만료되었습니다. 계정 화면에서 다시 로그인해 주세요.", "Your session has expired. Sign in again from your account.")
        api?.code == "TRADING_CONNECTION_NOT_ACTIVE" -> tr("연결이 비활성 상태입니다. API 키를 다시 연결해 주세요.", "Your connection is inactive. Reconnect an API key.")
        api?.code == "TRADING_SYNC_ALREADY_RUNNING" -> tr("동기화가 이미 진행 중입니다. 상태를 새로고침해 주세요.", "A sync is already running. Refresh its status.")
        api?.code == "TRADING_HISTORY_NOT_DUE" -> tr("거래소의 재시도 가능 시간이 아직 되지 않았습니다.", "The exchange retry window has not opened yet.")
        api?.code == "TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED" -> tr("이 Binance 계정은 다른 계정에 이미 연결되어 있습니다.", "This Binance account is already linked to another account.")
        api?.code == "TRADING_JOURNAL_POLICY_RANGE_EXCEEDED" -> tr("현재 보관 기간을 벗어난 조회입니다. 조회 기간을 줄여 주세요.", "This date range exceeds your history allowance. Choose a shorter range.")
        api?.code?.contains("PERMISSION") == true -> tr("API 키 권한을 확인해 주세요. 거래·출금·이체 권한을 끄고 읽기만 허용해야 합니다.", "Check your API key permissions. Allow reads only and disable trading, withdrawals and transfers.")
        api?.code?.contains("CREDENTIAL") == true -> tr("API 키 또는 Secret을 확인해 주세요.", "Check your API key and secret.")
        api?.status == 403 -> tr("이 작업을 수행할 권한이 없거나 보안 세션을 갱신해야 합니다. 다시 로그인해 주세요.", "Access was denied or your security session needs renewal. Sign in again.")
        api?.status == 429 -> tr("요청이 많습니다. 잠시 후 다시 시도해 주세요.", "Too many requests. Please try again shortly.")
        else -> tr("요청을 완료하지 못했습니다. 연결 상태를 확인하고 다시 시도해 주세요.", "The request could not be completed. Check your connection and try again.")
    }
}

@Composable
private fun syncLabel(status: String): String = when (status) {
    "PENDING", "QUEUED" -> tr("대기 중", "Queued")
    "RUNNING", "IN_PROGRESS" -> tr("가져오는 중", "Importing")
    "COMPLETED" -> tr("완료", "Complete")
    "PARTIALLY_COMPLETED" -> tr("일부 완료", "Partially complete")
    "WAITING_QUOTA" -> tr("거래소 한도 대기", "Waiting for exchange quota")
    "WAITING_RATE_LIMIT" -> tr("요청 제한 대기", "Waiting for rate limit")
    "FAILED" -> tr("동기화 실패", "Sync failed")
    else -> status
}

@Composable
private fun syncErrorLabel(code: String): String = when {
    code.contains("PERMISSION") -> tr("읽기 전용 API 권한을 확인해 주세요.", "Verify the API key has read-only permissions.")
    code.contains("QUOTA") || code.contains("RATE") -> tr("거래소 요청 한도로 대기하고 있습니다.", "Waiting for exchange request limits to reset.")
    code.contains("CREDENTIAL") || code.contains("API_KEY") -> tr("API 키 연결을 확인해 주세요.", "Check the API key connection.")
    else -> tr("동기화를 완료하지 못했습니다. 연결을 확인한 후 다시 시도해 주세요.", "Sync did not finish. Check your connection and try again.")
}
