package com.wcwdfu.cannect.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.*
import com.wcwdfu.cannect.core.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

private data class Snapshot(val symbol: String, val close: String, val values: List<Double>, val timeframe: String)

@Composable
fun HomeScreen(services: AppServices, onSearch: () -> Unit, onMarket: () -> Unit, onCommunity: () -> Unit, onJournal: () -> Unit) {
    val user by services.session.user.collectAsState()
    var snapshot by remember { mutableStateOf<Snapshot?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        loading = true
        failed = false
        try {
            val catalog = services.api.get("/api/v1/market/catalog").objectOrEmpty()
            val listingId = catalog.text("defaultListingId")
            val listing = catalog.items("symbols").map { it.objectOrEmpty() }.firstOrNull { it.text("id") == listingId }
            if (listing != null) {
                val frames = listing.items("supportedTimeframes").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                val frame = if ("1h" in frames) "1h" else frames.firstOrNull() ?: "1d"
                val response = services.api.get("/api/v1/market/candles/latest", mapOf("listingId" to listingId, "timeframe" to frame, "limit" to "48")).objectOrEmpty()
                val candles = response.items("candles").map { it.objectOrEmpty() }
                if (candles.isNotEmpty()) snapshot = Snapshot(listing.text("symbol"), compactPrice(candles.last().text("close")), candles.map { it.number("close") }, frame)
            }
        } catch (error: CancellationException) { throw error } catch (_: Exception) { failed = true } finally { loading = false }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (user == null) tr("YOUR NEXT PERSPECTIVE", "YOUR NEXT PERSPECTIVE") else tr("${user?.nickname ?: user?.name}님의 워크스페이스", "Your workspace"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Text(tr("차트 너머의 흐름을\n발견하세요.", "Find the story\nbeyond the chart."), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(listOf(Color(0xFF153E75), Color(0xFF122A4C)))).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tr("차트 이미지 검색", "CHART IMAGE SEARCH"), color = Color(0xFF87DFFF), style = MaterialTheme.typography.labelLarge)
            Text(tr("지금 보고 있는 패턴,\n과거에는 어땠을까요?", "Seen this pattern before?\nExplore its history."), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(tr("이미지를 올리고 유사한 과거 구간을 비교해 보세요.", "Upload a chart to compare similar historical periods."), color = Color(0xFFC0D2EC), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onSearch, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF347FF0), contentColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                Text(tr("차트 검색 시작하기  →", "Explore a chart  →"), modifier = Modifier.padding(4.dp))
            }
            Text(tr("PNG · JPEG / 최대 8MB · 로그인 없이 체험", "PNG · JPEG / Up to 8MB · Try without signing in"), color = Color(0xFFA8BEDC), style = MaterialTheme.typography.labelSmall)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(tr("시장 살펴보기", "Market overview"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TextButton(onClick = onMarket) { Text(tr("전체 보기 →", "View markets →")) }
            }
            Card(onClick = onMarket, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val data = snapshot
                    if (data != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(data.symbol, fontWeight = FontWeight.Bold)
                            Text("${data.timeframe} · " + tr("저장된 가격", "Stored price"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                        }
                        Text(data.close, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        PriceLine(data.values)
                        Text(tr("최근 저장된 캔들 기준 · 실시간 시세가 아닙니다", "Latest stored candles · Not a live quote"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    } else if (!loading) Text(tr("시장 데이터를 불러오지 못했습니다.", "Market data is unavailable."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (failed || (!loading && data == null)) TextButton(onClick = { refresh++ }) { Text(tr("다시 불러오기", "Try again")) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FeatureCard(tr("매매일지", "Trading journal"), tr("기록을 쌓고\n나의 매매를 돌아보세요", "Review your trades\nand build perspective"), onJournal, Modifier.weight(1f))
            FeatureCard(tr("커뮤니티", "Community"), tr("시장의 관점을\n함께 나눠보세요", "Share your views\nwith the community"), onCommunity, Modifier.weight(1f))
        }
        Text(tr("과거의 유사성은 미래 수익을 보장하지 않습니다. 검색 결과와 분석은 참고 정보로 활용하세요.", "Historical similarity does not guarantee future returns. Search results and analysis are for reference."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
    }
}

internal fun compactPrice(value: String): String = if ('.' in value && !value.contains('e', ignoreCase = true)) value.trimEnd('0').trimEnd('.') else value

@Composable
private fun FeatureCard(title: String, description: String, onClick: () -> Unit, modifier: Modifier) {
    Card(onClick = onClick, modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("↗", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun PriceLine(values: List<Double>) {
    val color = MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.fillMaxWidth().height(70.dp)) {
        if (values.size < 2) return@Canvas
        val low = values.min()
        val range = (values.max() - low).coerceAtLeast(0.000001)
        val path = Path()
        values.forEachIndexed { index, value ->
            val x = size.width * index / (values.size - 1)
            val y = (size.height * (1 - (value - low) / range)).toFloat().coerceIn(2f, size.height - 2f)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx()))
    }
}
