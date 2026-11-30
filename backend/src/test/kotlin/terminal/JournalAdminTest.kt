package terminal

import com.example.domain.journal.*
import org.junit.Assert.*
import org.junit.Test

class JournalAdminTest {
    private fun sample() = JournalPlan(
        id = 3,
        input = TradePlanInput("example", "LIVE", "sh600000", "<script>stock</script>", "观察v1",
            "</textarea><script>alert('reason')</script>", "依据失效", "10", "9", 100, "100", "\" onfocus=\"alert(1)"),
        createdAt = 1795829400000L, status = "OPEN", plannedRisk = "100.00", remainingShares = 100,
        netPnl = null, rMultiple = null, retrospective = false, observations = emptyList(),
        fills = listOf(JournalFill(4, TradeFillInput("fill", "BUY", 100, "10", null, 1795829465000L), 1795829470000L)),
        review = null, exclusionReason = null, ledgerVersion = 1,
    )

    @Test fun userNotesCannotBreakOutOfRenderedMarkup() {
        val html = journalPage(JournalSnapshot("LIVE", listOf(sample())))
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("</textarea><script>"))
        assertTrue(html.contains("&lt;script&gt;stock&lt;/script&gt;"))
        assertTrue(html.contains("&quot; onfocus=&quot;alert(1)"))
    }

    @Test fun liveFormsPreserveModeAndUnknownFeesHaveAnExplicitCorrectionPath() {
        val html = journalPage(JournalSnapshot("LIVE", listOf(sample())))
        assertTrue(html.contains("name=\"mode\" value=\"LIVE\""))
        assertTrue(html.contains("/api/v1/journal/plans/3/fills/4/fees"))
        assertTrue(html.contains("data-nullable=\"true\""))
        assertTrue(html.contains("2026-11-28 09:31:05"))
        assertFalse(html.contains("本次净盈亏：<strong>¥0"))
        assertTrue(html.contains("id=\"journal-root\" data-mode=\"LIVE\""))
        assertTrue(html.contains("data-recorded-client-id=\"fill\""))
    }

    @Test fun missingDisciplineReviewsExcludeRetrospectiveAndExcludedTrades() {
        val prospective = sample().copy(status = "CLOSED", remainingShares = 0)
        val html = journalPage(JournalSnapshot("LIVE", listOf(prospective,
            prospective.copy(id = 4, retrospective = true), prospective.copy(id = 5, exclusionReason = "送转待核对")),
            JournalStats(closedCount = 3, pendingReviewCount = 2)))
        assertTrue(html.contains("另有 1 次事前、未排除的清仓交易尚无有效复盘"))
    }

    @Test fun starterRulesArePaperOnlyAndManualChecksAreNotPreconfirmed() {
        val live = journalPage(JournalSnapshot("LIVE"))
        val paper = journalPage(JournalSnapshot("PAPER"), listOf(
            com.example.data.local.WatchlistEntity("sh600000\" onfocus=\"bad", "600000", "<script>name</script>", "SH")
        ))
        assertFalse(live.contains("id=\"starter-form\""))
        assertTrue(paper.contains("id=\"starter-form\""))
        assertTrue(paper.contains("name=\"fundamentalsConfirmed\""))
        assertTrue(paper.contains("name=\"tradabilityConfirmed\""))
        assertFalse(paper.contains("name=\"fundamentalsConfirmed\" checked"))
        assertFalse(paper.contains("<script>name</script>"))
        assertTrue(paper.contains("&lt;script&gt;name&lt;/script&gt;"))
        assertFalse(paper.contains("value=\"100000\""))
    }
}
