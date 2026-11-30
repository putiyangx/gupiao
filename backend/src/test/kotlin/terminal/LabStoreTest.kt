package terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LabStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun immutableRetryReturnsOriginalSnapshotAfterRestart() {
        val path = temporary.root.toPath().resolve("lab.db")
        val input = labInput(labBar(21))
        val initial = Store(path).use { db -> LabStore(db) { 123L }.run(input) }
        Store(path).use { db ->
            val store = LabStore(db) { 456L }
            assertEquals(initial, store.run(input))
            assertThrows(Conflict::class.java) { store.run(input.copy(cash = "1200")) }
            val next = store.run(input.copy(clientId = "lab-test-2", cash = "1200"))
            assertEquals(initial.datasetHash, next.datasetHash)
            assertNotEquals(initial.runId, next.runId)
            assertEquals(listOf(next, initial), store.snapshot().recentRuns)
            assertEquals(0, JournalStore(db).snapshot("PAPER").plans.size)
            assertEquals(0, JournalStore(db).snapshot("LIVE").plans.size)
        }
    }

    @Test fun changingOneOHLCValueChangesTheDatasetHash() {
        Store(temporary.root.toPath().resolve("lab.db")).use { db ->
            val store = LabStore(db)
            val baseline = store.run(labInput(labBar(21)))
            val changed = store.run(labInput(labBar(21, high = "10.11")).copy(clientId = "lab-test-2"))
            assertNotEquals(baseline.datasetHash, changed.datasetHash)
        }
    }
}
