"use strict";

function formPayload(form) {
    const body = {};
    for (const field of form.elements) {
        if (!field.name) continue;
        if (field.dataset?.codec) {
            body[field.name] = parseSystemField(field);
        } else if (field.name === "themes") {
            body.themes ??= [];
            if (field.checked) body.themes.push(field.value);
        } else if (field.type === "checkbox") {
            body[field.name] = field.checked;
        } else if (field.type === "datetime-local") {
            // The journal records Beijing time, regardless of the device timezone.
            if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$/.test(field.value)) {
                throw new Error("请输入完整的北京时间，精确到秒");
            }
            const timestamp = Date.parse(field.value + "+08:00");
            if (!Number.isFinite(timestamp)) throw new Error("成交时间无效");
            body[field.name] = timestamp;
        } else if (field.dataset?.nullable === "true" && field.value.trim() === "") {
            body[field.name] = null;
        } else if (field.type === "number" || field.dataset?.numeric === "true" || field.name === "id" || field.name === "ledgerVersion") {
            body[field.name] = field.value === "" ? null : Number(field.value);
        } else {
            body[field.name] = field.value;
        }
        if (field.name === "bkCode") {
            body.industryName = field.value ? field.selectedOptions[0].textContent : null;
            if (!field.value) body.bkCode = null;
        }
    }
    return body;
}

function journalPayload(form) {
    const body = formPayload(form);
    if (form.dataset.idempotent !== "true") return body;
    const identity = Array.from(form.elements).find(field => field.name === "clientId");
    if (!identity) throw new Error("请求编号缺失，请刷新页面");
    const {clientId, ...content} = body;
    const fingerprint = JSON.stringify(content);
    if (form.dataset.lastPayload && form.dataset.lastPayload !== fingerprint) {
        identity.value = newRequestId();
    }
    form.dataset.lastPayload = fingerprint;
    form.dataset.sentFields = fieldsFingerprint(journalFields(form));
    body.clientId = identity.value;
    return body;
}

const journalDraftPrefix = "terminal-journal-drafts:";
let writeInFlight = false;
let preparingNavigation = false;

function newRequestId() {
    return globalThis.crypto?.randomUUID?.() || (Date.now().toString(36) + "-" + Math.random().toString(36).slice(2));
}

function journalFields(form) {
    const fields = {};
    for (const field of form.elements) {
        if (field.name) fields[field.name] = {
            value: field.value, checked: field.checked, type: field.type,
            nullable: field.dataset?.nullable, codec: field.dataset?.codec, numeric: field.dataset?.numeric,
        };
    }
    return fields;
}

function fieldsFingerprint(fields) {
    const {clientId, ...content} = fields;
    return JSON.stringify(content);
}

function draftMatchesSubmitted(draft) {
    if (!draft.lastPayload) return false;
    try {
        const elements = Object.entries(draft.fields).map(([name, field]) => ({
            name, ...field, dataset: {nullable: field.nullable, codec: field.codec, numeric: field.numeric},
        }));
        const {clientId, ...body} = formPayload({elements});
        return JSON.stringify(body) === draft.lastPayload;
    } catch (_) { return false; } // Incomplete edits must survive even when they cannot yet be sent.
}

function draftStorageKey() {
    return journalDraftPrefix + document.querySelector('meta[name="csrf-token"]').content;
}

function draftKey(form) {
    const mode = form.dataset.draftMode || document.getElementById("journal-root")?.dataset.mode;
    return mode + ":" + form.dataset.endpoint + (form.dataset.draftKey ? ":" + form.dataset.draftKey : "");
}

function trackedCoachEndpoint(endpoint) {
    return typeof endpoint === "string" && ["/api/v1/journal/", "/api/v1/system/", "/api/v1/lab/"].some(prefix => endpoint.startsWith(prefix));
}

function readJournalDrafts() {
    const value = sessionStorage.getItem(draftStorageKey());
    if (!value) return {};
    try { return JSON.parse(value); } catch (_) { return {}; }
}

function writeJournalDrafts(drafts) {
    try { sessionStorage.setItem(draftStorageKey(), JSON.stringify(drafts)); }
    catch (_) { throw new Error("浏览器无法暂存草稿。请允许本站使用会话存储后再保存，避免刷新时丢失记录。"); }
}

function saveJournalDraft(form) {
    const drafts = readJournalDrafts();
    const fields = journalFields(form);
    drafts[draftKey(form)] = {fields, lastPayload: form.dataset.lastPayload || "", sentFields: form.dataset.sentFields || ""};
    writeJournalDrafts(drafts);
    form.dataset.dirty = "true";
}

function reconcileJournalDrafts(recorded) {
    const drafts = readJournalDrafts();
    for (const [key, draft] of Object.entries(drafts)) {
        if (!recorded.has(draft.fields?.clientId?.value)) continue;
        if (draftMatchesSubmitted(draft)) delete drafts[key];
        else {
            // The previous request is confirmed, but later edits are still unsent work.
            draft.fields.clientId.value = newRequestId();
            draft.lastPayload = "";
            draft.sentFields = "";
        }
    }
    writeJournalDrafts(drafts);
    return drafts;
}

function persistJournalDrafts() {
    for (const form of document.querySelectorAll('form.coach-form[data-endpoint]')) {
        if (form.dataset.dirty === "true") saveJournalDraft(form);
    }
}

function discardJournalDraft(form) {
    const drafts = readJournalDrafts();
    delete drafts[draftKey(form)];
    writeJournalDrafts(drafts);
    delete form.dataset.dirty;
}

function restoreJournalFields(form) {
    const draft = readJournalDrafts()[draftKey(form)];
    if (!draft?.fields) return false;
    const revision = Array.from(form.elements).find(field => field.name === "ledgerVersion");
    if (revision) form.dataset.currentVersion = revision.value;
    for (const field of form.elements) {
        const saved = draft.fields[field.name];
        if (!saved) continue;
        field.value = saved.value;
        if (field.type === "checkbox") field.checked = saved.checked;
    }
    form.dataset.lastPayload = draft.lastPayload || "";
    form.dataset.sentFields = draft.sentFields || "";
    form.dataset.dirty = "true";
    return true;
}

function reviewNeedsAcknowledgement(form) {
    const revision = Array.from(form.elements).find(field => field.name === "ledgerVersion");
    return !!revision && !!form.dataset.currentVersion && revision.value !== form.dataset.currentVersion;
}

function adoptReviewRevision(form) {
    const revision = Array.from(form.elements).find(field => field.name === "ledgerVersion");
    if (revision && form.dataset.currentVersion) revision.value = form.dataset.currentVersion;
    saveJournalDraft(form);
}

function showFeedback(message) {
    const feedback = document.getElementById("feedback");
    if (!feedback) return;
    feedback.hidden = false;
    feedback.textContent = message;
    feedback.scrollIntoView({block: "nearest"});
}

function clearJournalDrafts() {
    for (const key of Array.from({length: sessionStorage.length}, (_, i) => sessionStorage.key(i))) {
        if (key?.startsWith(journalDraftPrefix)) sessionStorage.removeItem(key);
    }
}

function initialiseJournalDrafts() {
    try {
        // A different sign-in gets a different CSRF scope. Never restore another session's notes.
        const signedIn = document.querySelector('button[data-action="/api/v1/auth/logout"]');
        const active = signedIn ? draftStorageKey() : null;
        for (const key of Array.from({length: sessionStorage.length}, (_, i) => sessionStorage.key(i))) {
            if (key?.startsWith(journalDraftPrefix) && key !== active && key !== active + ":notice") sessionStorage.removeItem(key);
        }
        if (!signedIn || !document.getElementById("journal-root")) return;
        // A lost response may have been committed. Reconcile the saved request against the server's history.
        const recorded = new Set(Array.from(document.querySelectorAll('[data-recorded-client-id]'), element => element.dataset.recordedClientId));
        const drafts = reconcileJournalDrafts(recorded);
        for (const form of document.querySelectorAll('form.coach-form[data-endpoint]')) {
            if (!restoreJournalFields(form)) continue;
            for (let details = form.closest("details"); details; details = details.parentElement?.closest("details")) details.open = true;
            const note = document.createElement("p");
            note.className = "coach-note wide";
            note.textContent = "已恢复当前登录会话的草稿。若上次保存未收到确认，请先核对本页记录，再原样重试。";
            form.prepend(note);
            if (reviewNeedsAcknowledgement(form)) {
                const warning = document.createElement("div");
                warning.className = "coach-review-conflict wide";
                const explanation = document.createElement("p");
                explanation.textContent = "成交或费用已更新，原复盘草稿仍在。请先核对本页最新成交和费用，再确认采用当前版本。";
                const confirm = document.createElement("button");
                confirm.type = "button";
                confirm.dataset.ackReview = "true";
                confirm.textContent = "已核对最新记录，继续这份复盘";
                const submit = form.querySelector('button[type="submit"]');
                submit.disabled = true;
                confirm.addEventListener("click", () => {
                    adoptReviewRevision(form);
                    warning.remove();
                    submit.disabled = false;
                });
                warning.append(explanation, confirm);
                form.prepend(warning);
            }
        }
        for (const card of document.querySelectorAll('.coach-plan[data-plan-id]')) {
            if (card.dataset.planStatus === "CLOSED") continue;
            const key = document.getElementById("journal-root").dataset.mode + ":/api/v1/journal/plans/" + card.dataset.planId + "/review";
            const saved = drafts[key];
            if (!saved) continue;
            const note = document.createElement("p");
            note.className = "coach-note";
            note.textContent = "这份计划有保留的复盘草稿。成交更正后当前尚未清仓，可先补齐成交；再次清仓后会恢复草稿，并要求核对新记录。";
            card.querySelector(".coach-plan-body").prepend(note);
            card.open = true;
        }
        const notice = sessionStorage.getItem(active + ":notice");
        if (notice) { showFeedback(notice); sessionStorage.removeItem(active + ":notice"); }
    } catch (error) { showFeedback(error.message || "草稿恢复失败，请先检查浏览器存储设置。"); }
}

async function submitAction(button, endpoint, method, payload, next, form) {
    if (writeInFlight) { showFeedback("上一项保存尚未确认，请稍候再操作。当前草稿会保留。"); return; }
    writeInFlight = true;
    let navigating = false;
    const controls = form ? Array.from(form.elements).map(field => [field, field.disabled]) : [];
    for (const [field] of controls) field.disabled = true;
    button.disabled = true;
    showFeedback("处理中…");
    try {
        persistJournalDrafts();
        if (trackedCoachEndpoint(form?.dataset.endpoint)) saveJournalDraft(form);
        const headers = {"X-CSRF-Token": document.querySelector('meta[name="csrf-token"]').content};
        if (payload !== undefined) headers["Content-Type"] = "application/json";
        const response = await fetch(endpoint, {method, headers, body: JSON.stringify(payload)});
        if (response.status === 401) {
            clearJournalDrafts();
            navigating = true;
            preparingNavigation = true;
            window.location.assign("/admin/login");
            return;
        }
        if (!response.ok) {
            const message = await response.json().catch(() => ({}));
            const staleLedger = /成交(?:记录|版本)已更新/.test(message.error || "");
            if (response.status === 409 && staleLedger && form && Array.from(form.elements).some(field => field.name === "ledgerVersion")) {
                persistJournalDrafts();
                sessionStorage.setItem(draftStorageKey() + ":notice", "记录已有变化，已刷新最新成交。复盘草稿已保留，请重新核对后继续。");
                navigating = true;
                preparingNavigation = true;
                window.location.reload();
                return;
            }
            throw new Error(message.error || "操作失败（" + response.status + "）");
        }
        if (trackedCoachEndpoint(form?.dataset.endpoint)) discardJournalDraft(form);
        if (endpoint === "/api/v1/auth/logout") clearJournalDrafts();
        else persistJournalDrafts();
        navigating = true;
        preparingNavigation = true;
        if (next) window.location.assign(next);
        else window.location.reload();
    } catch (error) {
        showFeedback(error.message || "连接失败，请重试");
    } finally {
        if (!navigating) {
            writeInFlight = false;
            for (const [field, disabled] of controls) field.disabled = disabled;
            button.disabled = false;
        }
    }
}

document.addEventListener("submit", event => {
    const form = event.target;
    if (!form.dataset.endpoint) return;
    event.preventDefault();
    if (writeInFlight || form.dataset.submitting === "true") { showFeedback("上一项保存尚未确认，请稍候再操作。"); return; }
    if (reviewNeedsAcknowledgement(form)) { showFeedback("请先核对最新成交，并确认继续这份复盘。"); return; }
    let payload;
    try {
        payload = journalPayload(form);
    } catch (error) {
        showFeedback(error.message || "请检查表单");
        return;
    }
    form.dataset.submitting = "true";
    submitAction(event.submitter || form.querySelector("button"), form.dataset.endpoint,
        form.dataset.method || "POST", payload, undefined, form)
        .finally(() => { delete form.dataset.submitting; });
});

for (const eventName of ["input", "change"]) document.addEventListener(eventName, event => {
    const form = event.target.form;
    if (!trackedCoachEndpoint(form?.dataset.endpoint)) return;
    try { saveJournalDraft(form); } catch (error) { showFeedback(error.message); }
});

document.addEventListener("DOMContentLoaded", initialiseJournalDrafts);
if (typeof window !== "undefined") window.addEventListener("beforeunload", event => {
    if (writeInFlight && !preparingNavigation) { event.preventDefault(); event.returnValue = ""; }
});

document.addEventListener("click", event => {
    const button = event.target.closest("button[data-action]");
    if (!button || button.disabled) return;
    if (button.dataset.confirm && !window.confirm(button.dataset.confirm)) return;
    submitAction(button, button.dataset.action, button.dataset.method || "POST", undefined, button.dataset.done);
});
