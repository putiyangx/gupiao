package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.CyanSignalDim
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.LocalMarketColors
import com.example.ui.theme.MidnightSteel
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberDim
import com.example.ui.theme.TerminalMonoMedium
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatPrice(value: Double): String = String.format(Locale.CHINA, "%.2f", value)

fun formatSignedPct(value: Double): String {
    val sign = if (value > 0.0) "+" else ""
    return "$sign${String.format(Locale.CHINA, "%.2f", value)}%"
}

fun formatSignedAmount(value: Double): String {
    val sign = if (value > 0.0) "+" else if (value < 0.0) "-" else ""
    return "$sign¥${String.format(Locale.CHINA, "%,.2f", kotlin.math.abs(value))}"
}

fun formatTurnoverWan(wan: Double): String {
    return if (wan >= 10_000.0) {
        String.format(Locale.CHINA, "%.2f亿", wan / 10_000.0)
    } else {
        String.format(Locale.CHINA, "%.0f万", wan)
    }
}

fun formatEpochTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(epochMs))
}

@Composable
fun MarketBadge(text: String, containerColor: Color = MidnightSteel, textColor: Color = TextSecondary) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(containerColor)
            .border(0.5.dp, HairlineBorder, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = TerminalMonoSmall.copy(fontSize = 10.sp),
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
fun ChangePctPill(changePct: Double, modifier: Modifier = Modifier) {
    val marketColors = LocalMarketColors.current
    val fg = marketColors.colorForChange(changePct)
    val bg = marketColors.tintForChange(changePct)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(0.5.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = formatSignedPct(changePct),
            style = TerminalMonoMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
fun RuleObservationNoticeBanner(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = CyanSignalDim,
        border = BorderStroke(1.dp, CyanSignal.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = CyanSignal,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(16.dp)
            )
            Text(
                text = "规则观察示例由应用按固定条件整理行情和资讯，仅供观察。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

@Composable
fun DisclaimerFooter(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = "风险提示",
            tint = TextMuted,
            modifier = Modifier.size(12.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "数据与策略仅供参考，不构成投资建议",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 10.sp),
            color = TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun TerminalSectionHeader(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            }
        }
        trailing?.invoke()
    }
}
