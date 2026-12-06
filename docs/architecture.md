# Stash architecture decisions

Status: initial native offline capture slice implemented and simulator-tested · 2026-11-28.

The first application slice uses Kotlin Multiplatform, Compose and Room for native link/text capture and a minimal Inbox. The broader design below remains the target architecture; synchronization, web storage and external capture entry points are not implemented by this slice. Read the execution order in [development-plan.md](development-plan.md) and actual platform evidence in [compatibility.md](compatibility.md).

The native implementation keeps `Capture`, classification, draft retry identity and `CaptureStore` independent of Room. `RoomCaptureStore` maps those values to persistence rows and commits the item/outbox pair transactionally. A fixed local profile is the only implemented partition; it is not authentication or proof of account isolation. The Compose screen owns its save coroutine, acknowledges only a completed store call and retains edits made during that call. Platform entry points own and close their database. The minimal Inbox reloads from storage after a save; observation across external writers is deferred until those entry points exist.

## 1. Share behavior; isolate platform ownership

Use Kotlin Multiplatform for capture rules, domain models, repository contracts and synchronization. Use Compose Multiplatform for the main adaptive UI if the platform probes pass. Native capture entry points must initialize only what capture needs. An iOS Share Extension must not start the full application or Compose UI to save content.

```mermaid
flowchart TD
    Native[Desktop quick capture / Android share] --> Capture[Shared capture service]
    Main[Main UI / web quick-add] --> Capture
    Share[iOS Share Extension] --> Handoff[Durable App Group handoff]
    Handoff --> Capture
    Capture --> Store[Local transactional store: items + outbox]
    Store --> Views[Observable local queries / UI / offline search]
    Store --> Sync[Account-scoped sync worker]
    Sync <--> API[Ktor modular monolith]
    API --> PG[PostgreSQL: data + revisions + change log]
    API --> Enrich[Bounded enrichment jobs]
    Enrich --> PG
```

The iOS handoff is durable before extension success; ingestion into the app database may happen later. It must remain visible as pending handoff if necessary. Main-app capture succeeds only after its item/outbox transaction commits. The distinction is part of the API contract, not an optimistic success message.

Start with a small set of build modules: `shared` (domain/data/sync plus target adapters), `composeApp` (shared UI and desktop/web entry points), `androidApp` (Android application and share activity), native `iosApp` with extension target, and `server` when sync begins. Add a small `contracts` module with the API, not before it is useful. A database-only module is justified if it simplifies target dependencies/KSP. Other suggested spec directories begin as packages. Adapt names/source layouts to the selected build tool.

Platform dependencies point inward to shared contracts. Domain logic never imports Room, IndexedDB, Compose, Android, Apple or server persistence APIs. Keep DTOs and database rows separate where their ownership/versioning differs; avoid a generic repository framework.

## 2. Capture is a local transaction

`CaptureService.capture(CaptureRequest)` accepts original content, source and optional collection/tags/note. Its result identifies a durable item or an actionable failure; it must never imply remote synchronization. Type detection preserves the complete original string, including code whitespace and mixed text/links. Derived URL/type/category fields are additive. Invalid or unsupported URLs can remain notes; they must not trigger unsafe article fetching.

Persist client UUID, local profile/account partition, typed content, original input/URL, title, collection/tags/state, timestamps and an outbox mutation ID atomically. Server revision starts unset. Reuse a stable request/mutation ID for retry after an uncertain result; two intentional identical captures remain two items with a possible duplicate suggestion.

Metadata, network, classification, login refresh, reader extraction and sync scheduling follow persistence. Failure leaves the original available for retry. Explicit clipboard reads happen only on user action. Empty clipboard/permission failure must be actionable. Undo is a new durable state change and corresponding mutation, safe even if the create has already synchronized.

Use coroutine scopes owned by the application/account, screen, capture activity or extension session. Account switching cancels and joins old workers before opening another store. A screen closing must not cancel an acknowledged write. Cancellation during commit is reconciled by stable IDs on retry. Inject dispatchers/clocks where behavior requires them; keep blocking I/O off UI/event-loop threads.

## 3. Persistence remains behind one narrow contract

The logical contract is transactional item/outbox writes, query observation, migration and atomic pull/cursor application. Prefer Room KMP on Android/iOS/JVM. Compare current Room web support with a direct IndexedDB adapter before choosing; do not force a single storage engine for code-sharing percentages. [Room 3 release notes](https://developer.android.com/jetpack/androidx/releases/room3) document JS/Wasm targets but also worker integration responsibilities. SQLDelight is a fallback only if the probe demonstrates less total complexity.

Native SQLite settings must be measured for the durability/performance tradeoff; do not acknowledge before commit or enable destructive migration fallback. Browser writes must await whole-transaction completion, not an individual request callback. Keep database framework types out of capture contracts so a separate browser adapter does not duplicate business rules.

Use a native iOS App Group queue of versioned immutable capture envelopes as the initial handoff candidate. Coordinate cross-process publication and ingestion; use atomic file replacement plus a tested flush/durability procedure, not filename rename alone as proof. The extension returns success only after durable publication. Ingestion preserves the envelope UUID, commits item/outbox, then removes the envelope. Crashes replay safely. Quarantine malformed inputs without deleting them; do not redirect old-account captures to a newly signed-in account. Protect content with an appropriate Data Protection class. Verify entitlement, extension-safe APIs and locked-device behavior on device. Apple requires coordination of shared-container access; see [extension data sharing](https://developer.apple.com/library/archive/documentation/General/Conceptual/ExtensibilityPG/ExtensionScenarios.html).

The initial web slice uses the shared Compose capture UI and draft contract with a direct IndexedDB adapter. It requests strict durability, refuses a write if the browser cannot report that option, commits item and outbox stores together and resolves only on transaction completion; duplicate IDs with identical content are idempotent and conflicting content fails. Strict is a durability hint, not a backup or an absolute hardware guarantee. This avoids shipping the still-unresolved Room worker asset pipeline. The application shell is cached by a versioned service worker, and a user-initiated persistence request and JSON export expose browser storage limits. The browser adapter is local-only and its outbox has no sync implementation. See the [IndexedDB durability specification](https://w3c.github.io/IndexedDB/#transaction-durability).

An unsupported envelope version remains in the queue, including an unfinished staged entry. The host prompts for an update and permits opening the library without importing; queue processing resumes when a compatible version is installed. This can temporarily block other shared captures, but avoids silently hiding data that a newer version may understand.

Web storage has eviction, quota, private-mode and user-deletion limits. Request persistent storage when appropriate, communicate denial, retain failed input and provide export. An offline-first web app also needs an application-shell cache/service worker; IndexedDB alone cannot reopen the app without network. See [browser storage limits](https://developer.mozilla.org/en-US/docs/Web/API/Storage_API/Storage_quotas_and_eviction_criteria) and [IndexedDB transaction semantics](https://www.w3.org/TR/IndexedDB/).

## 4. Sync is an explicit protocol

Use one Ktor server and PostgreSQL, with Flyway as the schema authority and Exposed as the access layer. Keep JDBC transactions on a bounded blocking-I/O dispatcher and connection pool. Coroutine syntax does not make JDBC nonblocking; see [Exposed transactions](https://www.jetbrains.com/help/exposed/transactions.html). Pin Flyway's PostgreSQL support module with its core and JDBC driver; see [Flyway PostgreSQL setup](https://documentation.red-gate.com/flyway/reference/database-driver-reference/postgresql-database).

Push includes mutation ID, item ID, operation, base revision and payload. Server identity comes from authentication, never a trusted client owner field. Validate tenant and base revision; commit item, revision, idempotency result and change log in one transaction. Replayed mutation IDs return the same result; changed payload under the same ID is rejected. GET/item/content/search and remote capture use the same authorization rules.

Pull uses an opaque account-scoped cursor over a committed change order. Do not equate a PostgreSQL sequence allocation with commit order: a late transaction can otherwise be skipped. Begin with per-account serialization of change-order assignment within the transaction, then test simultaneous commits and pagination. Apply a page plus its cursor locally in one transaction; replay is safe. Pending local edits must not be overwritten blindly by pulled snapshots.

Proposed initial conflict policies, to freeze with fixtures before sync implementation:

| Conflict | Policy |
| --- | --- |
| Concurrent note/original-content edits | Preserve both versions with provenance and stable conflict identity; show resolution, never silently replace one. |
| Different scalar fields changed from the same base | Merge independently; same-field divergence returns a visible conflict. No client-clock last-write-wins. |
| Tags and membership | Merge independent tag operations; explicit add/remove conflict requires a tested server-order policy. Collections remain owner-scoped. |
| Delete/edit | Keep the tombstone; preserve the competing edit as recoverable content and surface it. Restore is explicit. |
| Enrichment vs user edits | Update server-owned derived fields only; never replace original content or a user title. |

Retain tombstones and idempotency records under a documented device/cursor retry policy. Expired cursors require a full resync that preserves unpushed edits and conflict copies; disable destructive cleanup until tested. Retry transient failures with bounded exponential backoff/jitter; authentication and permanent validation errors need distinct recovery. SSE is an optional wake-up hint; resume/reconnect always pulls.

Collections/tags and reading state require their own synchronized revisions or explicit operations; item-only sync is insufficient. Attachment upload/download has a later separate resumable lifecycle.

## 5. Platform and security boundaries

| Boundary | Proposed owner / limitation |
| --- | --- |
| Desktop capture | Native shortcut/tray/clipboard/window adapters behind narrow interfaces; probe macOS and Windows APIs and Linux/X11/Wayland separately. Configurable shortcuts, focus restoration and accessible failure fallback. The [GlobalShortcuts portal](https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.GlobalShortcuts.html) is a Wayland candidate, not proof of universal support or clipboard access. |
| Mobile capture | Android lightweight ACTION_SEND activity and iOS native extension. Later entry points reuse the capture contract; OS background execution is never required for acknowledgement. |
| Web | Wasm UI candidate, browser storage and clipboard adapter, offline shell and browser sessions. Test accessibility and browser history before sharing all navigation/UI. JS fallback only after a working probe. |
| Credentials/accounts | Native secure storage adapters, external-browser OAuth authorization code + PKCE through established libraries, and same-origin secure HttpOnly browser sessions with CSRF defenses. Offline profiles are separate from server identities; linking requires explicit association. [RFC 8252](https://www.rfc-editor.org/rfc/rfc8252.html) defines native-app OAuth guidance. |
| Reader/import/server | Bounded fetcher/extraction/cache adapters; tenant checks on every resource, SSRF defense across DNS/redirects, sanitized HTML/Markdown, TLS, limits and redacted logs. Import preview precedes writes; export includes local unsynced data. |

Server extraction jobs should live in the modular monolith with durable PostgreSQL job state and bounded workers. No Kafka/Redis/microservices/Kubernetes. PostgreSQL full-text search is sufficient initially; local search stays usable offline. S3-compatible storage begins with attachments. No mandatory AI or external application analytics.

## Decisions still open

1. **Build system:** Use Kotlin Toolchain as the primary choice and Gradle as the fallback, following the user's direction. Toolchain is Alpha; validate target builds, tests and integrations before claiming support. Android CLI complements either choice. CLI/skills setup must not overwrite project requirements.
2. **Storage and web reach:** Room native/web versus Room native + IndexedDB, OS/CPU/browser minimums, Wayland behavior and a possible web fallback depend on probes. Scope reductions require discussion.
3. **Data policy:** E2EE is unresolved and conflicts with transparent server extraction/search; retention, guest-to-account linking and permanent deletion need explicit product decisions.
4. **Release:** private/self-hostable personal use first, tenant isolation from the first server endpoint. Commercial model and name/trademark clearance remain unresolved. No publishing authorized.

Record accepted/rejected options with evidence beside these decisions as each slice completes. Documentation support is not build verification.

### Basic offline Inbox search

The native Inbox reads the fixed local partition in chronological order and filters original text in Kotlin with case-insensitive literal substring matching. This also finds URLs and treats SQL wildcard characters literally. It does not perform accent normalization, tokenization, or ranking. Reading all rows for each query favors correctness and simplicity for a small inbox; a scalable local index is future work. Query changes and committed saves invalidate older reads so late results cannot replace newer ones.

### Adaptive Inbox and inline capture

The shared Inbox and inline capture follow the [Stash design system](design-system.md). Material 3 controls use Stash’s colors and follow the system light or dark preference.

The shared screen stacks capture, search, and results in one scrolling list below 720 dp of available width. At wider sizes, capture, Inbox previews, and a detail pane scroll independently side by side. The detail pane shows the full original capture from the current local results. Draft, query, and selected capture ID stay above the layout switch. A successful search clears the selection if the selected item is outside the results. Pending and failed reads hide the details until the current results are available. The Compose-only Android activity handles size changes directly so resizing does not discard that state. The inline editor uses a modified Enter shortcut and leaves ordinary Enter available for multiline input. Capture still saves locally before showing confirmation.

### Standalone desktop quick capture

The desktop application's `--quick-capture` argument opens a small Compose window with no Inbox view. It uses the same Room database, local profile and capture transaction as the library. After a successful save, the window offers undo and stays open until dismissed; it defers closing during save or undo. On failure, it retains the draft and reuses its capture identity when retrying the same text. Tray and global shortcut launchers are part of Phase 1D.

The Inbox and standalone desktop quick-capture window share the same Material color schemes and follow the system appearance. Each entry point provides a themed surface so its background and foreground change together; there is no in-app appearance override yet.

The shared capture editor retains Compose `TextFieldValue` so its shortcut handler can see the input method's composition range. Composing key events are passed through to the input method; only text changes update the capture draft, so selection and composition changes do not count as draft edits. The shortcut decision has a shared unit test; actual input-method behavior still requires platform keyboard verification.

### iOS share handoff slice

The iOS extension publishes versioned text envelopes into an App Group queue, using a cross-process lock, a staged file, file and directory flushes, and rename before reporting success. The containing app imports pending envelopes into the existing Room item/outbox transaction using the envelope UUID and timestamp. It removes an envelope only after the transaction succeeds; replay is idempotent. Invalid queue files are retained in quarantine, and a read/import error offers access to the app without discarding the queue. File protection permits access after the device's first unlock. This is a local-profile implementation; account-aware routing must be added before authentication.

If a staged envelope encounters a corrupt published file with the same ID, recovery quarantines the corrupt file and reports the error. A retry can then recover the intact staged envelope; neither file is silently discarded.

Import runs at startup and whenever the containing app returns to the foreground. The existing controller stays mounted, serializes queue snapshots, and refreshes the current Inbox query after committed imports, preserving the draft and navigation state. Failed reads and writes keep their queue entries and offer retry; replay uses the same IDs. The extension accepts text and URL providers, including attributed text and UTF-8 data, joining separate attachments with newlines; files and other types are rejected. The sample bundle and App Group identifiers require a matching developer team and entitlements for a physical device. File and directory `fsync` plus simulator tests are not proof of power-loss durability or locked-device behavior; physical-device signing, locked-device behavior, real I/O fault injection, concurrent process interruption, and capture latency remain unverified.

A failed database import remains the active batch until the user retries successfully. Later foreground snapshots wait behind it, so a subsequent empty or successful snapshot cannot hide the failure or remove its retry action. The app can still be opened without importing, and restarting reloads the durable queue.

The iOS Share Extension retries provider reads after transient failures and retries storage using the same envelope after it has been created. Its controller is compiled by the handoff Swift package as well as the extension so simulator tests can exercise retry behavior without a host app; successful handoff still requires a durable queue write.

For each extension input item, nonempty attributed content text precedes its attachments in the captured text; parts are joined with newlines in input order. Unsupported attachments reject the entire share rather than publishing the accompanying text alone. Successfully read parts remain fixed across provider retries.

If an item provider returns a local file URL, the extension reports that files are not supported and does not publish any part of that share. It never treats an ephemeral file path as the shared text or as a saved link. A literal text string containing a file URL remains text.

## Inbox ordering

Inbox sorting is a session-only presentation choice applied after local search and destination filtering. Creation time and capture ID provide a deterministic order across storage adapters; changing the order does not write to storage or the outbox. Persisting preferences is a separate future slice.

## Local favorites

Favorites are local state, committed atomically with an immutable, ordered favorite mutation. Each mutation carries a unique ID, item ID, local profile and absolute boolean value; retries with the same ID and payload are no-ops, while conflicting reuse fails. A capture mutation must be synchronized before its item's favorite mutations, and favorite mutations must be sent in local sequence order. This is a local outbox contract, not a completed server synchronization protocol: acknowledgements, revisions and conflict resolution remain part of the sync phase.

Native database version 2 adds separate favorite and mutation tables without changing original captures or their outbox entries. IndexedDB version 2 adds a sequenced mutation store and puts the favorite state on the item in the same strict-durability transaction. Legacy items default to not favorite. Browser exports include the new store. Both adapters acknowledge only after transaction commit; failed changes leave the previous state intact.

Read Later follows the same absolute-value mutation and ordered outbox contract. Native database version 3 adds separate Read Later state and mutation tables; IndexedDB version 3 adds its mutation store and stores the state on each item. Existing items default to unmarked. Browser exports include the new mutations. Capture must precede its state mutations during future synchronization; cross-device synchronization is not implemented yet.

Archive is a reversible local state: archived items appear only in Archive and keep their favorite and Read Later marks when restored. Native database version 4 adds archive state and ordered mutation tables; IndexedDB version 4 adds an archive mutation store and keeps the state on each item. Each change commits its state and uniquely identified mutation atomically, and browser exports include archive mutations. Existing items default to unarchived. Synchronization of these mutations is future work.

Trash is reversible local state, with no permanent deletion. Trashed items appear only in Trash; restoration retains Archive, Favorite and Read Later state. Native database version 5 adds Trash state and ordered mutation tables; IndexedDB version 5 adds the corresponding mutation store and item state. Each change atomically commits state and a uniquely identified mutation, browser exports include the mutations, and older items default to not trashed. Synchronization is future work.

Browser Markdown export reads a single IndexedDB snapshot of all local items, including Archive and Trash. Each item includes a readable fenced copy and an exact JSON record of its original text and current flags; the JSON record preserves text that cannot be represented directly in UTF-8. Desktop, Android and iOS use a transactional native snapshot and the same readable text plus exact JSON record pattern, adding active tag IDs. Collection and tag names are not included. iOS Markdown does not include pending share-extension files; JSON includes those files. Markdown does not contain the mutation queues and is not an import or synchronization format. The existing JSON export remains the complete local data export, including pending mutations.

Collections are local, owner-scoped records with one optional collection per item. Native database version 6 adds collections, assignments and sequenced assignment mutations; IndexedDB version 6 adds collection and mutation stores and keeps membership on the item. Creation and assignment commit with strict durability on web and transactions on native. A collection record is the durable creation record; future synchronization must send it before assignments and define cross-device conflict handling. JSON export includes collections and pending assignment mutations; Markdown includes the collection ID on each item but not collection names or pending mutations. Native database version 7 and IndexedDB version 7 add ordered collection deletion tombstones. Deletion atomically clears local item memberships and records a retry-safe mutation while retaining the collection creation record. Future synchronization must order collection creation and assignments before deletion, and clear server-side memberships when applying deletion. JSON export includes tombstones. Native database version 8 and IndexedDB version 8 add ordered, retry-safe collection rename mutations. The original collection creation record stays immutable; the latest rename determines the displayed name. Future synchronization must send creation before renames, apply renames in sequence, and apply deletion after all renames and assignments. JSON export includes rename mutations. Synchronization remains future work.

Native and browser database version 9 add local tags and ordered item-tag membership mutations. Tag creation is an immutable durable record; each membership mutation records an absolute value with an idempotent ID. Existing captures are preserved and start without tags. Future synchronization must apply capture and tag creation before membership mutations, and process memberships in order; cross-device conflict handling remains unspecified. JSON export includes both tag records and pending mutations.

Native and browser database version 10 add ordered tag rename mutations while retaining immutable creation records and existing memberships. Future synchronization must apply tag creation before ordered renames; JSON export includes the pending rename records.

Native and browser database version 11 add ordered tag deletion tombstones. Deletion preserves saved items and other tags, hides the deleted tag and its memberships, and prevents new renames or membership changes. Idempotent retries retain the original mutation ID. Future synchronization must apply tag creation, renames and memberships before deletion and remove server-side memberships when applying the tombstone. JSON export includes deletion mutations; cross-device synchronization remains future work.


## iPhone recovery export

The iPhone export snapshots raw handoff files under the cross-process queue lock before reading all local-profile Room tables in one transaction. Queue acknowledgement follows the Room capture commit, so this order prevents a capture moving between stores from being omitted; a capture may appear in both places and must be deduplicated by ID on any future restore. Raw queue entries (including staged, quarantined and unknown-version files) are base64 encoded with their original names. The versioned JSON contains raw database rows, including ordered outbox mutations and tombstones, rather than only the visible Inbox. It is a point-in-time recovery artifact, not an implemented import format or a substitute for synchronization. Other profiles are excluded; current native UI uses the local profile. The export is assembled in memory and temporarily written to protected app-private storage for the system share sheet, so large libraries require memory and an interrupted app may leave a temporary file until the OS removes it. No automatic network operation occurs. Desktop exposes the same transactional local database snapshot through a save dialog. The file is created only if the selected path does not already exist, is flushed before success is reported, and a failed write attempts to remove the incomplete file. Android uses the same transactional snapshot with the system document picker and writes on an IO dispatcher after the snapshot is ready. The provider controls the selected destination and may use a network. Cancellation or failure during a provider write can leave a partial document, which is not automatically deleted because it may be an existing user-selected file. Web has a separate IndexedDB export.

### Desktop clipboard capture

The desktop library offers an explicit **Save clipboard text** action. It reads the system clipboard only when selected, persists text through the existing local capture transaction, and provides Undo after the write succeeds. A failed write retains the original capture and identity for retry without reading the clipboard again; the text is selectable for recovery. Undo writes a Trash mutation with a stable identity for retries. This in-app action does not implement the planned tray or global shortcuts.

### Desktop Telegram import

The desktop importer previews a bounded single-chat Saved Messages JSON export before writing. The accepted chat and message structure follows the [Telegram export schema](https://core.telegram.org/import-export); a legacy personal-chat export named “Saved Messages” is also accepted. It accepts plain textual messages and preserves their visible text and timestamp, reports skipped records by position, and conservatively skips known media and hidden links rather than importing incomplete content. Exact duplicate detection compares a snapshot of all local item text and earlier export records; concurrent captures may change the result. Every selected message uses the normal local capture transaction and a stable session ID. A failed or ambiguous write can be retried with the same ID while the window stays open; the operation is not a batch transaction. After restart, the user must reselect the file and review the default duplicate check. Formatting, Telegram provenance, media, full-account exports, background resumption and Stash backup restoration are not implemented. No network request is made.

### Desktop browser bookmark import

The desktop importer accepts Netscape bookmark HTML with its format marker, parses it locally without fetching URLs, and previews HTTP(S) links before capture. It uses the same bounded, retryable import session and exact-text duplicate snapshot as Telegram import. Users can exclude individual entries before starting; the selection and duplicate setting are locked during retries to preserve retry behavior. Invalid or unsupported links are reported by position; titles, folders and other metadata are deliberately not imported. Valid bookmark creation timestamps are retained; absent or invalid timestamps use the import time. The 8 MiB and 2,000 bookmark limits bound memory use. Parsing and file reads run off the UI thread. This is not a Stash backup restore or a live browser integration.
