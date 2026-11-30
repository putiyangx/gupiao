package com.example

import com.example.ui.JournalDraftStorage
import com.example.ui.JournalReviewDraft
import com.example.ui.formatJournalTime
import com.example.ui.parseJournalFees
import com.example.ui.parseJournalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TradingCoachDraftTest {
    @Test
    fun unchangedPendingWritesReuseIdsAfterRecreationAndClearOnSuccess() {
        val saved = mutableMapOf<String, ArrayList<String>>()
        val before = storage("account-A", saved)
        val fill = before.requestId("fill:15", """{"side":"BUY","quantity":100,"fees":null}""")
        val plan = before.requestId("plan:PAPER", """{"symbol":"sz000001"}""")
        val fee = before.requestId("fee:15:2", """{"fees":"0"}""")

        before.selectMode("LIVE")
        before.completeWrite()
        val restored = storage("account-A", saved)
        assertEquals("LIVE", restored.mode())
        assertEquals(1L, restored.completedWrites())
        assertEquals("PAPER", storage("account-B", saved).mode())
        assertEquals(fill, restored.requestId("fill:15", """{"side":"BUY","quantity":100,"fees":null}"""))
        assertEquals(plan, restored.requestId("plan:PAPER", """{"symbol":"sz000001"}"""))
        assertEquals(fee, restored.requestId("fee:15:2", """{"fees":"0"}"""))
        val changed = restored.requestId("fill:15", """{"side":"BUY","quantity":100,"fees":"0"}""")
        assertNotEquals(fill, changed)
        assertNotEquals(fill, restored.requestId("fill:15", """{"side":"BUY","quantity":100,"fees":null}"""))
        assertNotEquals(plan, storage("account-B", saved).requestId("plan:PAPER", """{"symbol":"sz000001"}"""))

        restored.clearRequest("fee:15:2", fee)
        assertNotEquals(fee, storage("account-A", saved).requestId("fee:15:2", """{"fees":"0"}"""))
    }

    @Test
    fun authoritativeReadAfterLostReplyReleasesIdenticalNewFill() {
        val saved = mutableMapOf<String, ArrayList<String>>()
        val payload = """{"side":"BUY","quantity":100,"price":"7.00","fees":"0","executedAt":1795915800000}"""
        val first = storage("account-A", saved).requestId("fill:15:first-draft", payload)
        val restored = storage("account-A", saved)
        assertEquals(first, restored.requestId("fill:15:first-draft", payload))
        restored.reconcileRecordedRequests(setOf(first), authoritative = false)
        assertEquals(first, restored.requestId("fill:15:first-draft", payload))
        assertTrue(restored.confirmedRequests().isEmpty())

        restored.reconcileRecordedRequests(setOf(first), authoritative = true)
        assertEquals(setOf(first), storage("account-A", saved).confirmedRequests())
        assertTrue(storage("account-B", saved).confirmedRequests().isEmpty())
        assertEquals(first, restored.requestId("fill:15:first-draft", payload))
        val second = restored.requestId("fill:15:second-draft", payload)
        assertNotEquals(first, second)
        assertEquals(second, storage("account-A", saved).requestId("fill:15:second-draft", payload))
    }

    @Test
    fun confirmedEditorReusesIdForSameWirePayloadWithoutClearingChangedPendingWrite() {
        val saved = mutableMapOf<String, ArrayList<String>>()
        val editor = "fill:15:restored-editor"
        val initial = """{"note":"分批"}"""
        val changed = """{"note":"第二次"}"""
        val first = storage("account-A", saved).requestId(editor, initial)

        val restored = storage("account-A", saved)
        restored.reconcileRecordedRequests(setOf(first), authoritative = true)
        val second = restored.requestId(editor, changed)
        assertNotEquals(first, second)
        // A cosmetic editor change can serialize to the original JSON.
        assertEquals(first, restored.requestId(editor, initial))
        restored.clearRequest(editor, first)
        assertEquals(second, storage("account-A", saved).requestId(editor, changed))
        assertNotEquals(first, restored.requestId("fill:15:new-editor", initial))
    }

    @Test
    fun separatelyOpenedIdenticalFillHasOwnIdWhilePriorReplyIsUncertain() {
        val saved = mutableMapOf<String, ArrayList<String>>()
        val drafts = storage("account-A", saved)
        val first = drafts.requestId("fill:15:first-draft", "same fill")
        val second = drafts.requestId("fill:15:second-draft", "same fill")
        assertNotEquals(first, second)
        drafts.reconcileRecordedRequests(setOf(first), authoritative = true)
        assertEquals(second, drafts.requestId("fill:15:second-draft", "same fill"))
    }

    @Test
    fun closedReviewRestoresTextAndOldVersionAfterOtherAccountOrPlanChanges() {
        val saved = mutableMapOf<String, ArrayList<String>>()
        val draft = JournalReviewDraft("PARTLY", "这里跳价", "先写退出条件", 11L)
        val current = storage("account-A", saved)
        current.saveReview(15L, draft)
        current.saveReview(16L, draft.copy(lesson = "另一笔"))
        val other = storage("account-B", saved)
        assertNull(other.review(15L))
        other.saveReview(15L, draft.copy(ledgerVersion = 19L))

        val restored = storage("account-A", saved)
        assertEquals(draft, restored.review(15L))
        // The new revision becomes the basis only after the user reviews it.
        restored.saveReview(15L, draft.copy(ledgerVersion = 14L))
        assertEquals(draft.copy(ledgerVersion = 14L), storage("account-A", saved).review(15L))
        restored.clearReview(15L)
        assertNull(storage("account-A", saved).review(15L))
        assertEquals("另一笔", restored.review(16L)?.lesson)
        assertEquals(19L, other.review(15L)?.ledgerVersion)
    }

    private fun storage(account: String, values: MutableMap<String, ArrayList<String>>) =
        JournalDraftStorage(account, values::get, { values.keys.toSet() }) { key, value ->
            if (value == null) values.remove(key) else values[key] = ArrayList(value)
        }

    @Test
    fun beijingTimeRoundTripsAtSecondsAndRejectsInvalidDates() {
        assertEquals(0L, parseJournalTime("1970-01-01 08:00:00"))
        assertEquals("1970-01-01 08:00:01", formatJournalTime(1000L))
        assertNull(parseJournalTime("2026-02-29 09:30:15"))
        assertNull(parseJournalTime("2026-11-28 09:30:15 extra"))
    }

    @Test
    fun blankFeeStaysUnknownAndConfirmedZeroIsSent() {
        assertNull(parseJournalFees(" ").getOrThrow())
        assertEquals("0", parseJournalFees("0").getOrThrow())
        assertTrue(parseJournalFees("-1").isFailure)
        assertTrue(parseJournalFees("1e2").isFailure)
    }
}
