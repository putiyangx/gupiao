package com.example.data.server

import com.example.data.local.AlertLogEntity
import com.example.data.local.AlertRuleEntity
import com.example.data.local.HoldingEntity
import com.example.data.local.WatchlistEntity
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

internal fun serverEndpoint(value: String, allowDebugHttp: Boolean): HttpUrl? {
    val url = value.trim().toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.query != null || url.fragment != null || url.encodedPath != "/"
    ) return null
    val debugHosts = setOf("localhost", "127.0.0.1", "::1", "10.0.2.2")
    return url.takeIf { it.isHttps || (allowDebugHttp && it.host in debugHosts) }
}

internal data class ServerSession(
    val endpoint: String,
    val username: String,
    val token: String,
    val scopeId: String,
)

internal data class ServerSettings(
    val tradingHoursOnlyAlerts: Boolean = true,
    val backgroundPushEnabled: Boolean = true,
    val premarketBriefingNotifyEnabled: Boolean = false,
)

internal data class AccountSnapshot(
    val watchlist: List<WatchlistEntity>,
    val holdings: List<HoldingEntity>,
    val alerts: List<AlertRuleEntity>,
    val alertLogs: List<AlertLogEntity>,
    val settings: ServerSettings,
)

internal data class ServerMessage(
    val id: Long,
    val kind: String,
    val title: String,
    val body: String,
    val symbol: String? = null,
    val createdAt: Long,
    val readAt: Long? = null,
)

internal data class InboxPage(
    val items: List<ServerMessage> = emptyList(),
    val unreadCount: Int = 0,
    val latestId: Long? = null,
) {
    fun appendOlder(older: InboxPage) = copy(
        items = (items + older.items).distinctBy { it.id },
    )

    suspend fun refreshExpandedRange(
        previous: InboxPage,
        previouslyHadMore: Boolean,
        fetchOlder: suspend (before: Long) -> InboxPage,
    ): InboxRange {
        if (previous.items.size <= INBOX_PAGE_SIZE || items.size < INBOX_PAGE_SIZE) {
            return InboxRange(this, canLoadOlder = items.size == INBOX_PAGE_SIZE)
        }
        if (latestId == previous.latestId && unreadCount == previous.unreadCount) {
            val retained = previous.items.filter { it.id < items.last().id }
            return InboxRange(copy(items = items + retained), previouslyHadMore)
        }

        val lastLoadedId = previous.items.last().id
        val refreshed = items.toMutableList()
        var hasMore = true
        while (hasMore && refreshed.last().id > lastLoadedId) {
            val before = refreshed.last().id
            val rows = fetchOlder(before).items.filter { it.id < before }
            val withinRange = rows.filter { it.id >= lastLoadedId }
            refreshed += withinRange
            hasMore = rows.size == INBOX_PAGE_SIZE || withinRange.size < rows.size
            if (withinRange.isEmpty()) break
        }
        return InboxRange(copy(items = refreshed), hasMore)
    }
}

internal data class InboxRange(val page: InboxPage, val canLoadOlder: Boolean)

internal const val INBOX_PAGE_SIZE = 50

internal data class ServerRead<T>(
    val value: T,
    val asOf: Long,
    val isStale: Boolean = false,
    val fromDeviceCache: Boolean = false,
)

internal class ServerResponseException(val status: Int, message: String) : IOException(message)
