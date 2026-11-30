package terminal

import com.example.data.local.*
import com.example.domain.model.AShareMarket
import com.example.domain.model.AlertType
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

val gson = GsonBuilder().serializeNulls().create()!!

class Missing(message: String) : RuntimeException(message)
class Conflict(message: String) : RuntimeException(message)

data class AccountState(
    val watchlist: List<WatchlistEntity>, val holdings: List<HoldingEntity>,
    val alerts: List<AlertRuleEntity>, val alertLogs: List<AlertLogEntity>, val settings: JsonObject,
)
data class InboxMessage(val id: Long, val kind: String, val title: String, val body: String,
    val symbol: String?, val createdAt: Long, val readAt: Long?)
data class InboxPage(val items: List<InboxMessage>, val unreadCount: Int, val latestId: Long)

/** Future external channels consume committed messages by stable ID. Delivery never acknowledges a read. */
fun interface NotificationChannel {
    suspend fun deliver(message: InboxMessage)
}

internal fun Connection.execute(sql: String, vararg args: Any?): Int =
    prepareStatement(sql).use { stmt ->
        args.forEachIndexed { i, x -> stmt.setObject(i + 1, x) }
        stmt.executeUpdate()
    }

internal fun <T> Connection.query(sql: String, vararg args: Any?, map: (ResultSet) -> T): List<T> =
    prepareStatement(sql).use { stmt ->
        args.forEachIndexed { i, x -> stmt.setObject(i + 1, x) }
        stmt.executeQuery().use { rows -> buildList { while (rows.next()) add(map(rows)) } }
    }

internal fun JsonObject.str(key: String, default: String = ""): String =
    get(key)?.takeUnless { it.isJsonNull }?.asString?.trim() ?: default
private fun JsonObject.number(key: String): Double? = get(key)?.takeUnless { it.isJsonNull }?.asDouble?.also {
    require(it.isFinite()) { "数值无效：$key" }
}
internal fun JsonObject.flag(key: String, default: Boolean): Boolean {
    val value = get(key) ?: return default
    require(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) { "需要布尔值：$key" }
    return value.asBoolean
}
internal fun JsonObject.integer(key: String, default: Long = 0): Long =
    get(key)?.takeUnless { it.isJsonNull }?.asString?.toLongOrNull() ?: if (has(key)) throw IllegalArgumentException("无效整数：$key") else default

private fun ResultSet.nullDouble(column: String): Double? = getDouble(column).let { if (wasNull()) null else it }
private fun rule(r: ResultSet) = AlertRuleEntity(r.getLong("id"),r.getString("symbol"),r.getString("code"),
    r.getString("name"),r.getString("alertType"),r.getDouble("thresholdValue"),r.getBoolean("isEnabled"),
    r.getBoolean("triggerOnce"),r.getInt("cooldownMinutes"),r.getLong("lastTriggeredAt"),r.getLong("createdAt"))

class Store(path: Path) : AutoCloseable {
    private val db: Connection
    init {
        Files.createDirectories(path.toAbsolutePath().parent)
        db = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath())
        db.createStatement().use { stmt ->
            stmt.execute("PRAGMA journal_mode=WAL")
            stmt.execute("PRAGMA busy_timeout=5000")
            stmt.execute("PRAGMA foreign_keys=ON")
        }
        write { c ->
            val version = c.query("PRAGMA user_version") { it.getInt(1) }.single()
            require(version in 0..3) { "数据库版本高于当前服务支持的版本" }
            if (version == 0) {
                val ddl = Store::class.java.getResource("/schema.sql")!!.readText()
                ddl.split(';').map(String::trim).filter(String::isNotEmpty).forEach { c.execute(it) }
            }
            if (version <= 1) c.migrateJournal()
            if (version <= 2) {
                c.execute("""
                    CREATE TABLE trading_system_records (
                        id INTEGER PRIMARY KEY,
                        client_id TEXT NOT NULL UNIQUE,
                        kind TEXT NOT NULL,
                        mode TEXT CHECK(mode IN ('PAPER','LIVE')),
                        input_json TEXT NOT NULL,
                        recorded_at INTEGER NOT NULL,
                        CHECK((kind = 'RULE' AND mode IS NULL) OR (kind <> 'RULE' AND mode IS NOT NULL))
                    )
                """.trimIndent())
                c.execute("CREATE INDEX trading_system_records_mode_kind ON trading_system_records(mode,kind,id)")
                c.execute("""
                    CREATE TABLE IF NOT EXISTS lab_runs (
                        seq INTEGER PRIMARY KEY AUTOINCREMENT,
                        client_id TEXT NOT NULL UNIQUE,
                        created_at INTEGER NOT NULL,
                        input_json TEXT NOT NULL,
                        snapshot_json TEXT NOT NULL
                    )
                """.trimIndent())
                c.execute("PRAGMA user_version=3")
            }
        }
    }

    @Synchronized fun <T> read(block: (Connection) -> T): T = block(db)
    @Synchronized fun <T> write(block: (Connection) -> T): T {
        if (!db.autoCommit) return block(db)
        db.autoCommit = false
        try {
            val result = block(db)
            db.commit()
            return result
        } catch (t: Throwable) {
            db.rollback()
            throw t
        } finally { db.autoCommit = true }
    }
    @Synchronized override fun close() = db.close()

    fun watchlist() = read { c -> c.query("SELECT * FROM watchlist ORDER BY addedAt DESC,symbol") {
        WatchlistEntity(it.getString("symbol"),it.getString("code"),it.getString("name"),it.getString("market"),it.getString("sector"),it.getLong("addedAt"))
    } }
    fun holdings() = read { c -> c.query("SELECT * FROM holdings ORDER BY updatedAt DESC,id DESC") {
        HoldingEntity(it.getLong("id"),it.getString("symbol"),it.getString("code"),it.getString("name"),it.getInt("shares"),it.getDouble("costPrice"),
            it.nullDouble("targetTakeProfit"),it.nullDouble("targetStopLoss"),it.getString("notes"),it.getLong("updatedAt"))
    } }
    fun alerts() = read { it.query("SELECT * FROM alerts ORDER BY createdAt DESC,id DESC", map=::rule) }
    fun holdingRuleIds() = read { it.query("SELECT id FROM alerts WHERE holdingId IS NOT NULL") { r -> r.getLong(1) }.toSet() }
    fun settings() = read { c -> JsonObject().apply {
        c.query("SELECT key,value FROM settings") { it.getString(1) to it.getBoolean(2) }.forEach { (k,v) -> addProperty(k,v) }
    } }
    fun updateSettings(input: JsonObject) = write { c ->
        require(input.size() > 0 && input.keySet().all { settings().has(it) }) { "未知设置" }
        input.keySet().forEach { c.execute("UPDATE settings SET value=? WHERE key=?",input.flag(it,false),it) }
    }

    fun state() = read { c ->
        val logs = c.query("SELECT * FROM alert_logs ORDER BY id DESC LIMIT 100") {
            AlertLogEntity(it.getLong("id"),it.getLong("alertId"),it.getString("symbol"),it.getString("name"),
                it.getString("alertType"),it.getDouble("triggerPrice"),it.getString("message"),it.getLong("triggeredAt"))
        }
        AccountState(watchlist(),holdings(),alerts(),logs,settings())
    }

    private fun symbol(input: JsonObject): String {
        val raw = input.str("symbol", input.str("code")).lowercase()
        require(raw.matches(Regex("(?:(?:sh|sz|bj))?[0-9]{6}"))) { "请输入六位证券代码，可带 sh、sz 或 bj 前缀" }
        return AShareMarket.toSymbol(raw)
    }
    private fun JsonObject.name() = str("name").also { require(it.isNotBlank() && it.length <= 160) { "请输入股票名称" } }

    fun saveWatchlist(input: JsonObject) = write { c ->
        val sym = symbol(input)
        c.execute("""INSERT INTO watchlist(symbol,code,name,market,sector,addedAt) VALUES(?,?,?,?,?,?)
            ON CONFLICT(symbol) DO UPDATE SET name=excluded.name,sector=excluded.sector""",
            sym,sym.drop(2),input.name(),sym.take(2).uppercase(),input.str("sector","A股自选"),System.currentTimeMillis())
    }

    fun saveHolding(input: JsonObject): Long = write { c ->
        val sym = symbol(input)
        val name = input.name()
        val shares = input.integer("shares")
        val cost = input.number("costPrice")
        require(shares in 1..Int.MAX_VALUE && cost != null && cost > 0) { "持股数和成本价须为正数" }
        val profit = input.number("targetTakeProfit")
        val loss = input.number("targetStopLoss")
        require(listOfNotNull(profit,loss).all { it > 0 }) { "止盈止损价须为正数" }
        val now = System.currentTimeMillis()
        val requested = input.integer("id")
        val args = arrayOf<Any?>(sym,sym.drop(2),name,shares,cost,profit,loss,input.str("notes"),now)
        val id = if (requested == 0L) {
            c.execute("INSERT INTO holdings(symbol,code,name,shares,costPrice,targetTakeProfit,targetStopLoss,notes,updatedAt) VALUES(?,?,?,?,?,?,?,?,?)", *args)
            c.lastId()
        } else {
            if (c.execute("UPDATE holdings SET symbol=?,code=?,name=?,shares=?,costPrice=?,targetTakeProfit=?,targetStopLoss=?,notes=?,updatedAt=? WHERE id=?", *args,requested) == 0) throw Missing("持仓不存在")
            requested
        }
        if (input.flag("createAutoAlerts",false)) {
            for ((type,threshold) in listOf("SELL_ABOVE" to profit,"STOP_LOSS" to loss)) {
                val existing = c.query("SELECT id FROM alerts WHERE holdingId=? AND alertType=?",id,type) { it.getLong(1) }.firstOrNull()
                if (threshold == null) {
                    if (existing != null) c.execute("DELETE FROM alerts WHERE id=?",existing)
                } else {
                    val alert = JsonObject().apply {
                        addProperty("symbol",sym); addProperty("name",name); addProperty("alertType",type)
                        addProperty("thresholdValue",threshold); addProperty("id",existing ?: 0L)
                    }
                    val ruleId = saveAlert(alert)
                    c.execute("UPDATE alerts SET holdingId=? WHERE id=?",id,ruleId)
                }
            }
        }
        id
    }

    fun saveAlert(input: JsonObject): Long = write { c ->
        val sym = symbol(input)
        val name = input.name()
        val type = AlertType.entries.firstOrNull { it.name == input.str("alertType") } ?: throw IllegalArgumentException("未知提醒类型")
        val threshold = input.number("thresholdValue") ?: 0.0
        require(!type.requiresPriceThreshold || threshold > 0) { "价格阈值须为正数" }
        val cooldown = input.integer("cooldownMinutes",30)
        require(cooldown in 1..525600) { "冷却时间无效" }
        var id = input.integer("id")
        if (id == 0L && input.flag("upsertBySymbolAndType",false)) {
            id = c.query("SELECT id FROM alerts WHERE holdingId IS NULL AND symbol=? AND alertType=? ORDER BY id LIMIT 1",sym,type.name) { it.getLong(1) }.firstOrNull() ?: 0L
        }
        val args = arrayOf<Any?>(sym,sym.drop(2),name,type.name,threshold,input.flag("isEnabled",true),input.flag("triggerOnce",true),cooldown)
        if (id == 0L) {
            c.execute("INSERT INTO alerts(symbol,code,name,alertType,thresholdValue,isEnabled,triggerOnce,cooldownMinutes,createdAt) VALUES(?,?,?,?,?,?,?,?,?)",*args,System.currentTimeMillis())
            c.lastId()
        } else {
            val linked = c.query("SELECT holdingId,alertType FROM alerts WHERE id=? AND holdingId IS NOT NULL",id) {
                it.getLong(1) to it.getString(2)
            }.singleOrNull()
            if (linked != null) {
                require(linked.second == type.name) { "持仓关联提醒须保留原有类型" }
                val column = if (type == AlertType.SELL_ABOVE) "targetTakeProfit" else "targetStopLoss"
                require(c.execute("UPDATE holdings SET $column=?,updatedAt=? WHERE id=? AND symbol=?",threshold,System.currentTimeMillis(),linked.first,sym) == 1) {
                    "持仓关联提醒须使用同一证券代码"
                }
            }
            if (c.execute("UPDATE alerts SET symbol=?,code=?,name=?,alertType=?,thresholdValue=?,isEnabled=?,triggerOnce=?,cooldownMinutes=? WHERE id=?",*args,id) == 0) throw Missing("提醒不存在")
            id
        }
    }

    fun toggleAlert(id: Long, enabled: Boolean) = write {
        if (it.execute("UPDATE alerts SET isEnabled=? WHERE id=?",enabled,id) == 0) throw Missing("提醒不存在")
    }
    fun removeWatchlist(symbol: String) = write { it.execute("DELETE FROM watchlist WHERE symbol=?",symbol) }
    fun removeHolding(id: Long) = write { it.execute("DELETE FROM holdings WHERE id=?",id) }
    fun removeAlert(id: Long) = write { it.execute("DELETE FROM alerts WHERE id=?",id) }
    fun clearLogs() = write { it.execute("DELETE FROM alert_logs") }

    fun trigger(rule: AlertRuleEntity, price: Double, sampleAt: Long, title: String, body: String, now: Long): Boolean = write { c ->
        val current = c.query("SELECT * FROM alerts WHERE id=?",rule.id,map=::rule).firstOrNull() ?: return@write false
        if (!current.isEnabled || current != rule || !price.isFinite() || price <= 0 || sampleAt <= 0 ||
            (current.lastTriggeredAt > 0 && now - current.lastTriggeredAt < current.cooldownMinutes * 60_000L)) return@write false
        if (!addMessage(c,"alert:${rule.id}:$sampleAt","ALERT",title,body,rule.symbol,now)) return@write false
        c.execute("UPDATE alerts SET lastTriggeredAt=?,isEnabled=? WHERE id=?",now,!rule.triggerOnce,rule.id)
        c.execute("INSERT INTO alert_logs(alertId,symbol,name,alertType,triggerPrice,message,triggeredAt) VALUES(?,?,?,?,?,?,?)",
            rule.id,rule.symbol,rule.name,rule.alertType,price,body,now)
        true
    }

    fun addMessage(c: Connection, key: String, kind: String, title: String, body: String, symbol: String?, now: Long): Boolean =
        c.execute("INSERT INTO messages(eventKey,kind,title,body,symbol,createdAt) VALUES(?,?,?,?,?,?) ON CONFLICT(eventKey) DO NOTHING",
            key,kind,title,body,symbol,now) == 1

    fun messages(before: Long?): InboxPage = read { c ->
        val items = c.query("SELECT * FROM messages WHERE id < ? ORDER BY id DESC LIMIT 50",before ?: Long.MAX_VALUE) {
            InboxMessage(it.getLong("id"),it.getString("kind"),it.getString("title"),it.getString("body"),it.getString("symbol"),
                it.getLong("createdAt"),it.getLong("readAt").let { time -> if (it.wasNull()) null else time })
        }
        val (unread,latest) = c.query("SELECT count(*) FILTER(WHERE readAt IS NULL),COALESCE(max(id),0) FROM messages") {
            it.getInt(1) to it.getLong(2)
        }.single()
        InboxPage(items,unread,latest)
    }
    fun markRead(id: Long) = write { c ->
        if (c.execute("UPDATE messages SET readAt=COALESCE(readAt,?) WHERE id=?",System.currentTimeMillis(),id) == 0) throw Missing("消息不存在")
    }
    fun markReadThrough(id: Long) = write { it.execute("UPDATE messages SET readAt=? WHERE id<=? AND readAt IS NULL",System.currentTimeMillis(),id) }
}

internal fun Connection.lastId() = query("SELECT last_insert_rowid()") { it.getLong(1) }.single()
