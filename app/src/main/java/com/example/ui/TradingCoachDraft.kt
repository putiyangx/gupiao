package com.example.ui

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

internal data class JournalReviewDraft(
    val followedPlan: String,
    val lesson: String,
    val nextRule: String,
    val ledgerVersion: Long,
)

internal class JournalDraftStorage(
    accountScopeId: String,
    private val read: (String) -> List<String>?,
    private val keys: () -> Set<String>,
    private val write: (String, ArrayList<String>?) -> Unit,
) {
    private val prefix = accountPrefix(accountScopeId)

    fun mode(): String = read("${prefix}mode")?.singleOrNull()?.takeIf { it == "LIVE" } ?: "PAPER"

    fun selectMode(mode: String) = write("${prefix}mode", arrayListOf(mode))

    fun completedWrites(): Long = read("${prefix}completed")?.singleOrNull()?.toLongOrNull() ?: 0L

    fun completeWrite(): Long = (completedWrites() + 1).also {
        write("${prefix}completed", arrayListOf(it.toString()))
    }

    private val pendingPrefix = "${prefix}request:"
    private val confirmedPrefix = "${prefix}confirmed:"

    fun requestId(operation: String, payload: String): String {
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        read(confirmedKey(operation, fingerprint))?.singleOrNull()?.let { return it }
        val key = "$pendingPrefix$operation"
        val previous = read(key)
        if (previous?.size == 2 && previous[0] == fingerprint) return previous[1]
        return UUID.randomUUID().toString().also { write(key, arrayListOf(fingerprint, it)) }
    }

    fun clearRequest(operation: String, requestId: String) {
        val key = "$pendingPrefix$operation"
        if (read(key)?.getOrNull(1) == requestId) write(key, null)
    }

    fun confirmedRequests(): Set<String> = keys().mapNotNullTo(mutableSetOf()) { key ->
        if (key.startsWith(confirmedPrefix)) read(key)?.singleOrNull() else null
    }

    fun reconcileRecordedRequests(recordedIds: Set<String>, authoritative: Boolean): Set<String> {
        if (authoritative && recordedIds.isNotEmpty()) {
            for (key in keys().filter { it.startsWith(pendingPrefix) }) {
                val pending = read(key)?.takeIf { it.size == 2 } ?: continue
                val (fingerprint, id) = pending
                if (id !in recordedIds) continue

                val operation = key.removePrefix(pendingPrefix)
                write(confirmedKey(operation, fingerprint), arrayListOf(id))
                clearRequest(operation, id)
            }
        }
        return confirmedRequests()
    }

    private fun confirmedKey(operation: String, fingerprint: String) = "$confirmedPrefix$operation:$fingerprint"

    fun review(planId: Long): JournalReviewDraft? {
        val saved = read("${prefix}review:$planId")?.takeIf { it.size == 4 } ?: return null
        val version = saved[3].toLongOrNull() ?: return null
        return JournalReviewDraft(saved[0], saved[1], saved[2], version)
    }

    fun saveReview(planId: Long, draft: JournalReviewDraft) = write(
        "${prefix}review:$planId",
        arrayListOf(draft.followedPlan, draft.lesson, draft.nextRule, draft.ledgerVersion.toString()),
    )

    fun clearReview(planId: Long) = write("${prefix}review:$planId", null)

    companion object {
        const val PREFIX = "journalDraft:"
        fun accountPrefix(accountScopeId: String) = "$PREFIX$accountScopeId:"
    }
}

private fun journalTimeFormatter() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
    timeZone = TimeZone.getTimeZone("Asia/Shanghai")
    isLenient = false
}

internal fun formatJournalTime(millis: Long): String = journalTimeFormatter().format(Date(millis))

internal fun parseJournalTime(text: String): Long? {
    val input = text.trim()
    val formatter = journalTimeFormatter()
    return runCatching { formatter.parse(input) }.getOrNull()
        ?.takeIf { formatter.format(it) == input }?.time
}

internal fun parseJournalFees(text: String): Result<String?> = runCatching {
    val value = text.trim()
    if (value.isEmpty()) null else {
        require(value.matches(Regex("[0-9]+(?:\\.[0-9]+)?"))) { "费用请输入大于或等于 0 的十进制金额" }
        value
    }
}
