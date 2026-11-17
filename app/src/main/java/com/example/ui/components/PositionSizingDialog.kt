package com.example.ui.components

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.risk.PositionSizingCalculation
import com.example.domain.risk.PositionSizingCalculator
import com.example.domain.risk.PositionSizingValidationError
import com.example.ui.theme.CyanSignal
import com.example.ui.theme.CyanSignalDim
import com.example.ui.theme.ElevatedCardBg
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalAmberDim
import com.example.ui.theme.TerminalMonoMedium
import com.example.ui.theme.TerminalMonoSmall
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.math.BigDecimal
import java.math.RoundingMode

@Composable
fun PositionSizingDialog(
    onDismiss: () -> Unit,
) {
    var buyPriceInput by remember { mutableStateOf("") }
    var stopLossInput by remember { mutableStateOf("") }
    var riskBudgetInput by remember { mutableStateOf("") }
    var showErrorsOnEmpty by remember { mutableStateOf(false) }

    val calculation = remember(buyPriceInput, stopLossInput, riskBudgetInput) {
        PositionSizingCalculator.calculate(
            buyPriceInput = buyPriceInput,
            stopLossInput = stopLossInput,
            riskBudgetInput = riskBudgetInput
        )
    }

    val errors = (calculation as? PositionSizingCalculation.Invalid)?.errors.orEmpty()
    val buyErrorText = when {
        PositionSizingValidationError.BuyPriceEmptyOrInvalid in errors &&
            (buyPriceInput.isNotBlank() || showErrorsOnEmpty) ->
            "请输入大于 0 的有效计划买入价"
        else -> null
    }
    val stopErrorText = when {
        PositionSizingValidationError.StopLossEmptyOrInvalid in errors &&
            (stopLossInput.isNotBlank() || showErrorsOnEmpty) ->
            "请输入大于 0 的有效计划止损价"
        PositionSizingValidationError.StopLossNotBelowBuyPrice in errors &&
            (stopLossInput.isNotBlank() && buyPriceInput.isNotBlank()) ->
            "计划止损价必须严格低于计划买入价"
        else -> null
    }
    val budgetErrorText = when {
        PositionSizingValidationError.RiskBudgetEmptyOrInvalid in errors &&
            (riskBudgetInput.isNotBlank() || showErrorsOnEmpty) ->
            "请输入大于 0 的单笔亏损预算（元）"
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TerminalSlate,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "仓位试算（风险预算测算）",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = TextPrimary
                )
                Text(
                    text = "纯本地试算，不修改持仓且不产生交易建议",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TextMuted
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = buyPriceInput,
                    onValueChange = { buyPriceInput = it },
                    label = { Text("计划买入价（元）") },
                    placeholder = { Text("例如 10.00") },
                    singleLine = true,
                    isError = buyErrorText != null,
                    supportingText = buyErrorText?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calc_buy_price_input")
                )

                OutlinedTextField(
                    value = stopLossInput,
                    onValueChange = { stopLossInput = it },
                    label = { Text("计划止损价（元）") },
                    placeholder = { Text("须低于买入价，例如 9.50") },
                    singleLine = true,
                    isError = stopErrorText != null,
                    supportingText = stopErrorText?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calc_stop_loss_input")
                )

                OutlinedTextField(
                    value = riskBudgetInput,
                    onValueChange = { riskBudgetInput = it },
                    label = { Text("单笔亏损预算（元）") },
                    placeholder = { Text("例如 100") },
                    singleLine = true,
                    isError = budgetErrorText != null,
                    supportingText = budgetErrorText?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calc_risk_budget_input")
                )

                if (calculation is PositionSizingCalculation.Success) {
                    val res = calculation.result
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ElevatedCardBg,
                        border = BorderStroke(1.dp, CyanSignal.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("calc_result_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("每股计划风险", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text(
                                    text = "¥${formatDecimalAmount(res.riskPerShare)}",
                                    style = TerminalMonoSmall,
                                    color = TextPrimary
                                )
                            }
                            HorizontalDivider(color = HairlineBorder)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("估算股数（向下取整）", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text(
                                    text = "${res.estimatedShares} 股",
                                    style = TerminalMonoMedium.copy(fontWeight = FontWeight.Bold),
                                    color = if (res.insufficientForOneShare) TerminalAmber else CyanSignal,
                                    modifier = Modifier.testTag("calc_result_shares")
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("估算所需资金", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text(
                                    text = "¥${formatDecimalAmount(res.requiredCapitalYuan)}",
                                    style = TerminalMonoSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = TextPrimary,
                                    modifier = Modifier.testTag("calc_result_capital")
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("按止损价估算亏损", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text(
                                    text = "¥${formatDecimalAmount(res.estimatedLossAtStopYuan)}",
                                    style = TerminalMonoSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = TerminalAmber,
                                    modifier = Modifier.testTag("calc_result_loss")
                                )
                            }

                            if (res.insufficientForOneShare) {
                                Spacer(Modifier.height(2.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = TerminalAmberDim,
                                    border = BorderStroke(0.5.dp, TerminalAmber.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = "预算不足 1 股：当前单笔亏损预算 ¥${formatDecimalAmount(res.riskBudgetYuan)} 小于每股计划风险 ¥${formatDecimalAmount(res.riskPerShare)}，估算股数为 0。",
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                        color = TerminalAmber,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = CyanSignalDim,
                        border = BorderStroke(0.5.dp, CyanSignal.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "请输入计划买入价、低于买入价的止损价与单笔亏损预算（元），系统将按十进制精确测算可买股数与资金占用。",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            color = TextSecondary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Text(
                    text = "说明：以上估算未计交易佣金、印花税、过户费、滑点、开盘跳空及交易所申报数量限制（如 A 股买入通常需为 100 股整数倍）。",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = TextMuted
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { showErrorsOnEmpty = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = TerminalAmber,
                    contentColor = Color.White
                ),
                modifier = Modifier.testTag("calc_submit_button")
            ) {
                Text("校验试算")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(
                    onClick = {
                        buyPriceInput = ""
                        stopLossInput = ""
                        riskBudgetInput = ""
                        showErrorsOnEmpty = false
                    },
                    border = BorderStroke(1.dp, HairlineBorder)
                ) {
                    Text("清空")
                }
                TextButton(onClick = onDismiss) {
                    Text("关闭")
                }
            }
        }
    )
}

private fun formatDecimalAmount(value: BigDecimal): String {
    val scaled = value.setScale(2, RoundingMode.HALF_UP)
    return scaled.toPlainString()
}
