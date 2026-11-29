package com.example.domain.starter

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

internal data class StarterSession(
    val today: String,
    val expected: String,
    val beforeCutoff: Boolean,
    val awaitingCloseData: Boolean,
    val nextBoundary: Long,
)

// Keep java.time initialization behind assessment. Android reads the definition on API 24.
internal object StarterDates {
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val marketClose = LocalTime.of(15, 0)
    private val cutoff = LocalTime.of(16, 15)

    fun at(now: Long): StarterSession {
        val time = Instant.ofEpochMilli(now).atZone(shanghai)
        val today = time.toLocalDate()
        val localTime = time.toLocalTime()
        val beforeCutoff = localTime.isBefore(cutoff)
        val workday = weekday(today)
        val beforeMarketClose = localTime.isBefore(marketClose)
        val awaitingCloseData = workday && !beforeMarketClose && beforeCutoff
        val nextCutoffDay = if (beforeCutoff) today else today.plusDays(1)
        val nextBoundary = if (workday && beforeMarketClose) today.atTime(marketClose) else nextCutoffDay.atTime(cutoff)
        val earliest = if (beforeCutoff) today.minusDays(1) else today
        val expected = generateSequence(earliest) { it.minusDays(1) }.first(::weekday)
        return StarterSession(
            today.toString(), expected.toString(), beforeCutoff, awaitingCloseData,
            nextBoundary.atZone(shanghai).toInstant().toEpochMilli(),
        )
    }

    fun dateOf(millis: Long): String = Instant.ofEpochMilli(millis).atZone(shanghai).toLocalDate().toString()

    fun isWeekday(text: String): Boolean = try {
        val date = LocalDate.parse(text)
        date.toString() == text && weekday(date)
    } catch (_: DateTimeParseException) {
        false
    }

    private fun weekday(date: LocalDate) = date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY
}
