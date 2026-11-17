package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

import androidx.room.migration.Migration

@Database(
    entities = [
        WatchlistEntity::class,
        HoldingEntity::class,
        AlertRuleEntity::class,
        AlertLogEntity::class,
        HoldingBriefingTagEntity::class,
        CachedIndustryEntity::class,
        CachedSeriesSnapshotEntity::class,
        BriefingEventEntity::class,
        NotifiedBriefingEventEntity::class,
        BriefingNotificationReceiptEntity::class,
        BriefingSourceStatusEntity::class,
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun stockDao(): StockDao
    abstract fun premarketDao(): PremarketDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alerts ADD COLUMN triggerOnce INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS holding_briefing_tags (
                        symbol TEXT NOT NULL,
                        industryBkCode TEXT,
                        industryName TEXT,
                        themesCsv TEXT NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(symbol)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_industry_catalog (
                        bkCode TEXT NOT NULL,
                        name TEXT NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(bkCode)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_series_snapshot (
                        seriesKey TEXT NOT NULL,
                        displayName TEXT NOT NULL,
                        sourceLabel TEXT NOT NULL,
                        observationDate TEXT NOT NULL,
                        prevObservationDate TEXT,
                        latestValue REAL,
                        prevValue REAL,
                        changeValue REAL,
                        unitLabel TEXT NOT NULL,
                        payloadJson TEXT NOT NULL,
                        fetchedAt INTEGER NOT NULL,
                        PRIMARY KEY(seriesKey)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS briefing_events (
                        dedupeKey TEXT NOT NULL,
                        sourceKey TEXT NOT NULL,
                        sourceLabel TEXT NOT NULL,
                        categoryLabel TEXT NOT NULL,
                        title TEXT NOT NULL,
                        publishedDate TEXT NOT NULL,
                        publishedAtMillis INTEGER NOT NULL,
                        publishedDisplay TEXT NOT NULL,
                        docTypeLabel TEXT,
                        canonicalUrl TEXT NOT NULL,
                        themesCsv TEXT NOT NULL,
                        isManual INTEGER NOT NULL,
                        fetchedAt INTEGER NOT NULL,
                        PRIMARY KEY(dedupeKey)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_briefing_events_publishedAtMillis ON briefing_events (publishedAtMillis)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_briefing_events_sourceKey ON briefing_events (sourceKey)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS notified_briefing_events (
                        dedupeKey TEXT NOT NULL,
                        notifiedAtMillis INTEGER NOT NULL,
                        PRIMARY KEY(dedupeKey)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS briefing_notification_receipts (
                        beijingDate TEXT NOT NULL,
                        sentAtMillis INTEGER NOT NULL,
                        eventKeysCsv TEXT NOT NULL,
                        summaryText TEXT NOT NULL,
                        PRIMARY KEY(beijingDate)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS briefing_source_status (
                        sourceKey TEXT NOT NULL,
                        displayName TEXT NOT NULL,
                        lastSuccessAtMillis INTEGER,
                        lastAttemptAtMillis INTEGER NOT NULL,
                        lastErrorMessage TEXT,
                        usedCachedFallback INTEGER NOT NULL,
                        PRIMARY KEY(sourceKey)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(appContext: Context): AppDatabase {
            return Room.databaseBuilder(
                appContext,
                AppDatabase::class.java,
                "a_share_terminal.db"
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        CoroutineScope(Dispatchers.IO).launch {
                            seedInitialWatchlist(getInstance(appContext).stockDao())
                        }
                    }
                })
                .build()
        }

        private suspend fun seedInitialWatchlist(dao: StockDao) {
            val now = System.currentTimeMillis()
            val starterStocks = listOf(
                WatchlistEntity(
                    symbol = "sh600519",
                    code = "600519",
                    name = "贵州茅台",
                    market = "SH",
                    sector = "白酒龙头",
                    addedAt = now
                ),
                WatchlistEntity(
                    symbol = "sz300750",
                    code = "300750",
                    name = "宁德时代",
                    market = "SZ",
                    sector = "新能源电池",
                    addedAt = now - 1000L
                ),
                WatchlistEntity(
                    symbol = "sh601318",
                    code = "601318",
                    name = "中国平安",
                    market = "SH",
                    sector = "大金融",
                    addedAt = now - 2000L
                ),
                WatchlistEntity(
                    symbol = "sz000001",
                    code = "000001",
                    name = "平安银行",
                    market = "SZ",
                    sector = "银行",
                    addedAt = now - 3000L
                )
            )
            dao.insertWatchlistAll(starterStocks)
        }
    }
}
