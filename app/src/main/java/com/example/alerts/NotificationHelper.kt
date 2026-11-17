package com.example.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object NotificationHelper {
    const val CHANNEL_ALERTS = "stock_price_alerts"
    const val CHANNEL_PREMARKET_BRIEFING = "premarket_risk_briefing"
    const val EXTRA_ALERT_SYMBOL = "extra_alert_symbol"
    const val EXTRA_OPEN_PREMARKET_BRIEFING = "extra_open_premarket_briefing"
    private const val PREMARKET_NOTIFICATION_ID = 99001

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ALERTS,
                "A股买卖点与行情异动提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "实时监控自选股与持仓的目标价位、涨跌幅异动及技术指标信号"
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)

            val premarketChannel = NotificationChannel(
                CHANNEL_PREMARKET_BRIEFING,
                "A股持仓盘前风险简报",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "北京时间交易日 07:30-09:30 检查匹配持仓主题的新官方事件摘要"
            }
            manager.createNotificationChannel(premarketChannel)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun postStockAlert(
        context: Context,
        notificationId: Int,
        symbol: String,
        title: String,
        message: String,
    ) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_ALERT_SYMBOL, symbol)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            symbol.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_alert_signal)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        }
    }

    fun canPostPremarketBriefing(context: Context): Boolean {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return false
        val compatManager = NotificationManagerCompat.from(context)
        if (!compatManager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val systemManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            val channel = systemManager.getNotificationChannel(CHANNEL_PREMARKET_BRIEFING) ?: return false
            if (channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        return true
    }

    fun postPremarketBriefing(
        context: Context,
        title: String,
        message: String,
    ): Boolean {
        if (!canPostPremarketBriefing(context)) return false

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_PREMARKET_BRIEFING, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            PREMARKET_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_PREMARKET_BRIEFING)
            .setSmallIcon(R.drawable.ic_alert_signal)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(PREMARKET_NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }
}
