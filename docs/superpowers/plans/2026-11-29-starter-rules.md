# Starter Rules Implementation Plan

> **For agentic workers:** Use superpowers:subagent-driven-development or superpowers:executing-plans. Preserve behavioral test evidence.

**Goal:** Provide a novice with an explicit initial rule set answering selection, entry, exit, sizing and batching, connected to the existing PAPER plan workflow.
**Architecture:** Shared deterministic rules and DTOs; authenticated read-only assessment service with strict price/date validation; Android and Web consume the same result and prefill an existing plan only after explicit user action.
**Tech Stack:** Existing Kotlin/JDK21, Ktor, Compose and vanilla JavaScript. No new production dependencies or DB schema.
**Spec:** `docs/superpowers/specs/2026-11-29-starter-rules-design.md`.

## Global Constraints

- Fixed version `starter-trend-v0.1`; experimental PAPER-only template, never a claim of tested profits or personalized risk preference.
- Preserve existing ledger and current draft PR. No production deployment, main merge, broker actions, or acceptance of Android SDK licenses.
- Money strings and BigDecimal; whole 100-share buy lots; budget includes user-entered cost buffer; no implicit cash/portfolio assumptions.
- Complete, aligned, non-future daily data and separate forward-adjusted analysis/unadjusted price anchors. Holiday uncertainty blocks entry.
- Evaluate is read-only; missing financial/tradability checks cannot become automatic passes; input changes invalidate prepared results.

## Review Focus

- Same-day incomplete and old data wrongly counted as a new signal.
- Signal day's high included in its own breakout comparison, or forward-adjusted prices used as raw trade prices.
- Rounding up a small account, missing cost buffers, or a false zero holding allows overbudget/averaging.
- Switching account/mode or editing input while a request is in flight allows a stale result to overwrite a draft.
- Exit copy implies fills, legal sellability or protection from gaps that daily data cannot establish.

### Task 1: Shared rules and assessment API

**Files:** shared/domain/starter/*, backend/terminal/StarterService.kt and StarterRoutes.kt; narrow remote market API and Server registration; backend tests.
**Interfaces:** DTOs already defined, `StarterRules.definition()` and `assess(input,market,now,paperPositions)`; GET starter/rules and POST starter/check as in spec.

- [x] Write meaningful failing tests for rules, data and budget boundaries.
- [x] Implement pure rules and strict data source adapter; authenticated read-only routes.
- [x] Run full backend suite and inspect XML counts.

### Task 2: Web rule guide and plan prefill

**Files:** backend StarterAdmin.kt, resources/starter.js; narrow Admin/JournalAdmin/script/style integration; JS/render tests.

- [x] Show five questions, version, sources and rule limits in PAPER mode.
- [x] Assess a watchlist/manual symbol with explicit simulated account fields and checkboxes.
- [x] Render reasons and amounts; invalidate results after input changes; prefill existing plan without submitting or silently overwriting a dirty draft.
- [x] Verify script behavior and real browser flow with deterministic test market data.

### Task 3: Android entry and shared result

**Files:** StarterRulesPanel.kt, ServerApi, MainViewModel, TradingCoachScreen; helper tests if needed.

- [x] Show the same rule definition and assessment in PAPER mode; no device-cache fallback for decisions.
- [x] Isolate by account/mode/input generation and preserve user-entered fields.
- [x] Prefill an explicit new plan draft through existing request identity logic; never create LIVE or an execution.
- [x] Verify available pure helpers/syntax and document full Android build gate.

### Task 4: Integration, review and publication

- [x] Document actual parameters, user article treatment, sources and numerical example.
- [x] Independently review data/financial calculation/client stale-result risks, resolve confirmed findings and verify.
- [x] Commit tested changes and update the existing draft PR; keep Android release gate visible.

## Final verification

- Backend: 50 tests pass; four independently reviewed temporal, zero-trade, corporate-action and exit-series safeguards addressed.
- Web: 19 Node tests pass; real browser flow passes with the real engine and synthetic market source, including exact 900-share / 479.00 estimate, no implicit writes, dirty-draft confirmation, stale input/expiry gates and PAPER isolation.
- Android: 11 pure JVM helper tests and six-file Kotlin syntax checks pass. Full SDK/Compose/device build remains blocked by unavailable required SDK packages and unaccepted licenses.
- Real market source: bounded smoke attempt returned UNKNOWN after failed upstream retrieval; real successful response is still unverified. No claim of strategy profitability.
- Documentation and numerical examples updated; deliver through the existing draft PR without merging or deploying.
