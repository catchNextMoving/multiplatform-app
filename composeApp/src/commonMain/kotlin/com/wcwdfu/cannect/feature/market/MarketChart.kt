package com.wcwdfu.cannect.feature.market

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wcwdfu.cannect.core.ui.tr
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
internal fun MarketChart(candles: List<MarketCandle>, target: MarketTarget?, seriesKey: String) {
    var desiredCount by remember(seriesKey) { mutableIntStateOf(60) }
    var endTime by remember(seriesKey) { mutableStateOf<Long?>(null) }
    var selectedTime by remember(seriesKey) { mutableStateOf<Long?>(null) }
    var panRemainder by remember(seriesKey) { mutableFloatStateOf(0f) }
    val total = candles.size
    val endIndex = endTime?.let { time -> candles.indexOfLast { it.time <= time }.takeIf { it >= 0 } } ?: (total - 1)
    val window = clampCandleWindow(total, endIndex - desiredCount + 1, desiredCount)
    val visible = candles.drop(window.start).take(window.count)
    if (visible.isEmpty()) return
    val selected = candles.find { it.time == selectedTime } ?: visible.last()
    val minimum = visible.minOf { it.low }
    val maximum = visible.maxOf { it.high }
    val spread = max(maximum - minimum, max(abs(maximum) * 0.005, 0.00000001))
    val floor = minimum - spread * 0.08
    val ceiling = maximum + spread * 0.08
    val rising = Color(0xFF31C6A2)
    val falling = Color(0xFFF47B8A)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    val crosshair = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
    val chartDescription = tr("가격 캔들과 거래량 차트. 두 손가락으로 확대, 좌우로 이동하고 봉을 눌러 가격을 확인하세요. 아래 버튼으로도 조작할 수 있어요.", "Price candles and volume. Pinch to zoom, drag to pan, and tap a candle to inspect it. Buttons below offer the same controls.")

    fun moveWindow(delta: Int) {
        val moved = clampCandleWindow(total, window.start + delta, window.count)
        endTime = candles[moved.start + moved.count - 1].time
    }
    val gestureWindow by rememberUpdatedState(window)
    val panWindow by rememberUpdatedState<(Int) -> Unit>({ moveWindow(it) })

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatMarketNumber(selected.close), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = if (selected.close >= selected.open) rising else falling)
            Text("${visible.size} ${tr("봉", "candles")}", style = MaterialTheme.typography.labelMedium)
        }
        Text("${formatMarketTime(selected.time)} UTC", style = MaterialTheme.typography.labelMedium)
        Text(tr("시가 ${formatMarketNumber(selected.open)} · 고가 ${formatMarketNumber(selected.high)}\n저가 ${formatMarketNumber(selected.low)} · 종가 ${formatMarketNumber(selected.close)}\n거래량 ${formatMarketNumber(selected.volume)}", "O ${formatMarketNumber(selected.open)} · H ${formatMarketNumber(selected.high)}\nL ${formatMarketNumber(selected.low)} · C ${formatMarketNumber(selected.close)}\nVolume ${formatMarketNumber(selected.volume)}"), style = MaterialTheme.typography.bodySmall)
        Box {
            Canvas(Modifier.fillMaxWidth().height(300.dp).semantics { contentDescription = chartDescription }
                .pointerInput(candles, window, target) {
                    detectTapGestures { offset ->
                        val index = (offset.x / size.width * visible.size).toInt().coerceIn(0, visible.lastIndex)
                        selectedTime = visible[index].time
                    }
                }
                .pointerInput(candles, seriesKey) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        if (zoom != 1f && zoom.isFinite() && zoom > 0f) desiredCount = (gestureWindow.count / zoom).roundToInt().coerceIn(minOf(10, total), total)
                        panRemainder += -pan.x / size.width * gestureWindow.count
                        val steps = panRemainder.toInt()
                        if (steps != 0) {
                            panWindow(steps)
                            panRemainder -= steps
                        }
                    }
                }) {
                val priceHeight = size.height * 0.75f
                val volumeTop = size.height * 0.82f
                val step = size.width / visible.size
                val bodyWidth = (step * 0.62f).coerceAtLeast(1f)
                val volumeMaximum = visible.maxOf { it.volume }.takeIf { it > 0 } ?: 1.0
                fun y(price: Double): Float = ((ceiling - price) / (ceiling - floor) * priceHeight).toFloat()
                repeat(4) { row -> drawLine(grid, Offset(0f, row * priceHeight / 3), Offset(size.width, row * priceHeight / 3), strokeWidth = 1.dp.toPx()) }
                visible.forEachIndexed { index, candle ->
                    val x = (index + 0.5f) * step
                    val color = if (candle.close >= candle.open) rising else falling
                    if (target?.startTime != null && target.endTime != null && candle.time in target.startTime..target.endTime) drawRect(highlight, Offset(index * step, 0f), Size(step, priceHeight))
                    drawLine(color, Offset(x, y(candle.high)), Offset(x, y(candle.low)), strokeWidth = 1.2.dp.toPx())
                    drawRect(color, Offset(x - bodyWidth / 2, minOf(y(candle.open), y(candle.close))), Size(bodyWidth, max(abs(y(candle.open) - y(candle.close)), 1.5f)))
                    val volumeHeight = (candle.volume / volumeMaximum * (size.height - volumeTop)).toFloat()
                    drawRect(color.copy(alpha = 0.5f), Offset(x - bodyWidth / 2, size.height - volumeHeight), Size(bodyWidth, volumeHeight))
                    if (candle.time == selected.time) drawLine(crosshair, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                }
                drawLine(crosshair, Offset(0f, y(selected.close).coerceIn(0f, priceHeight)), Offset(size.width, y(selected.close).coerceIn(0f, priceHeight)), strokeWidth = 1.dp.toPx())
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${formatMarketTime(visible.first().time)} UTC", style = MaterialTheme.typography.labelSmall)
            Text("${formatMarketTime(visible.last().time)} UTC", style = MaterialTheme.typography.labelSmall)
        }
        Text(tr("표시 범위 ${formatMarketNumber(minimum)} – ${formatMarketNumber(maximum)} · 하단 막대: 거래량", "Price range ${formatMarketNumber(minimum)} – ${formatMarketNumber(maximum)} · Lower bars: volume"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { moveWindow(-max(1, window.count / 3)) }, enabled = window.start > 0, modifier = Modifier.weight(1f)) { Text(tr("← 이전", "← Earlier")) }
            OutlinedButton(onClick = { moveWindow(max(1, window.count / 3)) }, enabled = window.start + window.count < total, modifier = Modifier.weight(1f)) { Text(tr("다음 →", "Later →")) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { desiredCount = max(10, window.count * 2 / 3) }, enabled = window.count > 10, modifier = Modifier.weight(1f)) { Text(tr("확대 +", "Zoom +")) }
            TextButton(onClick = { desiredCount = minOf(total, max(window.count + 1, window.count * 3 / 2)) }, enabled = window.count < total, modifier = Modifier.weight(1f)) { Text(tr("축소 −", "Zoom −")) }
            TextButton(onClick = {
                desiredCount = 60
                endTime = null
                selectedTime = null
            }, modifier = Modifier.weight(1f)) { Text(tr("초기화", "Reset")) }
        }
        val selectedIndex = candles.indexOfFirst { it.time == selected.time }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = {
                selectedTime = candles[selectedIndex - 1].time
                if (selectedIndex - 1 < window.start) moveWindow(-1)
            }, enabled = selectedIndex > 0, modifier = Modifier.weight(1f)) { Text(tr("이전 봉 가격", "Previous candle")) }
            TextButton(onClick = {
                selectedTime = candles[selectedIndex + 1].time
                if (selectedIndex + 1 >= window.start + window.count) moveWindow(1)
            }, enabled = selectedIndex in 0 until candles.lastIndex, modifier = Modifier.weight(1f)) { Text(tr("다음 봉 가격", "Next candle")) }
        }
    }
}
