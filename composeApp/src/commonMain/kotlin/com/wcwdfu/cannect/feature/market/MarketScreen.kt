package com.wcwdfu.cannect.feature.market

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.AppServices
import com.wcwdfu.cannect.core.ui.AppBackHandler
import com.wcwdfu.cannect.core.ui.LocalLanguage
import com.wcwdfu.cannect.core.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Composable
fun MarketScreen(services: AppServices, target: MarketTarget? = null) {
    val english = LocalLanguage.current == "en"
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<MarketCatalog?>(null) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    var loadingCatalog by remember { mutableStateOf(true) }
    var catalogRefresh by remember { mutableIntStateOf(0) }
    var selectedId by remember { mutableStateOf<String?>(target?.listingId) }
    var timeframe by remember { mutableStateOf(target?.timeframe ?: "1h") }
    var range by remember { mutableStateOf(target) }
    var candles by remember { mutableStateOf<List<MarketCandle>>(emptyList()) }
    var loadingCandles by remember { mutableStateOf(false) }
    var candleError by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var loadingEarlier by remember { mutableStateOf(false) }
    var earlierJob by remember { mutableStateOf<Job?>(null) }
    var noEarlierCandles by remember { mutableStateOf(false) }
    var chooser by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var favoritesOnly by remember { mutableStateOf(false) }
    var favorites by remember {
        mutableStateOf(runCatching { (Json.parseToJsonElement(services.platform.store.getString("market.favorites") ?: "[]") as JsonArray).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet() }.getOrDefault(emptySet()))
    }
    val listing = catalog?.listings?.find { it.id == selectedId }
    val seriesKey = "$selectedId:$timeframe:${range?.startTime}:${range?.endTime}"

    fun toggleFavorite(id: String) {
        favorites = if (id in favorites) favorites - id else favorites + id
        services.platform.store.putString("market.favorites", JsonArray(favorites.map(::JsonPrimitive)).toString())
    }

    fun selectListing(item: MarketListing) {
        selectedId = item.id
        if (timeframe !in item.timeframes) timeframe = item.timeframes.first()
        range = null
        chooser = false
    }

    LaunchedEffect(target) {
        if (target != null) {
            selectedId = target.listingId
            timeframe = target.timeframe
            range = target
        }
    }

    LaunchedEffect(catalogRefresh) {
        loadingCatalog = true
        catalogError = null
        try {
            val incoming = parseMarketCatalog(services.api.get("/api/v1/market/catalog"))
            catalog = incoming
            if (selectedId == null) {
                val initial = incoming.listings.find { it.id == incoming.defaultListingId } ?: incoming.listings.firstOrNull()
                selectedId = initial?.id
                if (initial != null && timeframe !in initial.timeframes) timeframe = initial.timeframes.first()
            }
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            catalogError = if (english) "Could not load the market catalog. Check your connection and try again." else "종목 목록을 불러오지 못했어요. 연결을 확인하고 다시 시도해 주세요."
        } finally { loadingCatalog = false }
    }

    LaunchedEffect(seriesKey, refresh, catalog) {
        earlierJob?.cancel()
        loadingEarlier = false
        candles = emptyList()
        noEarlierCandles = false
        candleError = null
        val current = listing ?: return@LaunchedEffect
        if (timeframe !in current.timeframes) {
            candleError = if (english) "This timeframe is not supported for the selected market." else "이 종목에서 제공하지 않는 시간 간격이에요. 다른 시간 간격을 선택해 주세요."
            return@LaunchedEffect
        }
        loadingCandles = true
        try {
            val historical = range?.takeIf { it.startTime != null && it.endTime != null }
            if (historical != null) require(historical.startTime!! < historical.endTime!!) { "Invalid chart range" }
            val params = mutableMapOf("listingId" to current.id, "timeframe" to timeframe)
            val path = if (historical != null) {
                params["startTime"] = "${historical.startTime}"
                params["endTime"] = "${historical.endTime}"
                "/api/v1/market/candles"
            } else {
                params["limit"] = "200"
                "/api/v1/market/candles/latest"
            }
            candles = parseMarketCandles(services.api.get(path, params), current.id, timeframe)
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            candleError = if (english) "Could not load this chart. Check your connection and retry." else "차트를 불러오지 못했어요. 연결 상태를 확인하고 다시 시도해 주세요."
        } finally { loadingCandles = false }
    }

    AppBackHandler(enabled = chooser) { chooser = false }

    if (chooser) {
        val filtered = remember(catalog, query, favoritesOnly, favorites) {
            catalog?.listings.orEmpty().filter { item ->
                (!favoritesOnly || item.id in favorites) && (query.isBlank() || listOf(item.symbol, item.displayName, item.exchange).any { it.contains(query.trim(), ignoreCase = true) })
            }.sortedByDescending { it.id in favorites }
        }
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                TextButton(onClick = { chooser = false }) { Text(tr("← 차트로 돌아가기", "← Back to chart")) }
                Text(tr("종목 찾기", "Find a market"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text(tr("종목명, 심볼, 거래소 검색", "Search symbol, name, or exchange")) }, singleLine = true)
                FilterChip(selected = favoritesOnly, onClick = { favoritesOnly = !favoritesOnly }, label = { Text(tr("즐겨찾기만", "Favorites only")) })
                Text(tr("즐겨찾기는 이 기기에만 저장돼요.", "Favorites are stored on this device only."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("${filtered.size}개 종목", "${filtered.size} markets"), style = MaterialTheme.typography.labelMedium)
            }
            if (filtered.isEmpty()) item { Text(tr("조건에 맞는 종목이 없어요.", "No markets match your search.")) }
            items(filtered, key = { it.id }) { item ->
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f).clickable { selectListing(item) }.padding(8.dp)) {
                            Text(item.symbol, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(item.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.exchange, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { toggleFavorite(item.id) }) { Text(if (item.id in favorites) tr("★ 해제", "★ Remove") else tr("☆ 저장", "☆ Save")) }
                    }
                }
            }
        }
        return
    }

    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("시장 차트", "Market charts"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(tr("실제 가격 흐름을 자세히 살펴보세요.", "Explore historical market price action."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { chooser = true }, enabled = catalog != null, modifier = Modifier.fillMaxWidth()) { Text(listing?.let { "${it.symbol} · ${it.exchange}  ▾" } ?: tr("종목 선택", "Choose market")) }
            }
        }
        if (loadingCatalog) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        catalogError?.let { message -> item {
            Text(message, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { catalogRefresh++ }) { Text(tr("종목 목록 다시 불러오기", "Retry market catalog")) }
        } }
        if (!loadingCatalog && catalog != null && listing == null) item {
            Text(if (selectedId != null) tr("이 검색 결과의 종목은 현재 목록에서 제공되지 않아요. 다른 종목을 선택해 주세요.", "This search result's market is no longer in the catalog. Choose another market.") else tr("제공되는 종목이 아직 없어요.", "No markets are available yet."))
        }
        listing?.let { current ->
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(current.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(listOfNotNull(current.exchange, current.currency).joinToString(" · "), style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = { toggleFavorite(current.id) }) { Text(if (current.id in favorites) tr("★ 저장됨", "★ Saved") else tr("☆ 즐겨찾기", "☆ Save")) }
                }
                if (current.status != "TRADING") Text(tr("시장 상태: ${current.status}", "Market status: ${current.status}"), style = MaterialTheme.typography.labelSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(current.timeframes) { frame -> FilterChip(selected = timeframe == frame, onClick = { timeframe = frame }, label = { Text(frame) }) }
                }
            }
        }
        range?.takeIf { it.startTime != null && it.endTime != null }?.let { historical -> item {
            MarketCard {
                Text(tr("검색된 과거 패턴 구간", "Matched historical range"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text("${formatMarketTime(historical.startTime!!)} – ${formatMarketTime(historical.endTime!!)} UTC", style = MaterialTheme.typography.bodySmall)
                Text(tr("파란 배경이 검색된 구간입니다.", "The blue background marks the matched range."), style = MaterialTheme.typography.labelSmall)
                TextButton(onClick = { range = null }) { Text(tr("최근 데이터 보기", "View recent data")) }
            }
        } }
        if (loadingCandles) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        candleError?.let { message -> item {
            Text(message, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { refresh++ }, enabled = !loadingCandles) { Text(tr("차트 다시 불러오기", "Retry chart")) }
        } }
        if (candles.isNotEmpty()) item {
            MarketCard { MarketChart(candles, range, seriesKey) }
        }
        if (!loadingCandles && candleError == null && listing != null && candles.isEmpty()) item { Text(tr("이 구간에는 표시할 캔들 데이터가 없어요.", "No candle data is available for this range.")) }
        if (listing != null) item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { refresh++ }, enabled = !loadingCandles && !loadingEarlier, modifier = Modifier.weight(1f)) { Text(tr("새로고침", "Refresh")) }
                OutlinedButton(onClick = {
                    val currentId = selectedId ?: return@OutlinedButton
                    val currentFrame = timeframe
                    val currentKey = seriesKey
                    val first = candles.firstOrNull()?.time ?: return@OutlinedButton
                    earlierJob = scope.launch {
                        loadingEarlier = true
                        try {
                            val older = parseMarketCandles(services.api.get("/api/v1/market/candles/latest", mapOf("listingId" to currentId, "timeframe" to currentFrame, "limit" to "200", "endTime" to "${first - 1}")), currentId, currentFrame)
                            val activeKey = "$selectedId:$timeframe:${range?.startTime}:${range?.endTime}"
                            if (activeKey != currentKey) return@launch
                            val before = older.filter { it.time < first }
                            noEarlierCandles = before.isEmpty()
                            candles = mergeMarketCandles(before, candles).takeLast(2_000)
                        } catch (failure: Throwable) {
                            if (failure is CancellationException) throw failure
                            candleError = if (english) "Earlier candles could not be loaded. Try again." else "이전 캔들을 불러오지 못했어요. 다시 시도해 주세요."
                        } finally { loadingEarlier = false }
                    }
                }, enabled = candles.isNotEmpty() && candles.size < 2_000 && !loadingEarlier && !loadingCandles && !noEarlierCandles, modifier = Modifier.weight(1f)) { Text(if (loadingEarlier) tr("불러오는 중", "Loading") else tr("이전 200봉", "Earlier 200")) }
            }
            if (noEarlierCandles) Text(tr("더 이전 데이터가 없어요.", "No earlier data is available."), style = MaterialTheme.typography.bodySmall)
        }
        item {
            Text(tr("저장된 시장 데이터이며 실시간 호가는 아닙니다. 최신 봉도 제공 시점에 따라 지연될 수 있어요. 시간은 UTC로 표시합니다. 즐겨찾기는 이 기기에만 저장됩니다.", "This is stored market data, not live quotes. The newest candle may be delayed. Times are UTC. Favorites are stored on this device only."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 20.dp))
        }
    }
}

@Composable
private fun MarketCard(content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}
