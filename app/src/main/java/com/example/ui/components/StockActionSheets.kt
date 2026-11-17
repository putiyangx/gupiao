package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.model.AShareMarket
import com.example.domain.model.AlertType
import com.example.domain.model.HoldingWithQuote
import com.example.domain.model.StockQuote
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.MidnightSteel
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextSecondary

data class StockChoice(
    val symbol: String,
    val code: String,
    val name: String,
    val currentPrice: Double?,
)

@Composable
fun AddOrEditHoldingDialog(
    initialHolding: HoldingWithQuote? = null,
    prefillQuote: StockQuote? = null,
    availableChoices: List<StockChoice> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (
        id: Long,
        symbol: String,
        code: String,
        name: String,
        shares: Int,
        costPrice: Double,
        takeProfit: Double?,
        stopLoss: Double?,
        notes: String,
        createAutoAlerts: Boolean,
    ) -> Unit,
) {
    var codeText by remember {
        mutableStateOf(initialHolding?.code ?: prefillQuote?.code ?: availableChoices.firstOrNull()?.code.orEmpty())
    }
    var nameText by remember {
        mutableStateOf(initialHolding?.name ?: prefillQuote?.name ?: availableChoices.firstOrNull()?.name.orEmpty())
    }
    var sharesText by remember {
        mutableStateOf(initialHolding?.shares?.toString() ?: "100")
    }
    var costText by remember {
        mutableStateOf(
            initialHolding?.costPrice?.let { formatPrice(it) }
                ?: prefillQuote?.price?.let { formatPrice(it) }
                ?: availableChoices.firstOrNull()?.currentPrice?.let { formatPrice(it) }.orEmpty()
        )
    }
    var takeProfitText by remember {
        mutableStateOf(initialHolding?.targetTakeProfit?.let { formatPrice(it) }.orEmpty())
    }
    var stopLossText by remember {
        mutableStateOf(initialHolding?.targetStopLoss?.let { formatPrice(it) }.orEmpty())
    }
    var notesText by remember { mutableStateOf(initialHolding?.notes.orEmpty()) }
    var createAutoAlerts by remember { mutableStateOf(initialHolding == null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TerminalSlate,
        title = {
            Text(
                text = if (initialHolding != null) "编辑持仓 · ${initialHolding.name}" else "记录A股持仓",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (initialHolding == null && prefillQuote == null && availableChoices.isNotEmpty()) {
                    Text("从自选快速填入：", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availableChoices.forEach { choice ->
                            FilterChip(
                                selected = codeText == choice.code,
                                onClick = {
                                    codeText = choice.code
                                    nameText = choice.name
                                    choice.currentPrice?.let { costText = formatPrice(it) }
                                },
                                label = { Text("${choice.name}(${choice.code})", style = TerminalMonoSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TerminalAmber.copy(alpha = 0.2f),
                                    selectedLabelColor = TerminalAmber
                                )
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = codeText,
                        onValueChange = { input ->
                            codeText = input.filter { it.isDigit() }.take(6)
                        },
                        label = { Text("6位股票代码") },
                        singleLine = true,
                        enabled = initialHolding == null && prefillQuote == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("holding_code_input")
                    )
                    OutlinedTextField(
                        value = nameText,
                        onValueChange = { nameText = it },
                        label = { Text("股票名称") },
                        singleLine = true,
                        enabled = initialHolding == null && prefillQuote == null,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("holding_name_input")
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = sharesText,
                        onValueChange = { sharesText = it.filter { c -> c.isDigit() } },
                        label = { Text("持股数(股)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("holding_shares_input")
                    )
                    OutlinedTextField(
                        value = costText,
                        onValueChange = { costText = it },
                        label = { Text("成本价(元)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("holding_cost_input")
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = takeProfitText,
                        onValueChange = { takeProfitText = it },
                        label = { Text("止盈目标(选填)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("holding_take_profit_input")
                    )
                    OutlinedTextField(
                        value = stopLossText,
                        onValueChange = { stopLossText = it },
                        label = { Text("止损防线(选填)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("holding_stop_loss_input")
                    )
                }

                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    label = { Text("交易逻辑备注(选填)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { createAutoAlerts = !createAutoAlerts }
                ) {
                    Checkbox(checked = createAutoAlerts, onCheckedChange = { createAutoAlerts = it })
                    Text(
                        text = "同步生成止盈/止损价位提醒规则",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }

                errorMsg?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanCode = codeText.trim()
                    val shares = sharesText.toIntOrNull()
                    val cost = costText.toDoubleOrNull()
                    val tp = takeProfitText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                    val sl = stopLossText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()

                    when {
                        !AShareMarket.isValidAShareCode(cleanCode) ->
                            errorMsg = "请输入有效的6位沪深京A股代码（如 600519、300750）"
                        shares == null || shares <= 0 ->
                            errorMsg = "持股数量必须大于 0"
                        cost == null || cost <= 0.0 ->
                            errorMsg = "成本价必须大于 0"
                        else -> {
                            val symbol = AShareMarket.toSymbol(cleanCode)
                            val resolvedName = nameText.trim().ifBlank { cleanCode }
                            onSave(
                                initialHolding?.id ?: 0L,
                                symbol,
                                cleanCode,
                                resolvedName,
                                shares,
                                cost,
                                tp,
                                sl,
                                notesText.trim(),
                                createAutoAlerts
                            )
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = TerminalAmber),
                modifier = Modifier.testTag("save_holding_button")
            ) {
                Text("保存持仓")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
fun CreateAlertRuleDialog(
    prefillQuote: StockQuote? = null,
    availableChoices: List<StockChoice> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (
        symbol: String,
        code: String,
        name: String,
        alertType: AlertType,
        threshold: Double,
        triggerOnce: Boolean,
    ) -> Unit,
) {
    var selectedChoice by remember {
        mutableStateOf(
            prefillQuote?.let {
                StockChoice(it.symbol, it.code, it.name, it.price)
            } ?: availableChoices.firstOrNull()
        )
    }
    var customCode by remember { mutableStateOf(selectedChoice?.code.orEmpty()) }
    var selectedType by remember { mutableStateOf(AlertType.BUY_BELOW) }
    var thresholdText by remember {
        mutableStateOf(
            selectedChoice?.currentPrice?.let { formatPrice(it * 0.95) } ?: ""
        )
    }
    var triggerOnce by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TerminalSlate,
        title = { Text("新建买卖提醒规则", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (prefillQuote == null && availableChoices.isNotEmpty()) {
                    Text("选择监控标的：", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availableChoices.forEach { choice ->
                            FilterChip(
                                selected = selectedChoice?.symbol == choice.symbol,
                                onClick = {
                                    selectedChoice = choice
                                    customCode = choice.code
                                    choice.currentPrice?.let { p ->
                                        thresholdText = when (selectedType) {
                                            AlertType.BUY_BELOW, AlertType.STOP_LOSS -> formatPrice(p * 0.95)
                                            AlertType.SELL_ABOVE -> formatPrice(p * 1.08)
                                            AlertType.PCT_SURGE, AlertType.PCT_DROP -> "5.0"
                                            AlertType.RSI_OVERSOLD -> "30"
                                            AlertType.RSI_OVERBOUGHT -> "70"
                                            else -> "0"
                                        }
                                    }
                                },
                                label = { Text("${choice.name}(${choice.code})", style = TerminalMonoSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TerminalAmber.copy(alpha = 0.2f),
                                    selectedLabelColor = TerminalAmber
                                )
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MidnightSteel,
                        border = BorderStroke(0.5.dp, HairlineBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "${selectedChoice?.name.orEmpty()} (${selectedChoice?.code.orEmpty()})",
                                style = MaterialTheme.typography.titleSmall
                            )
                            selectedChoice?.currentPrice?.let {
                                Text("现价 ¥${formatPrice(it)}", style = TerminalMonoSmall, color = TerminalAmber)
                            }
                        }
                    }
                }

                if (availableChoices.isEmpty() && prefillQuote == null) {
                    OutlinedTextField(
                        value = customCode,
                        onValueChange = { customCode = it.filter { c -> c.isDigit() }.take(6) },
                        label = { Text("6位A股代码") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text("触发条件类型：", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AlertType.entries.forEach { type ->
                        val selected = selectedType == type
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) TerminalAmber.copy(alpha = 0.16f) else MidnightSteel,
                            border = BorderStroke(
                                1.dp,
                                if (selected) TerminalAmber else HairlineBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedType = type
                                    val basePrice = selectedChoice?.currentPrice
                                    thresholdText = when (type) {
                                        AlertType.BUY_BELOW -> basePrice?.let { formatPrice(it * 0.95) } ?: ""
                                        AlertType.SELL_ABOVE -> basePrice?.let { formatPrice(it * 1.08) } ?: ""
                                        AlertType.STOP_LOSS -> basePrice?.let { formatPrice(it * 0.92) } ?: ""
                                        AlertType.PCT_SURGE, AlertType.PCT_DROP -> "5.0"
                                        AlertType.RSI_OVERSOLD -> "30"
                                        AlertType.RSI_OVERBOUGHT -> "70"
                                        AlertType.MA_GOLDEN_CROSS, AlertType.MA_DEATH_CROSS -> "0"
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = type.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) TerminalAmber else MaterialTheme.colorScheme.onBackground
                                )
                                MarketBadge(
                                    text = type.shortBadge,
                                    textColor = if (selected) TerminalAmber else TextSecondary
                                )
                            }
                        }
                    }
                }

                if (selectedType.requiresPriceThreshold || selectedType.requiresPctThreshold) {
                    val label = when {
                        selectedType.requiresPriceThreshold -> "触发价格 (元)"
                        selectedType == AlertType.RSI_OVERSOLD || selectedType == AlertType.RSI_OVERBOUGHT -> "RSI(14) 阈值"
                        else -> "涨跌幅百分比阈值 (%)"
                    }
                    OutlinedTextField(
                        value = thresholdText,
                        onValueChange = { thresholdText = it },
                        label = { Text(label) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("alert_threshold_input")
                    )
                } else {
                    Text(
                        text = "提示：该技术信号将在日线均线确认金叉/死叉时自动推送提醒。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { triggerOnce = !triggerOnce }
                        .testTag("alert_trigger_once_toggle")
                ) {
                    Checkbox(checked = triggerOnce, onCheckedChange = { triggerOnce = it })
                    Column {
                        Text(
                            text = "触发一次后自动关闭",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = if (triggerOnce) "防震荡重复弹窗，触发一次即停用" else "满足条件时按 30 分钟冷却间隔重复推送",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }

                errorMsg?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val code = selectedChoice?.code ?: customCode.trim()
                    if (!AShareMarket.isValidAShareCode(code)) {
                        errorMsg = "请先选择或输入有效的6位A股代码"
                        return@Button
                    }
                    val sym = selectedChoice?.symbol ?: AShareMarket.toSymbol(code)
                    val name = selectedChoice?.name ?: code
                    val threshold = if (!selectedType.requiresPriceThreshold && !selectedType.requiresPctThreshold) {
                        0.0
                    } else {
                        thresholdText.toDoubleOrNull()
                    }
                    if (threshold == null || (selectedType.requiresPriceThreshold && threshold <= 0.0)) {
                        errorMsg = "请输入有效的数值阈值"
                        return@Button
                    }
                    onSave(sym, code, name, selectedType, threshold, triggerOnce)
                },
                colors = ButtonDefaults.buttonColors(containerColor = TerminalAmber),
                modifier = Modifier.testTag("save_alert_button")
            ) {
                Text("启用提醒")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
