package com.example.domain.model

import java.util.Calendar
import java.util.TimeZone

enum class AShareSessionStatus(val label: String, val isTrading: Boolean) {
    TRADING("交易中", true),
    LUNCH_BREAK("午间休市", false),
    CLOSED("已休市", false)
}

object AShareTradingSessionHelper {

    private val shanghaiTimeZone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    fun getSessionStatus(nowMillis: Long = System.currentTimeMillis()): AShareSessionStatus {
        val cal = Calendar.getInstance(shanghaiTimeZone).apply {
            timeInMillis = nowMillis
        }
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        if (dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY) {
            return AShareSessionStatus.CLOSED
        }

        val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return when {
            // Morning session: 09:25 (call auction) - 11:30
            minuteOfDay in (9 * 60 + 25)..(11 * 60 + 30) -> AShareSessionStatus.TRADING
            // Lunch break: 11:31 - 12:59
            minuteOfDay in (11 * 60 + 31)..(12 * 60 + 59) -> AShareSessionStatus.LUNCH_BREAK
            // Afternoon session: 13:00 - 15:05 (5-minute buffer for closing ticks)
            minuteOfDay in (13 * 60)..(15 * 60 + 5) -> AShareSessionStatus.TRADING
            else -> AShareSessionStatus.CLOSED
        }
    }

    fun isTradingSession(nowMillis: Long = System.currentTimeMillis()): Boolean {
        return getSessionStatus(nowMillis).isTrading
    }
}
