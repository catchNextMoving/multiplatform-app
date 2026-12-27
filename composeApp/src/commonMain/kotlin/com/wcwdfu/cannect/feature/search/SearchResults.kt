package com.wcwdfu.cannect.feature.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ui.LocalLanguage
import com.wcwdfu.cannect.core.ui.tr
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

@Composable
internal fun SectionCard(content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

@Composable
internal fun SearchPayloadCard(payload: JsonObject, onOpenMarket: (String, String, Long?, Long?) -> Unit) {
    val english = LocalLanguage.current == "en"
    val status = payload.text("status")?.uppercase().orEmpty()
    val results = remember(payload) { parseSearchMatches(payload) }
    var expanded by remember(payload) { mutableStateOf(false) }
    SectionCard {
        val pattern = remember(payload) { parseInputPattern(payload) }
        val chart = pattern?.chartLabel.orEmpty()
        if (chart.isNotBlank()) Text(tr("입력 차트 · $chart", "Input chart · $chart"), style = MaterialTheme.typography.bodySmall)
        pattern?.source?.let { source ->
            val label = source.label(english)
            Text(tr("패턴 출처 · $label", "Pattern source · $label"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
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
