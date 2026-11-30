package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TradingSystemDraftTest {
    @Test fun retryIdentitySurvivesEditRevertAndRestoration() {
        val draft = SystemDraft("decision").edit("reason", "新证据")
        val (submitted, requestId) = draft.prepareRequest("canonical A")
        val edited = submitted.edit("reason", "更新证据")
        val (otherSubmission, otherId) = edited.prepareRequest("canonical B")
        assertNotEquals(requestId, otherId)
        val restored = requireNotNull(SystemDraft.restore(otherSubmission.save()))
        assertEquals(false, restored.hasConfirmedRequest { it == requestId })
        val reverted = restored.edit("reason", "新证据")
        assertEquals(true, reverted.hasConfirmedRequest { it == requestId })
        assertEquals(requestId, reverted.prepareRequest("canonical A").second)
    }

    @Test fun explicitAcknowledgementRebindsLedger() {
        val draft = SystemDraft("decision").bind("17", 2L)
        val (submitted, originalId) = draft.prepareRequest("version=2")
        assertNull(submitted.edit("plan", "18").ledgerVersion)
        val conflicted = submitted.copy(ledgerConflict = true)
        val restored = requireNotNull(SystemDraft.restore(conflicted.save()))
        assertEquals(originalId, restored.prepareRequest("version=2").second)
        assertEquals(true, restored.ledgerConflict)
        val acknowledged = restored.bind("17", 3L)
        assertEquals(3L, acknowledged.ledgerVersion)
        assertEquals(false, acknowledged.ledgerConflict)
        assertEquals(false, acknowledged.hasConfirmedRequest { it == originalId })
        assertNotEquals(originalId, acknowledged.prepareRequest("version=3").second)
    }

    @Test fun acceptsDocumentedCsvHeaderAndPreservesUnknownCells() {
        val rows = systemCsv("\uFEFFsymbol,stop\r\nsh600000,\r\n", listOf("symbol", "stop"))
        assertEquals(listOf(listOf("sh600000", "")), rows)
        assertThrows(IllegalArgumentException::class.java) {
            systemCsv("symbol,stop\nsh600000", listOf("symbol", "stop"))
        }
    }

    @Test fun syntheticExampleIsLabelledAndIncludesItsSignalWithoutConfirmation() {
        val fields = systemLabExample()
        val rows = systemCsv(fields.getValue("rows"), "date,open,high,low,close,volume,tradable,buyAllowed,sellAllowed".split(','))
        assertEquals("SYNTHETIC", fields["instrument"])
        assertEquals(true, fields["source"]?.contains("合成"))
        assertEquals(85, rows.size)
        assertEquals(rows[60].first(), fields["date"])
        assertEquals(true, rows.zipWithNext().all { (a, b) -> a.first() < b.first() })
        assertNull(fields["basis"])
        assertNull(fields["sessions"])
    }

    @Test fun scopeKeySeparatesModesAndAccounts() {
        assertNotEquals(systemDraftKey("first", "PAPER"), systemDraftKey("first", "LIVE"))
        assertNotEquals(systemDraftKey("first", "PAPER"), systemDraftKey("second", "PAPER"))
    }
}
