# Stash development plan

Completed increment: **first native offline capture slice (part of 1A/1B with a minimal Inbox)**. The application saves original link/text content with an atomic outbox record, stable retry identity and retained edits. JVM tests, iOS simulator tests, Android compilation and an iOS save/terminate/relaunch check passed. Native persistence also passed the separate repository probes on JVM, iOS simulator and Android emulator. This does not complete every 1A/1B acceptance criterion: process/power interruption during commit, actionable real disk exhaustion, physical-device latency, CI and remaining target coverage still need work.

Status: native capture, basic offline Inbox search, and responsive inline capture increments complete · 2026-11-28. The user has authorized incremental implementation with TDD; this plan does not authorize publishing or releases.

## Read in one minute

1. Prove the build tools and platform boundaries before locking dependencies.
2. Deliver durable offline link/text capture, with a failing test before each behavior.
3. Prove capture from another app early; add organization and export next.
4. Add authenticated synchronization, then the offline reader and import.
5. Package and verify every supported platform before claiming release readiness.

Requirements: [AGENTS.md](../AGENTS.md), [PRODUCT_SPEC.md](../PRODUCT_SPEC.md), [CODEX_START.md](../CODEX_START.md). The original planning-only request was subsequently extended to incremental implementation. Technical decisions are in [architecture.md](architecture.md); inspected tools, sources and unverified compatibility are in [compatibility.md](compatibility.md).

## Working rhythm

Work on one numbered slice at a time. Each slice should fit a small reviewable change. Split a slice if it combines unrelated behavior. Future issue/code work must use a dedicated sub-agent as requested by the user's development instructions, with the outcome reviewed and reported in the current chat.

For each behavior:

1. **Red:** write the smallest meaningful failing acceptance or contract test; run it and confirm the failure is the missing behavior.
2. **Green:** implement just enough behavior to pass, including required error handling.
3. **Refactor:** improve names and ownership while keeping the tests green.
4. **Verify:** run affected integration/platform checks and update build steps, limitations and decisions.
5. **Finish:** commit the slice; report the visible result, exact checks/blockers and one next action.

Use `kotlin.test` and `kotlinx-coroutines-test` with injected clocks, dispatchers and ID/jitter sources. Use explicit completion signals and virtual time; never arbitrary sleeps. Use real persistent databases for transaction/restart/migration claims, real browsers for browser persistence, and real PostgreSQL for server SQL/isolation. Fakes test domain decisions, not storage durability. See the [official coroutine test API](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-test/).

Technical spikes begin with a reproducible pass/fail probe rather than fabricated product tests. Estimates below are investigation budgets for the developer, not delivery dates. Re-estimate after phase 0; there is no fixed release schedule.

## Phase 0 — reduce platform risk

| Slice | Work and first evidence | Exit condition | Initial budget |
| --- | --- | --- | --- |
| **0A — CLI/build feasibility** | Inspect/bootstrap the existing Kotlin Toolchain launcher in an authorized cache; verify Android CLI and official skill availability. In a separate disposable probe, validate Toolchain for shared tests, Room/KSP schema generation, Android instrumentation, iOS extension/App Groups, Wasm resources/workers, desktop native bindings and packaging. | Record exact versions, commands, outputs and unsupported capabilities. Use Toolchain as primary and Gradle as fallback; record blockers before switching. | 1 developer day; stop and record gaps at the limit. |
| **0B — persistence proof** | Test an item + outbox transaction, injected abort, reopen, migration and search on native/JVM storage. Compare IndexedDB with Room 3 web persistence on the same cases, including multiple tabs and quota errors. Evaluate SQLDelight only if it resolves a demonstrated problem. | One persistent adapter passes per target; shared domain does not depend on a database framework. Record why the chosen approach is simplest to maintain. | 1–2 developer days. |
| **0C — external capture proof** | Exercise desktop quick window/tray/hotkey, Android share activity, and iOS Share Extension durable handoff with the library closed. Check macOS, Windows and Linux/X11/Wayland separately. | Acknowledged input survives process termination; denied permission, unavailable shortcut or cancelled extension is handled explicitly. iOS app need not be running. | 2–3 developer days across available hosts/devices. |
| **0D — web/UI proof** | Check Compose Wasm in Chromium, Firefox and Safari: keyboard input, IME, screen-reader semantics, browser navigation, clipboard denial, storage reopen and offline application-shell reload. Verify JS fallback feasibility only if needed. | Document minimum browser/OS/CPU coverage. Web remains a required target; any failure has a tracked resolution, never a silently dropped target. | 1 developer day. |

Build-system decision: the user selected Kotlin Toolchain as primary and Gradle as fallback. Continue 0A checks for actual target builds, tests, Room/KSP, iOS extension integration and packaging. Toolchain is Alpha; document blockers and validate the fallback if it becomes necessary.

Dependency order: 0A precedes implementation probes; 0B and 0C precede committing to the first capture design; 0D precedes locking the web stack. Failed probes lead to a bounded alternative or a documented blocker. Do not invent a passing result for an unavailable host. Ask before a platform/scope reduction or an irreversible decision.

Phase 0 completion requires actual builds/tests on the selected stack, not documentation compatibility alone. Preserve the original requirements if a scaffold generator offers to replace AGENTS.md or initialize Git.

## Phase 1 — useful offline capture

### Design before building screens

Define Stash’s visual direction and a small design system before implementing new screens or redesigning existing ones. Start with the Inbox and quick capture. Sketch their compact and wide layouts and define the empty, offline, saving, success, and error states. Keep capture immediately available and show success only after the item is saved locally.

Evaluate [Google Material 3](https://developer.android.com/develop/ui/compose/designsystems/material3) as the starting reference for themes and components. Compare it with a small Stash-specific system that follows [Apple’s Human Interface Guidelines](https://developer.apple.com/design/human-interface-guidelines/foundations) on Apple platforms. Record the chosen direction and where platform conventions differ.

Use the [Stash design system](design-system.md) as the acceptance criteria for each UI slice. Review every existing screen and UI component against it. Update shared components first, then align existing screens and platform-specific entry points in small slices. Verify capture, keyboard and touch interaction, resizing, and light/dark appearance where affected.

| Slice | Write these failing tests first | Smallest deliverable / acceptance |
| --- | --- | --- |
| **1A — buildable foundation** | A shared behavior test runs on configured targets; platform launch smoke checks are repeatable. | Selected wrapper/configuration, small module layout, Android and iOS shells, desktop and web entry points, exact build/run/test commands and CI skeleton. No speculative feature modules. |
| **1B — durable capture core** | Blank rejection; URL/text/Markdown/code and mixed input preservation; stable IDs on retry; item/outbox rollback; no acknowledgement before commit; commit followed by process restart; actionable disk/quota failure. | Capture to Inbox without title, account/network request or classification. Persistent link/note list. Network/metadata are absent from the capture critical path. Local-only profile is isolated for later account linking. |
| **1C — adaptive Inbox and quick capture** | Feed/list/search update from storage; case/Unicode/URL search; Enter saves once, Shift+Enter inserts a newline, Escape cancels; IME Enter does not submit; denied clipboard access and failed save retain input. | Mobile feed and wide sidebar/list/detail layout, light/dark mode, labeled controls and keyboard focus. Independent desktop quick window and web quick-add; basic offline search. Finish the CODEX_START first vertical slice here. |
| **1D — native capture entry points** | Desktop hotkey collision/permission failure; Android share with app stopped; iOS handoff replay, concurrent writes, termination before/after acknowledgement and account switch; undo while offline/after sync. | Explicit instant clipboard save with success/undo after persistence; desktop tray/menu bar; Android ACTION_SEND capture activity; native iOS Share Extension. Retain durable failed handoffs for retry; no clipboard monitoring. Complete latency checks below. |
| **1E — organize and export** | Collections/tags/state changes survive restart; deleting a collection preserves its items; duplicate suggestion never drops content; trash/restore; JSON/Markdown export preserves original text and offline changes. | Optional detailed capture (collection, tags, note), favorites/read-later/archive/trash, filter/sort, user-controlled duplicate suggestions, export. Foundation milestone complete. |

Do not let UI breadth postpone 1D's capture proof. Bring a blocker back to phase 0 immediately. Initial technical probes are not release-quality share integrations; 1D hardens them with the shared contracts.

iOS Share Extension failure handling: unsupported or empty content offers Done, which cancels the unsaved request; successful handoffs complete only after publication. Read and storage failures retain Retry.

iOS can offer Stash for shares of up to 10 web URLs. This bounded activation limit keeps extension work manageable; shares above it are not supported. The extension saves the shared text and URLs together as one item, in provider order, and does not publish a partial item if a provider cannot be read. Batch creation of separate items is not implemented. Run `python3 -m unittest discover -s iosApp/Handoff/Tests -p 'test_*.py'` to check the activation configuration; actual share-sheet availability also depends on the source app and iOS.

## Phase 2 — synchronized accounts

| Slice | Write these failing tests first | Smallest deliverable / acceptance |
| --- | --- | --- |
| **2A — contracts, auth and server persistence** | DTO/error fixtures; two users cannot read/write each other's IDs; forged owner rejected; token/session expiry; account switch cannot expose another account's local state. | Ktor modular monolith, PostgreSQL/Flyway migrations, OIDC through established libraries, secure token adapters and browser session/CSRF handling. Self-hosted development Compose file and example configuration. Local capture still works while signed out or offline. |
| **2B — atomic idempotent push** | Retry after lost response produces one effect; mutation-ID payload mismatch rejected; base-revision mismatch; concurrent writers; server crash between item/change-log/idempotency writes rolls back. | POST /v1/sync/push; authenticated POST /v1/capture reuses server write rules. Account-scoped transactional mutations and change log; clients mark acknowledged outbox work only after local commit. |
| **2C — pull, replay and conflicts** | Ordered paging without missed concurrent commits; item/cursor rollback; duplicate page; expired cursor/full resync preserving outbox; edit/edit and delete/edit; device clock skew; collection/tag conflicts. | GET /v1/sync/pull and item/content reads. Two-device convergence, recoverable note variants and explicit field policies. Tombstone/cursor retention policy documented before cleanup is enabled. |
| **2D — lifecycle and recovery** | Offline edits, transient/permanent errors, 401, 429/Retry-After, interrupted batches, virtual-time backoff/jitter, logout during active sync and reconnect/resume. | Account-owned sync scope, bounded retry, visible sync/conflict state. No login, enrichment or server availability requirement on capture. Optional SSE only after pull reliability is proven. |

Before 2A, record the E2EE product decision because server extraction/search reads content. Before 2C, freeze the tested conflict/retention protocol. These decisions need explicit review; the plan does not promise encryption features or destructive retention behavior.

## Phase 3 — offline reader, search and import

| Slice | Write these failing tests first | Smallest deliverable / acceptance |
| --- | --- | --- |
| **3A — safe enrichment/extraction** | Private/loopback/link-local and metadata-service URLs, IPv6 variants, DNS rebinding/redirects, oversized/slow bodies, hostile HTML/scripts and paywall/auth failure. | Server-owned enrichment with bounded durable jobs; sanitize extracted HTML; preserve original input/link and retriable status. Compare Readability-compatible extraction with a Jsoup-based pipeline on fixtures; Jsoup alone is not the readability algorithm. |
| **3B — reader and local snapshots** | Download interrupted; cached snapshot reopened after restart in airplane mode; corrupted/missing cache; unsafe links; preferences and reading progress persisted. | Explicit snapshot download, local cache manifest, reader typography/theme/spacing controls and original-link action. No access-control bypass. Reading progress is a small follow-up here (P1); highlights/annotations remain later. |
| **3C — full-text search** | Offline notes/URLs/article search, punctuation/code and multilingual content; owner isolation on server search; matching filters and deleted-state behavior. | Native/browser local search supports offline use; PostgreSQL search augments remote queries without becoming required for local results. Document ranking/tokenization differences. |
| **3D — Telegram import** | Realistic Telegram Desktop JSON/text-entity fixtures, preview without writes, duplicates, malformed records, resume/retry and partial failures. | User-reviewed import with explicit deduplication choices, source provenance and error report. Reuse capture/storage rules in bounded batches. A Telegram bot cannot read existing Saved Messages history. |

## Phase 4 — release and follow-ups

| Slice | First evidence / tests | Exit condition |
| --- | --- | --- |
| **4A — packaging and operations** | Install/upgrade and schema migration; backup restored into a clean server; local export recovery; account deletion; secret/log redaction; offline startup after update. | Tested desktop installers on macOS/Windows/Linux, Android/iOS packaging, web HTTPS deployment, pinned CI checks, self-host runbook, TLS and backup/restore instructions. Stash stays a provisional private name; publishing requires a separate request. |
| **4B — P1 capture integrations** | Browser extension permissions, offline capture/retry and account isolation; bot linking/webhook retries; OS entry-point lifecycle. | Separate slices for browser extension, authenticated Telegram bot, Android Quick Settings/widget/selected-text, iOS App Intents/Shortcuts/Action Button/widgets. Current-page/selection/context-menu/tab capture follows browser capabilities. |
| **4C — P1 content extensions** | Attachment resume/checksum/quota/cleanup and offline availability; deterministic rule matching; reading-state synchronization. | Separate attachment lifecycle with later image/file/PDF support and video-link treatment, browser bookmark import, user rules and any remaining reading-progress work. Add S3-compatible storage only when needed. |
| **4D — P2 backlog** | Define acceptance tests when each feature is selected. | Optional AI, semantic search, OCR, reminders, change detection, advanced editors and collaboration. None is required for capture or initial release. |

## Capture performance and durability gate

Start timing at the explicit OS capture action and finish at durable commit plus success feedback. Record cold and warm paths separately, including OS startup/handoff overhead and content size. For quick/detailed mode also report submit-to-commit time separately from user typing time. Use a monotonic clock and sanitized metrics that contain no captured text, URL or credential.

The product target is local durable capture within two seconds on actual devices. Proposed initial reporting: at least 30 cold and 30 warm samples per entry point on representative devices; publish p50, p95, maximum and failures. Use p95 <= 2 seconds as a proposed initial regression gate and investigate every slower sample; do not quietly reinterpret the product target as an average. Validate low-storage/offline/error cases independently. Final device matrix and sample policy are set after the probes.

After each reported success, terminate the relevant process and reopen storage. For iOS, success may mean an App Group envelope is durably saved pending ingestion; replay it exactly once without needing network. Browser success is scoped to committed browser-managed storage; denied persistence/private mode/eviction limitations must be visible. No platform can promise persistence after explicit user data deletion.

## Definition of done for each slice

1. Required behavior has a recorded red/green cycle and meaningful failure-path coverage.
2. Affected available builds/tests pass with exact commands; unavailable targets stay explicitly unverified.
3. Original input, offline recovery, ownership/privacy, keyboard and accessibility behavior are reviewed.
4. Changes include necessary migrations, architecture/tradeoff notes and runnable documentation; no secrets or captured content enter Git/logs.
5. The change is small, committed and reported with one next task. Avoid broader repeated testing unless a change/failure justifies it.

## Requirement coverage

| Requirement group | Planned acceptance location |
| --- | --- |
| All six platforms, native capture boundaries, adaptive accessible UI, clipboard restrictions | 0A–0D, 1A, 1C–1D, 4A |
| Instant/quick/detailed capture; original mixed input; links, notes, Markdown and code; durability and retry | 1B–1E; performance gate |
| Inbox, collections/tags, favorites/read-later/archive/trash, search/filter/sort and duplicate suggestions | 1B–1E, 3C |
| Synchronized self-hosted accounts, ownership, conflicts, outbox/cursors/tombstones and recovery | 2A–2D, 4A |
| Reader/snapshots/security, exports/imports, later integrations/content and P2 work | 1E, 3A–3D, 4A–4D |

The desktop app now has a standalone quick-capture launch mode in 1C. The shared Inbox and inline capture use the Stash light and dark palette. Wide Inbox windows show a detail pane for the selected capture.

**Next task:** continue 1E with the remaining organization features, including collection rename/deletion and tags.

Web instant capture reads clipboard text only after the user selects Save clipboard text. The browser controls permission and secure-context availability. The existing capture transaction supplies durable acknowledgement and stable retry identity; failed text remains visible until retry or page closure, and undo moves the saved item to Trash. `node webApp/test/browser.mjs --clipboard-only` checks the UI with simulated clipboard access and storage failure; real platform clipboard permission prompts remain unverified.

Desktop quick-capture audit (2026-11-29): the code uses the shared light/dark theme, spacing, shortcut guidance and retained-draft error handling. The JVM suite passed, including both quick-capture session tests. On macOS, accessibility automation verified initial input focus, Shift+Enter inserting a newline, Escape closing the window, and Enter saving one capture and one outbox entry in a disposable profile. At 320 × 240 points the editor, wrapped shortcut guidance and save action remained visible. The window updated between light and dark system appearances; the original system setting was restored. These checks do not cover other desktop platforms, active IME composition, or a real storage failure.

Desktop quick-capture audit on Debian 13 x86_64 (2026-11-30): an isolated X11/Xfwm session with software rendering verified initial editor focus, Escape closing an unsaved draft without database writes, Shift+Enter adding a newline, and Enter closing the window after creating one capture with the exact multiline text and one matching Room outbox row. The editor, wrapped shortcuts and save action were visible at 320 × 240 pixels. Making the database path a directory forced a real SQLite open failure. The window kept the draft and displayed retry guidance. Removing the directory and retrying produced the single capture/outbox pair. In the compact error state the second line of the draft was partially clipped.

The light palette rendered on launch. The dark palette rendered on launch using an isolated D-Bus appearance portal and a local linker alias for Debian's versioned `libdbus-1.so.3`, since Skiko 0.150.2 opens `libdbus-1.so`. The open window stayed light after the test portal changed to dark. Real desktop portal behavior, Wayland and active IME composition remain unverified.

The cloud proxy denied the Kotlin Toolchain 0.14.0 distribution host. A disposable Gradle 9.5.0 build used the audited checkout's JVM sources and tests with Kotlin 2.4.20, Compose 1.12.2, and Room 3.0.3. Its `jvmTest` passed all 13 tests, including both quick-capture session tests. The desktop smoke ran the resulting application classes from commit `ee5a6fe`.

Desktop quick-capture follow-up (2026-11-30): retry guidance replaces the shortcut hint during an error. At 320 × 240 on Linux/X11, a regression check first detected clipping of the second draft line and then confirmed that the line's rendered text stayed intact after the same database-open failure. Retry saved the exact multiline draft and one matching outbox row. All 13 JVM tests passed via the disposable Gradle build above.

Shared Inbox design audit (2026-11-30): on Linux/X11, the 400 × 720 window displayed a single feed and the 1024 × 720 window displayed capture, Inbox and item details side by side. Selecting a note displayed its original text. The selection survived resizing to compact and back. The audit also checked capture confirmation and persistence for a note and a link, empty and no-match states, recovery from a database-open error via Retry, and query retention and detail clearing when changing destinations. Reviewed the shared spacing, target size, persistent labels and typography against the design system. Calculated contrast for the primary text, secondary text, primary action, selected row and error color pairs on their corresponding light and dark surfaces. The lowest of those pairs was 7.13:1. Screen-reader, active IME and touch checks are deferred for the current slice. Shared Inbox rendering on other platforms remains unverified.

The first iOS native share slice adds an App Group queue and startup and foreground import into Room. See the iOS handoff section in [architecture](architecture.md) for the supported input, startup-only import, signing requirements, and outstanding device and durability checks. It does not complete all Phase 1D acceptance criteria.

The handoff queue has a macOS host test for concurrent publishers and repeated submission of the same envelopes. Removing its file lock made that test fail. This exercises concurrent callers in one process; separate app/extension processes, device interruption, and power-loss behavior still need verification.

The iOS share extension offers Cancel while reading shared content, after a read failure, or when storage is unavailable before publication. A provider callback arriving after cancellation is ignored. After a publication error, it warns that the capture may have been saved and offers Close or Retry; retry keeps the original envelope identity. The action is hidden while a retry is in progress and changes to Done only after successful publication.

For a share with multiple attachments, a read retry requests only the failed attachments. Successfully read values remain in memory for that extension request and retain their original order; nothing is published until every attachment has been read. Cancelling or termination before publication still leaves the source app responsible for the unsaved share.

Duplicate checking is an optional, on-demand local lookup for exact original text, including case and whitespace. Desktop Quick capture reports counts by Inbox, Archive and Trash. It does not block capture or remove items; a result is a snapshot and can become stale when another device or window changes the library. Broader similarity matching is deferred. The focused browser interaction check is `node webApp/test/browser.mjs --duplicates-only` after building the web app.

Saved standalone HTTP(S) captures can be opened in the platform browser from the Inbox. This explicit action leaves the stored original unchanged and does not fetch metadata or add offline article support. Browser links use a new tab with opener access disabled; browser pop-up blocking may be silent. The focused browser check is `node webApp/test/browser.mjs --open-link-only` after the web build.

Read Later is a reversible local item state with its own navigation destination. Native databases and browser storage commit the state and a uniquely identified mutation together, so it survives restart and can later be synchronized. Existing captures remain in Inbox and default to not marked; the original content is unchanged.

Archive and restore are available locally from item actions and the Archive destination. Archived items leave Inbox, Favorites, and Read Later; restoring preserves their earlier marks. State and pending mutations are durable offline on native and web. Cross-device synchronization remains planned.

Items can be moved to Trash and restored offline. Restoration returns an archived item to Archive and retains its existing marks. Permanent deletion and cross-device synchronization remain future work.

The web app can export its local items as Markdown, including archived and trashed items and their state. Each section includes an exact JSON record alongside readable text; use JSON export for pending mutation queues. Run `node webApp/test/markdown-export.mjs` for formatter and failure checks, and after a web build run `node webApp/test/browser.mjs --markdown-only` for the browser control. Desktop, Android and iOS also export their local items as Markdown, including state, collection and active tag IDs; choose JSON for pending mutations and recovery data. iOS Markdown excludes pending share-extension files; use JSON for those files. Markdown import remains future work.

A local collections slice supports creating collections, assigning or removing one collection per item, and navigating to its active items. It works offline and survives restart on native and web, including upgrades from earlier local databases. Archived and trashed items retain their membership but remain in their respective views. Deleting a collection requires confirmation, keeps its items, and persists an ordered deletion tombstone offline. Collections can also be renamed offline; items keep their membership. Tags and synchronization are still planned. Run `node webApp/test/browser.mjs --collections-only` after a web build for the browser flow.

The shared library view offers newest, oldest and text A–Z ordering across destinations, collections, tags and search results. Text ordering compares the complete original text case-insensitively, with item IDs breaking ties; it is not locale-specific collation. The selection is temporary and resets to newest when the app restarts. After a web build, run `node webApp/test/browser.mjs --sort-only` to check the control and visible order.

The shared Unfiled library view filters active items without a collection, including tagged items. Search and sorting apply within the view; archived and trashed items remain in their respective views. Selection resets on restart. After a web build, run `node webApp/test/browser.mjs --unfiled-only` for the offline browser flow.

The optional exact duplicate check reports counts by Inbox, Archive and Trash and can search each location without discarding the draft. Counts are a snapshot; check again after other changes. Search uses the normal case-insensitive substring matching, so results can include non-exact matches. The check is local and never blocks saving. Run `node webApp/test/browser.mjs --duplicates-only` after a web build for the review and save flow.

The main quick-capture editor offers undo after a durable save, moving the most recent successful capture to Trash with a retry-safe mutation. The item remains recoverable and original text is preserved. Undo is available only during the current app session; system share entry points do not yet offer it. The independent desktop Quick capture window offers undo after a successful save and remains open for confirmation; a new quick capture dismisses that undo opportunity. After a web build, run `node webApp/test/browser.mjs --undo-only` for offline retry and restore coverage.

Desktop clipboard shortcut: on macOS, a separately configured global shortcut invokes the same explicit clipboard action as the tray, with retained retry input and undo. Quick capture and clipboard shortcuts use independent saved settings and native registrations; a conflicting registration leaves the previous setting active. No shortcut is enabled by default. Other desktop platforms retain tray capture without global shortcuts.

The macOS shortcut selector also accepts physical US-layout letter and number positions and optional Shift alongside Command, Option or Control. The key codes were checked against the macOS SDK; a native probe registered and unregistered Control+Option+Shift+9 successfully. End-to-end activation for the newly added combinations has not been verified with a physical key press, and other keyboard layouts may label those positions differently.
