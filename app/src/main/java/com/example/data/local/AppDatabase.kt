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
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun stockDao(): StockDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alerts ADD COLUMN triggerOnce INTEGER NOT NULL DEFAULT 1")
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
                .addMigrations(MIGRATION_1_2)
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
