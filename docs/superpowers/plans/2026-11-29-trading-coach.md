# Trading Coach Implementation Plan

> **For agentic workers:** Use superpowers:subagent-driven-development or superpowers:executing-plans. Execute checkboxes and preserve test evidence.

**Goal:** Give a novice a usable, truthful plan → fills → review workflow with separate live/paper statistics.
**Architecture:** Add a journal beside existing holding snapshots. Shared DTOs, transactional SQLite store and protected Ktor routes feed Android Compose and server-rendered admin UI.
**Tech Stack:** Existing Kotlin 2.2.10, JDK 21, Ktor 3.2.3, Compose, SQLite, JUnit 4. No new production dependencies.
**Spec:** `docs/superpowers/specs/2026-11-29-trading-coach-design.md`

## Global Constraints

- Preserve existing holdings, watchlist, alerts, accounts and sessions; no production deployment or merge.
- Exact decimal strings at the API boundary; BigDecimal for journal money.
- PAPER and LIVE samples separate. Unknown fees never become zero. Partial/open records never become completed results.
- Frozen plans, append-only fill history and audited latest-fill correction. Idempotent plan/fill retry.
- Plain Chinese copy; no recommendations presented as verified predictive scores.
- Authentication, CSRF, session cleanup and data isolation retain existing semantics.

## Review Focus

- A retry after response loss creates exactly one plan/fill, while changed payload with same clientId is rejected.
- Partial exits, fees unknown, zero/breakeven and hindsight plans cannot inflate result or adherence samples.
- An old database migrates without altering holdings, credentials or messages.
- Forms retain input and request identity after failure, and changing accounts clears all journal state.
- A correction invalidates obsolete review and cannot silently rewrite completed evidence.

### Task 1: Shared models, persistence and protected API

**Files:** Create `shared/src/main/kotlin/com/example/domain/journal/JournalModels.kt`, `backend/src/main/kotlin/terminal/JournalStore.kt`, `JournalRoutes.kt`, `backend/src/test/kotlin/terminal/JournalStoreTest.kt`, `JournalIntegrationTest.kt`; modify `Store.kt`, `Server.kt`.
**Interfaces:** DTOs and `JournalStore` signatures exactly as the spec; route function `fun Route.journalRoutes(journal: JournalStore)` installed inside authenticated `/api/v1`.

- [x] Write endpoint test showing GET journal is unavailable before implementation and cannot be read anonymously afterward.
- [x] Add real SQLite tests: 100 shares @10 fee5, 40 @12 fee2, 60 @11 fee3 → net 130.00; partial sale stays OPEN with null net; incomplete fees → null net and missing-fees count; PAPER/LIVE separation; retrospective plan excludes adherence; duplicate and conflicting retry; oversell and out-of-order rejection; correction history/review invalidation; rollback and old DB migration.
- [x] Implement DTOs, validated immutable plans, transactional fills/reviews, versioned migration and routes.
- [x] Run `gradle -p backend test --console=plain`; inspect test XML, not just process exit.

### Task 2: Web coach workflow

**Files:** Create `backend/src/main/kotlin/terminal/JournalAdmin.kt`; modify `Admin.kt`, `admin.css`, `admin.js`; extend integration tests scoped to rendered pages and submission behavior.
**Interfaces:** `internal fun journalPage(snapshot: JournalSnapshot): String`; `adminPage` obtains snapshot for mode from validated query parameter; forms post endpoints from Task 1.

- [x] Implement responsive plan/fill/review/cancel/correction/exclusion forms with escaped content, stable retry clientIds, Beijing timestamps and exact decimal text fields.
- [x] Show actionable status, explicit modes, metrics with denominators, exclusions and limitations. Keep existing admin tabs.
- [x] Test HTTP rendering and script payload conversion (dates, fees unknown vs zero, idempotency IDs); manually inspect rendered page at mobile/desktop widths when available.

### Task 3: Android coach workflow

**Files:** Create `app/src/main/java/com/example/ui/screens/TradingCoachScreen.kt`; modify `ServerApi.kt`, `MainViewModel.kt`, `MainActivity.kt` and narrow navigation calls as needed; add meaningful request/state tests if environment allows.
**Interfaces:** Shared models and protected endpoints above. Journal UI state owned by account scope; cached reads flagged stale; writes require live connection and reload authoritative state.

- [x] Add endpoint methods and state/actions for selected mode, loading, writing, errors and mutation completion generation.
- [x] Implement novice-friendly screen, progressive forms, details/history, review and statistics; stable request IDs until success or payload change.
- [x] Wire accessible coach entry and retain previous features; clear journal on sign-out and cancel mode-obsolete requests.
- [x] Run Android compile/unit tasks if SDK is available; document exact blocker otherwise, with independent code review.

### Task 4: Honest labels, documentation and final verification

**Files:** Narrow edits to `MarketModels.kt`, `AiStrategyRepository.kt`, strategy/briefing UI labels and README; add `docs/trading-coach-roadmap.md`.

- [x] Replace misleading screener and AI score copy without changing enum names or serialized contracts.
- [x] Explain daily use, accounting limits and phased roadmap in plain Chinese.
- [x] Review whole diff, run backend suite and relevant Android checks, record limitations.
- [ ] Commit only intended changes and create a draft PR on the isolated feature branch. Do not merge or deploy. Publication is the remaining handoff step; see the eventual PR for status.

## Verification record

See `docs/trading-coach-validation.md` for exact test scopes, browser acceptance, and the Android SDK license blocker. A blocked Android task is documented, not counted as a passing build.
