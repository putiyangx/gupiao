package com.example.ui

import androidx.lifecycle.SavedStateHandle
import com.example.data.server.ServerApi
import com.example.data.server.ServerResponseException
import com.example.data.server.serverResult
import com.example.domain.journal.JournalPlan
import com.example.domain.lab.LabSnapshot
import com.example.domain.system.TradingSystemSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class SystemPeriod(val from: Long? = null, val to: Long? = null)

internal data class TradingSystemUiState(
    val scopeId: String? = null,
    val mode: String = "PAPER",
    val period: SystemPeriod = SystemPeriod(),
    val snapshot: TradingSystemSnapshot? = null,
    val plans: List<JournalPlan>? = null,
    val lab: LabSnapshot? = null,
    val draft: SystemDraft? = null,
    val loading: Boolean = true,
    val writing: Boolean = false,
    val readError: String? = null,
    val labError: String? = null,
    val writeError: String? = null,
    val notice: String? = null,
) {
    fun canWrite(editor: SystemEditor): Boolean =
        scopeId != null && !loading && !writing &&
            if (editor == SystemEditor.LAB) mode == "PAPER" && lab != null
            else snapshot != null && plans != null

    fun planFor(draft: SystemDraft): JournalPlan? =
        plans?.firstOrNull { it.id.toString() == draft.value("plan") }
}

internal class TradingSystemController(private val savedState: SavedStateHandle) {
    private data class Binding(val scopeId: String, val mode: String, val api: ServerApi, val scope: CoroutineScope)

    private val mutableState = MutableStateFlow(TradingSystemUiState())
    val state = mutableState.asStateFlow()
    private var binding: Binding? = null
    private var readJob: Job? = null
    private var writeJob: Job? = null
    private var readGeneration = 0L

    fun attach(scopeId: String, mode: String, api: ServerApi, scope: CoroutineScope) {
        reset()
        val current = Binding(scopeId, mode, api, scope)
        binding = current
        val draft = SystemDraft.restore(savedState.get<ArrayList<String>>(systemDraftKey(scopeId, mode)))
        mutableState.value = TradingSystemUiState(scopeId = scopeId, mode = mode, draft = draft)
    }

    fun reset() {
        binding = null
        readGeneration++
        readJob?.cancel()
        writeJob?.cancel()
        mutableState.value = TradingSystemUiState()
    }

    fun clearSavedDrafts(keepScopeId: String? = null) {
        val keep = keepScopeId?.let { "$SYSTEM_DRAFT_PREFIX$it:" }
        savedState.keys().filter { it.startsWith(SYSTEM_DRAFT_PREFIX) && (keep == null || !it.startsWith(keep)) }
            .forEach { savedState.remove<ArrayList<String>>(it) }
    }

    fun reload(scopeId: String, mode: String, period: SystemPeriod? = null) {
        val current = current(scopeId, mode) ?: return
        val before = mutableState.value
        if (before.writing) return
        val query = period ?: before.period
        val generation = ++readGeneration
        readJob?.cancel()
        mutableState.update {
            it.copy(period = query, loading = true, readError = null, labError = null)
        }
        readJob = current.scope.launch {
            coroutineScope {
                val system = async {
                    serverResult {
                        val snapshot = current.api.getTradingSystem(mode, query.from, query.to)
                        require(snapshot.mode == mode) { "服务器返回了其他记录模式。" }
                        snapshot
                    }
                }
                val journal = async {
                    serverResult {
                        val read = current.api.getJournal(mode, allowDeviceCache = false)
                        require(read.value.mode == mode && !read.isStale && !read.fromDeviceCache) {
                            "请刷新当前模式的成交记录。"
                        }
                        read.value.plans
                    }
                }
                val lab = if (mode == "PAPER") async { serverResult { current.api.getTradingLab() } } else null
                val systemResult = system.await()
                val journalResult = journal.await()
                val labResult = lab?.await()
                if (binding !== current || generation != readGeneration) return@coroutineScope
                val confirmed = mutableState.value.draft?.hasConfirmedRequest { id ->
                    systemResult.getOrNull()?.hasRecorded(id) == true ||
                        labResult?.getOrNull()?.recentRuns?.any { it.input.clientId == id } == true
                } == true
                if (confirmed) store(current, null)
                mutableState.update {
                    it.copy(
                        notice = if (confirmed) "已确认上次提交入账。" else it.notice,
                        snapshot = systemResult.getOrNull(),
                        plans = journalResult.getOrNull(),
                        lab = labResult?.getOrNull(),
                        loading = false,
                        readError = (systemResult.exceptionOrNull() ?: journalResult.exceptionOrNull())?.let(::readMessage),
                        labError = labResult?.exceptionOrNull()?.let(::readMessage),
                    )
                }
            }
        }
    }

    fun open(scopeId: String, mode: String, editor: SystemEditor) {
        val current = current(scopeId, mode) ?: return
        val before = mutableState.value
        if (before.draft != null || !before.canWrite(editor)) return
        store(current, editor.newDraft())
    }

    fun edit(scopeId: String, mode: String, draftId: String, field: String, value: String) {
        val current = current(scopeId, mode) ?: return
        val state = mutableState.value
        val draft = state.draft?.takeIf { it.draftId == draftId } ?: return
        if (state.writing || value.length > SYSTEM_MAX_FIELD_LENGTH) return
        var changed = draft.edit(field, value)
        if (changed !== draft) {
            changed = when {
                field == "plan" -> changed.edit("fills", "")
                field == "signal" -> changed.edit("plan", "")
                else -> changed
            }
            when (SystemEditor.from(draft)) {
                SystemEditor.PORTFOLIO -> if (field in setOf("at", "equity", "cash", "rows", "buy")) {
                    changed = changed.edit("confirmed", "")
                }
                SystemEditor.FOLLOWUP, SystemEditor.LAB -> if (field in setOf("plan", "source", "rows", "date", "instrument")) {
                    changed = changed.edit("basis", "").edit("sessions", "")
                }
                else -> Unit
            }
            if (changed.fields.values.sumOf(String::length) > SYSTEM_MAX_FIELD_LENGTH) {
                mutableState.update { it.copy(writeError = "这个草稿不能超过 100,000 字符。") }
                return
            }
            if (field == "plan" && SystemEditor.from(draft)?.ledgerBound == true) {
                val version = state.planFor(changed)?.ledgerVersion
                if (version != null && !state.loading) {
                    store(current, changed.bind(value, version))
                    return
                }
            }
            store(current, changed)
        }
    }

    fun loadLabExample(scopeId: String, mode: String, draftId: String) {
        val current = current(scopeId, mode) ?: return
        val state = mutableState.value
        val draft = state.draft?.takeIf { it.draftId == draftId && SystemEditor.from(it) == SystemEditor.LAB } ?: return
        if (state.canWrite(SystemEditor.LAB)) {
            store(current, draft.copy(fields = systemLabExample()))
        }
    }

    fun acknowledgeLedger(scopeId: String, mode: String, draftId: String) {
        val current = current(scopeId, mode) ?: return
        val state = mutableState.value
        val draft = state.draft?.takeIf { it.draftId == draftId } ?: return
        val editor = SystemEditor.from(draft) ?: return
        val plan = state.planFor(draft) ?: return
        if (state.canWrite(editor)) store(current, draft.bind(plan.id.toString(), plan.ledgerVersion))
    }

    fun discard(scopeId: String, mode: String, draftId: String) {
        val current = current(scopeId, mode) ?: return
        val state = mutableState.value
        if (!state.writing && draftId == state.draft?.draftId) store(current, null)
    }

    fun submit(scopeId: String, mode: String, draftId: String) {
        val current = current(scopeId, mode) ?: return
        val before = mutableState.value
        val draft = before.draft?.takeIf { it.draftId == draftId } ?: return
        val editor = SystemEditor.from(draft) ?: return
        if (!before.canWrite(editor)) return
        val (submittedDraft, payload) = runCatching {
            val canonical = systemSubmission(editor, draft, before, id = "")
            val (prepared, requestId) = draft.prepareRequest(canonical)
            prepared to systemSubmission(editor, draft, before, requestId)
        }.getOrElse { error ->
            mutableState.update { it.copy(writeError = error.message ?: "请核对表单内容。") }
            return
        }
        store(current, submittedDraft)
        mutableState.update { it.copy(writing = true, writeError = null, notice = null) }
        writeJob = current.scope.launch {
            val result = serverResult {
                if (editor == SystemEditor.LAB) current.api.runTradingLab(payload)
                else current.api.saveTradingSystem(editor.path, payload)
            }
            if (binding !== current) return@launch
            result.onSuccess {
                store(current, null)
                mutableState.update {
                    it.copy(writing = false, notice = if (editor == SystemEditor.LAB) "已保存模拟实验。" else "已追加记录。")
                }
                reload(scopeId, mode)
            }.onFailure { error ->
                val conflict = error is ServerResponseException && error.status == 409
                val ledgerConflict = conflict && editor.ledgerBound && error.message?.contains("成交版本已更新") == true
                if (ledgerConflict) store(current, submittedDraft.copy(ledgerConflict = true))
                val message = (error as? ServerResponseException)?.message
                    ?: "暂时无法确认保存结果。草稿已保留，可重试。"
                mutableState.update { it.copy(writing = false, writeError = message) }
                if (conflict) reload(scopeId, mode)
            }
        }
    }

    private fun current(scopeId: String, mode: String): Binding? =
        binding?.takeIf { it.scopeId == scopeId && it.mode == mode }

    private fun store(current: Binding, draft: SystemDraft?) {
        val key = systemDraftKey(current.scopeId, current.mode)
        if (draft == null) savedState.remove<ArrayList<String>>(key) else savedState[key] = draft.save()
        mutableState.update { it.copy(draft = draft, writeError = null) }
    }

    private fun readMessage(error: Throwable): String =
        (error as? ServerResponseException)?.message ?: "暂时无法读取当前服务器记录，请刷新。"
}

private fun TradingSystemSnapshot.hasRecorded(clientId: String): Boolean =
    research.any { it.input.clientId == clientId } ||
        decisions.any { it.input.clientId == clientId } ||
        orderContexts.any { it.input.clientId == clientId } ||
        portfolios.any { it.input.clientId == clientId } ||
        rules.any { it.input.clientId == clientId } ||
        signals.any { signal ->
            signal.input.clientId == clientId || signal.updates.any { it.input.clientId == clientId }
        } ||
        followups.any { it.input.clientId == clientId }
