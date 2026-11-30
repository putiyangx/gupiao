package terminal

import com.example.domain.lab.LabInput
import com.example.domain.lab.LabRules
import com.example.domain.lab.LabRun
import com.example.domain.lab.LabSnapshot
import com.google.gson.JsonObject
import java.sql.Connection

class LabStore(private val db: Store, private val clock: () -> Long = System::currentTimeMillis) {
    fun snapshot(): LabSnapshot = db.read { c ->
        val recent = c.query("SELECT snapshot_json FROM lab_runs ORDER BY seq DESC LIMIT 10") {
            gson.fromJson(it.getString(1), LabRun::class.java)
        }
        LabSnapshot(LabRules.version, LabRules.maxBars, LabRules.parameters, recent)
    }

    fun run(input: LabInput): LabRun {
        val inputJson = gson.toJson(input)
        db.read { it.existing(input.clientId, inputJson) }?.let { return it }
        val results = LabRules.replay(input)
        val dataset = JsonObject().apply {
            addProperty("instrument", input.instrument)
            addProperty("source", input.source)
            add("bars", gson.toJsonTree(input.bars))
        }
        val created = LabRun(
            runId = input.clientId, createdAt = clock(), rulesVersion = LabRules.version,
            datasetHash = digest(gson.toJson(dataset)), input = input, parameters = LabRules.parameters, results = results,
        )
        return db.write { c ->
            val inserted = c.execute(
                """INSERT INTO lab_runs(client_id,created_at,input_json,snapshot_json) VALUES(?,?,?,?)
                    ON CONFLICT(client_id) DO NOTHING""",
                input.clientId, created.createdAt, inputJson, gson.toJson(created),
            )
            if (inserted == 1) created else checkNotNull(c.existing(input.clientId, inputJson))
        }
    }

    private fun Connection.existing(clientId: String, inputJson: String): LabRun? =
        query("SELECT input_json,snapshot_json FROM lab_runs WHERE client_id=?", clientId) {
            if (it.getString(1) != inputJson) throw Conflict("该实验编号已用于另一份输入，请使用新编号")
            gson.fromJson(it.getString(2), LabRun::class.java)
        }.singleOrNull()
}
