package terminal

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class StoreTest {
    private fun obj(text: String) = JsonParser.parseString(text).asJsonObject

    @Test fun briefingNotificationPreferenceBelongsToThePersistentAccount() {
        val path = Files.createTempDirectory("account-settings").resolve("terminal.db")
        Store(path).use { db ->
            assertFalse(db.settings().get("premarketBriefingNotifyEnabled").asBoolean)
            db.updateSettings(obj("""{"premarketBriefingNotifyEnabled":true}"""))
        }
        Store(path).use { assertTrue(it.settings().get("premarketBriefingNotifyEnabled").asBoolean) }
    }

    @Test fun closedAppEventsRemainUnreadAndBulkReadHasBoundary() {
        val file = Files.createTempDirectory("inbox").resolve("data.db")
        Store(file).use { db ->
            assertTrue(db.holdings().isEmpty())
            fun insert(key: String) = db.write { c -> db.addMessage(c, key, "ALERT", "价格", "详情", "sh600519", 100L) }
            assertTrue(insert("a"))
            assertFalse(insert("a"))
            assertTrue(insert("b"))
            val first = db.messages(null)
            assertEquals(2, first.unreadCount)
            db.markRead(first.items.first().id)
            assertEquals(1, db.messages(null).unreadCount)
            assertTrue(insert("later"))
            db.markReadThrough(first.latestId)
        }
        Store(file).use { db ->
            val page = db.messages(null)
            assertEquals(1, page.unreadCount)
            assertNull(page.items.first().readAt)
            assertTrue(page.items.drop(1).all { it.readAt != null })
        }
    }

    @Test fun holdingWithTargetsAndRuleTriggerAreAtomicAndRetrySafe() {
        val file = Files.createTempDirectory("holdings").resolve("data.db")
        Store(file).use { db ->
            db.saveHolding(obj("""{"symbol":"sh600519","name":"贵州茅台","shares":100,"costPrice":10,"targetTakeProfit":12,"createAutoAlerts":true}"""))
            val rule = db.alerts().single()
            assertTrue(db.trigger(rule,12.0,1000,"提醒","详情",1000))
            assertFalse(db.trigger(rule,12.0,1000,"提醒","详情",1001))
            assertFalse(db.alerts().single().isEnabled)
            assertEquals(1,db.messages(null).unreadCount)
            assertEquals(1,db.state().alertLogs.size)
        }
    }

    @Test fun strategyUpsertsCannotReplaceHoldingOwnedRules() {
        Store(Files.createTempDirectory("rule-owner").resolve("data.db")).use { db ->
            val holding = db.saveHolding(obj("""{"symbol":"sh600519","name":"贵州茅台","shares":100,"costPrice":10,"targetTakeProfit":12,"createAutoAlerts":true}"""))
            val standalone = obj("""{"symbol":"sh600519","name":"贵州茅台","alertType":"SELL_ABOVE","thresholdValue":14,"upsertBySymbolAndType":true}""")
            val id = db.saveAlert(standalone)
            assertEquals(id,db.saveAlert(standalone))
            assertEquals(listOf(12.0,14.0),db.alerts().map { it.thresholdValue }.sorted())
            db.removeHolding(holding)
            assertEquals(id,db.alerts().single().id)
        }
    }
}
