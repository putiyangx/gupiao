"use strict";

function newStarterGate() {
    let generation = 0;
    let current = null;
    return {
        begin(input, scope) {
            current = {generation: ++generation, input: JSON.stringify(input), scope};
            return current;
        },
        invalidate() { generation++; current = null; },
        matches(ticket, input, scope) {
            return current === ticket && ticket.generation === generation &&
                ticket.input === JSON.stringify(input) && ticket.scope === scope;
        },
    };
}

function starterInput(form) {
    const input = {};
    for (const field of form.elements) {
        if (!field.name) continue;
        input[field.name] = field.type === "checkbox" ? field.checked : field.value.trim();
    }
    return input;
}

function starterResetChecks(form, changedName) {
    if (changedName !== "symbol") return;
    for (const field of form.elements) {
        if (field.name === "fundamentalsConfirmed" || field.name === "tradabilityConfirmed") field.checked = false;
    }
}

function starterDraftValues(assessment, now) {
    if (!Number.isFinite(assessment.checkedAt) || !Number.isFinite(assessment.expiresAt) ||
        now >= assessment.expiresAt || assessment.checkedAt > now + 30000 ||
        assessment.expiresAt > assessment.checkedAt + 300000) {
        throw new Error("检查已过期或设备时间不一致，请重新检查。");
    }
    const plan = assessment.planDraft;
    if (assessment.status !== "READY" || !plan || plan.mode !== "PAPER" || plan.method !== assessment.version) {
        throw new Error("目前没有可填入的模拟计划，请先完成检查。");
    }
    const values = {};
    for (const key of ["mode", "symbol", "name", "method", "rationale", "invalidation", "entryPrice",
        "stopPrice", "plannedShares", "riskBudget", "evidence", "targetPrice"]) values[key] = plan[key] ?? "";
    return values; // Existing journal code owns request IDs and the eventual explicit save.
}

function starterEscape(value) {
    return String(value ?? "").replaceAll("&", "&amp;").replaceAll("<", "&lt;")
        .replaceAll(">", "&gt;").replaceAll('"', "&quot;").replaceAll("'", "&#39;");
}

function starterAssessmentHtml(value) {
    const e = starterEscape;
    const states = {PASS: "通过", FAIL: "未满足", UNKNOWN: "待核实", INFO: "说明"};
    const checks = (value.checks || []).map(c => `<li><span class="starter-check-state state-${["PASS","FAIL","UNKNOWN","INFO"].includes(c.state) ? c.state.toLowerCase() : "unknown"}">${e(states[c.state] || c.state)}</span><div><strong>${e(c.title)}</strong><p>${e(c.detail)}</p></div></li>`).join("");
    const s = value.sizing;
    const size = s ? `<section class="starter-sizing"><h3>按这组模拟输入测算</h3><dl class="coach-facts">
        <div><dt>数量上限（向下取整至100股）</dt><dd>${e(s.quantity)} 股</dd></div>
        <div><dt>信号日后首个可交易日的条件价格区间</dt><dd>¥${e(s.entryFloor)} — ¥${e(s.entryLimit)}</dd></div>
        <div><dt>固定止损 / 目标参考</dt><dd>¥${e(s.stopPrice)} / ¥${e(s.targetPrice)}</dd></div>
        <div><dt>计划本金 / 费用与滑点缓冲</dt><dd>¥${e(s.plannedPrincipal)} / ¥${e(s.costBuffer)}</dd></div>
        <div><dt>本次计划风险预算</dt><dd>¥${e(s.riskBudget)}</dd></div>
        <div><dt>按止损价估算的亏损，含缓冲</dt><dd>¥${e(s.plannedWorstLoss)}</dd></div></dl>
        <p class="coach-note">${e((s.limitingFactors || []).join("；"))}</p>
        <p class="coach-note">这是额度测算。只有所有必要条件通过才可填入计划；跳空或无法成交可能使实际损失更大。</p></section>` : "";
    const exits = (value.exits || []).map(x => `<section class="starter-exit"><h3>已有模拟计划 #${e(x.planId)} 的退出核对</h3><p>${e(x.asOfDate || "日期待核实")}</p><ul>${(x.reasons || []).map(reason => `<li>${e(reason)}</li>`).join("")}</ul><p class="coach-note">日线不能证明已经成交或当前可卖数量；请按原计划核对券商记录。</p></section>`).join("");
    const sources = (value.sources || []).filter(s => typeof s.url === "string" && s.url.startsWith("https://"))
        .map(s => `<a href="${e(s.url)}" target="_blank" rel="noopener noreferrer">${e(s.title)}</a>`).join(" · ");
    return `<h3>${e(value.name || value.symbol)} · ${e(value.summary)}</h3>
        <p class="coach-note">观察日：${e(value.asOfDate || "尚无法确认")}。${e(value.dataSource)} ${e(value.priceBasis)}</p>
        <ul class="starter-checks">${checks}</ul>${exits}${size}
        <p class="coach-note">这些是规则观察和模拟额度。准备操作前需再次核对行情、资金和交易状态；规则尚未证明有效。</p>
        ${sources ? `<details class="coach-details"><summary>查看依据与经验来源</summary><p class="starter-sources">${sources}</p></details>` : ""}`;
}

document.addEventListener("DOMContentLoaded", () => {
    const form = document.getElementById("starter-form");
    if (!form) return;
    const root = document.getElementById("journal-root");
    const result = document.getElementById("starter-result");
    const feedback = document.getElementById("starter-feedback");
    const submit = form.querySelector('button[type="submit"]');
    const gate = newStarterGate();
    let controller = null;
    let expiration = null;
    const scope = () => document.querySelector('meta[name="csrf-token"]').content + "/" + root.dataset.mode;
    const say = text => { feedback.hidden = false; feedback.textContent = text; };
    function invalidate() {
        const wasChecking = controller !== null;
        gate.invalidate();
        controller?.abort();
        controller = null;
        if (expiration) clearTimeout(expiration);
        expiration = null;
        submit.disabled = false;
        if (!result.hidden) {
            result.textContent = "输入已改变，请重新检查；之前的结果不能继续套用。";
        }
        if (wasChecking || !result.hidden) say("修改后请重新检查条件与额度。");
    }
    const edited = event => { starterResetChecks(form, event.target.name); invalidate(); };
    form.addEventListener("input", edited);
    form.addEventListener("change", edited);
    form.addEventListener("submit", async event => {
        event.preventDefault();
        if (root.dataset.mode !== "PAPER") { say("初始规则目前只用于模拟练习。"); return; }
        controller?.abort();
        if (expiration) clearTimeout(expiration);
        const input = starterInput(form);
        const ticket = gate.begin(input, scope());
        const request = new AbortController();
        controller = request;
        submit.disabled = true;
        result.hidden = true;
        result.replaceChildren();
        say("正在检查完整日线与模拟额度…");
        try {
            const response = await fetch("/api/v1/starter/check", {
                method: "POST", cache: "no-store", signal: request.signal,
                headers: {"Content-Type": "application/json", "X-CSRF-Token": document.querySelector('meta[name="csrf-token"]').content},
                body: JSON.stringify(input),
            });
            if (!gate.matches(ticket, starterInput(form), scope())) return;
            if (response.status === 401) { clearJournalDrafts(); window.location.assign("/admin/login"); return; }
            const assessment = await response.json();
            if (!response.ok) throw new Error(assessment.error || "检查失败，请重试。");
            if (!gate.matches(ticket, starterInput(form), scope())) return;
            result.hidden = false;
            result.innerHTML = starterAssessmentHtml(assessment);
            say("检查完成。请逐项查看原因；填写草稿后还需要你确认保存。");
            if (assessment.planDraft) {
                // Validate before exposing the action as well as when it is used later.
                starterDraftValues(assessment, Date.now());
                const prepare = document.createElement("button");
                prepare.type = "button";
                prepare.className = "primary";
                prepare.dataset.starterPrepare = "true";
                prepare.textContent = "填入模拟计划草稿";
                prepare.addEventListener("click", () => {
                    try {
                        if (!gate.matches(ticket, starterInput(form), scope()) || root.dataset.mode !== "PAPER") throw new Error("输入或模式已变更，请重新检查。");
                        if (typeof writeInFlight !== "undefined" && writeInFlight) throw new Error("另一次保存尚未确认，请稍后再填入计划。");
                        const values = starterDraftValues(assessment, Date.now());
                        const plan = document.querySelector('form[data-endpoint="/api/v1/journal/plans"]');
                        if (!plan || Array.from(plan.elements).find(f => f.name === "mode")?.value !== "PAPER") throw new Error("请回到模拟练习页面。");
                        if (plan.dataset.dirty === "true" && !window.confirm("已有未保存的计划草稿，要用这次规则结果替换吗？")) return;
                        // Recheck after a confirmation dialog, which may have remained open until expiry.
                        starterDraftValues(assessment, Date.now());
                        for (const field of plan.elements) {
                            if (Object.hasOwn(values, field.name)) field.value = String(values[field.name]);
                        }
                        saveJournalDraft(plan);
                        for (let d = plan.closest("details"); d; d = d.parentElement?.closest("details")) d.open = true;
                        plan.scrollIntoView({behavior: "smooth", block: "start"});
                        showFeedback("已填入模拟计划草稿。请核对价格、预算与理由，再点击保存；尚未创建计划或成交。");
                    } catch (error) { say(error.message); }
                });
                result.append(prepare);
                expiration = setTimeout(() => {
                    if (!gate.matches(ticket, starterInput(form), scope())) return;
                    prepare.disabled = true;
                    say("这次检查已过期。结果仅供回看，填入计划前请重新检查。");
                }, Math.max(0, assessment.expiresAt - Date.now()));
            }
        } catch (error) {
            if (error.name !== "AbortError" && gate.matches(ticket, starterInput(form), scope())) say(error.message || "连接失败，输入仍保留，请重试。");
        } finally {
            if (gate.matches(ticket, starterInput(form), scope())) { submit.disabled = false; controller = null; }
        }
    });
});
