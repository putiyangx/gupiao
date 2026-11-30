package com.example.ui

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

internal const val SYSTEM_DRAFT_PREFIX = "tradingSystemDraft:"

internal fun systemDraftKey(scopeId: String, mode: String) = "$SYSTEM_DRAFT_PREFIX$scopeId:$mode"

internal data class SystemPendingRequest(val inputHash: String, val formHash: String, val requestId: String)

internal data class SystemDraft(
    val editor: String,
    val fields: Map<String, String> = emptyMap(),
    val ledgerVersion: Long? = null,
    val ledgerConflict: Boolean = false,
    val draftId: String = UUID.randomUUID().toString(),
    val requests: List<SystemPendingRequest> = emptyList(),
) {
    fun value(field: String): String = fields[field].orEmpty()

    fun edit(field: String, value: String): SystemDraft {
        if (value(field) == value) return this
        val planChanged = field == "plan"
        return copy(
            fields = fields + (field to value),
            ledgerVersion = if (planChanged) null else ledgerVersion,
            ledgerConflict = ledgerConflict && !planChanged,
        )
    }

    fun bind(planId: String, version: Long): SystemDraft =
        edit("plan", planId).copy(ledgerVersion = version, ledgerConflict = false)

    fun prepareRequest(canonicalInput: String): Pair<SystemDraft, String> {
        val inputHash = sha256(canonicalInput)
        val previous = requests.firstOrNull { it.inputHash == inputHash }
        val request = SystemPendingRequest(inputHash, formHash(), previous?.requestId ?: UUID.randomUUID().toString())
        return copy(requests = requests.filterNot { it.inputHash == inputHash } + request) to request.requestId
    }

    fun hasConfirmedRequest(recorded: (String) -> Boolean): Boolean {
        if (requests.isEmpty()) return false
        val currentHash = formHash()
        return requests.any { it.formHash == currentHash && recorded(it.requestId) }
    }

    private fun formHash(): String = sha256(buildString {
        val version = ledgerVersion?.toString().orEmpty()
        append(version.length).append(':').append(version)
        for ((field, rawValue) in fields.toSortedMap()) {
            val value = rawValue.trim()
            if (value.isEmpty()) continue
            if (field in setOf("confirmed", "basis", "sessions") && value == "false") continue
            append(field.length).append(':').append(field)
            append(value.length).append(':').append(value)
        }
    })

    fun save() = arrayListOf(editor, draftId, ledgerVersion?.toString().orEmpty(), ledgerConflict.toString(),
        fields.size.toString()).apply {
        for ((key, value) in fields) {
            add(key)
            add(value)
        }
        for (request in requests) {
            add(request.inputHash)
            add(request.formHash)
            add(request.requestId)
        }
    }

    companion object {
        fun restore(saved: List<String>?): SystemDraft? {
            if (saved == null || saved.size < 5) return null
            val fieldsCount = saved[4].toIntOrNull() ?: return null
            if (fieldsCount !in 0..(saved.size - 5) / 2) return null
            val fieldsEnd = 5 + 2 * fieldsCount
            if ((saved.size - fieldsEnd) % 3 != 0) return null
            return SystemDraft(
                editor = saved[0],
                draftId = saved[1],
                ledgerVersion = saved[2].toLongOrNull(),
                ledgerConflict = saved[3] == "true",
                fields = saved.subList(5, fieldsEnd).chunked(2).associate { (key, value) -> key to value },
                requests = saved.drop(fieldsEnd).chunked(3).map { (inputHash, formHash, id) ->
                    SystemPendingRequest(inputHash, formHash, id)
                },
            )
        }
    }
}

private fun sha256(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/** Simple pasted CSV. The optional first row uses the exact documented column names. */
internal fun systemCsv(text: String, header: List<String>): List<List<String>> {
    val rows = text.trimStart('\uFEFF').lineSequence().map(String::trim).filter(String::isNotEmpty)
        .map { row -> row.split(',').map(String::trim) }.toList()
    val hasHeader = rows.firstOrNull() == header
    return rows.drop(if (hasHeader) 1 else 0).onEachIndexed { index, row ->
        val line = index + if (hasHeader) 2 else 1
        require(row.size == header.size && row.none { '"' in it }) {
            "CSV 第 ${line} 行应有 ${header.size} 列，请用英文逗号分隔，字段内不要使用逗号或引号。"
        }
    }
}

/** Same hypothetical weekday path as the Web example. Values are integer cents until formatting. */
internal fun systemLabExample(): Map<String, String> {
    val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(2026, Calendar.JANUARY, 5)
    }
    val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = calendar.timeZone }
    fun price(cents: Int) = cents.toBigDecimal().movePointLeft(2).toPlainString()
    var signalDate = ""
    val rows = List(85) { i ->
        while (calendar.get(Calendar.DAY_OF_WEEK) in setOf(Calendar.SATURDAY, Calendar.SUNDAY)) {
            calendar.add(Calendar.DATE, 1)
        }
        val day = formatter.format(calendar.time)
        calendar.add(Calendar.DATE, 1)
        if (i == 60) signalDate = day
        val close = when {
            i < 60 -> 800 + i * 3
            i == 60 -> 1000
            i < 75 -> 1005 + (i - 61) * 18
            else -> 1240 - (i - 75) * 29
        }
        val open = when {
            i <= 60 -> close - 2
            i == 61 -> 1005
            i < 75 -> close - 12
            else -> close + 8
        }
        listOf(day, price(open), price(maxOf(open, close) + 8), price(minOf(open, close) - 8),
            price(close), "1000000", "1", "1", "1").joinToString(",")
    }
    return mapOf(
        "instrument" to "SYNTHETIC",
        "source" to "合成教学示例，不对应真实证券或真实市场交易日。",
        "date" to signalDate,
        "equity" to "100000",
        "cash" to "100000",
        "budget" to "500",
        "cap" to "10000",
        "fee" to "5",
        "slippage" to "5",
        "rows" to rows.joinToString("\n"),
    )
}
