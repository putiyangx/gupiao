package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.server.ServerMessage
import com.example.ui.InboxUiState
import com.example.ui.ServerAccountUiState
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TerminalAmber
import com.example.ui.theme.TerminalSlate
import com.example.ui.theme.TextSecondary
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ServerLoginScreen(
    account: ServerAccountUiState,
    signIn: (String, String, String) -> Unit,
) {
    var endpoint by rememberSaveable(account.endpoint) { mutableStateOf(account.endpoint) }
    var username by rememberSaveable(account.username) { mutableStateOf(account.username) }
    var password by remember { mutableStateOf("") }
    Box(
        modifier = Modifier.fillMaxSize().background(ObsidianBg).safeDrawingPadding().imePadding().padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("登录行情终端", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(
                value = endpoint,
                onValueChange = { endpoint = it },
                label = { Text("服务器地址") },
                placeholder = { Text("https://stocks.example.com") },
                supportingText = if (BuildConfig.DEBUG) {
                    { Text("模拟器可使用 http://10.0.2.2:8080") }
                } else null,
                enabled = !account.checking,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("server_endpoint"),
            )
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("账号") },
                enabled = !account.checking,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("server_username"),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("密码") },
                enabled = !account.checking,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("server_password"),
            )
            account.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    signIn(endpoint, username, password)
                    password = ""
                },
                enabled = !account.checking && endpoint.isNotBlank() && username.isNotBlank() && password.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().testTag("server_sign_in"),
            ) {
                Text(if (account.checking) "正在连接…" else "登录")
            }
        }
    }
}

@Composable
internal fun InboxScreen(
    state: InboxUiState,
    onRefresh: () -> Unit,
    onOpen: (ServerMessage) -> Unit,
    onReadAll: (Long) -> Unit,
    onLoadOlder: () -> Unit,
    onOpenStock: (String) -> Unit,
    onOpenBriefing: () -> Unit,
) {
    var selected by remember { mutableStateOf<ServerMessage?>(null) }
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val readBoundary = state.page.latestId?.takeIf { it > 0L }

    Surface(color = ObsidianBg, modifier = Modifier.fillMaxSize()) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("消息中心", style = MaterialTheme.typography.titleLarge)
                    Text("${state.page.unreadCount} 条未读", style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary, modifier = Modifier.testTag("inbox_unread"))
                }
                TextButton(onClick = onRefresh) { Text("刷新") }
                TextButton(
                    onClick = { readBoundary?.let(onReadAll) },
                    enabled = readBoundary != null && state.page.unreadCount > 0,
                    modifier = Modifier.testTag("inbox_read_all"),
                ) { Text("全部已读") }
            }
            state.error?.let {
                Text(it, color = TerminalAmber, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("inbox_list"),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.page.items.isEmpty() && state.error == null) {
                    item { Text("暂无消息", color = TextSecondary) }
                }
                items(state.page.items, key = { it.id }) { message ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = TerminalSlate,
                        modifier = Modifier.fillMaxWidth().clickable {
                            selected = message
                            onOpen(message)
                        }.testTag("inbox_message_${message.id}"),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (message.readAt == null) "未读 · ${message.kindLabel()}" else message.kindLabel(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (message.readAt == null) TerminalAmber else TextSecondary,
                            )
                            Text(message.title, style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (message.readAt == null) FontWeight.Bold else FontWeight.Normal)
                            Text(message.body, style = MaterialTheme.typography.bodySmall, color = TextSecondary,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(dateFormat.format(Date(message.createdAt)), style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary)
                        }
                    }
                }
                if (state.canLoadOlder) {
                    item {
                        TextButton(onClick = onLoadOlder, enabled = !state.loadingOlder) {
                            Text(if (state.loadingOlder) "加载中…" else "加载更早的消息")
                        }
                    }
                }
            }
        }
    }
    selected?.let { message ->
        val symbol = message.symbol
        val openTarget: (() -> Unit)? = when {
            message.kind == "BRIEFING" -> onOpenBriefing
            message.kind == "ALERT" && !symbol.isNullOrBlank() -> { { onOpenStock(symbol) } }
            else -> null
        }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(message.title) },
            text = { Text(message.body, modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) },
            confirmButton = {
                if (openTarget != null) {
                    TextButton(onClick = {
                        selected = null
                        openTarget()
                    }) {
                        Text(if (message.kind == "BRIEFING") "查看盘前简报" else "查看个股")
                    }
                }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("关闭") } },
        )
    }
}

private fun ServerMessage.kindLabel(): String = when (kind) {
    "ALERT" -> "价格提醒"
    "BRIEFING" -> "盘前简报"
    "TEST" -> "测试消息"
    else -> "消息"
}
