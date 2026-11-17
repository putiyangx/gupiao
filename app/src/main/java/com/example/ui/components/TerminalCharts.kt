package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.KlineBar
import com.example.domain.model.MinutePoint
import com.example.ui.theme.AvgPriceYellow
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.ElevatedCardBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LocalMarketColors
import com.example.ui.theme.Ma10Color
import com.example.ui.theme.Ma20Color
import com.example.ui.theme.Ma5Color
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberDim
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ChartAlertLine(
    val price: Double,
    val label: String,
    val isBuyOrStopSignal: Boolean,
)

enum class KlineSubChartMode(val label: String) {
    VOLUME("VOL"),
    MACD("MACD")
}

@Composable
fun IntradayMinuteChart(
    points: List<MinutePoint>,
    prevClose: Double,
    alertLines: List<ChartAlertLine> = emptyList(),
    chartHeight: Dp = 178.dp,
    modifier: Modifier = Modifier,
) {
    val marketColors = LocalMarketColors.current
    val textMeasurer = rememberTextMeasurer()
    var selectedIdx by remember(points) { mutableStateOf<Int?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(TerminalSlate)
            .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        val activePoint = selectedIdx?.let { points.getOrNull(it) } ?: points.lastOrNull()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (activePoint != null) {
                val pct = if (prevClose > 0) (activePoint.price - prevClose) / prevClose * 100.0 else 0.0
                val pColor = marketColors.colorForChange(pct)
                Text(
                    text = "${activePoint.time}  价 ¥${formatPrice(activePoint.price)} (${formatSignedPct(pct)})",
                    style = TerminalMonoSmall,
                    color = pColor
                )
                Text(
                    text = "均 ¥${formatPrice(activePoint.avgPrice)}",
                    style = TerminalMonoSmall,
                    color = AvgPriceYellow
                )
            } else {
                Text("分时走势", style = TerminalMonoSmall, color = TextSecondary)
            }
        }

        Spacer(Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
        ) {
            if (points.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("暂无分时数据", style = TerminalMonoSmall, color = TextMuted)
                }
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(points) {
                            detectTapGestures { offset ->
                                val idx = ((offset.x / size.width) * (points.size - 1))
                                    .roundToInt()
                                    .coerceIn(0, points.lastIndex)
                                selectedIdx = idx
                            }
                        }
                        .pointerInput(points) {
                            detectHorizontalDragGestures(
                                onDragEnd = { selectedIdx = null },
                                onDragCancel = { selectedIdx = null }
                            ) { change, _ ->
                                val idx = ((change.position.x / size.width) * (points.size - 1))
                                    .roundToInt()
                                    .coerceIn(0, points.lastIndex)
                                selectedIdx = idx
                            }
                        }
                ) {
                    val priceHeight = size.height * 0.72f
                    val volTop = size.height * 0.78f
                    val volHeight = size.height - volTop

                    val baseline = if (prevClose > 0) prevClose else points.first().price
                    val allPrices = points.map { it.price } + points.map { it.avgPrice } +
                        alertLines.map { it.price } + listOf(baseline)
                    val maxDiff = allPrices.maxOfOrNull { abs(it - baseline) }?.coerceAtLeast(baseline * 0.01) ?: 1.0
                    val minP = baseline - maxDiff * 1.15
                    val maxP = baseline + maxDiff * 1.15
                    val range = (maxP - minP).coerceAtLeast(0.01)

                    fun yForPrice(p: Double): Float {
                        return priceHeight - (((p - minP) / range).toFloat() * priceHeight)
                    }

                    // Horizontal grid & prevClose dashed baseline
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    val baseY = yForPrice(baseline)
                    drawLine(
                        color = TextMuted.copy(alpha = 0.6f),
                        start = Offset(0f, baseY),
                        end = Offset(size.width, baseY),
                        strokeWidth = 1.5f,
                        pathEffect = dashEffect
                    )
                    drawLine(
                        color = HairlineBorder,
                        start = Offset(0f, priceHeight),
                        end = Offset(size.width, priceHeight),
                        strokeWidth = 1f
                    )

                    // Price & VWAP paths
                    val pricePath = Path()
                    val fillPath = Path()
                    val avgPath = Path()
                    val stepX = if (points.size > 1) size.width / (points.size - 1).toFloat() else size.width

                    points.forEachIndexed { i, pt ->
                        val x = i * stepX
                        val y = yForPrice(pt.price)
                        val avgY = yForPrice(pt.avgPrice)
                        if (i == 0) {
                            pricePath.moveTo(x, y)
                            fillPath.moveTo(x, priceHeight)
                            fillPath.lineTo(x, y)
                            avgPath.moveTo(x, avgY)
                        } else {
                            pricePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                            avgPath.lineTo(x, avgY)
                        }
                        if (i == points.lastIndex) {
                            fillPath.lineTo(x, priceHeight)
                            fillPath.close()
                        }
                    }

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(CyanSignal.copy(alpha = 0.25f), Color.Transparent),
                            startY = 0f,
                            endY = priceHeight
                        )
                    )
                    drawPath(
                        path = pricePath,
                        color = CyanSignal,
                        style = Stroke(width = 2.4f, cap = StrokeCap.Round)
                    )
                    drawPath(
                        path = avgPath,
                        color = AvgPriceYellow,
                        style = Stroke(width = 1.8f, cap = StrokeCap.Round)
                    )

                    // Alert lines with left-aligned price badges
                    drawLabeledAlertLines(
                        alertLines = alertLines,
                        minPrice = minP,
                        maxPrice = maxP,
                        priceAreaHeight = priceHeight,
                        yForPrice = ::yForPrice,
                        buyColor = CyanSignal,
                        sellColor = TerminalAmber,
                        textMeasurer = textMeasurer
                    )

                    // Volume bars
                    val maxVol = points.maxOfOrNull { it.volume }?.coerceAtLeast(1L) ?: 1L
                    val barW = (size.width / points.size.coerceAtLeast(1)).coerceAtLeast(1.5f)
                    points.forEachIndexed { i, pt ->
                        val prevP = if (i > 0) points[i - 1].price else baseline
                        val barColor = if (pt.price >= prevP) marketColors.upColor else marketColors.downColor
                        val h = (pt.volume.toFloat() / maxVol.toFloat()) * volHeight
                        drawRect(
                            color = barColor.copy(alpha = 0.7f),
                            topLeft = Offset(i * stepX, size.height - h),
                            size = Size((barW * 0.75f).coerceAtLeast(1f), h)
                        )
                    }

                    // Crosshair
                    selectedIdx?.let { idx ->
                        val pt = points[idx]
                        val x = idx * stepX
                        val y = yForPrice(pt.price)
                        drawLine(
                            color = TextPrimary.copy(alpha = 0.55f),
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = 1.2f
                        )
                        drawLine(
                            color = TextPrimary.copy(alpha = 0.55f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.2f
                        )
                        drawCircle(color = TerminalAmber, radius = 5.5f, center = Offset(x, y))
                    }
                }
            }
        }
    }
}

@Composable
fun CandlestickKlineChart(
    bars: List<KlineBar>,
    alertLines: List<ChartAlertLine> = emptyList(),
    chartHeight: Dp = 185.dp,
    modifier: Modifier = Modifier,
) {
    val marketColors = LocalMarketColors.current
    val textMeasurer = rememberTextMeasurer()
    val visibleBars = remember(bars) { if (bars.size > 55) bars.takeLast(55) else bars }
    var selectedIdx by remember(visibleBars) { mutableStateOf<Int?>(null) }
    var subChartMode by rememberSaveable { mutableStateOf(KlineSubChartMode.VOLUME) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(TerminalSlate)
            .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        val activeBar = selectedIdx?.let { visibleBars.getOrNull(it) } ?: visibleBars.lastOrNull()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (activeBar != null) {
                val chColor = marketColors.colorForChange(activeBar.changePct)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${activeBar.date}  收 ¥${formatPrice(activeBar.close)} (${formatSignedPct(activeBar.changePct)})",
                        style = TerminalMonoSmall.copy(fontSize = 11.sp),
                        color = chColor,
                        maxLines = 1
                    )
                    if (subChartMode == KlineSubChartMode.VOLUME) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "MA5:${activeBar.ma5?.let { formatPrice(it) } ?: "--"}",
                                style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                color = Ma5Color
                            )
                            Text(
                                text = "MA10:${activeBar.ma10?.let { formatPrice(it) } ?: "--"}",
                                style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                color = Ma10Color
                            )
                            Text(
                                text = "MA20:${activeBar.ma20?.let { formatPrice(it) } ?: "--"}",
                                style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                color = Ma20Color
                            )
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "DIF:${activeBar.macdDif?.let { String.format("%.2f", it) } ?: "--"}",
                                style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                color = Ma5Color
                            )
                            Text(
                                text = "DEA:${activeBar.macdDea?.let { String.format("%.2f", it) } ?: "--"}",
                                style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                color = CyanSignal
                            )
                            val hist = activeBar.macdHist
                            Text(
                                text = "MACD:${hist?.let { String.format("%.2f", it) } ?: "--"}",
                                style = TerminalMonoSmall.copy(fontSize = 10.sp),
                                color = if ((hist ?: 0.0) >= 0.0) marketColors.upColor else marketColors.downColor
                            )
                        }
                    }
                }
            } else {
                Text("K线走势", style = TerminalMonoSmall, color = TextSecondary)
            }

            // Compact VOL / MACD sub-chart switcher
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = ElevatedCardBg,
                border = BorderStroke(0.5.dp, HairlineBorder),
                modifier = Modifier.testTag("kline_subchart_toggle")
            ) {
                Row(modifier = Modifier.padding(2.dp)) {
                    KlineSubChartMode.entries.forEach { mode ->
                        val active = subChartMode == mode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (active) TerminalAmberDim else Color.Transparent)
                                .clickable { subChartMode = mode }
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                style = TerminalMonoSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (active) TerminalAmber else TextSecondary
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
        ) {
            if (visibleBars.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("暂无K线数据", style = TerminalMonoSmall, color = TextMuted)
                }
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(visibleBars) {
                            detectTapGestures { offset ->
                                val idx = ((offset.x / size.width) * visibleBars.size)
                                    .toInt()
                                    .coerceIn(0, visibleBars.lastIndex)
                                selectedIdx = idx
                            }
                        }
                        .pointerInput(visibleBars) {
                            detectHorizontalDragGestures(
                                onDragEnd = { selectedIdx = null },
                                onDragCancel = { selectedIdx = null }
                            ) { change, _ ->
                                val idx = ((change.position.x / size.width) * visibleBars.size)
                                    .toInt()
                                    .coerceIn(0, visibleBars.lastIndex)
                                selectedIdx = idx
                            }
                        }
                ) {
                    val candleAreaHeight = size.height * 0.70f
                    val subTop = size.height * 0.76f
                    val subHeight = size.height - subTop

                    val priceCandidates = visibleBars.flatMap {
                        listOfNotNull(it.high, it.low, it.ma5, it.ma10, it.ma20)
                    } + alertLines.map { it.price }

                    val minP = (priceCandidates.minOrNull() ?: 0.0) * 0.992
                    val maxP = (priceCandidates.maxOrNull() ?: 1.0) * 1.008
                    val range = (maxP - minP).coerceAtLeast(0.01)

                    fun yForPrice(p: Double): Float {
                        return candleAreaHeight - (((p - minP) / range).toFloat() * candleAreaHeight)
                    }

                    // Grid lines
                    for (g in 1..3) {
                        val y = candleAreaHeight * (g / 4f)
                        drawLine(
                            color = HairlineBorder.copy(alpha = 0.7f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1f
                        )
                    }
                    drawLine(
                        color = HairlineBorder,
                        start = Offset(0f, candleAreaHeight),
                        end = Offset(size.width, candleAreaHeight),
                        strokeWidth = 1f
                    )

                    val slotWidth = size.width / visibleBars.size.coerceAtLeast(1)
                    val candleWidth = (slotWidth * 0.65f).coerceIn(3f, 18f)
                    val maxVol = visibleBars.maxOfOrNull { it.volume }?.coerceAtLeast(1.0) ?: 1.0

                    // Candlesticks
                    visibleBars.forEachIndexed { i, bar ->
                        val centerX = i * slotWidth + slotWidth / 2f
                        val isBull = bar.close >= bar.open
                        val color = if (isBull) marketColors.upColor else marketColors.downColor

                        val yHigh = yForPrice(bar.high)
                        val yLow = yForPrice(bar.low)
                        val yOpen = yForPrice(bar.open)
                        val yClose = yForPrice(bar.close)

                        drawLine(
                            color = color,
                            start = Offset(centerX, yHigh),
                            end = Offset(centerX, yLow),
                            strokeWidth = 2f
                        )
                        val bodyTop = min(yOpen, yClose)
                        val bodyBottom = max(yOpen, yClose)
                        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(2f)
                        drawRect(
                            color = color,
                            topLeft = Offset(centerX - candleWidth / 2f, bodyTop),
                            size = Size(candleWidth, bodyH)
                        )
                    }

                    // Moving Averages
                    fun drawMaLine(extractor: (KlineBar) -> Double?, color: Color) {
                        val path = Path()
                        var started = false
                        visibleBars.forEachIndexed { i, bar ->
                            val value = extractor(bar)
                            if (value != null) {
                                val x = i * slotWidth + slotWidth / 2f
                                val y = yForPrice(value)
                                if (!started) {
                                    path.moveTo(x, y)
                                    started = true
                                } else {
                                    path.lineTo(x, y)
                                }
                            }
                        }
                        if (started) {
                            drawPath(path = path, color = color, style = Stroke(width = 2.2f, cap = StrokeCap.Round))
                        }
                    }

                    drawMaLine({ it.ma5 }, Ma5Color)
                    drawMaLine({ it.ma10 }, Ma10Color)
                    drawMaLine({ it.ma20 }, Ma20Color)

                    // Labeled Alert Lines
                    drawLabeledAlertLines(
                        alertLines = alertLines,
                        minPrice = minP,
                        maxPrice = maxP,
                        priceAreaHeight = candleAreaHeight,
                        yForPrice = ::yForPrice,
                        buyColor = CyanSignal,
                        sellColor = TerminalAmber,
                        textMeasurer = textMeasurer
                    )

                    // Sub-Chart: VOLUME or MACD
                    if (subChartMode == KlineSubChartMode.VOLUME) {
                        visibleBars.forEachIndexed { i, bar ->
                            val centerX = i * slotWidth + slotWidth / 2f
                            val isBull = bar.close >= bar.open
                            val color = if (isBull) marketColors.upColor else marketColors.downColor
                            val vH = ((bar.volume / maxVol).toFloat() * subHeight).coerceAtLeast(1.5f)
                            drawRect(
                                color = color.copy(alpha = 0.72f),
                                topLeft = Offset(centerX - candleWidth / 2f, size.height - vH),
                                size = Size(candleWidth, vH)
                            )
                        }
                    } else {
                        val macdValues = visibleBars.flatMap {
                            listOfNotNull(it.macdDif, it.macdDea, it.macdHist)
                        }
                        val maxAbsMacd = macdValues.maxOfOrNull { abs(it) }?.coerceAtLeast(0.05) ?: 0.05
                        val zeroY = subTop + subHeight / 2f
                        val halfSubH = (subHeight / 2f) * 0.88f

                        // Zero axis dashed line
                        drawLine(
                            color = TextMuted.copy(alpha = 0.45f),
                            start = Offset(0f, zeroY),
                            end = Offset(size.width, zeroY),
                            strokeWidth = 1f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f)
                        )

                        fun yForMacd(v: Double): Float {
                            return zeroY - ((v / maxAbsMacd).toFloat() * halfSubH)
                        }

                        // MACD Histogram bars
                        visibleBars.forEachIndexed { i, bar ->
                            val hist = bar.macdHist ?: return@forEachIndexed
                            val centerX = i * slotWidth + slotWidth / 2f
                            val yVal = yForMacd(hist)
                            val barColor = if (hist >= 0.0) marketColors.upColor else marketColors.downColor
                            val topY = min(zeroY, yVal)
                            val h = abs(yVal - zeroY).coerceAtLeast(1.5f)
                            drawRect(
                                color = barColor.copy(alpha = 0.8f),
                                topLeft = Offset(centerX - (candleWidth * 0.65f) / 2f, topY),
                                size = Size((candleWidth * 0.65f).coerceAtLeast(1.5f), h)
                            )
                        }

                        // DIF and DEA Curves
                        fun drawMacdCurve(extractor: (KlineBar) -> Double?, color: Color) {
                            val path = Path()
                            var started = false
                            visibleBars.forEachIndexed { i, bar ->
                                val v = extractor(bar)
                                if (v != null) {
                                    val x = i * slotWidth + slotWidth / 2f
                                    val y = yForMacd(v)
                                    if (!started) {
                                        path.moveTo(x, y)
                                        started = true
                                    } else {
                                        path.lineTo(x, y)
                                    }
                                }
                            }
                            if (started) {
                                drawPath(path = path, color = color, style = Stroke(width = 1.8f, cap = StrokeCap.Round))
                            }
                        }

                        drawMacdCurve({ it.macdDif }, Ma5Color)
                        drawMacdCurve({ it.macdDea }, CyanSignal)
                    }

                    // Crosshair
                    selectedIdx?.let { idx ->
                        val bar = visibleBars[idx]
                        val x = idx * slotWidth + slotWidth / 2f
                        val y = yForPrice(bar.close)
                        drawLine(
                            color = TextPrimary.copy(alpha = 0.6f),
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = 1.2f
                        )
                        drawLine(
                            color = TextPrimary.copy(alpha = 0.6f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.2f
                        )
                        drawCircle(color = TerminalAmber, radius = 5.5f, center = Offset(x, y))
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawLabeledAlertLines(
    alertLines: List<ChartAlertLine>,
    minPrice: Double,
    maxPrice: Double,
    priceAreaHeight: Float,
    yForPrice: (Double) -> Float,
    buyColor: Color,
    sellColor: Color,
    textMeasurer: TextMeasurer,
) {
    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
    val badgeStyle = TextStyle(
        color = Color.White,
        fontSize = 9.sp,
        fontWeight = FontWeight.Bold
    )

    alertLines.forEach { line ->
        if (line.price in minPrice..maxPrice) {
            val y = yForPrice(line.price)
            val lineColor = if (line.isBuyOrStopSignal) buyColor else sellColor

            drawLine(
                color = lineColor.copy(alpha = 0.88f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.8f,
                pathEffect = dashEffect
            )

            val measured = textMeasurer.measure(line.label, style = badgeStyle)
            val padH = 5.dp.toPx()
            val padV = 1.5.dp.toPx()
            val pillW = measured.size.width + padH * 2f
            val pillH = measured.size.height + padV * 2f
            val pillTop = (y - pillH / 2f).coerceIn(2f, (priceAreaHeight - pillH - 2f).coerceAtLeast(2f))

            drawRoundRect(
                color = lineColor.copy(alpha = 0.92f),
                topLeft = Offset(2f, pillTop),
                size = Size(pillW, pillH),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
            drawText(
                textLayoutResult = measured,
                topLeft = Offset(2f + padH, pillTop + padV)
            )
        }
    }
}
