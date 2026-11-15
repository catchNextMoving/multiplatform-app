package com.wcwdfu.cannect.feature.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ui.tr
import com.wcwdfu.cannect.core.ui.AppBackHandler
import com.wcwdfu.cannect.core.ui.LeaveGuard
import com.wcwdfu.cannect.core.ui.rememberLeaveNavigation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun JournalDetailScreen(repository: JournalRepository, id: Long, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var detail by remember(id) { mutableStateOf<JournalDetail?>(null) }
    var loading by remember(id) { mutableStateOf(true) }
    var error by remember(id) { mutableStateOf<Throwable?>(null) }
    var actionError by remember(id) { mutableStateOf<Throwable?>(null) }
    var busy by remember(id) { mutableStateOf(false) }
    var actionJob by remember(id) { mutableStateOf<Job?>(null) }
    var refresh by remember(id) { mutableIntStateOf(0) }
    var memo by remember(id) { mutableStateOf("") }
    var savedMemo by remember(id) { mutableStateOf("") }
    var message by remember(id) { mutableStateOf(false) }
    var confirmHidden by remember(id) { mutableStateOf(false) }
    val leave = rememberLeaveNavigation()
    LeaveGuard(enabled = { busy || memo != savedMemo },
        title = tr("거래 상세에서 나갈까요?", "Leave trade details?"),
        message = if (busy) tr("저장 요청의 응답을 기다리고 있습니다. 이동하면 결과를 다시 확인해야 합니다.", "A save request is still pending. If you leave, check its result when you return.")
        else tr("저장하지 않은 메모가 사라집니다. 이동할까요?", "Your unsaved trade notes will be lost. Continue?"))
    AppBackHandler(enabled = true) { leave(onBack) }

    fun perform(action: suspend () -> Unit) {
        actionJob = scope.launch {
            busy = true
            actionError = null
            try { action() } catch (failure: CancellationException) { throw failure } catch (failure: Exception) { actionError = failure } finally { busy = false }
        }
    }
    LaunchedEffect(id, refresh) {
        loading = true
        error = null
        try {
            val loaded = repository.detail(id)
            detail = loaded
            if (memo == savedMemo) memo = loaded.episode.memo
            savedMemo = loaded.episode.memo
        } catch (failure: CancellationException) { throw failure } catch (failure: Exception) { error = failure } finally { loading = false }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            TextButton(onClick = { leave(onBack) }, enabled = !busy) { Text(tr("← 거래 목록", "← Back to trades")) }
            Text(detail?.episode?.symbol ?: tr("거래 상세", "Trade details"), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        }
        if (busy) item {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { actionJob?.cancel(); refresh++ }) { Text(tr("요청 대기 취소", "Stop waiting")) }
        }
        if (loading) item { LoadingIndicator() }
        error?.let { item { JournalError(it) { refresh++ } } }
        actionError?.let { item { JournalError(it) { actionError = null } } }
        detail?.let { loaded ->
            val episode = loaded.episode
            item {
                JournalCard {
                    Text(episode.direction + " · " + if (episode.status == "CLOSED") tr("종료", "Closed") else tr("진행 중", "Open"), color = MaterialTheme.colorScheme.primary)
                    Text(episode.netPnl + " " + episode.asset, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = if (episode.netPnl.startsWith("-")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Text(tr("순손익 · 수수료와 펀딩 반영", "Net P&L · includes fees and funding"), style = MaterialTheme.typography.bodySmall)
                    if (!episode.financialsComplete) Text(tr("정산이 완료되지 않아 손익이 변경될 수 있습니다.", "Financial reconciliation is incomplete; these figures may change."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Metric(tr("진입", "Opened"), displayTime(episode.openedAt))
                    Metric(tr("종료", "Closed"), displayTime(episode.closedAt))
                    Metric(tr("평균 진입가", "Average entry"), episode.entryPrice)
                    Metric(tr("평균 청산가", "Average exit"), episode.exitPrice)
                    Metric(tr("진입 수량", "Entry quantity"), episode.entryQuantity)
                    Metric(tr("청산 수량", "Exit quantity"), episode.exitQuantity)
                    Metric(tr("체결 수", "Fills"), episode.fillCount.toString())
                    HorizontalDivider()
                    Metric(tr("실현 손익", "Realized P&L"), episode.realizedPnl + " " + episode.asset)
                    Metric(tr("수수료", "Commission"), episode.commission + " " + episode.asset)
                    Metric(tr("펀딩", "Funding"), episode.fundingFee + " " + episode.asset)
                    episode.commissionByAsset.forEach { (asset, value) -> Metric(tr("원래 수수료", "Original commission") + " · $asset", value) }
                }
            }
            item {
                JournalCard {
                    Text(tr("내 거래 관리", "Organize this trade"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(tr("중요 거래", "Important trade"))
                        val importantLabel = tr("중요 거래", "Important trade")
                        Switch(checked = episode.important, enabled = !busy && !loading, modifier = Modifier.semantics { contentDescription = importantLabel }, onCheckedChange = { value -> perform { repository.state(id, important = value); refresh++ } })
                    }
                    Text(tr("중요 거래는 별도로 모아볼 수 있습니다.", "Filter your trade list to revisit important trades."), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { confirmHidden = true }, enabled = !busy && !loading) { Text(if (episode.hidden) tr("숨김 해제", "Unhide trade") else tr("거래 숨기기", "Hide trade")) }
                }
            }
            item {
                JournalCard {
                    Text(tr("복기 메모", "Trade notes"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = memo,
                        onValueChange = { memo = it; message = false },
                        enabled = !busy,
                        label = { Text(tr("진입 근거, 배운 점, 다음 계획", "Entry rationale, lessons, next steps")) },
                        modifier = Modifier.fillMaxWidth(), minLines = 5, maxLines = 12,
                        isError = memo.length > 4000,
                        supportingText = { Text("${memo.length} / 4000") },
                    )
                    Button(onClick = { perform {
                        val submitted = memo
                        repository.memo(id, submitted)
                        savedMemo = submitted
                        message = true
                    } }, enabled = !busy && memo.length <= 4000 && memo != savedMemo, modifier = Modifier.fillMaxWidth()) { Text(tr("메모 저장", "Save notes")) }
                    if (message) Text(tr("메모를 저장했습니다.", "Notes saved."), color = MaterialTheme.colorScheme.primary)
                }
            }
            item { Text(tr("체결 타임라인", "Fill timeline"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            if (loaded.fills.isEmpty()) item { Text(tr("표시할 체결 내역이 없습니다.", "No fills to show.")) }
            items(loaded.fills, key = { it.sequence }) { fill ->
                JournalCard {
                    Text("#${fill.sequence} · ${fill.side} · ${fill.type}", fontWeight = FontWeight.Bold)
                    Text(displayTime(fill.time), style = MaterialTheme.typography.bodySmall)
                    Metric(tr("체결가", "Price"), fill.price)
                    Metric(tr("수량", "Quantity"), fill.quantity)
                    Metric(tr("수수료", "Fee"), fill.commission + " " + fill.commissionAsset)
                }
            }
        }
    }

    if (confirmHidden) AlertDialog(
        onDismissRequest = { confirmHidden = false },
        title = { Text(if (detail?.episode?.hidden == true) tr("목록에 다시 표시할까요?", "Show this trade again?") else tr("이 거래를 숨길까요?", "Hide this trade?")) },
        text = { Text(tr("숨겨도 원본 거래는 삭제되지 않습니다. 숨긴 거래 필터에서 다시 확인할 수 있습니다.", "Hiding a trade does not delete its records. Find it again using the Hidden filter.")) },
        confirmButton = { TextButton(onClick = {
            confirmHidden = false
            perform { repository.state(id, hidden = detail?.episode?.hidden != true); refresh++ }
        }) { Text(tr("확인", "Confirm")) } },
        dismissButton = { TextButton(onClick = { confirmHidden = false }) { Text(tr("취소", "Cancel")) } },
    )
}
